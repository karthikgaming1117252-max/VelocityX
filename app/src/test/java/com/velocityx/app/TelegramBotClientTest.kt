package com.velocityx.app

import com.velocityx.app.core.telegram.TelegramBotClient
import com.velocityx.app.core.telegram.TelegramBotConfig
import com.velocityx.app.core.telegram.TelegramItemKind
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TelegramBotClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: TelegramBotClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = TelegramBotClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun verifyBot_returnsUsername() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"result":{"id":123,"is_bot":true,"username":"my_velocity_bot"}}"""
            )
        )
        val config = TelegramBotConfig(
            botToken = "TEST_TOKEN",
            apiBaseUrl = server.url("/").toString().trimEnd('/')
        )
        val result = client.verifyBot(config)
        assertTrue(result.isSuccess)
        assertEquals("@my_velocity_bot", result.getOrThrow())
    }

    @Test
    fun parseUpdatesJson_filtersByAllowedUserIdAndParsesLinkVideoAndDocument() {
        val sampleJson = """
            {
              "ok": true,
              "result": [
                {
                  "update_id": 100,
                  "message": {
                    "message_id": 1,
                    "from": { "id": 999 },
                    "text": "https://cdn.example.com/untrusted.zip"
                  }
                },
                {
                  "update_id": 101,
                  "message": {
                    "message_id": 2,
                    "from": { "id": 111 },
                    "text": "Check this file https://cdn.example.com/game.xapk"
                  }
                },
                {
                  "update_id": 102,
                  "message": {
                    "message_id": 3,
                    "from": { "id": 111 },
                    "video": {
                      "file_id": "vid_abc",
                      "file_name": "clip.mp4",
                      "mime_type": "video/mp4",
                      "file_size": 10485760
                    }
                  }
                },
                {
                  "update_id": 103,
                  "message": {
                    "message_id": 4,
                    "from": { "id": 111 },
                    "document": {
                      "file_id": "doc_big",
                      "file_name": "movie.mkv",
                      "mime_type": "video/x-matroska",
                      "file_size": 52428800
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        // Using standard api.telegram.org -> 50 MB doc flagged as exceedsStandardLimit
        val standardConfig = TelegramBotConfig(botToken = "T", allowedUserId = "111")
        val res = client.parseUpdatesJson(sampleJson, standardConfig)

        assertEquals(104L, res.nextOffset)
        assertEquals(3, res.items.size) // untrusted user 999 filtered out

        val doc = res.items.first { it.kind == TelegramItemKind.DOCUMENT }
        assertTrue(doc.exceedsStandardLimit)
        assertEquals("movie.mkv", doc.fileName)

        val vid = res.items.first { it.kind == TelegramItemKind.VIDEO }
        assertFalse(vid.exceedsStandardLimit)

        val link = res.items.first { it.kind == TelegramItemKind.LINK }
        assertEquals("https://cdn.example.com/game.xapk", link.directUrl)

        // Using self-hosted Local Bot API server -> 50 MB doc is allowed!
        val localConfig = TelegramBotConfig(botToken = "T", allowedUserId = "111", apiBaseUrl = "https://bot.myhome.local")
        val localRes = client.parseUpdatesJson(sampleJson, localConfig)
        val localDoc = localRes.items.first { it.kind == TelegramItemKind.DOCUMENT }
        assertFalse(localDoc.exceedsStandardLimit)
    }

    @Test
    fun resolveFileDownloadUrl_buildsValidFileEndpoint() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"result":{"file_id":"vid_abc","file_path":"videos/clip.mp4"}}"""
            )
        )
        val base = server.url("/").toString().trimEnd('/')
        val config = TelegramBotConfig(botToken = "TEST_TOKEN", apiBaseUrl = base)
        val result = client.resolveFileDownloadUrl(config, "vid_abc")
        assertTrue(result.isSuccess)
        assertEquals("$base/file/botTEST_TOKEN/videos/clip.mp4", result.getOrThrow())
    }
}
