package com.velocityx.app.core.engine

import android.content.Context
import android.os.Environment
import android.os.Process
import com.velocityx.app.core.database.ChunkEntity
import com.velocityx.app.core.database.DownloadEntity
import com.velocityx.app.core.database.SpeedHistoryEntity
import com.velocityx.app.core.database.VelocityDatabase
import com.velocityx.app.core.model.DiagnosticsSnapshot
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadPriority
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.NetworkType
import com.velocityx.app.core.model.SpeedSample
import com.velocityx.app.core.network.HttpClientProvider
import com.velocityx.app.core.network.NetworkMonitor
import com.velocityx.app.core.security.SecurityUtils
import com.velocityx.app.core.settings.SettingsRepository
import com.velocityx.app.service.DownloadForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadManager(
    private val context: Context,
    private val database: VelocityDatabase,
    private val settingsRepository: SettingsRepository,
    val networkMonitor: NetworkMonitor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadDao = database.downloadDao()
    private val analyticsDao = database.analyticsDao()

    private val chunksDir = File(context.filesDir, "chunks").apply { mkdirs() }
    val downloadsDir: File = (context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?: File(context.filesDir, "downloads")).apply { mkdirs() }

    private val httpClient = HttpClientProvider.createClient()
    private val turboEngine = TurboEngine()
    private val speedLimiter = SpeedLimiter()
    val domainSpeedMemory = DomainSpeedMemory(context)
    val dualNetworkBooster = com.velocityx.app.core.network.DualNetworkBooster(context)
    private val engine = DownloadEngine(
        client = httpClient,
        chunksRootDir = chunksDir,
        turboEngine = turboEngine,
        speedLimiter = speedLimiter,
        domainSpeedMemory = domainSpeedMemory,
        dualNetworkBooster = dualNetworkBooster
    )
    private val hlsDownloader = HlsDownloader(
        client = httpClient,
        chunksRootDir = chunksDir
    )

    private val _downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    private val _speedHistory = MutableStateFlow<List<SpeedSample>>(emptyList())
    val speedHistory: StateFlow<List<SpeedSample>> = _speedHistory.asStateFlow()

    private val _diagnostics = MutableStateFlow(DiagnosticsSnapshot())
    val diagnostics: StateFlow<DiagnosticsSnapshot> = _diagnostics.asStateFlow()

    private val _queuePaused = MutableStateFlow(false)
    val queuePaused: StateFlow<Boolean> = _queuePaused.asStateFlow()

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val stateMutex = Mutex()
    private var peakAggregateSpeedBps = 0L

    val aggregateSpeedBps: Long
        get() = _downloads.value.filter { it.status.isActive }.sumOf { it.currentSpeedBps }

    val totalActiveConnections: Int
        get() = _downloads.value.filter { it.status.isActive }.sumOf { it.activeConnections }

    init {
        networkMonitor.start()
        scope.launch {
            restoreFromDatabase()
            cleanupOrphanedTempChunks()
            observeNetworkForRecovery()
            startTelemetryLoop()
        }
    }

    private suspend fun restoreFromDatabase() {
        val entities = downloadDao.getAllDownloads()
        val restored = entities.map { entity ->
            val chunks = downloadDao.getChunksForDownload(entity.id).map { it.toModel() }
            val model = entity.toModel(chunks)
            if (model.status.isActive) {
                val recovered = model.copy(
                    status = DownloadStatus.PAUSED,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    errorMessage = null,
                    updatedAt = System.currentTimeMillis()
                )
                downloadDao.upsertDownload(DownloadEntity.fromModel(recovered))
                recovered
            } else {
                model
            }
        }
        _downloads.value = restored

        val recent = analyticsDao.getRecentSamples(120).reversed().map {
            SpeedSample(it.timestampMs, it.speedBps, it.activeConnections)
        }
        _speedHistory.value = recent
        peakAggregateSpeedBps = recent.maxOfOrNull { it.speedBps } ?: 0L

        if (settingsRepository.settings.value.autoResumeOnReconnect) {
            scheduleNextDownloads()
        }
    }

    /**
     * Sweeps abandoned temporary chunk directories that no longer match any persisted download.
     */
    private fun cleanupOrphanedTempChunks() {
        val knownIds = _downloads.value
            .filter { !it.status.isTerminal }
            .map { it.id }
            .toSet()
        chunksDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name !in knownIds) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    private fun observeNetworkForRecovery() {
        scope.launch {
            var lastSnapshot = networkMonitor.snapshot.value
            networkMonitor.snapshot.collect { snap ->
                val reconnected = !lastSnapshot.isConnected && snap.isConnected
                val typeChanged = lastSnapshot.type != snap.type
                if ((reconnected || typeChanged) && settingsRepository.settings.value.autoResumeOnReconnect) {
                    scheduleNextDownloads()
                }
                lastSnapshot = snap
            }
        }
    }

    private fun startTelemetryLoop() {
        scope.launch {
            var ticks = 0
            while (isActive) {
                delay(1_000L)
                val allItems = _downloads.value
                val activeList = allItems.filter { it.status.isActive }
                val totalBps = activeList.sumOf { it.currentSpeedBps }
                val totalDiskBps = activeList.sumOf { it.diskWriteSpeedBps }
                val conns = activeList.sumOf { it.activeConnections }
                val activeChunks = activeList.sumOf { item ->
                    item.chunks.count { it.status.name == "ACTIVE" }
                }
                val totalFailed = allItems.sumOf { it.failedRequests }
                val totalRetries = allItems.sumOf { it.retryCount }
                val avgChunkSpeed = if (conns > 0) totalBps / conns else 0L
                val now = System.currentTimeMillis()
                val net = networkMonitor.snapshot.value
                val settings = settingsRepository.settings.value
                val wifiBlocked = (settings.wifiOnly || !settings.allowMobileData) &&
                    net.type == NetworkType.CELLULAR
                val anyThrottled = activeList.any {
                    it.fallbackReason?.contains("rate-limit", ignoreCase = true) == true
                }
                val anyAcceptsRanges = activeList.isEmpty() || activeList.any { it.acceptsRanges }

                val (bottleneck, reason) = turboEngine.diagnoseBottleneck(
                    network = net,
                    wifiOnlyBlocked = wifiBlocked,
                    engineSpeedBps = totalBps,
                    diskWriteSpeedBps = totalDiskBps,
                    activeConnections = conns,
                    acceptsRanges = anyAcceptsRanges,
                    failedRequests = activeList.sumOf { it.failedRequests },
                    retryCount = activeList.sumOf { it.retryCount },
                    serverThrottled = anyThrottled
                )

                val rt = Runtime.getRuntime()
                val heapUsed = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
                val heapMax = rt.maxMemory().coerceAtLeast(1L)
                val cpuMs = runCatching { Process.getElapsedCpuTime() }.getOrDefault(0L)

                val efficiency = if (conns > 0 && totalBps > 0L) {
                    val baselineRef = (peakAggregateSpeedBps.coerceAtLeast(totalBps))
                    ((totalBps * 100L) / baselineRef).toInt().coerceIn(1, 100)
                } else 0

                _diagnostics.value = DiagnosticsSnapshot(
                    networkThroughputBps = totalBps,
                    engineThroughputBps = totalBps,
                    diskWriteThroughputBps = totalDiskBps,
                    activeConnections = conns,
                    activeChunks = activeChunks,
                    connectionEfficiencyPercent = efficiency,
                    averageChunkSpeedBps = avgChunkSpeed,
                    failedRequests = totalFailed,
                    retryCount = totalRetries,
                    heapUsedBytes = heapUsed,
                    heapMaxBytes = heapMax,
                    cpuTimeMs = cpuMs,
                    bottleneck = bottleneck,
                    bottleneckReason = reason,
                    updatedAtMs = now
                )

                if (totalBps > peakAggregateSpeedBps) peakAggregateSpeedBps = totalBps

                if (activeList.isNotEmpty() || totalBps > 0L) {
                    val sample = SpeedSample(now, totalBps, conns)
                    _speedHistory.update { (it + sample).takeLast(120) }
                    if (++ticks % 3 == 0) {
                        analyticsDao.insertSpeedSample(
                            SpeedHistoryEntity(
                                timestampMs = now,
                                speedBps = totalBps,
                                activeConnections = conns
                            )
                        )
                    }
                    DownloadForegroundService.syncState(context, activeList.size, totalBps, activeList)
                }
            }
        }
    }

    fun getPeakAggregateSpeedBps(): Long {
        val fromItems = _downloads.value.maxOfOrNull { it.peakSpeedBps } ?: 0L
        return maxOf(peakAggregateSpeedBps, fromItems)
    }

    val sharedHttpClient: okhttp3.OkHttpClient
        get() = httpClient

    fun enqueueDownload(
        rawUrl: String,
        customFileName: String? = null,
        mode: EngineMode = settingsRepository.settings.value.defaultMode,
        priority: DownloadPriority = DownloadPriority.NORMAL,
        expectedSha256: String? = null,
        referer: String? = null,
        cookieHeader: String? = null,
        requestUserAgent: String? = null,
        mirrorUrls: List<String> = emptyList()
    ): Result<DownloadItem> {
        val validUrl = SecurityUtils.validateDownloadUrl(rawUrl).getOrElse {
            return Result.failure(it)
        }
        val validMirrors = mirrorUrls
            .mapNotNull { SecurityUtils.validateDownloadUrl(it).getOrNull() }
            .filter { it != validUrl }
            .distinct()
        val inspection = MediaUrlInspector.inspect(validUrl)
        if (inspection.kind == UrlKind.SOCIAL_PLATFORM_PAGE) {
            return Result.failure(IllegalArgumentException(inspection.message ?: "Webpage URL cannot be downloaded directly"))
        }
        val cleanHash = expectedSha256?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanHash != null && !SecurityUtils.isValidSha256(cleanHash)) {
            return Result.failure(IllegalArgumentException("SHA-256 hash must be 64 hexadecimal characters"))
        }

        val rawName = customFileName?.takeIf { it.isNotBlank() }
            ?: SecurityUtils.inferFileNameFromUrl(validUrl)
        val safeName = SecurityUtils.sanitizeFileName(rawName)
        val destFile = SecurityUtils.resolveUniqueSafeFile(downloadsDir, safeName)

        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            url = validUrl,
            fileName = destFile.name,
            savePath = destFile.absolutePath,
            status = DownloadStatus.QUEUED,
            mode = mode,
            priority = priority,
            expectedSha256 = cleanHash?.lowercase(),
            referer = referer,
            cookieHeader = cookieHeader, // Memory-only; never logged or written to DB
            requestUserAgent = requestUserAgent,
            queueOrder = System.currentTimeMillis(),
            mirrorUrls = validMirrors
        )

        _downloads.update { listOf(item) + it }
        scope.launch {
            persistItem(item)
            scheduleNextDownloads()
        }
        return Result.success(item)
    }

    fun pauseDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        updateItem(id) {
            if (it.status.isActive || it.status == DownloadStatus.QUEUED) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    activeConnections = 0,
                    currentSpeedBps = 0L,
                    updatedAt = System.currentTimeMillis()
                )
            } else it
        }
        scope.launch {
            _downloads.value.firstOrNull { it.id == id }?.let { persistItem(it) }
            refreshForegroundService()
            scheduleNextDownloads()
        }
    }

    fun resumeDownload(id: String) {
        updateItem(id) {
            if (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED) {
                it.copy(
                    status = DownloadStatus.QUEUED,
                    errorMessage = null,
                    updatedAt = System.currentTimeMillis()
                )
            } else it
        }
        scope.launch {
            _downloads.value.firstOrNull { it.id == id }?.let { persistItem(it) }
            scheduleNextDownloads()
        }
    }

    fun retryDownload(id: String) = resumeDownload(id)

    fun cancelDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        File(chunksDir, id).deleteRecursively()
        updateItem(id) {
            it.copy(
                status = DownloadStatus.CANCELED,
                activeConnections = 0,
                currentSpeedBps = 0L,
                updatedAt = System.currentTimeMillis()
            )
        }
        scope.launch {
            _downloads.value.firstOrNull { it.id == id }?.let { persistItem(it) }
            refreshForegroundService()
            scheduleNextDownloads()
        }
    }

    fun pauseAll() {
        _queuePaused.value = true
        val ids = _downloads.value.filter { it.status.isActive || it.status == DownloadStatus.QUEUED }.map { it.id }
        ids.forEach { id -> activeJobs.remove(id)?.cancel() }
        _downloads.update { list ->
            list.map {
                if (it.id in ids) {
                    it.copy(
                        status = DownloadStatus.PAUSED,
                        activeConnections = 0,
                        currentSpeedBps = 0L,
                        updatedAt = System.currentTimeMillis()
                    )
                } else it
            }
        }
        scope.launch {
            _downloads.value.filter { it.id in ids }.forEach { persistItem(it) }
            DownloadForegroundService.stop(context)
        }
    }

    fun resumeAll() {
        _queuePaused.value = false
        val pausedIds = _downloads.value.filter { it.status == DownloadStatus.PAUSED }.map { it.id }
        _downloads.update { list ->
            list.map {
                if (it.id in pausedIds) it.copy(status = DownloadStatus.QUEUED, errorMessage = null) else it
            }
        }
        scope.launch {
            _downloads.value.filter { it.id in pausedIds }.forEach { persistItem(it) }
            scheduleNextDownloads()
        }
    }

    fun setPriority(id: String, priority: DownloadPriority) {
        updateItem(id) { it.copy(priority = priority, updatedAt = System.currentTimeMillis()) }
        scope.launch {
            _downloads.value.firstOrNull { it.id == id }?.let { persistItem(it) }
        }
    }

    fun renameDownload(id: String, newRawName: String): Result<String> {
        val item = _downloads.value.firstOrNull { it.id == id }
            ?: return Result.failure(IllegalArgumentException("Download not found"))
        val safeName = SecurityUtils.sanitizeFileName(newRawName, item.fileName)
        val oldFile = File(item.savePath)
        val parent = oldFile.parentFile ?: downloadsDir
        val newFile = SecurityUtils.resolveUniqueSafeFile(parent, safeName)

        if (item.status == DownloadStatus.COMPLETED) {
            if (!item.publicUri.isNullOrBlank()) {
                val renamedPublic = com.velocityx.app.core.util.DeviceStorageManager.renameExportedFile(
                    context = context,
                    publicUriString = item.publicUri,
                    newDisplayName = newFile.name
                )
                if (!renamedPublic) {
                    return Result.failure(IllegalStateException("Could not rename file in Velocity X folder"))
                }
            } else if (oldFile.exists() && !oldFile.renameTo(newFile)) {
                return Result.failure(IllegalStateException("Could not rename file on storage"))
            }
        }

        updateItem(id) {
            it.copy(
                fileName = newFile.name,
                savePath = newFile.absolutePath,
                updatedAt = System.currentTimeMillis()
            )
        }
        scope.launch {
            _downloads.value.firstOrNull { it.id == id }?.let { persistItem(it) }
        }
        return Result.success(newFile.name)
    }

    fun deleteDownload(id: String, deleteFileFromDisk: Boolean) {
        activeJobs.remove(id)?.cancel()
        val item = _downloads.value.firstOrNull { it.id == id }
        File(chunksDir, id).deleteRecursively()
        if (deleteFileFromDisk && item != null) {
            com.velocityx.app.core.util.DeviceStorageManager.deleteExportedFile(
                context = context,
                publicUriString = item.publicUri,
                fallbackFilePath = item.savePath
            )
        }
        _downloads.update { list -> list.filterNot { it.id == id } }
        scope.launch {
            downloadDao.deleteChunksForDownload(id)
            downloadDao.deleteDownload(id)
            refreshForegroundService()
        }
    }

    fun clearCompletedHistory() {
        _downloads.update { list -> list.filterNot { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.CANCELED } }
        scope.launch { downloadDao.clearCompleted() }
    }

    /**
     * Replaces an expired download URL while preserving all already-downloaded chunks
     * and partial files on disk, then resumes the transfer.
     */
    fun replaceDownloadUrl(id: String, newRawUrl: String): Result<Unit> {
        val validated = SecurityUtils.validateDownloadUrl(newRawUrl)
            .getOrElse { return Result.failure(it) }
        val existing = _downloads.value.firstOrNull { it.id == id }
            ?: return Result.failure(IllegalArgumentException("Download not found"))
        if (existing.status == DownloadStatus.COMPLETED) {
            return Result.failure(IllegalStateException("Download is already completed"))
        }
        val wasRunning = activeJobs[id]?.isActive == true
        activeJobs.remove(id)?.cancel()

        val updated = existing.copy(
            url = validated,
            finalUrl = validated,
            status = DownloadStatus.QUEUED,
            errorMessage = null,
            fallbackReason = "Link refreshed — resuming existing progress",
            updatedAt = System.currentTimeMillis()
        )
        _downloads.update { list -> list.map { if (it.id == id) updated else it } }
        scope.launch {
            persistItem(updated)
            if (wasRunning || !queuePaused.value) {
                scheduleNextDownloads()
            }
        }
        return Result.success(Unit)
    }

    fun applySpeedLimit(kbps: Int) {
        speedLimiter.updateLimitKbps(kbps)
    }

    fun applyDualBoost(enabled: Boolean, mobileCapMb: Int) {
        dualNetworkBooster.configure(enabled, mobileCapMb)
    }

    fun canStartOnCurrentNetwork(): Boolean {
        val net = networkMonitor.snapshot.value
        val s = settingsRepository.settings.value
        speedLimiter.updateLimitKbps(s.speedLimitKbps)
        if (!net.isConnected) return false
        if (s.wifiOnly && net.type != NetworkType.WIFI && net.type != NetworkType.ETHERNET) return false
        if (!s.allowMobileData && net.type == NetworkType.CELLULAR) return false
        if (s.chargingOnly && !net.isCharging) return false
        return true
    }

    private fun effectiveMaxConcurrent(): Int {
        val s = settingsRepository.settings.value
        return if (s.defaultMode == EngineMode.CUSTOM) s.customConcurrentLimit else s.maxConcurrentDownloads
    }

    private fun effectiveMaxConnections(itemMode: EngineMode): Int {
        val s = settingsRepository.settings.value
        return if (itemMode == EngineMode.CUSTOM) s.customConnectionLimit else s.maxConnectionsPerDownload
    }

    fun scheduleNextDownloads() {
        if (_queuePaused.value) return
        if (!canStartOnCurrentNetwork()) return

        scope.launch {
            stateMutex.withLock {
                val maxConcurrent = effectiveMaxConcurrent()
                val runningCount = activeJobs.size
                val slots = (maxConcurrent - runningCount).coerceAtLeast(0)
                if (slots == 0) return@withLock

                val queued = _downloads.value
                    .filter { it.status == DownloadStatus.QUEUED && !activeJobs.containsKey(it.id) }
                    .sortedWith(
                        compareByDescending<DownloadItem> { it.priority.weight }
                            .thenBy { it.queueOrder }
                    )
                    .take(slots)

                queued.forEach { startDownloadJob(it) }
            }
        }
    }

    private fun startDownloadJob(item: DownloadItem) {
        val job = scope.launch {
            try {
                val callbacks = object : EngineCallbacks {
                    override fun onUpdate(item: DownloadItem) {
                        _downloads.update { list ->
                            list.map { existing -> if (existing.id == item.id) item else existing }
                        }
                    }

                    override suspend fun onPersist(item: DownloadItem) {
                        persistItem(item)
                    }

                    override fun currentNetwork(): NetworkSnapshot = networkMonitor.snapshot.value
                    override fun maxConnectionsPerDownload(): Int = effectiveMaxConnections(item.mode)
                    override fun batteryAwareThrottle(): Boolean = settingsRepository.settings.value.batteryAwareThrottle
                    override fun userAgent(): String = settingsRepository.settings.value.customUserAgent
                }

                val result = if (MediaUrlInspector.inspect(item.url).kind == UrlKind.HLS_STREAM) {
                    hlsDownloader.execute(item, callbacks)
                } else {
                    engine.execute(item, callbacks)
                }

                // Automatically move completed file into visible "Download/Velocity X/[Category]/" folder
                if (result.status == DownloadStatus.COMPLETED && result.publicUri.isNullOrBlank()) {
                    val sub = com.velocityx.app.core.util.SmartFolderRouter.categorySubfolder(
                        fileName = result.fileName,
                        enabled = settingsRepository.settings.value.autoSortFolders
                    )
                    val exportedUri = com.velocityx.app.core.util.DeviceStorageManager.exportToVelocityFolder(
                        context = context,
                        sourceFile = File(result.savePath),
                        displayName = result.fileName,
                        mimeType = result.mimeType,
                        subFolder = sub
                    )
                    if (!exportedUri.isNullOrBlank()) {
                        val updated = result.copy(
                            publicUri = exportedUri,
                            updatedAt = System.currentTimeMillis()
                        )
                        _downloads.update { list ->
                            list.map { existing -> if (existing.id == updated.id) updated else existing }
                        }
                        persistItem(updated)
                    }
                }
            } finally {
                activeJobs.remove(item.id)
                refreshForegroundService()
                scheduleNextDownloads()
            }
        }
        activeJobs[item.id] = job
        DownloadForegroundService.start(context)
    }

    private fun refreshForegroundService() {
        val activeList = _downloads.value.filter { it.status.isActive }
        if (activeList.isEmpty()) {
            DownloadForegroundService.stop(context)
        } else {
            val totalBps = activeList.sumOf { it.currentSpeedBps }
            DownloadForegroundService.syncState(context, activeList.size, totalBps, activeList)
        }
    }

    private fun updateItem(id: String, transform: (DownloadItem) -> DownloadItem) {
        _downloads.update { list ->
            list.map { if (it.id == id) transform(it) else it }
        }
    }

    private suspend fun persistItem(item: DownloadItem) {
        downloadDao.upsertDownload(DownloadEntity.fromModel(item))
        if (item.chunks.isNotEmpty()) {
            downloadDao.upsertChunks(item.chunks.map { ChunkEntity.fromModel(it) })
        }
    }
}
