package com.velocityx.app.core.engine

import com.velocityx.app.core.model.ChunkStatus
import com.velocityx.app.core.model.DownloadChunk

object ChunkPlanner {

    const val MIN_PARALLEL_FILE_SIZE_BYTES = 256L * 1024L // 256 KB
    const val MIN_CHUNK_SIZE_BYTES = 128L * 1024L         // 128 KB

    /**
     * Partitions [totalBytes] into contiguous, non-overlapping, gap-free byte ranges.
     * When [acceptsRanges] is false, [totalBytes] <= 0, or file is small, returns a single chunk.
     */
    fun createInitialChunks(
        downloadId: String,
        totalBytes: Long,
        acceptsRanges: Boolean,
        desiredConnections: Int
    ): List<DownloadChunk> {
        if (!acceptsRanges || totalBytes <= 0L || desiredConnections <= 1 || totalBytes < MIN_PARALLEL_FILE_SIZE_BYTES) {
            return listOf(
                DownloadChunk(
                    id = "${downloadId}_0",
                    downloadId = downloadId,
                    index = 0,
                    startByte = 0L,
                    endByte = if (totalBytes > 0L) totalBytes - 1L else -1L,
                    downloadedBytes = 0L,
                    status = ChunkStatus.PENDING,
                    tempFileName = "chunk_0.part"
                )
            )
        }

        val maxBySize = (totalBytes / MIN_CHUNK_SIZE_BYTES).coerceAtMost(64L).toInt().coerceAtLeast(1)
        val count = desiredConnections.coerceIn(1, 64).coerceAtMost(maxBySize)
        if (count == 1) {
            return listOf(
                DownloadChunk(
                    id = "${downloadId}_0",
                    downloadId = downloadId,
                    index = 0,
                    startByte = 0L,
                    endByte = totalBytes - 1L,
                    downloadedBytes = 0L,
                    status = ChunkStatus.PENDING,
                    tempFileName = "chunk_0.part"
                )
            )
        }

        val baseSize = totalBytes / count
        val remainder = totalBytes % count
        val result = ArrayList<DownloadChunk>(count)
        var cursor = 0L

        for (i in 0 until count) {
            val size = baseSize + if (i < remainder) 1L else 0L
            val end = cursor + size - 1L
            result.add(
                DownloadChunk(
                    id = "${downloadId}_$i",
                    downloadId = downloadId,
                    index = i,
                    startByte = cursor,
                    endByte = end,
                    downloadedBytes = 0L,
                    status = ChunkStatus.PENDING,
                    tempFileName = "chunk_$i.part"
                )
            )
            cursor = end + 1L
        }
        return result
    }

    /**
     * Attempts to split the remaining tail of a large pending chunk into two non-overlapping chunks.
     * Returns null if the chunk is too small to split safely.
     */
    fun splitPendingChunk(
        chunk: DownloadChunk,
        newIndex: Int,
        minSplitSizeBytes: Long = MIN_CHUNK_SIZE_BYTES
    ): Pair<DownloadChunk, DownloadChunk>? {
        if (chunk.status != ChunkStatus.PENDING || chunk.endByte < 0L) return null
        val remainingStart = chunk.nextByte
        val remaining = chunk.endByte - remainingStart + 1L
        if (remaining < minSplitSizeBytes * 2L) return null

        val firstEnd = remainingStart + (remaining / 2L) - 1L
        val secondStart = firstEnd + 1L

        val first = chunk.copy(endByte = firstEnd)
        val second = DownloadChunk(
            id = "${chunk.downloadId}_$newIndex",
            downloadId = chunk.downloadId,
            index = newIndex,
            startByte = secondStart,
            endByte = chunk.endByte,
            downloadedBytes = 0L,
            status = ChunkStatus.PENDING,
            tempFileName = "chunk_$newIndex.part"
        )
        return first to second
    }

    /**
     * Strictly verifies that [chunks] cover [0, totalBytes - 1] with zero overlaps and zero gaps.
     */
    fun validateRanges(chunks: List<DownloadChunk>, totalBytes: Long): Boolean {
        if (totalBytes <= 0L) return chunks.size == 1 && chunks[0].startByte == 0L && chunks[0].endByte == -1L
        if (chunks.isEmpty()) return false

        val sorted = chunks.sortedBy { it.startByte }
        if (sorted.first().startByte != 0L) return false
        if (sorted.last().endByte != totalBytes - 1L) return false

        var expectedStart = 0L
        for (chunk in sorted) {
            if (chunk.startByte != expectedStart) return false
            if (chunk.endByte < chunk.startByte) return false
            expectedStart = chunk.endByte + 1L
        }
        return expectedStart == totalBytes
    }

    /**
     * Checks that every chunk has downloaded its exact expected byte count.
     */
    fun areAllChunksComplete(chunks: List<DownloadChunk>, totalBytes: Long): Boolean {
        if (chunks.isEmpty()) return false
        if (totalBytes <= 0L) {
            return chunks.size == 1 && chunks[0].status == ChunkStatus.COMPLETED
        }
        if (!validateRanges(chunks, totalBytes)) return false
        return chunks.all { it.status == ChunkStatus.COMPLETED && it.downloadedBytes == it.totalBytes }
    }
}
