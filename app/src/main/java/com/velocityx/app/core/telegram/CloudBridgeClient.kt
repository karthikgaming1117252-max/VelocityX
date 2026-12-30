package com.velocityx.app.core.telegram

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

data class BridgePairStartResult(
    val pairingCode: String,
    val deviceToken: String,
    val botUsername: String,
    val deepLink: String
)

data class BridgePairStatus(
    val linked: Boolean,
    val telegramUsername: String,
    val telegramFirstName: String,
    val botUsername: String
)

/**
 * Client for Velocity X Cloud Bridge (Option A — direct Telegram -> Server -> Velocity X,
 * no Google Drive / Gmail required, keeps bot token secret on server).
 */
class CloudBridgeClient(
    private val client: OkHttpClient = OkHttpClient()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun startPairing(bridgeUrl: String): Result<BridgePairStartResult> =
        withContext(Dispatchers.IO) {
            val base = bridgeUrl.trim().trimEnd('/')
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                return@withContext Result.failure(IllegalArgumentException("Enter a valid HTTPS Cloud Bridge URL"))
            }
            runCatching {
                val req = Request.Builder()
                    .url("$base/pair/start")
                    .post("{}".toRequestBody(jsonMedia))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: throw IOException("Empty response from Cloud Bridge")
                    val json = JSONObject(body)
                    if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                        throw IOException(json.optString("error", "Cloud Bridge returned HTTP ${resp.code}"))
                    }
                    BridgePairStartResult(
                        pairingCode = json.getString("pairingCode"),
                        deviceToken = json.getString("deviceToken"),
                        botUsername = json.optString("botUsername", ""),
                        deepLink = json.getString("deepLink")
                    )
                }
            }
        }

    suspend fun checkPairStatus(bridgeUrl: String, deviceToken: String): Result<BridgePairStatus> =
        withContext(Dispatchers.IO) {
            val base = bridgeUrl.trim().trimEnd('/')
            runCatching {
                val req = Request.Builder()
                    .url("$base/pair/status")
                    .header("Authorization", "Bearer $deviceToken")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: throw IOException("Empty response")
                    val json = JSONObject(body)
                    if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                        throw IOException(json.optString("error", "HTTP ${resp.code}"))
                    }
                    BridgePairStatus(
                        linked = json.optBoolean("linked", false),
                        telegramUsername = json.optString("telegramUsername", ""),
                        telegramFirstName = json.optString("telegramFirstName", ""),
                        botUsername = json.optString("botUsername", "")
                    )
                }
            }
        }

    suspend fun fetchInbox(bridgeUrl: String, deviceToken: String): Result<List<TelegramInboxItem>> =
        withContext(Dispatchers.IO) {
            val base = bridgeUrl.trim().trimEnd('/')
            runCatching {
                val req = Request.Builder()
                    .url("$base/inbox")
                    .header("Authorization", "Bearer $deviceToken")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: throw IOException("Empty response")
                    val json = JSONObject(body)
                    if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                        throw IOException(json.optString("error", "HTTP ${resp.code}"))
                    }
                    val arr = json.optJSONArray("items") ?: return@use emptyList()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            add(
                                TelegramInboxItem(
                                    id = o.getString("id"),
                                    updateId = 0L,
                                    messageId = 0L,
                                    kind = runCatching { TelegramItemKind.valueOf(o.optString("kind", "LINK")) }
                                        .getOrDefault(TelegramItemKind.LINK),
                                    title = o.optString("title", "File"),
                                    fileName = o.optString("fileName", "download.bin"),
                                    fileSizeBytes = o.optLong("fileSizeBytes", -1L),
                                    mimeType = o.optString("mimeType", "application/octet-stream"),
                                    directUrl = o.optString("downloadUrl", "").ifBlank { null },
                                    timestampSec = o.optLong("timestampSec", 0L),
                                    exceedsStandardLimit = o.optBoolean("exceedsStandardLimit", false)
                                )
                            )
                        }
                    }
                }
            }
        }

    suspend fun deleteItem(bridgeUrl: String, deviceToken: String, itemId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val base = bridgeUrl.trim().trimEnd('/')
            runCatching {
                val req = Request.Builder()
                    .url("$base/inbox/${java.net.URLEncoder.encode(itemId, "UTF-8")}")
                    .header("Authorization", "Bearer $deviceToken")
                    .delete()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                }
            }
        }
}
