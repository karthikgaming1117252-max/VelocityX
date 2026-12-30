package com.velocityx.app.core.engine

import com.velocityx.app.core.security.SecurityUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.atomic.AtomicLong

data class RaceResultRow(
    val connections: Int,
    val bytesRead: Long,
    val durationMs: Long,
    val speedBps: Long,
    val speedupVsSingle: Double
)

data class SpeedRaceReport(
    val url: String,
    val sampleBytes: Long,
    val rows: List<RaceResultRow>,
    val bestConnections: Int,
    val bestSpeedBps: Long
)

/**
 * Live Speed Race Arena: benchmarks real HTTP/1.1 Range throughput across
 * [1, 8, 32, 64] parallel TCP streams against any user-provided URL.
 */
object SpeedRaceArena {

    suspend fun runRace(
        rawUrl: String,
        client: OkHttpClient,
        userAgent: String = "VelocityX/3.2 (Android)",
        sampleBytes: Long = 2L * 1024L * 1024L, // 2 MB sample per lane test
        lanes: List<Int> = listOf(1, 8, 32, 64)
    ): Result<SpeedRaceReport> = withContext(Dispatchers.IO) {
        runCatching {
            val valid = SecurityUtils.validateDownloadUrl(rawUrl).getOrThrow()
            val probe = UrlXRay.inspect(valid, client, userAgent).getOrThrow()
            require(probe.acceptsRanges) { "This server does not support HTTP Range requests for multi-stream racing." }

            val effectiveSample = if (probe.totalBytes > 0L) {
                minOf(sampleBytes, probe.totalBytes).coerceAtLeast(64L * 1024L)
            } else sampleBytes

            val rawRows = mutableListOf<RaceResultRow>()
            var baselineBps = 1L

            for (connCount in lanes) {
                val safeCount = connCount.coerceIn(1, 64)
                val chunkSize = (effectiveSample / safeCount).coerceAtLeast(1L)
                val bytesAccum = AtomicLong(0L)
                val startNs = System.nanoTime()

                coroutineScope {
                    (0 until safeCount).map { idx ->
                        async(Dispatchers.IO) {
                            val start = idx * chunkSize
                            val end = if (idx == safeCount - 1) effectiveSample - 1L else (start + chunkSize - 1L)
                            val req = Request.Builder()
                                .url(probe.finalUrl)
                                .get()
                                .header("User-Agent", userAgent)
                                .header("Range", "bytes=$start-$end")
                                .build()
                            runCatching {
                                client.newCall(req).execute().use { resp ->
                                    if (resp.code == 206 || resp.code == 200) {
                                        val buf = ByteArray(64 * 1024)
                                        val input = resp.body?.byteStream() ?: return@use
                                        var local = 0L
                                        val expected = end - start + 1L
                                        while (local < expected) {
                                            val r = input.read(buf, 0, minOf(buf.size.toLong(), expected - local).toInt())
                                            if (r == -1) break
                                            local += r
                                        }
                                        bytesAccum.addAndGet(local)
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }

                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val read = bytesAccum.get()
                val speedBps = (read * 1000L) / elapsedMs
                if (connCount == lanes.first()) {
                    baselineBps = speedBps.coerceAtLeast(1L)
                }
                rawRows.add(
                    RaceResultRow(
                        connections = safeCount,
                        bytesRead = read,
                        durationMs = elapsedMs,
                        speedBps = speedBps,
                        speedupVsSingle = speedBps.toDouble() / baselineBps.toDouble()
                    )
                )
            }

            val best = rawRows.maxByOrNull { it.speedBps } ?: RaceResultRow(1, 0L, 1L, 0L, 1.0)
            SpeedRaceReport(
                url = probe.finalUrl,
                sampleBytes = effectiveSample,
                rows = rawRows,
                bestConnections = best.connections,
                bestSpeedBps = best.speedBps
            )
        }
    }
}
