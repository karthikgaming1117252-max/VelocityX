package com.velocityx.app

import com.velocityx.app.core.engine.DownloadEngine
import com.velocityx.app.core.engine.EngineCallbacks
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.NetworkType
import com.velocityx.app.core.network.HttpClientProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.TimeUnit

/**
 * Repeatable benchmark comparing single-connection vs multi-connection downloads
 * against a controlled MockWebServer with per-socket bandwidth shaping.
 */
class DownloadBenchmarkTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var payload: ByteArray
    private lateinit var sha256: String

    @Before
    fun setUp() {
        payload = ByteArray(2 * 1024 * 1024) // 2 MB
        Random(1337L).nextBytes(payload)
        sha256 = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val base = MockResponse()
                    .setHeader("Accept-Ranges", "bytes")
                    .setHeader("Content-Type", "application/octet-stream")
                    .setHeader("ETag", "\"bench-v1\"")

                if (request.method.equals("HEAD", ignoreCase = true)) {
                    return base.setResponseCode(200).setHeader("Content-Length", payload.size.toString())
                }

                val range = request.getHeader("Range")
                val (start, end) = if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val s = parts[0].toInt()
                    val e = parts.getOrNull(1)?.toIntOrNull() ?: (payload.size - 1)
                    s to e
                } else {
                    0 to (payload.size - 1)
                }

                val len = end - start + 1
                val buf = Buffer().write(payload, start, len)
                if (range != null) {
                    base.setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-$end/${payload.size}")
                } else {
                    base.setResponseCode(200)
                }
                // Throttle each socket to 64 KB per 16 ms (~4 MB/s per stream)
                return base
                    .setHeader("Content-Length", len.toString())
                    .setBody(buf)
                    .throttleBody(64 * 1024L, 16L, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun runBenchmarkForConnections(maxConns: Int, mode: EngineMode): Pair<Long, Long> {
        val chunksDir = tempFolder.newFolder("bench_chunks_$maxConns")
        val dest = File(tempFolder.newFolder("bench_out_$maxConns"), "bench_$maxConns.bin")
        val engine = DownloadEngine(HttpClientProvider.createClient(), chunksDir)

        val t0 = System.nanoTime()
        val result = runBlocking {
            engine.execute(
                DownloadItem(
                    id = "bench-$maxConns",
                    url = server.url("/bench.bin").toString(),
                    fileName = "bench_$maxConns.bin",
                    savePath = dest.absolutePath,
                    mode = mode,
                    expectedSha256 = sha256
                ),
                object : EngineCallbacks {
                    override fun onUpdate(item: DownloadItem) {}
                    override suspend fun onPersist(item: DownloadItem) {}
                    override fun currentNetwork() = NetworkSnapshot(NetworkType.WIFI, isConnected = true, batteryPercent = 95, isCharging = true)
                    override fun maxConnectionsPerDownload() = maxConns
                    override fun batteryAwareThrottle() = false
                    override fun userAgent() = "VelocityX-Bench/2.0"
                }
            )
        }
        val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        assertEquals(true, result.sha256Verified)
        val throughputBps = (payload.size.toLong() * 1000L) / elapsedMs
        return elapsedMs to throughputBps
    }

    @Test
    fun benchmark_multiConnectionOutperformsSingleStreamOnPerSocketShapedServer() {
        val (singleMs, singleBps) = runBenchmarkForConnections(1, EngineMode.SINGLE)
        val (fourMs, fourBps) = runBenchmarkForConnections(4, EngineMode.CUSTOM)
        val (eightMs, eightBps) = runBenchmarkForConnections(8, EngineMode.CUSTOM)

        println("=== VELOCITY X BENCHMARK (2 MB, per-socket shaped server) ===")
        println("1 conn : ${singleMs} ms  | %.2f MB/s".format(singleBps / (1024.0 * 1024.0)))
        println("4 conn : ${fourMs} ms  | %.2f MB/s (%.2fx speedup)".format(fourBps / (1024.0 * 1024.0), fourBps.toDouble() / singleBps))
        println("8 conn : ${eightMs} ms  | %.2f MB/s (%.2fx speedup)".format(eightBps / (1024.0 * 1024.0), eightBps.toDouble() / singleBps))

        assertTrue("Expected 4-connection download ($fourMs ms) to beat single stream ($singleMs ms)", fourMs < singleMs)
        assertTrue("Expected 8-connection download ($eightMs ms) to beat single stream ($singleMs ms)", eightMs < singleMs)
    }
}
