package com.velocityx.app.core.engine

import com.velocityx.app.core.model.ChunkStatus
import com.velocityx.app.core.model.DownloadChunk
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.security.SecurityUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

interface EngineCallbacks {
    fun onUpdate(item: DownloadItem)
    suspend fun onPersist(item: DownloadItem)
    fun currentNetwork(): NetworkSnapshot
    fun maxConnectionsPerDownload(): Int
    fun batteryAwareThrottle(): Boolean
    fun userAgent(): String
}

class DownloadEngine(
    private val client: OkHttpClient,
    private val chunksRootDir: File,
    private val turboEngine: TurboEngine = TurboEngine(),
    private val speedLimiter: SpeedLimiter = SpeedLimiter(),
    private val domainSpeedMemory: DomainSpeedMemory = DomainSpeedMemory(),
    private val dualNetworkBooster: com.velocityx.app.core.network.DualNetworkBooster? = null
) {
    private val capabilityAnalyser = ServerCapabilityAnalyser(client)

    /**
     * Probes the remote server using ServerCapabilityAnalyser (HEAD with GET Range: bytes=0-0 fallback).
     */
    fun probe(
        url: String,
        userAgent: String,
        referer: String? = null,
        cookieHeader: String? = null
    ): ServerCapabilities {
        return capabilityAnalyser.analyse(url, userAgent, referer, cookieHeader)
    }

    /**
     * Executes or resumes a download item with adaptive parallelism, validator-checked recovery,
     * real disk-write throughput tracking, storage space checks, and SHA-256 verification.
     */
    suspend fun execute(initialItem: DownloadItem, callbacks: EngineCallbacks): DownloadItem =
        withContext(Dispatchers.IO) {
            var current = initialItem
            val effectiveUa = current.requestUserAgent?.ifBlank { null } ?: callbacks.userAgent()
            val chunkDir = File(chunksRootDir, current.id)
            if (!chunkDir.exists() && !chunkDir.mkdirs()) {
                val failed = current.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = "Unable to create secure temporary storage directory",
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    updatedAt = System.currentTimeMillis()
                )
                callbacks.onUpdate(failed)
                callbacks.onPersist(failed)
                return@withContext failed
            }

            try {
                val destParentDir = File(current.savePath).parentFile ?: File(current.savePath)
                if (!destParentDir.exists()) destParentDir.mkdirs()

                // Step 1: Probe server (or validate validators before resuming partial chunks!)
                if (current.chunks.isEmpty() || current.totalBytes <= 0L) {
                    current = current.copy(
                        status = DownloadStatus.PROBING,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis()
                    )
                    callbacks.onUpdate(current)

                    val caps = capabilityAnalyser.analyse(
                        url = current.url,
                        userAgent = effectiveUa,
                        referer = current.referer,
                        cookieHeader = current.cookieHeader
                    )
                    if (caps.requiresAuth) {
                        throw IOException("Authentication required (HTTP ${caps.statusCode}). Please sign in via the browser first.")
                    }

                    checkSufficientStorage(destParentDir, caps.totalBytes)

                    val safeName = if (current.fileName.isBlank() || current.fileName.startsWith("download_")) {
                        caps.suggestedFileName
                            ?: SecurityUtils.inferFileNameFromUrl(caps.finalUrl, caps.mimeType)
                    } else {
                        SecurityUtils.sanitizeFileName(current.fileName)
                    }

                    val baseConns = turboEngine.computeInitialConnections(
                        mode = current.mode,
                        userMaxConnections = callbacks.maxConnectionsPerDownload(),
                        acceptsRanges = caps.acceptsRanges,
                        totalBytes = caps.totalBytes,
                        network = callbacks.currentNetwork(),
                        batteryAware = callbacks.batteryAwareThrottle(),
                        lowMemoryPressure = isLowMemoryPressure()
                    )
                    val rememberedConns = if (caps.acceptsRanges && current.mode != EngineMode.SINGLE) {
                        domainSpeedMemory.recommendedConnections(caps.finalUrl, current.mode)
                    } else null
                    val targetConns = if (rememberedConns != null) {
                        val sizeBound = (caps.totalBytes / ChunkPlanner.MIN_CHUNK_SIZE_BYTES).coerceAtMost(64L).toInt().coerceAtLeast(1)
                        rememberedConns.coerceIn(1, minOf(callbacks.maxConnectionsPerDownload(), sizeBound))
                    } else {
                        baseConns
                    }

                    val chunks = ChunkPlanner.createInitialChunks(
                        downloadId = current.id,
                        totalBytes = caps.totalBytes,
                        acceptsRanges = caps.acceptsRanges,
                        desiredConnections = targetConns
                    )

                    val finalDest = SecurityUtils.resolveSafeFile(destParentDir, safeName)
                    val fallbackNote = if (!caps.acceptsRanges && current.mode != EngineMode.SINGLE) {
                        "Server does not support HTTP Range requests — using single stream"
                    } else null

                    current = current.copy(
                        fileName = finalDest.name,
                        savePath = finalDest.absolutePath,
                        mimeType = caps.mimeType,
                        totalBytes = caps.totalBytes,
                        acceptsRanges = caps.acceptsRanges,
                        targetConnections = targetConns,
                        eTag = caps.eTag,
                        lastModified = caps.lastModified,
                        finalUrl = caps.finalUrl,
                        fallbackReason = fallbackNote,
                        chunks = chunks,
                        status = DownloadStatus.DOWNLOADING,
                        updatedAt = System.currentTimeMillis()
                    )
                    callbacks.onUpdate(current)
                    callbacks.onPersist(current)
                } else {
                    // Smart resume: validate remote identity/validators before continuing partial chunks
                    if (!current.eTag.isNullOrBlank() || !current.lastModified.isNullOrBlank()) {
                        val resumeCaps = runCatching {
                            capabilityAnalyser.analyse(current.url, effectiveUa, current.referer, current.cookieHeader)
                        }.getOrNull()
                        if (resumeCaps != null) {
                            val validation = capabilityAnalyser.validateResume(current, resumeCaps)
                            if (!validation.canResume) {
                                // Clear stale partial chunks so we never corrupt the merged file
                                chunkDir.listFiles()?.forEach { it.delete() }
                                val freshChunks = ChunkPlanner.createInitialChunks(
                                    downloadId = current.id,
                                    totalBytes = resumeCaps.totalBytes,
                                    acceptsRanges = resumeCaps.acceptsRanges,
                                    desiredConnections = turboEngine.computeInitialConnections(
                                        mode = current.mode,
                                        userMaxConnections = callbacks.maxConnectionsPerDownload(),
                                        acceptsRanges = resumeCaps.acceptsRanges,
                                        totalBytes = resumeCaps.totalBytes,
                                        network = callbacks.currentNetwork(),
                                        batteryAware = callbacks.batteryAwareThrottle(),
                                        lowMemoryPressure = isLowMemoryPressure()
                                    )
                                )
                                current = current.copy(
                                    totalBytes = resumeCaps.totalBytes,
                                    downloadedBytes = 0L,
                                    acceptsRanges = resumeCaps.acceptsRanges,
                                    eTag = resumeCaps.eTag,
                                    lastModified = resumeCaps.lastModified,
                                    finalUrl = resumeCaps.finalUrl,
                                    fallbackReason = validation.reason,
                                    chunks = freshChunks,
                                    status = DownloadStatus.DOWNLOADING,
                                    errorMessage = null,
                                    updatedAt = System.currentTimeMillis()
                                )
                                callbacks.onUpdate(current)
                                callbacks.onPersist(current)
                            }
                        }
                    }

                    // Reconcile existing chunk files on disk before resuming
                    val reconciledChunks = current.chunks.map { chunk ->
                        val partFile = File(chunkDir, chunk.tempFileName)
                        val actualLen = if (partFile.exists()) partFile.length() else 0L
                        val clamped = if (chunk.totalBytes > 0L) {
                            actualLen.coerceIn(0L, chunk.totalBytes)
                        } else {
                            actualLen
                        }
                        if (partFile.exists() && actualLen > clamped && clamped >= 0L) {
                            runCatching {
                                FileOutputStream(partFile, true).channel.use { ch ->
                                    ch.truncate(clamped)
                                }
                            }
                        }
                        val status = when {
                            chunk.totalBytes > 0L && clamped >= chunk.totalBytes -> ChunkStatus.COMPLETED
                            else -> ChunkStatus.PENDING
                        }
                        chunk.copy(downloadedBytes = clamped, status = status, speedBps = 0L)
                    }
                    current = current.copy(
                        chunks = reconciledChunks,
                        downloadedBytes = reconciledChunks.sumOf { it.downloadedBytes },
                        status = DownloadStatus.DOWNLOADING,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis()
                    )
                    callbacks.onUpdate(current)
                    callbacks.onPersist(current)
                }

                // Step 2: Execute adaptive parallel chunk downloads
                val stateMutex = Mutex()
                val chunksMap = current.chunks.associateBy { it.id }.toMutableMap()
                val totalDownloadedRef = AtomicLong(current.downloadedBytes)
                val activeCount = AtomicInteger(0)
                val failedInWindow = AtomicInteger(0)
                val totalFailedRequests = AtomicInteger(current.failedRequests)
                val totalRetries = AtomicInteger(current.retryCount)
                val diskWriteBytesAccum = AtomicLong(0L)
                val diskWriteNanosAccum = AtomicLong(0L)
                val throttledFlag = AtomicBoolean(false)
                val fallbackTriggered = AtomicBoolean(false)
                val peakSpeedRef = AtomicLong(current.peakSpeedBps)
                val rollingTracker = RollingThroughputTracker(windowMs = 5_000L)

                val startTimeMs = System.currentTimeMillis()
                val startBytes = current.downloadedBytes
                rollingTracker.record(startBytes, startTimeMs)

                val chunkLastProgress = mutableMapOf<String, Long>()
                current.chunks.forEach { chunkLastProgress[it.id] = startTimeMs }

                val initialTarget = current.targetConnections.coerceIn(1, 64)
                val maxAllowedForRun = minOf(current.mode.maxCap, callbacks.maxConnectionsPerDownload())
                    .coerceIn(1, 64)
                val dynamicTarget = AtomicInteger(initialTarget)
                val semaphore = Semaphore(if (current.acceptsRanges) maxAllowedForRun else 1)

                var lastSpeedBytes = startBytes
                var lastSpeedTimeMs = startTimeMs
                var previousSpeedBps = 0L
                var lastAdjustTimeMs = startTimeMs
                var lastPersistTimeMs = startTimeMs

                val requestUrl = current.finalUrl?.ifBlank { null } ?: current.url

                coroutineScope {
                    val sampler = launch {
                        while (isActive) {
                            delay(250L)
                            val now = System.currentTimeMillis()
                            val bytesNow = totalDownloadedRef.get()
                            rollingTracker.record(bytesNow, now)

                            val dtMs = (now - lastSpeedTimeMs).coerceAtLeast(1L)
                            val instantBps = ((bytesNow - lastSpeedBytes).coerceAtLeast(0L) * 1000L) / dtMs
                            lastSpeedBytes = bytesNow
                            lastSpeedTimeMs = now

                            val rollingBps = rollingTracker.rollingSpeedBps(now)
                            val elapsedTotalMs = (now - startTimeMs).coerceAtLeast(1L)
                            val avgBps = (((bytesNow - startBytes).coerceAtLeast(0L) * 1000L) / elapsedTotalMs)
                            val diskBytes = diskWriteBytesAccum.getAndSet(0L)
                            val diskNanos = diskWriteNanosAccum.getAndSet(0L)
                            val diskWriteBps = if (diskBytes > 0L && diskNanos > 0L) {
                                ((diskBytes.toDouble() * 1_000_000_000.0) / diskNanos.toDouble()).toLong()
                            } else current.diskWriteSpeedBps

                            if (instantBps > peakSpeedRef.get()) peakSpeedRef.set(instantBps)

                            val eta = if (current.totalBytes > 0L && rollingBps > 0L) {
                                ((current.totalBytes - bytesNow).coerceAtLeast(0L) / rollingBps)
                            } else if (current.totalBytes > 0L && instantBps > 0L) {
                                ((current.totalBytes - bytesNow).coerceAtLeast(0L) / instantBps)
                            } else -1L

                            val stalledCount = stateMutex.withLock {
                                chunkLastProgress.entries.count { (id, lastTs) ->
                                    chunksMap[id]?.status == ChunkStatus.ACTIVE &&
                                        turboEngine.isConnectionStalled(lastTs, now)
                                }
                            }

                            val decision = turboEngine.evaluate(
                                mode = current.mode,
                                userMaxConnections = callbacks.maxConnectionsPerDownload(),
                                acceptsRanges = current.acceptsRanges && !fallbackTriggered.get(),
                                network = callbacks.currentNetwork(),
                                batteryAware = callbacks.batteryAwareThrottle(),
                                telemetry = EngineTelemetry(
                                    currentSpeedBps = instantBps,
                                    previousSpeedBps = previousSpeedBps,
                                    rollingSpeedBps = rollingBps,
                                    diskWriteSpeedBps = diskWriteBps,
                                    activeConnections = activeCount.get(),
                                    failedAttemptsInWindow = failedInWindow.getAndSet(0),
                                    stalledConnections = stalledCount,
                                    serverThrottled = throttledFlag.getAndSet(false),
                                    elapsedMsSinceLastAdjust = now - lastAdjustTimeMs
                                ),
                                lowMemoryPressure = isLowMemoryPressure()
                            )
                            if (decision.shouldFallbackToSingle) {
                                fallbackTriggered.set(true)
                            }
                            if (decision.targetConnections != dynamicTarget.get()) {
                                dynamicTarget.set(decision.targetConnections)
                                lastAdjustTimeMs = now
                            }
                            previousSpeedBps = maxOf(instantBps, rollingBps)

                            val snapshotChunks = stateMutex.withLock {
                                chunksMap.values.sortedBy { it.index }
                            }
                            current = current.copy(
                                downloadedBytes = bytesNow,
                                activeConnections = activeCount.get(),
                                targetConnections = dynamicTarget.get(),
                                currentSpeedBps = instantBps,
                                averageSpeedBps = avgBps,
                                peakSpeedBps = peakSpeedRef.get(),
                                diskWriteSpeedBps = diskWriteBps,
                                failedRequests = totalFailedRequests.get(),
                                retryCount = totalRetries.get(),
                                etaSeconds = eta,
                                chunks = snapshotChunks,
                                updatedAt = now
                            )
                            callbacks.onUpdate(current)
                            if (now - lastPersistTimeMs >= 2_000L) {
                                callbacks.onPersist(current)
                                lastPersistTimeMs = now
                            }
                        }
                    }

                    try {
                        val pendingChunks = stateMutex.withLock {
                            chunksMap.values.filter { it.status != ChunkStatus.COMPLETED }.sortedBy { it.index }
                        }

                        if (!current.acceptsRanges || current.chunks.size == 1) {
                            val chunk = pendingChunks.firstOrNull()
                            if (chunk != null) {
                                activeCount.incrementAndGet()
                                try {
                                    downloadSingleChunk(
                                        item = current,
                                        requestUrl = requestUrl,
                                        chunk = chunk,
                                        chunkDir = chunkDir,
                                        useRangeHeader = current.acceptsRanges && chunk.downloadedBytes > 0L,
                                        userAgent = effectiveUa,
                                        diskWriteBytesAccum = diskWriteBytesAccum,
                                        diskWriteNanosAccum = diskWriteNanosAccum,
                                        onBytesDelta = { delta, updatedChunk ->
                                            totalDownloadedRef.addAndGet(delta)
                                            stateMutex.withLock {
                                                chunksMap[updatedChunk.id] = updatedChunk
                                                chunkLastProgress[updatedChunk.id] = System.currentTimeMillis()
                                            }
                                        }
                                    )
                                } finally {
                                    activeCount.decrementAndGet()
                                }
                            }
                        } else {
                            val jobs = pendingChunks.map { chunk ->
                                async {
                                    while (activeCount.get() >= dynamicTarget.get() && isActive && !fallbackTriggered.get()) {
                                        delay(60L)
                                    }
                                    if (fallbackTriggered.get()) return@async

                                    semaphore.withPermit {
                                        if (fallbackTriggered.get()) return@withPermit
                                        activeCount.incrementAndGet()
                                        try {
                                            downloadChunkWithRetry(
                                                item = current,
                                                requestUrl = requestUrl,
                                                initialChunk = chunk,
                                                chunkDir = chunkDir,
                                                userAgent = effectiveUa,
                                                stateMutex = stateMutex,
                                                chunksMap = chunksMap,
                                                chunkLastProgress = chunkLastProgress,
                                                totalDownloadedRef = totalDownloadedRef,
                                                failedInWindow = failedInWindow,
                                                totalFailedRequests = totalFailedRequests,
                                                totalRetries = totalRetries,
                                                diskWriteBytesAccum = diskWriteBytesAccum,
                                                diskWriteNanosAccum = diskWriteNanosAccum,
                                                throttledFlag = throttledFlag,
                                                fallbackTriggered = fallbackTriggered
                                            )
                                        } finally {
                                            activeCount.decrementAndGet()
                                        }
                                    }
                                }
                            }
                            jobs.awaitAll()
                        }
                    } finally {
                        sampler.cancel()
                    }
                }

                // Step 3: Clean single-stream fallback if parallel range requests were rejected mid-flight
                if (fallbackTriggered.get()) {
                    chunkDir.listFiles()?.forEach { it.delete() }
                    val singleChunk = ChunkPlanner.createInitialChunks(
                        downloadId = current.id,
                        totalBytes = current.totalBytes,
                        acceptsRanges = false,
                        desiredConnections = 1
                    )
                    current = current.copy(
                        acceptsRanges = false,
                        targetConnections = 1,
                        activeConnections = 1,
                        downloadedBytes = 0L,
                        fallbackReason = "Server rejected parallel connections — fell back to single stream",
                        chunks = singleChunk,
                        updatedAt = System.currentTimeMillis()
                    )
                    callbacks.onUpdate(current)
                    callbacks.onPersist(current)

                    var singleBytes = 0L
                    downloadSingleChunk(
                        item = current,
                        requestUrl = requestUrl,
                        chunk = singleChunk[0],
                        chunkDir = chunkDir,
                        useRangeHeader = false,
                        userAgent = effectiveUa,
                        diskWriteBytesAccum = diskWriteBytesAccum,
                        diskWriteNanosAccum = diskWriteNanosAccum,
                        onBytesDelta = { delta, updatedChunk ->
                            singleBytes += delta
                            current = current.copy(
                                downloadedBytes = singleBytes,
                                failedRequests = totalFailedRequests.get(),
                                retryCount = totalRetries.get(),
                                chunks = listOf(updatedChunk),
                                updatedAt = System.currentTimeMillis()
                            )
                            callbacks.onUpdate(current)
                        }
                    )
                    chunksMap.clear()
                    chunksMap[singleChunk[0].id] = current.chunks[0]
                }

                val finalChunks = stateMutex.withLock {
                    chunksMap.values.sortedBy { it.index }
                }
                if (!ChunkPlanner.areAllChunksComplete(finalChunks, current.totalBytes)) {
                    throw IOException("Download incomplete: one or more chunks failed to finish")
                }

                // Step 4: Merge chunks sequentially with size verification
                current = current.copy(
                    status = DownloadStatus.MERGING,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    chunks = finalChunks,
                    updatedAt = System.currentTimeMillis()
                )
                callbacks.onUpdate(current)
                callbacks.onPersist(current)

                val destFile = File(current.savePath)
                destFile.parentFile?.mkdirs()
                val mergeTemp = File(destFile.parentFile, "${destFile.name}.merging")
                mergeChunks(finalChunks, chunkDir, mergeTemp, current.totalBytes)

                // Step 5: Optional SHA-256 verification
                var actualHash: String? = null
                var hashVerified: Boolean? = null
                val expectedHash = current.expectedSha256
                if (!expectedHash.isNullOrBlank() && SecurityUtils.isValidSha256(expectedHash)) {
                    current = current.copy(status = DownloadStatus.VERIFYING, updatedAt = System.currentTimeMillis())
                    callbacks.onUpdate(current)
                    val (hash, matches) = SecurityUtils.verifySha256(mergeTemp, expectedHash)
                    actualHash = hash
                    hashVerified = matches
                    if (!matches) {
                        mergeTemp.delete()
                        throw IOException("SHA-256 verification failed: expected $expectedHash, got $hash")
                    }
                }

                if (destFile.exists()) destFile.delete()
                if (!mergeTemp.renameTo(destFile)) {
                    mergeTemp.copyTo(destFile, overwrite = true)
                    mergeTemp.delete()
                }

                chunkDir.deleteRecursively()

                val completedAt = System.currentTimeMillis()
                val totalElapsedMs = (completedAt - startTimeMs).coerceAtLeast(1L)
                val finalSize = destFile.length()
                val avgSpeed = (((finalSize - startBytes).coerceAtLeast(0L) * 1000L) / totalElapsedMs)
                    .coerceAtLeast(current.averageSpeedBps)

                val completed = current.copy(
                    downloadedBytes = finalSize,
                    totalBytes = if (current.totalBytes > 0L) current.totalBytes else finalSize,
                    status = DownloadStatus.COMPLETED,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    averageSpeedBps = avgSpeed,
                    peakSpeedBps = maxOf(peakSpeedRef.get(), avgSpeed),
                    failedRequests = totalFailedRequests.get(),
                    retryCount = totalRetries.get(),
                    etaSeconds = 0L,
                    actualSha256 = actualHash,
                    sha256Verified = hashVerified,
                    errorMessage = null,
                    updatedAt = completedAt,
                    completedAt = completedAt
                )
                domainSpeedMemory.recordResult(
                    url = requestUrl,
                    connectionsUsed = maxOf(current.targetConnections, current.chunks.size),
                    peakSpeedBps = completed.peakSpeedBps,
                    acceptsRanges = current.acceptsRanges
                )
                callbacks.onUpdate(completed)
                callbacks.onPersist(completed)
                completed
            } catch (ce: CancellationException) {
                val paused = current.copy(
                    status = DownloadStatus.PAUSED,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    updatedAt = System.currentTimeMillis()
                )
                callbacks.onUpdate(paused)
                withContext(kotlinx.coroutines.NonCancellable) {
                    callbacks.onPersist(paused)
                }
                throw ce
            } catch (e: Exception) {
                val failed = current.copy(
                    status = DownloadStatus.FAILED,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    errorMessage = e.message ?: "Download failed",
                    updatedAt = System.currentTimeMillis()
                )
                callbacks.onUpdate(failed)
                callbacks.onPersist(failed)
                failed
            }
        }

    private suspend fun downloadChunkWithRetry(
        item: DownloadItem,
        requestUrl: String,
        initialChunk: DownloadChunk,
        chunkDir: File,
        userAgent: String,
        stateMutex: Mutex,
        chunksMap: MutableMap<String, DownloadChunk>,
        chunkLastProgress: MutableMap<String, Long>,
        totalDownloadedRef: AtomicLong,
        failedInWindow: AtomicInteger,
        totalFailedRequests: AtomicInteger,
        totalRetries: AtomicInteger,
        diskWriteBytesAccum: AtomicLong,
        diskWriteNanosAccum: AtomicLong,
        throttledFlag: AtomicBoolean,
        fallbackTriggered: AtomicBoolean,
        maxRetries: Int = 5
    ) {
        var chunk = initialChunk
        var attempt = 0

        while (attempt <= maxRetries && currentCoroutineContext().isActive && !fallbackTriggered.get()) {
            if (chunk.isRangeComplete) {
                stateMutex.withLock {
                    chunksMap[chunk.id] = chunk.copy(status = ChunkStatus.COMPLETED, speedBps = 0L)
                }
                return
            }

            try {
                stateMutex.withLock {
                    chunksMap[chunk.id] = chunk.copy(status = ChunkStatus.ACTIVE, retryCount = attempt)
                    chunkLastProgress[chunk.id] = System.currentTimeMillis()
                }

                val partFile = File(chunkDir, chunk.tempFileName)
                val diskBytes = if (partFile.exists()) partFile.length().coerceIn(0L, chunk.totalBytes) else 0L
                if (diskBytes != chunk.downloadedBytes) {
                    val delta = diskBytes - chunk.downloadedBytes
                    chunk = chunk.copy(downloadedBytes = diskBytes)
                    totalDownloadedRef.addAndGet(delta)
                }

                val start = chunk.startByte + chunk.downloadedBytes
                val end = chunk.endByte
                if (start > end) {
                    stateMutex.withLock {
                        chunksMap[chunk.id] = chunk.copy(status = ChunkStatus.COMPLETED, speedBps = 0L)
                    }
                    return
                }

                val swarmUrls = (listOf(requestUrl) + item.mirrorUrls.filter { it.isNotBlank() }).distinct()
                val chosenUrl = swarmUrls[(chunk.index + attempt) % swarmUrls.size]

                val req = Request.Builder()
                    .url(chosenUrl)
                    .get()
                    .header("User-Agent", userAgent)
                    .header("Range", "bytes=$start-$end")
                    .apply {
                        if (!item.referer.isNullOrBlank()) header("Referer", item.referer)
                        if (!item.cookieHeader.isNullOrBlank()) header("Cookie", item.cookieHeader)
                        if (!item.eTag.isNullOrBlank() && chosenUrl == requestUrl) header("If-Range", item.eTag)
                    }
                    .build()

                val booster = dualNetworkBooster
                val cellularClientForChunk = if (chunk.index % 2 == 1) booster?.getCellularClientIfActive() else null
                val wifiClientForChunk = if (cellularClientForChunk == null) booster?.getWifiClientIfActive() else null
                val effectiveClient = cellularClientForChunk ?: wifiClientForChunk ?: client

                // Anti-"stuck at 99%" hedged socket timeout tightening for tail chunks
                val isTailChunk = item.totalBytes > 0L && (totalDownloadedRef.get().toDouble() / item.totalBytes.toDouble()) >= 0.90
                val callClient = if (isTailChunk && attempt > 0) {
                    effectiveClient.newBuilder()
                        .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                } else effectiveClient

                callClient.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        206 -> {
                            validatePartialResponseOrThrow(resp, start, end)
                            val body = resp.body ?: throw IOException("Empty response body for chunk ${chunk.index}")
                            val expectedRemaining = end - start + 1L
                            var writtenForCall = 0L
                            var chunkSpeedWindowBytes = 0L
                            var chunkSpeedWindowStart = System.currentTimeMillis()

                            val buffer = ByteArray(512 * 1024)
                            BufferedInputStream(body.byteStream(), 512 * 1024).use { input ->
                                BufferedOutputStream(FileOutputStream(partFile, chunk.downloadedBytes > 0L), 512 * 1024).use { out ->
                                    while (currentCoroutineContext().isActive && writtenForCall < expectedRemaining) {
                                        val toRead = minOf(buffer.size.toLong(), expectedRemaining - writtenForCall).toInt()
                                        val read = input.read(buffer, 0, toRead)
                                        if (read == -1) break

                                        val writeStartNs = System.nanoTime()
                                        out.write(buffer, 0, read)
                                        diskWriteNanosAccum.addAndGet((System.nanoTime() - writeStartNs).coerceAtLeast(1L))
                                        diskWriteBytesAccum.addAndGet(read.toLong())
                                        if (cellularClientForChunk != null) {
                                            booster?.recordCellularBytes(read.toLong())
                                        }
                                        speedLimiter.acquire(read)

                                        writtenForCall += read
                                        chunkSpeedWindowBytes += read
                                        totalDownloadedRef.addAndGet(read.toLong())

                                        val now = System.currentTimeMillis()
                                        val dt = now - chunkSpeedWindowStart
                                        if (dt >= 250L) {
                                            val bps = (chunkSpeedWindowBytes * 1000L) / dt.coerceAtLeast(1L)
                                            chunkSpeedWindowBytes = 0L
                                            chunkSpeedWindowStart = now
                                            val updatedChunk = initialChunk.copy(
                                                downloadedBytes = diskBytes + writtenForCall,
                                                status = ChunkStatus.ACTIVE,
                                                retryCount = attempt,
                                                speedBps = bps
                                            )
                                            stateMutex.withLock {
                                                chunksMap[chunk.id] = updatedChunk
                                                chunkLastProgress[chunk.id] = now
                                            }
                                        }
                                    }
                                    out.flush()
                                }
                            }

                            val finalChunkBytes = diskBytes + writtenForCall
                            chunk = chunk.copy(downloadedBytes = finalChunkBytes)

                            if (!currentCoroutineContext().isActive) {
                                throw CancellationException("Download paused")
                            }
                            if (writtenForCall < expectedRemaining) {
                                throw IOException("Premature EOF on chunk ${chunk.index}: got $writtenForCall of $expectedRemaining bytes")
                            }

                            stateMutex.withLock {
                                chunksMap[chunk.id] = chunk.copy(
                                    downloadedBytes = finalChunkBytes,
                                    status = ChunkStatus.COMPLETED,
                                    retryCount = attempt,
                                    speedBps = 0L
                                )
                            }
                            return
                        }

                        200, 416 -> {
                            throttledFlag.set(true)
                            fallbackTriggered.set(true)
                            return
                        }

                        429, 503 -> {
                            throttledFlag.set(true)
                            totalFailedRequests.incrementAndGet()
                            throw IOException("Server rate-limited chunk ${chunk.index} (HTTP ${resp.code})")
                        }

                        403 -> {
                            throttledFlag.set(true)
                            totalFailedRequests.incrementAndGet()
                            if (attempt >= 1) {
                                fallbackTriggered.set(true)
                                return
                            }
                            throw IOException("Server rejected parallel request (HTTP 403)")
                        }

                        else -> {
                            totalFailedRequests.incrementAndGet()
                            throw IOException("HTTP ${resp.code} on chunk ${chunk.index}")
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                failedInWindow.incrementAndGet()
                totalFailedRequests.incrementAndGet()
                attempt++
                if (attempt > maxRetries) {
                    stateMutex.withLock {
                        chunksMap[chunk.id] = chunk.copy(
                            status = ChunkStatus.FAILED,
                            retryCount = attempt,
                            speedBps = 0L
                        )
                    }
                    throw IOException("Chunk ${chunk.index} failed after $maxRetries retries: ${e.message}", e)
                }
                totalRetries.incrementAndGet()
                delay(turboEngine.computeRetryBackoffMs(attempt))
            }
        }
    }

    private suspend fun downloadSingleChunk(
        item: DownloadItem,
        requestUrl: String,
        chunk: DownloadChunk,
        chunkDir: File,
        useRangeHeader: Boolean,
        userAgent: String,
        diskWriteBytesAccum: AtomicLong,
        diskWriteNanosAccum: AtomicLong,
        onBytesDelta: suspend (Long, DownloadChunk) -> Unit
    ) {
        val partFile = File(chunkDir, chunk.tempFileName)
        var existingBytes = if (useRangeHeader && partFile.exists()) partFile.length() else 0L
        if (!useRangeHeader && partFile.exists()) partFile.delete()

        val req = Request.Builder()
            .url(requestUrl)
            .get()
            .header("User-Agent", userAgent)
            .apply {
                if (!item.referer.isNullOrBlank()) header("Referer", item.referer)
                if (!item.cookieHeader.isNullOrBlank()) header("Cookie", item.cookieHeader)
                if (useRangeHeader && existingBytes > 0L) {
                    header("Range", "bytes=$existingBytes-")
                }
            }
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Server returned HTTP ${resp.code}")
            }
            val append = useRangeHeader && existingBytes > 0L && resp.code == 206
            if (!append) existingBytes = 0L

            val body = resp.body ?: throw IOException("Empty response body")
            val buffer = ByteArray(512 * 1024)
            var totalWritten = existingBytes
            var lastEmitMs = System.currentTimeMillis()
            var windowBytes = 0L

            BufferedInputStream(body.byteStream(), 512 * 1024).use { input ->
                BufferedOutputStream(FileOutputStream(partFile, append), 512 * 1024).use { out ->
                    while (currentCoroutineContext().isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break

                        val writeStartNs = System.nanoTime()
                        out.write(buffer, 0, read)
                        diskWriteNanosAccum.addAndGet((System.nanoTime() - writeStartNs).coerceAtLeast(1L))
                        diskWriteBytesAccum.addAndGet(read.toLong())
                        speedLimiter.acquire(read)

                        totalWritten += read
                        windowBytes += read

                        val now = System.currentTimeMillis()
                        val dt = now - lastEmitMs
                        if (dt >= 250L) {
                            val bps = (windowBytes * 1000L) / dt.coerceAtLeast(1L)
                            onBytesDelta(
                                windowBytes,
                                chunk.copy(
                                    downloadedBytes = totalWritten,
                                    status = ChunkStatus.ACTIVE,
                                    speedBps = bps
                                )
                            )
                            windowBytes = 0L
                            lastEmitMs = now
                        }
                    }
                    out.flush()
                }
            }

            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Download paused")
            }

            if (item.totalBytes > 0L && totalWritten != item.totalBytes) {
                throw IOException("File size mismatch: expected ${item.totalBytes} bytes, received $totalWritten bytes")
            }

            onBytesDelta(
                windowBytes,
                chunk.copy(
                    downloadedBytes = totalWritten,
                    status = ChunkStatus.COMPLETED,
                    speedBps = 0L
                )
            )
        }
    }

    internal fun mergeChunks(
        chunks: List<DownloadChunk>,
        chunkDir: File,
        destination: File,
        expectedTotalBytes: Long
    ) {
        val sorted = chunks.sortedBy { it.startByte }

        // Fast zero-copy path for single-chunk downloads (saves disk space & time on 4 GB+ files)
        if (sorted.size == 1) {
            val onlyPart = File(chunkDir, sorted[0].tempFileName)
            if (!onlyPart.exists()) {
                throw IOException("Missing temporary chunk file: ${sorted[0].tempFileName}")
            }
            if (expectedTotalBytes > 0L && onlyPart.length() != expectedTotalBytes) {
                throw IOException("File size mismatch: expected $expectedTotalBytes bytes, found ${onlyPart.length()} bytes")
            }
            if (destination.exists()) destination.delete()
            if (onlyPart.renameTo(destination)) {
                return
            }
        }

        val buffer = ByteArray(1024 * 1024)
        var totalMerged = 0L

        BufferedOutputStream(FileOutputStream(destination, false), 1024 * 1024).use { out ->
            for (chunk in sorted) {
                val partFile = File(chunkDir, chunk.tempFileName)
                if (!partFile.exists()) {
                    throw IOException("Missing temporary chunk file: ${chunk.tempFileName}")
                }
                val expectedChunkLen = chunk.totalBytes
                if (expectedChunkLen > 0L && partFile.length() != expectedChunkLen) {
                    throw IOException(
                        "Chunk ${chunk.index} size mismatch: expected $expectedChunkLen, found ${partFile.length()}"
                    )
                }
                BufferedInputStream(FileInputStream(partFile), 1024 * 1024).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        totalMerged += read
                    }
                }
                // Free disk space immediately as each chunk finishes merging (helps 4 GB+ files)
                runCatching { partFile.delete() }
            }
            out.flush()
        }

        if (expectedTotalBytes > 0L && totalMerged != expectedTotalBytes) {
            destination.delete()
            throw IOException("Merged file size mismatch: expected $expectedTotalBytes bytes, got $totalMerged bytes")
        }
    }

    private fun checkSufficientStorage(targetDir: File, requiredBytes: Long) {
        if (requiredBytes <= 0L) return
        val usable = targetDir.usableSpace
        if (usable > 0L && usable < requiredBytes + 4L * 1024L * 1024L) {
            throw IOException(
                "Insufficient storage space: need ~${requiredBytes / (1024 * 1024)} MB, only ${usable / (1024 * 1024)} MB available"
            )
        }
    }

    private fun isLowMemoryPressure(): Boolean {
        val rt = Runtime.getRuntime()
        val maxMem = rt.maxMemory().coerceAtLeast(1L)
        val usedMem = rt.totalMemory() - rt.freeMemory()
        return (usedMem.toDouble() / maxMem.toDouble()) >= 0.85
    }

    private fun validatePartialResponseOrThrow(resp: Response, expectedStart: Long, expectedEnd: Long) {
        val header = resp.header("Content-Range") ?: return
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(header)
            ?: throw IOException("Malformed Content-Range header: $header")
        val actualStart = match.groupValues[1].toLongOrNull() ?: -1L
        val actualEnd = match.groupValues[2].toLongOrNull() ?: -1L
        if (actualStart != expectedStart || actualEnd != expectedEnd) {
            throw IOException("Unexpected Content-Range $actualStart-$actualEnd (expected $expectedStart-$expectedEnd)")
        }
    }

    companion object {
        fun parseSafeContentLength(header: String?): Long {
            val value = header?.trim()?.toLongOrNull() ?: return -1L
            return if (value >= 0L) value else -1L
        }

        fun parseTotalBytesFromContentRange(header: String?): Long {
            if (header.isNullOrBlank()) return -1L
            val match = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE).find(header)
            return match?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
        }
    }
}
