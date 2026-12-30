package com.velocityx.app.core.engine

import com.velocityx.app.core.model.ChunkStatus
import com.velocityx.app.core.model.DownloadChunk
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.security.SecurityUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class HlsPlaylist(
    val isMaster: Boolean,
    val variantUrl: String? = null,
    val segments: List<String> = emptyList(),
    val initSegmentUrl: String? = null,
    val isEncryptedOrDrm: Boolean = false
)

/**
 * Downloads non-DRM, publicly accessible HLS (.m3u8) streams using parallel segment fetches
 * and merges them sequentially into a playable .ts or .mp4 file.
 * Explicitly refuses encrypted/DRM-protected playlists.
 */
class HlsDownloader(
    private val client: OkHttpClient,
    private val chunksRootDir: File
) {

    suspend fun execute(initialItem: DownloadItem, callbacks: EngineCallbacks): DownloadItem =
        withContext(Dispatchers.IO) {
            var current = initialItem
            val effectiveUa = current.requestUserAgent?.ifBlank { null } ?: callbacks.userAgent()
            val chunkDir = File(chunksRootDir, current.id)
            if (!chunkDir.exists() && !chunkDir.mkdirs()) {
                val failed = current.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = "Unable to create temporary storage directory",
                    updatedAt = System.currentTimeMillis()
                )
                callbacks.onUpdate(failed)
                callbacks.onPersist(failed)
                return@withContext failed
            }

            try {
                current = current.copy(status = DownloadStatus.PROBING, errorMessage = null, updatedAt = System.currentTimeMillis())
                callbacks.onUpdate(current)

                val mediaPlaylistUrl: String
                val firstText = fetchText(current.url, effectiveUa, current.referer, current.cookieHeader)
                val firstParsed = parsePlaylist(current.url, firstText)
                if (firstParsed.isEncryptedOrDrm) {
                    throw IOException("This HLS stream is encrypted or DRM-protected and cannot be downloaded.")
                }

                val playlist = if (firstParsed.isMaster) {
                    val best = firstParsed.variantUrl
                        ?: throw IOException("Master HLS playlist contains no playable variants")
                    mediaPlaylistUrl = best
                    val variantText = fetchText(best, effectiveUa, current.referer, current.cookieHeader)
                    val parsedVariant = parsePlaylist(best, variantText)
                    if (parsedVariant.isEncryptedOrDrm) {
                        throw IOException("This HLS stream is encrypted or DRM-protected and cannot be downloaded.")
                    }
                    parsedVariant
                } else {
                    mediaPlaylistUrl = current.url
                    firstParsed
                }

                val allSegments = buildList {
                    if (!playlist.initSegmentUrl.isNullOrBlank()) add(playlist.initSegmentUrl)
                    addAll(playlist.segments)
                }
                if (allSegments.isEmpty()) {
                    throw IOException("HLS playlist contains no downloadable media segments")
                }

                val ext = if (!playlist.initSegmentUrl.isNullOrBlank()) ".mp4" else ".ts"
                val baseName = SecurityUtils.sanitizeFileName(
                    current.fileName.substringBeforeLast('.').ifBlank { "video_stream" } + ext
                )
                val destParent = File(current.savePath).parentFile ?: File(current.savePath)
                if (!destParent.exists()) destParent.mkdirs()
                val destFile = SecurityUtils.resolveSafeFile(destParent, baseName)

                val maxConns = minOf(
                    current.mode.maxCap,
                    callbacks.maxConnectionsPerDownload()
                ).coerceIn(1, 32)
                val targetConns = maxConns.coerceAtMost(allSegments.size)

                // Represent each segment as a tracked DownloadChunk for UI visualization & resume
                val chunks = allSegments.mapIndexed { idx, _ ->
                    val segFile = File(chunkDir, "seg_$idx.part")
                    val done = segFile.exists() && segFile.length() > 0L
                    DownloadChunk(
                        id = "${current.id}_seg_$idx",
                        downloadId = current.id,
                        index = idx,
                        startByte = idx.toLong(),
                        endByte = idx.toLong(),
                        downloadedBytes = if (done) 1L else 0L,
                        status = if (done) ChunkStatus.COMPLETED else ChunkStatus.PENDING,
                        tempFileName = "seg_$idx.part"
                    )
                }

                current = current.copy(
                    fileName = destFile.name,
                    savePath = destFile.absolutePath,
                    mimeType = if (ext == ".mp4") "video/mp4" else "video/mp2t",
                    acceptsRanges = true,
                    totalBytes = -1L,
                    targetConnections = targetConns,
                    finalUrl = mediaPlaylistUrl,
                    chunks = chunks.take(64), // cap visual chunk bar count for very long playlists
                    status = DownloadStatus.DOWNLOADING,
                    updatedAt = System.currentTimeMillis()
                )
                callbacks.onUpdate(current)
                callbacks.onPersist(current)

                val semaphore = Semaphore(targetConns)
                val stateMutex = Mutex()
                val activeCount = AtomicInteger(0)
                val bytesAccum = AtomicLong(0L)
                val completedSegments = AtomicInteger(chunks.count { it.status == ChunkStatus.COMPLETED })
                val totalRetries = AtomicInteger(0)
                val totalFailed = AtomicInteger(0)
                val startTimeMs = System.currentTimeMillis()
                val peakSpeedRef = AtomicLong(0L)

                var lastBytes = 0L
                var lastTs = startTimeMs

                coroutineScope {
                    val sampler = launch {
                        while (isActive) {
                            kotlinx.coroutines.delay(500L)
                            val now = System.currentTimeMillis()
                            val bNow = bytesAccum.get()
                            val dt = (now - lastTs).coerceAtLeast(1L)
                            val speed = ((bNow - lastBytes).coerceAtLeast(0L) * 1000L) / dt
                            lastBytes = bNow
                            lastTs = now
                            if (speed > peakSpeedRef.get()) peakSpeedRef.set(speed)
                            val elapsed = (now - startTimeMs).coerceAtLeast(1L)
                            val avg = (bNow * 1000L) / elapsed

                            val doneSegs = completedSegments.get()
                            val estimatedTotal = if (doneSegs > 0 && bNow > 0L) {
                                (bNow * allSegments.size) / doneSegs
                            } else -1L
                            val eta = if (estimatedTotal > bNow && speed > 0L) {
                                (estimatedTotal - bNow) / speed
                            } else -1L

                            current = current.copy(
                                downloadedBytes = bNow,
                                totalBytes = estimatedTotal,
                                activeConnections = activeCount.get(),
                                currentSpeedBps = speed,
                                averageSpeedBps = avg,
                                peakSpeedBps = peakSpeedRef.get(),
                                etaSeconds = eta,
                                failedRequests = totalFailed.get(),
                                retryCount = totalRetries.get(),
                                updatedAt = now
                            )
                            callbacks.onUpdate(current)
                        }
                    }

                    try {
                        allSegments.mapIndexed { idx, segUrl ->
                            async {
                                val segFile = File(chunkDir, "seg_$idx.part")
                                if (segFile.exists() && segFile.length() > 0L) {
                                    bytesAccum.addAndGet(segFile.length())
                                    return@async
                                }
                                semaphore.withPermit {
                                    activeCount.incrementAndGet()
                                    try {
                                        downloadSegmentWithRetry(
                                            url = segUrl,
                                            dest = segFile,
                                            userAgent = effectiveUa,
                                            referer = current.referer,
                                            cookieHeader = current.cookieHeader,
                                            onBytes = { delta -> bytesAccum.addAndGet(delta) },
                                            onRetry = { totalRetries.incrementAndGet() },
                                            onFail = { totalFailed.incrementAndGet() }
                                        )
                                        completedSegments.incrementAndGet()
                                        if (idx < current.chunks.size) {
                                            stateMutex.withLock {
                                                val updated = current.chunks.toMutableList()
                                                updated[idx] = updated[idx].copy(
                                                    downloadedBytes = 1L,
                                                    status = ChunkStatus.COMPLETED
                                                )
                                                current = current.copy(chunks = updated)
                                            }
                                        }
                                    } finally {
                                        activeCount.decrementAndGet()
                                    }
                                }
                            }
                        }.awaitAll()
                    } finally {
                        sampler.cancel()
                    }
                }

                // Merge segments in exact playlist order
                current = current.copy(status = DownloadStatus.MERGING, activeConnections = 0, currentSpeedBps = 0L)
                callbacks.onUpdate(current)

                val mergeTemp = File(destFile.parentFile, "${destFile.name}.merging")
                val buffer = ByteArray(512 * 1024)
                var mergedBytes = 0L
                BufferedOutputStream(FileOutputStream(mergeTemp, false), 512 * 1024).use { out ->
                    for (idx in allSegments.indices) {
                        val segFile = File(chunkDir, "seg_$idx.part")
                        if (!segFile.exists()) {
                            throw IOException("Missing HLS segment $idx")
                        }
                        BufferedInputStream(FileInputStream(segFile), 512 * 1024).use { input ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                                mergedBytes += read
                            }
                        }
                    }
                    out.flush()
                }

                if (mergedBytes <= 0L) {
                    mergeTemp.delete()
                    throw IOException("Merged HLS video is empty")
                }

                if (destFile.exists()) destFile.delete()
                if (!mergeTemp.renameTo(destFile)) {
                    mergeTemp.copyTo(destFile, overwrite = true)
                    mergeTemp.delete()
                }
                chunkDir.deleteRecursively()

                val completedAt = System.currentTimeMillis()
                val elapsedMs = (completedAt - startTimeMs).coerceAtLeast(1L)
                val avgSpeed = (mergedBytes * 1000L) / elapsedMs

                val completed = current.copy(
                    downloadedBytes = mergedBytes,
                    totalBytes = mergedBytes,
                    status = DownloadStatus.COMPLETED,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    averageSpeedBps = avgSpeed,
                    peakSpeedBps = maxOf(peakSpeedRef.get(), avgSpeed),
                    etaSeconds = 0L,
                    failedRequests = totalFailed.get(),
                    retryCount = totalRetries.get(),
                    updatedAt = completedAt,
                    completedAt = completedAt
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
                withContext(kotlinx.coroutines.NonCancellable) { callbacks.onPersist(paused) }
                throw ce
            } catch (e: Exception) {
                val failed = current.copy(
                    status = DownloadStatus.FAILED,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    errorMessage = e.message ?: "HLS download failed",
                    updatedAt = System.currentTimeMillis()
                )
                callbacks.onUpdate(failed)
                callbacks.onPersist(failed)
                failed
            }
        }

    private suspend fun downloadSegmentWithRetry(
        url: String,
        dest: File,
        userAgent: String,
        referer: String?,
        cookieHeader: String?,
        onBytes: (Long) -> Unit,
        onRetry: () -> Unit,
        onFail: () -> Unit,
        maxRetries: Int = 4
    ) {
        var attempt = 0
        while (attempt <= maxRetries && currentCoroutineContext().isActive) {
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            try {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", userAgent)
                    .apply {
                        if (!referer.isNullOrBlank()) header("Referer", referer)
                        if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
                    }
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching HLS segment")
                    val body = resp.body ?: throw IOException("Empty HLS segment body")
                    val buf = ByteArray(128 * 1024)
                    BufferedInputStream(body.byteStream(), 128 * 1024).use { input ->
                        BufferedOutputStream(FileOutputStream(tmp, false), 128 * 1024).use { out ->
                            while (currentCoroutineContext().isActive) {
                                val read = input.read(buf)
                                if (read == -1) break
                                out.write(buf, 0, read)
                                onBytes(read.toLong())
                            }
                            out.flush()
                        }
                    }
                }
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                return
            } catch (ce: CancellationException) {
                tmp.delete()
                throw ce
            } catch (e: Exception) {
                tmp.delete()
                onFail()
                attempt++
                if (attempt > maxRetries) throw e
                onRetry()
                kotlinx.coroutines.delay((300L shl (attempt - 1)).coerceAtMost(5_000L))
            }
        }
    }

    private fun fetchText(
        url: String,
        userAgent: String,
        referer: String?,
        cookieHeader: String?
    ): String {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", userAgent)
            .apply {
                if (!referer.isNullOrBlank()) header("Referer", referer)
                if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
            }
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Failed to fetch HLS playlist (HTTP ${resp.code})")
            return resp.body?.string() ?: throw IOException("Empty HLS playlist")
        }
    }

    companion object {
        fun parsePlaylist(baseUrl: String, content: String): HlsPlaylist {
            val lines = content.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()

            if (lines.none { it.startsWith("#EXTM3U") }) {
                throw IOException("Not a valid HLS (.m3u8) playlist")
            }

            // Detect encryption / DRM (refuse any key method other than NONE)
            val encrypted = lines.any { line ->
                line.startsWith("#EXT-X-KEY:", ignoreCase = true) &&
                    !line.contains("METHOD=NONE", ignoreCase = true)
            }
            if (encrypted) {
                return HlsPlaylist(isMaster = false, isEncryptedOrDrm = true)
            }

            // Master playlist: pick highest-BANDWIDTH variant
            if (lines.any { it.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) }) {
                var bestBandwidth = -1L
                var bestUrl: String? = null
                var i = 0
                while (i < lines.size) {
                    val line = lines[i]
                    if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                        val bw = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        val nextUrl = lines.subList(i + 1, lines.size).firstOrNull { !it.startsWith("#") }
                        if (nextUrl != null && bw >= bestBandwidth) {
                            bestBandwidth = bw
                            bestUrl = resolveUrl(baseUrl, nextUrl)
                        }
                    }
                    i++
                }
                return HlsPlaylist(isMaster = true, variantUrl = bestUrl)
            }

            // Media playlist
            val initSegment = lines
                .firstOrNull { it.startsWith("#EXT-X-MAP:", ignoreCase = true) }
                ?.let { Regex("""URI="([^"]+)"""").find(it)?.groupValues?.get(1) }
                ?.let { resolveUrl(baseUrl, it) }

            val segments = lines
                .filter { !it.startsWith("#") }
                .map { resolveUrl(baseUrl, it) }

            return HlsPlaylist(
                isMaster = false,
                segments = segments,
                initSegmentUrl = initSegment
            )
        }

        private fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String {
            return if (relativeOrAbsolute.startsWith("http://", ignoreCase = true) ||
                relativeOrAbsolute.startsWith("https://", ignoreCase = true)
            ) {
                relativeOrAbsolute
            } else {
                URI(baseUrl).resolve(relativeOrAbsolute).toString()
            }
        }
    }
}
