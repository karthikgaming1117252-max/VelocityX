package com.velocityx.app

import com.velocityx.app.core.engine.ChunkPlanner
import com.velocityx.app.core.engine.DownloadEngine
import com.velocityx.app.core.engine.EngineCallbacks
import com.velocityx.app.core.model.ChunkStatus
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.NetworkType
import com.velocityx.app.core.security.SecurityUtils
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger

class DownloadEngineIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var payload: ByteArray
    private lateinit var payloadSha256: String
    private val parallelRangeHits = AtomicInteger(0)
    private val flakyChunkHits = AtomicInteger(0)

    @Before
    fun setUp() {
        payload = ByteArray(1_572_864) // 1.5 MB deterministic binary payload
        Random(42L).nextBytes(payload)
        payloadSha256 = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/range.bin" -> buildResponse(request, supportRanges = true, rejectParallel = false, flakyFirstChunk = false, invalidLength = false)
                    "/norange.bin" -> buildResponse(request, supportRanges = false, rejectParallel = false, flakyFirstChunk = false, invalidLength = false)
                    "/reject-range.bin" -> buildResponse(request, supportRanges = true, rejectParallel = true, flakyFirstChunk = false, invalidLength = false)
                    "/flaky.bin" -> buildResponse(request, supportRanges = true, rejectParallel = false, flakyFirstChunk = true, invalidLength = false)
                    "/invalid-len.bin" -> buildResponse(request, supportRanges = false, rejectParallel = false, flakyFirstChunk = false, invalidLength = true)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun buildResponse(
        request: RecordedRequest,
        supportRanges: Boolean,
        rejectParallel: Boolean,
        flakyFirstChunk: Boolean,
        invalidLength: Boolean
    ): MockResponse {
        val method = request.method?.uppercase() ?: "GET"
        val rangeHeader = request.getHeader("Range")

        val base = MockResponse()
            .setHeader("Content-Type", "application/octet-stream")
            .setHeader("ETag", "\"velocity-test-etag\"")
            .setHeader("Accept-Ranges", if (supportRanges) "bytes" else "none")

        if (method == "HEAD") {
            return if (invalidLength) {
                base.setResponseCode(200).setHeader("Content-Length", "-999")
            } else {
                base.setResponseCode(200).setHeader("Content-Length", payload.size.toString())
            }
        }

        if (supportRanges && rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val parts = rangeHeader.removePrefix("bytes=").trim().split("-")
            val start = parts[0].toLongOrNull() ?: 0L
            val end = parts.getOrNull(1)?.toLongOrNull() ?: (payload.size - 1L)

            if (rejectParallel && !(start == 0L && end == 0L)) {
                return MockResponse().setResponseCode(403)
            }

            val safeStart = start.coerceIn(0L, payload.size - 1L).toInt()
            val safeEnd = end.coerceIn(safeStart.toLong(), payload.size - 1L).toInt()
            val sliceLen = safeEnd - safeStart + 1

            if (!(safeStart == 0 && safeEnd == 0)) {
                parallelRangeHits.incrementAndGet()
            }

            base.setResponseCode(206)
                .setHeader("Content-Range", "bytes $safeStart-$safeEnd/${payload.size}")

            if (flakyFirstChunk && !(safeStart == 0 && safeEnd == 0) && flakyChunkHits.incrementAndGet() == 1) {
                val partialLen = (sliceLen / 3).coerceAtLeast(1)
                val buf = Buffer().write(payload, safeStart, partialLen)
                return base
                    .setHeader("Content-Length", sliceLen.toString())
                    .setBody(buf)
            }

            val buf = Buffer().write(payload, safeStart, sliceLen)
            return base
                .setHeader("Content-Length", sliceLen.toString())
                .setBody(buf)
        }

        val fullBuf = Buffer().write(payload)
        return if (invalidLength) {
            base.setResponseCode(200).setChunkedBody(fullBuf, 64 * 1024)
        } else {
            base.setResponseCode(200)
                .setHeader("Content-Length", payload.size.toString())
                .setBody(fullBuf)
        }
    }

    private fun urlFor(path: String): String = server.url(path).toString()

    private fun testCallbacks(maxConns: Int = 8): EngineCallbacks = object : EngineCallbacks {
        override fun onUpdate(item: DownloadItem) {}
        override suspend fun onPersist(item: DownloadItem) {}
        override fun currentNetwork(): NetworkSnapshot =
            NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false, batteryPercent = 95, isCharging = true)
        override fun maxConnectionsPerDownload(): Int = maxConns
        override fun batteryAwareThrottle(): Boolean = true
        override fun userAgent(): String = "VelocityX-Test/2.0"
    }

    @Test
    fun multiConnectionRangeDownload_completesWithExactSha256() = runBlocking {
        parallelRangeHits.set(0)
        val chunksRoot = tempFolder.newFolder("chunks_range")
        val destFile = File(tempFolder.newFolder("out_range"), "range.bin")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val item = DownloadItem(
            id = "test-range",
            url = urlFor("/range.bin"),
            fileName = "range.bin",
            savePath = destFile.absolutePath,
            mode = EngineMode.TURBO,
            expectedSha256 = payloadSha256
        )

        val result = engine.execute(item, testCallbacks(maxConns = 8))

        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        assertTrue("Expected parallel range hits > 1", parallelRangeHits.get() > 1)
        assertTrue(result.acceptsRanges)
        assertEquals(true, result.sha256Verified)
        assertEquals(payload.size.toLong(), destFile.length())
        assertArrayEquals(payload, destFile.readBytes())
        assertFalse("Temp chunks should be cleaned up", File(chunksRoot, item.id).exists())
    }

    @Test
    fun nonRangeServer_fallsBackToSingleStreamWithExactIntegrity() = runBlocking {
        val chunksRoot = tempFolder.newFolder("chunks_norange")
        val destFile = File(tempFolder.newFolder("out_norange"), "norange.bin")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val item = DownloadItem(
            id = "test-norange",
            url = urlFor("/norange.bin"),
            fileName = "norange.bin",
            savePath = destFile.absolutePath,
            mode = EngineMode.TURBO,
            expectedSha256 = payloadSha256
        )

        val result = engine.execute(item, testCallbacks(maxConns = 8))

        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        assertFalse(result.acceptsRanges)
        assertEquals(1, result.chunks.size)
        assertEquals(true, result.sha256Verified)
        assertArrayEquals(payload, destFile.readBytes())
    }

    @Test
    fun serverRejectingRangeRequests_fallsBackCleanlyToSingleStream() = runBlocking {
        val chunksRoot = tempFolder.newFolder("chunks_reject")
        val destFile = File(tempFolder.newFolder("out_reject"), "reject-range.bin")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val item = DownloadItem(
            id = "test-reject",
            url = urlFor("/reject-range.bin"),
            fileName = "reject-range.bin",
            savePath = destFile.absolutePath,
            mode = EngineMode.AUTO,
            expectedSha256 = payloadSha256
        )

        val result = engine.execute(item, testCallbacks(maxConns = 4))

        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        assertEquals(true, result.sha256Verified)
        assertArrayEquals(payload, destFile.readBytes())
    }

    @Test
    fun interruptedChunk_retriesSafelyWithoutDuplicateWrites() = runBlocking {
        flakyChunkHits.set(0)
        val chunksRoot = tempFolder.newFolder("chunks_flaky")
        val destFile = File(tempFolder.newFolder("out_flaky"), "flaky.bin")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val item = DownloadItem(
            id = "test-flaky",
            url = urlFor("/flaky.bin"),
            fileName = "flaky.bin",
            savePath = destFile.absolutePath,
            mode = EngineMode.AUTO,
            expectedSha256 = payloadSha256
        )

        val result = engine.execute(item, testCallbacks(maxConns = 4))

        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        assertTrue("Flaky endpoint should have interrupted at least once", flakyChunkHits.get() >= 2)
        assertEquals(true, result.sha256Verified)
        assertArrayEquals(payload, destFile.readBytes())
    }

    @Test
    fun resumeFromPersistedPartialChunks_completesWithoutOverlap() = runBlocking {
        val chunksRoot = tempFolder.newFolder("chunks_resume")
        val destFile = File(tempFolder.newFolder("out_resume"), "resume.bin")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val id = "test-resume"
        val chunkDir = File(chunksRoot, id).apply { mkdirs() }
        val initialChunks = ChunkPlanner.createInitialChunks(id, payload.size.toLong(), true, 4)

        val c0 = initialChunks[0]
        File(chunkDir, c0.tempFileName).writeBytes(payload.copyOfRange(c0.startByte.toInt(), c0.endByte.toInt() + 1))
        val c1 = initialChunks[1]
        val halfLen = (c1.totalBytes / 2L).toInt()
        File(chunkDir, c1.tempFileName).writeBytes(payload.copyOfRange(c1.startByte.toInt(), c1.startByte.toInt() + halfLen))

        val prePopulated = initialChunks.mapIndexed { idx, chunk ->
            when (idx) {
                0 -> chunk.copy(downloadedBytes = chunk.totalBytes, status = ChunkStatus.COMPLETED)
                1 -> chunk.copy(downloadedBytes = halfLen.toLong(), status = ChunkStatus.PENDING)
                else -> chunk
            }
        }

        val item = DownloadItem(
            id = id,
            url = urlFor("/range.bin"),
            fileName = "resume.bin",
            savePath = destFile.absolutePath,
            totalBytes = payload.size.toLong(),
            downloadedBytes = prePopulated.sumOf { it.downloadedBytes },
            acceptsRanges = true,
            targetConnections = 4,
            mode = EngineMode.AUTO,
            chunks = prePopulated,
            expectedSha256 = payloadSha256
        )

        val result = engine.execute(item, testCallbacks(maxConns = 4))

        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        assertEquals(true, result.sha256Verified)
        assertArrayEquals(payload, destFile.readBytes())
    }

    @Test
    fun invalidContentLength_downloadsSafelyAsSingleStream() = runBlocking {
        val chunksRoot = tempFolder.newFolder("chunks_invalid_len")
        val destFile = File(tempFolder.newFolder("out_invalid_len"), "invalid-len.bin")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val item = DownloadItem(
            id = "test-invalid-len",
            url = urlFor("/invalid-len.bin"),
            fileName = "invalid-len.bin",
            savePath = destFile.absolutePath,
            mode = EngineMode.TURBO
        )

        val result = engine.execute(item, testCallbacks(maxConns = 8))

        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        assertArrayEquals(payload, destFile.readBytes())
    }

    @Test
    fun sha256Mismatch_failsAndDeletesCorruptOutput() = runBlocking {
        val chunksRoot = tempFolder.newFolder("chunks_badhash")
        val destFile = File(tempFolder.newFolder("out_badhash"), "badhash.bin")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val item = DownloadItem(
            id = "test-badhash",
            url = urlFor("/range.bin"),
            fileName = "badhash.bin",
            savePath = destFile.absolutePath,
            mode = EngineMode.AUTO,
            expectedSha256 = "f".repeat(64)
        )

        val result = engine.execute(item, testCallbacks(maxConns = 4))

        assertEquals(DownloadStatus.FAILED, result.status)
        assertFalse("Corrupted file must not remain on disk", destFile.exists())
    }

    @Test
    fun concurrentDownloads_completeIndependentlyWithExactIntegrity() = runBlocking {
        val chunksRoot = tempFolder.newFolder("chunks_concurrent")
        val outDir = tempFolder.newFolder("out_concurrent")
        val engine = DownloadEngine(OkHttpClient(), chunksRoot)

        val results = (1..3).map { idx ->
            async {
                val dest = File(outDir, "file_$idx.bin")
                engine.execute(
                    DownloadItem(
                        id = "concurrent-$idx",
                        url = urlFor("/range.bin"),
                        fileName = "file_$idx.bin",
                        savePath = dest.absolutePath,
                        mode = EngineMode.AUTO,
                        expectedSha256 = payloadSha256
                    ),
                    testCallbacks(maxConns = 4)
                )
            }
        }.awaitAll()

        results.forEach { res ->
            assertEquals(res.errorMessage, DownloadStatus.COMPLETED, res.status)
            assertEquals(payloadSha256, SecurityUtils.computeSha256(File(res.savePath)))
        }
    }

    @Test
    fun storageError_reportsFailedStatusSafely() = runBlocking {
        val blockerFile = File(tempFolder.root, "not_a_dir").apply { writeText("block") }
        val destFile = File(tempFolder.newFolder("out_storage"), "fail.bin")
        val engine = DownloadEngine(OkHttpClient(), blockerFile)

        val item = DownloadItem(
            id = "test-storage-err",
            url = urlFor("/range.bin"),
            fileName = "fail.bin",
            savePath = destFile.absolutePath,
            mode = EngineMode.AUTO
        )

        val result = engine.execute(item, testCallbacks())
        assertEquals(DownloadStatus.FAILED, result.status)
        assertTrue(result.errorMessage?.contains("storage", ignoreCase = true) == true)
    }

    @Test
    fun parseContentLengthAndRangeHelpers_rejectNegativeValues() {
        assertEquals(-1L, DownloadEngine.parseSafeContentLength("-1"))
        assertEquals(-1L, DownloadEngine.parseSafeContentLength("abc"))
        assertEquals(1024L, DownloadEngine.parseSafeContentLength("1024"))
        assertEquals(2048L, DownloadEngine.parseTotalBytesFromContentRange("bytes 0-511/2048"))
        assertEquals(-1L, DownloadEngine.parseTotalBytesFromContentRange("bytes 0-511/*"))
    }
}
