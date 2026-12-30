package com.velocityx.app.core.model

enum class DownloadStatus {
    QUEUED,
    PROBING,
    DOWNLOADING,
    PAUSED,
    MERGING,
    VERIFYING,
    COMPLETED,
    FAILED,
    CANCELED;

    val isActive: Boolean
        get() = this == PROBING || this == DOWNLOADING || this == MERGING || this == VERIFYING

    val isTerminal: Boolean
        get() = this == COMPLETED || this == CANCELED
}

enum class EngineMode(val displayName: String, val maxCap: Int, val description: String) {
    AUTO("AUTO", 32, "Automatically selects the best sustainable configuration"),
    TURBO("TURBO", 64, "Prioritises maximum throughput with up to 64 parallel streams"),
    STABLE("STABLE", 4, "Prioritises reliable downloads and safe recovery"),
    SINGLE("SINGLE", 1, "Uses one connection for maximum compatibility"),
    CUSTOM("CUSTOM", 64, "Uses your configured connection limit and concurrency")
}

enum class DownloadPriority(val weight: Int, val label: String) {
    HIGH(3, "High"),
    NORMAL(2, "Normal"),
    LOW(1, "Low")
}

enum class ChunkStatus {
    PENDING,
    ACTIVE,
    COMPLETED,
    FAILED
}

data class DownloadChunk(
    val id: String,
    val downloadId: String,
    val index: Int,
    val startByte: Long,
    val endByte: Long, // inclusive; -1 for unknown-length single stream
    val downloadedBytes: Long = 0L,
    val status: ChunkStatus = ChunkStatus.PENDING,
    val retryCount: Int = 0,
    val tempFileName: String,
    val speedBps: Long = 0L
) {
    val totalBytes: Long
        get() = if (endByte >= startByte && endByte >= 0L) (endByte - startByte + 1L) else -1L

    val nextByte: Long
        get() = startByte + downloadedBytes

    val remainingBytes: Long
        get() = if (totalBytes > 0L) (totalBytes - downloadedBytes).coerceAtLeast(0L) else -1L

    val progress: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f

    val isRangeComplete: Boolean
        get() = totalBytes > 0L && downloadedBytes >= totalBytes
}

data class DownloadItem(
    val id: String,
    val url: String,
    val fileName: String,
    val savePath: String,
    val publicUri: String? = null,
    val mimeType: String = "application/octet-stream",
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val mode: EngineMode = EngineMode.AUTO,
    val priority: DownloadPriority = DownloadPriority.NORMAL,
    val acceptsRanges: Boolean = false,
    val activeConnections: Int = 0,
    val targetConnections: Int = 1,
    val currentSpeedBps: Long = 0L,
    val averageSpeedBps: Long = 0L,
    val peakSpeedBps: Long = 0L,
    val diskWriteSpeedBps: Long = 0L,
    val failedRequests: Int = 0,
    val retryCount: Int = 0,
    val etaSeconds: Long = -1L,
    val expectedSha256: String? = null,
    val actualSha256: String? = null,
    val sha256Verified: Boolean? = null,
    val eTag: String? = null,
    val lastModified: String? = null,
    val finalUrl: String? = null,
    val referer: String? = null,
    val cookieHeader: String? = null, // Never logged
    val requestUserAgent: String? = null,
    val errorMessage: String? = null,
    val fallbackReason: String? = null,
    val queueOrder: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val chunks: List<DownloadChunk> = emptyList(),
    val mirrorUrls: List<String> = emptyList()
) {
    val progress: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

data class SpeedSample(
    val timestampMs: Long,
    val speedBps: Long,
    val activeConnections: Int = 0
)

enum class NetworkType(val label: String) {
    WIFI("Wi-Fi"),
    CELLULAR("Cellular"),
    ETHERNET("Ethernet"),
    VPN("VPN"),
    OTHER("Network"),
    NONE("Offline")
}

enum class NetworkGeneration(val label: String) {
    UNKNOWN(""),
    GEN_2G("2G"),
    GEN_3G("3G"),
    GEN_4G("4G"),
    GEN_5G("5G")
}

data class NetworkSnapshot(
    val type: NetworkType = NetworkType.NONE,
    val generation: NetworkGeneration = NetworkGeneration.UNKNOWN,
    val isConnected: Boolean = false,
    val isMetered: Boolean = false,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val isPowerSaveMode: Boolean = false
) {
    val displayLabel: String
        get() = if (type == NetworkType.CELLULAR && generation != NetworkGeneration.UNKNOWN) {
            "${type.label} (${generation.label})"
        } else {
            type.label
        }
}

enum class BottleneckKind(val label: String, val summary: String) {
    NONE("Balanced", "No bottleneck detected"),
    INTERNET("Internet Connection", "Aggregate bandwidth appears saturated"),
    REMOTE_SERVER("Remote Server", "Server rate-limiting, slow stream, or range restriction"),
    CONNECTION_MGMT("Connection Management", "High retry or stall ratio across parallel streams"),
    STORAGE("Storage Performance", "Disk write throughput is trailing network delivery"),
    OS_RESTRICTION("Android OS Restriction", "Offline, Wi-Fi-only rule, or battery saver throttling")
}

data class DiagnosticsSnapshot(
    val networkThroughputBps: Long = 0L,
    val engineThroughputBps: Long = 0L,
    val diskWriteThroughputBps: Long = 0L,
    val activeConnections: Int = 0,
    val activeChunks: Int = 0,
    val connectionEfficiencyPercent: Int = 0,
    val averageChunkSpeedBps: Long = 0L,
    val failedRequests: Int = 0,
    val retryCount: Int = 0,
    val heapUsedBytes: Long = 0L,
    val heapMaxBytes: Long = 1L,
    val cpuTimeMs: Long = 0L,
    val bottleneck: BottleneckKind = BottleneckKind.NONE,
    val bottleneckReason: String = "Idle — start a download to measure live bottlenecks",
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class AppSettings(
    val defaultMode: EngineMode = EngineMode.TURBO,
    val maxConnectionsPerDownload: Int = 48,
    val maxConcurrentDownloads: Int = 4,
    val customConnectionLimit: Int = 32,
    val customConcurrentLimit: Int = 3,
    val wifiOnly: Boolean = false,
    val allowMobileData: Boolean = true,
    val chargingOnly: Boolean = false,
    val speedLimitKbps: Int = 0, // 0 = Unlimited
    val autoResumeOnReconnect: Boolean = true,
    val batteryAwareThrottle: Boolean = false,
    val safeBrowsingEnabled: Boolean = true,
    val adBlockerEnabled: Boolean = true,
    val adBlockAllowlist: Set<String> = emptySet(),
    val dualNetworkBoost: Boolean = false,
    val boostMobileCapMb: Int = 500,
    val autoSortFolders: Boolean = true,
    val nightOwlEnabled: Boolean = false,
    val nightOwlStartHour: Int = 2,
    val nightOwlEndHour: Int = 6,
    val nightOwlLastReport: String = "",
    val customUserAgent: String = "VelocityX/3.2 (Android)"
)

data class BrowserTab(
    val id: String,
    val url: String = "https://duckduckgo.com",
    val title: String = "New Tab",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isSecure: Boolean = true
)

data class BookmarkItem(
    val id: String,
    val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class BrowserHistoryItem(
    val id: String,
    val url: String,
    val title: String,
    val visitedAt: Long = System.currentTimeMillis()
)
