package com.velocityx.app

import com.velocityx.app.core.engine.EngineCallbacks
import com.velocityx.app.core.engine.HlsDownloader
import com.velocityx.app.core.engine.MediaUrlInspector
import com.velocityx.app.core.engine.UrlKind
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.NetworkType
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

class HlsAndMediaInspectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val seg0 = "SEGMENT-ZERO-BYTES-0001".toByteArray()
    private val seg1 = "SEGMENT-ONE-BYTES-0002".toByteArray()
    private val seg2 = "SEGMENT-TWO-BYTES-0003".toByteArray()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/master.m3u8" -> MockResponse().setBody(
                        """
                        #EXTM3U
                        #EXT-X-STREAM-INF:BANDWIDTH=800000
                        /low.m3u8
                        #EXT-X-STREAM-INF:BANDWIDTH=3500000
                        /high.m3u8
                        """.trimIndent()
                    )
                    "/high.m3u8" -> MockResponse().setBody(
                        """
                        #EXTM3U
                        #EXT-X-TARGETDURATION:4
                        #EXTINF:4.0,
                        /seg0.ts
                        #EXTINF:4.0,
                        /seg1.ts
                        #EXTINF:4.0,
                        /seg2.ts
                        #EXT-X-ENDLIST
                        """.trimIndent()
                    )
                    "/encrypted.m3u8" -> MockResponse().setBody(
                        """
                        #EXTM3U
                        #EXT-X-KEY:METHOD=AES-128,URI="https://example.com/key"
                        #EXTINF:4.0,
                        /seg0.ts
                        #EXT-X-ENDLIST
                        """.trimIndent()
                    )
                    "/seg0.ts" -> MockResponse().setBody(Buffer().write(seg0))
                    "/seg1.ts" -> MockResponse().setBody(Buffer().write(seg1))
                    "/seg2.ts" -> MockResponse().setBody(Buffer().write(seg2))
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

    @Test
    fun mediaUrlInspector_classifiesSocialHlsAndDirectUrls() {
        assertEquals(UrlKind.SOCIAL_PLATFORM_PAGE, MediaUrlInspector.inspect("https://www.youtube.com/watch?v=dQw4w9WgXcQ").kind)
        assertEquals(UrlKind.SOCIAL_PLATFORM_PAGE, MediaUrlInspector.inspect("https://youtu.be/dQw4w9WgXcQ").kind)
        assertEquals(UrlKind.SOCIAL_PLATFORM_PAGE, MediaUrlInspector.inspect("https://www.instagram.com/reel/abc123/").kind)
        assertEquals(UrlKind.SOCIAL_PLATFORM_PAGE, MediaUrlInspector.inspect("https://www.facebook.com/watch/?v=123").kind)
        assertEquals(UrlKind.SOCIAL_PLATFORM_PAGE, MediaUrlInspector.inspect("https://www.tiktok.com/@user/video/999").kind)
        assertEquals(UrlKind.HLS_STREAM, MediaUrlInspector.inspect("https://cdn.example.com/live/playlist.m3u8").kind)
        assertEquals(UrlKind.DIRECT_FILE, MediaUrlInspector.inspect("https://cdn.example.com/movie.mp4").kind)
        assertTrue(MediaUrlInspector.isDirectMediaUrl("https://cdn.example.com/clip.webm?token=1"))
        assertTrue(MediaUrlInspector.isDirectMediaUrl("https://cdn.example.com/stream.m3u8"))
        assertFalse(MediaUrlInspector.isDirectMediaUrl("https://www.youtube.com/watch?v=abc"))
    }

    private fun testCallbacks(): EngineCallbacks = object : EngineCallbacks {
        override fun onUpdate(item: DownloadItem) {}
        override suspend fun onPersist(item: DownloadItem) {}
        override fun currentNetwork() = NetworkSnapshot(NetworkType.WIFI, isConnected = true, batteryPercent = 90)
        override fun maxConnectionsPerDownload() = 8
        override fun batteryAwareThrottle() = false
        override fun userAgent() = "VelocityX-Test/2.2"
    }

    @Test
    fun hlsDownloader_selectsBestVariantDownloadsParallelAndMergesInExactOrder() = runBlocking {
        val chunksDir = tempFolder.newFolder("hls_chunks")
        val outFile = File(tempFolder.newFolder("hls_out"), "master.m3u8")
        val downloader = HlsDownloader(OkHttpClient(), chunksDir)

        val result = downloader.execute(
            DownloadItem(
                id = "hls-ok",
                url = server.url("/master.m3u8").toString(),
                fileName = "video.m3u8",
                savePath = outFile.absolutePath,
                mode = EngineMode.TURBO
            ),
            testCallbacks()
        )

        assertEquals(result.errorMessage, DownloadStatus.COMPLETED, result.status)
        val merged = File(result.savePath)
        assertTrue(merged.exists())
        assertTrue(merged.name.endsWith(".ts"))
        assertArrayEquals(seg0 + seg1 + seg2, merged.readBytes())
    }

    @Test
    fun hlsDownloader_refusesEncryptedOrDrmStream() = runBlocking {
        val chunksDir = tempFolder.newFolder("hls_drm_chunks")
        val outFile = File(tempFolder.newFolder("hls_drm_out"), "encrypted.m3u8")
        val downloader = HlsDownloader(OkHttpClient(), chunksDir)

        val result = downloader.execute(
            DownloadItem(
                id = "hls-drm",
                url = server.url("/encrypted.m3u8").toString(),
                fileName = "encrypted.m3u8",
                savePath = outFile.absolutePath,
                mode = EngineMode.AUTO
            ),
            testCallbacks()
        )

        assertEquals(DownloadStatus.FAILED, result.status)
        assertTrue(result.errorMessage?.contains("encrypted", ignoreCase = true) == true)
    }
}
