package com.velocityx.app

import com.velocityx.app.core.telegram.CloudBridgeClient
import com.velocityx.app.core.telegram.TelegramItemKind
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CloudBridgeClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: CloudBridgeClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = CloudBridgeClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun startPairing_checkStatus_andFetchInbox_workEndToEnd() = runBlocking {
        val base = server.url("/").toString().trimEnd('/')

        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"pairingCode":"ABCD1234","deviceToken":"tok_xyz","botUsername":"vx_bot","deepLink":"https://t.me/vx_bot?start=ABCD1234"}"""
            )
        )
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"linked":true,"telegramUsername":"karthik","telegramFirstName":"Karthik","botUsername":"vx_bot"}"""
            )
        )
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"items":[{"id":"vx_1","kind":"VIDEO","title":"Movie","fileName":"movie.mp4","fileSizeBytes":12000000,"mimeType":"video/mp4","downloadUrl":"$base/file/vx_1?sig=abc","timestampSec":1700000000,"exceedsStandardLimit":false}]}"""
            )
        )

        val pair = client.startPairing(base).getOrThrow()
        assertEquals("ABCD1234", pair.pairingCode)
        assertEquals("tok_xyz", pair.deviceToken)
        assertEquals("https://t.me/vx_bot?start=ABCD1234", pair.deepLink)

        val status = client.checkPairStatus(base, pair.deviceToken).getOrThrow()
        assertTrue(status.linked)
        assertEquals("karthik", status.telegramUsername)

        val inbox = client.fetchInbox(base, pair.deviceToken).getOrThrow()
        assertEquals(1, inbox.size)
        assertEquals(TelegramItemKind.VIDEO, inbox[0].kind)
        assertEquals("movie.mp4", inbox[0].fileName)
        assertEquals("$base/file/vx_1?sig=abc", inbox[0].directUrl)
    }
}
