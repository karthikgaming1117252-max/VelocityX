package com.velocityx.app

import com.velocityx.app.core.engine.SpeedRaceArena
import com.velocityx.app.core.engine.UrlXRay
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.scheduler.NightOwlHelper
import com.velocityx.app.core.util.SmartFolderRouter
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V32FeaturesTest {

    @Test
    fun smartFolderRouterCategorizesAndFindsDuplicates() {
        assertEquals("Videos", SmartFolderRouter.categorySubfolder("trailer.mp4", true))
        assertEquals("Apps", SmartFolderRouter.categorySubfolder("app.apk", true))
        assertEquals("Archives", SmartFolderRouter.categorySubfolder("rom.zip", true))
        assertEquals("Docs", SmartFolderRouter.categorySubfolder("guide.pdf", true))
        assertEquals("Audio", SmartFolderRouter.categorySubfolder("song.flac", true))
        assertEquals("", SmartFolderRouter.categorySubfolder("trailer.mp4", false))

        val existing = listOf(
            DownloadItem(
                id = "1",
                url = "https://cdn.example.com/archive.zip",
                fileName = "archive.zip",
                savePath = "/tmp/archive.zip",
                status = DownloadStatus.COMPLETED
            )
        )
        assertNotNull(SmartFolderRouter.findDuplicate(existing, "https://cdn.example.com/archive.zip"))
        assertNotNull(SmartFolderRouter.findDuplicate(existing, "https://other.example.com/x.zip", "archive.zip"))
    }

    @Test
    fun nightOwlWindowHandlesMidnightWrap() {
        assertTrue(NightOwlHelper.isWithinWindow(3, 2, 6))
        assertFalse(NightOwlHelper.isWithinWindow(7, 2, 6))
        assertTrue(NightOwlHelper.isWithinWindow(23, 22, 5))
        assertTrue(NightOwlHelper.isWithinWindow(2, 22, 5))
        assertFalse(NightOwlHelper.isWithinWindow(12, 22, 5))
    }

    @Test
    fun urlXRayDetectsHtmlErrorTrap() = runTest {
        val server = MockWebServer()
        val htmlResp = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/html; charset=utf-8")
            .setHeader("Content-Length", "1200")
        server.enqueue(htmlResp)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setHeader("Content-Length", "1200")
                .setBody("<!DOCTYPE html><html></html>")
        )
        server.start()
        try {
            val report = UrlXRay.inspect(server.url("/movie.mp4").toString(), OkHttpClient()).getOrThrow()
            assertTrue(report.warning?.contains("HTML", ignoreCase = true) == true)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun speedRaceArenaRunsAllLanes() = runTest {
        val payload = ByteArray(512 * 1024) { (it % 251).toByte() }
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", payload.size.toString())
                        .setHeader("Accept-Ranges", "bytes")
                }
                val range = request.getHeader("Range") ?: ""
                val spec = range.removePrefix("bytes=").split("-")
                val start = spec.getOrNull(0)?.toIntOrNull() ?: 0
                val end = (spec.getOrNull(1)?.toIntOrNull() ?: (payload.size - 1)).coerceAtMost(payload.size - 1)
                val slice = payload.copyOfRange(start, end + 1)
                return MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$end/${payload.size}")
                    .setHeader("Content-Length", slice.size.toString())
                    .setBody(Buffer().write(slice))
            }
        }
        server.start()
        try {
            val report = SpeedRaceArena.runRace(
                rawUrl = server.url("/bench.bin").toString(),
                client = OkHttpClient(),
                sampleBytes = payload.size.toLong(),
                lanes = listOf(1, 4, 8)
            ).getOrThrow()
            assertEquals(3, report.rows.size)
            assertTrue(report.bestSpeedBps > 0L)
        } finally {
            server.shutdown()
        }
    }
}
