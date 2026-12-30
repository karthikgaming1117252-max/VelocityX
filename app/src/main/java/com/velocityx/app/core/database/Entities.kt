package com.velocityx.app.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.velocityx.app.core.model.BookmarkItem
import com.velocityx.app.core.model.BrowserHistoryItem
import com.velocityx.app.core.model.ChunkStatus
import com.velocityx.app.core.model.DownloadChunk
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadPriority
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val url: String,
    val fileName: String,
    val savePath: String,
    val publicUri: String? = null,
    val mimeType: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: String,
    val mode: String,
    val priority: String,
    val acceptsRanges: Boolean,
    val activeConnections: Int,
    val targetConnections: Int,
    val currentSpeedBps: Long,
    val averageSpeedBps: Long,
    val peakSpeedBps: Long,
    val diskWriteSpeedBps: Long = 0L,
    val failedRequests: Int = 0,
    val retryCount: Int = 0,
    val etaSeconds: Long,
    val expectedSha256: String?,
    val actualSha256: String?,
    val sha256Verified: Boolean?,
    val eTag: String?,
    val lastModified: String?,
    val finalUrl: String? = null,
    val referer: String?,
    val requestUserAgent: String? = null,
    val errorMessage: String?,
    val fallbackReason: String?,
    val queueOrder: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long?
) {
    fun toModel(chunks: List<DownloadChunk> = emptyList()): DownloadItem = DownloadItem(
        id = id,
        url = url,
        fileName = fileName,
        savePath = savePath,
        publicUri = publicUri,
        mimeType = mimeType,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.PAUSED),
        mode = runCatching { EngineMode.valueOf(mode) }.getOrDefault(EngineMode.AUTO),
        priority = runCatching { DownloadPriority.valueOf(priority) }.getOrDefault(DownloadPriority.NORMAL),
        acceptsRanges = acceptsRanges,
        activeConnections = activeConnections,
        targetConnections = targetConnections,
        currentSpeedBps = currentSpeedBps,
        averageSpeedBps = averageSpeedBps,
        peakSpeedBps = peakSpeedBps,
        diskWriteSpeedBps = diskWriteSpeedBps,
        failedRequests = failedRequests,
        retryCount = retryCount,
        etaSeconds = etaSeconds,
        expectedSha256 = expectedSha256,
        actualSha256 = actualSha256,
        sha256Verified = sha256Verified,
        eTag = eTag,
        lastModified = lastModified,
        finalUrl = finalUrl,
        referer = referer,
        requestUserAgent = requestUserAgent,
        errorMessage = errorMessage,
        fallbackReason = fallbackReason,
        queueOrder = queueOrder,
        createdAt = createdAt,
        updatedAt = updatedAt,
        completedAt = completedAt,
        chunks = chunks
    )

    companion object {
        fun fromModel(item: DownloadItem): DownloadEntity = DownloadEntity(
            id = item.id,
            url = item.url,
            fileName = item.fileName,
            savePath = item.savePath,
            publicUri = item.publicUri,
            mimeType = item.mimeType,
            totalBytes = item.totalBytes,
            downloadedBytes = item.downloadedBytes,
            status = item.status.name,
            mode = item.mode.name,
            priority = item.priority.name,
            acceptsRanges = item.acceptsRanges,
            activeConnections = item.activeConnections,
            targetConnections = item.targetConnections,
            currentSpeedBps = item.currentSpeedBps,
            averageSpeedBps = item.averageSpeedBps,
            peakSpeedBps = item.peakSpeedBps,
            diskWriteSpeedBps = item.diskWriteSpeedBps,
            failedRequests = item.failedRequests,
            retryCount = item.retryCount,
            etaSeconds = item.etaSeconds,
            expectedSha256 = item.expectedSha256,
            actualSha256 = item.actualSha256,
            sha256Verified = item.sha256Verified,
            eTag = item.eTag,
            lastModified = item.lastModified,
            finalUrl = item.finalUrl,
            referer = item.referer,
            requestUserAgent = item.requestUserAgent,
            errorMessage = item.errorMessage,
            fallbackReason = item.fallbackReason,
            queueOrder = item.queueOrder,
            createdAt = item.createdAt,
            updatedAt = item.updatedAt,
            completedAt = item.completedAt
        )
    }
}

@Entity(
    tableName = "download_chunks",
    foreignKeys = [
        ForeignKey(
            entity = DownloadEntity::class,
            parentColumns = ["id"],
            childColumns = ["downloadId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("downloadId")]
)
data class ChunkEntity(
    @PrimaryKey val id: String,
    val downloadId: String,
    val chunkIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long,
    val status: String,
    val retryCount: Int,
    val tempFileName: String,
    val speedBps: Long
) {
    fun toModel(): DownloadChunk = DownloadChunk(
        id = id,
        downloadId = downloadId,
        index = chunkIndex,
        startByte = startByte,
        endByte = endByte,
        downloadedBytes = downloadedBytes,
        status = runCatching { ChunkStatus.valueOf(status) }.getOrDefault(ChunkStatus.PENDING),
        retryCount = retryCount,
        tempFileName = tempFileName,
        speedBps = speedBps
    )

    companion object {
        fun fromModel(chunk: DownloadChunk): ChunkEntity = ChunkEntity(
            id = chunk.id,
            downloadId = chunk.downloadId,
            chunkIndex = chunk.index,
            startByte = chunk.startByte,
            endByte = chunk.endByte,
            downloadedBytes = chunk.downloadedBytes,
            status = chunk.status.name,
            retryCount = chunk.retryCount,
            tempFileName = chunk.tempFileName,
            speedBps = chunk.speedBps
        )
    }
}

@Entity(tableName = "speed_history")
data class SpeedHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val speedBps: Long,
    val activeConnections: Int
)

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val createdAt: Long
) {
    fun toModel(): BookmarkItem = BookmarkItem(id, url, title, createdAt)
}

@Entity(tableName = "browser_history")
data class BrowserHistoryEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val visitedAt: Long
) {
    fun toModel(): BrowserHistoryItem = BrowserHistoryItem(id, url, title, visitedAt)
}
