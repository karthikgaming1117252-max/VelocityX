package com.velocityx.app.core.telegram

import com.velocityx.app.core.security.SecurityUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

data class TelegramSyncResult(
    val items: List<TelegramInboxItem>,
    val nextOffset: Long
)

/**
 * Lightweight client for the official Telegram Bot API (getMe, getUpdates, getFile).
 * Supports both https://api.telegram.org and self-hosted Local Bot API servers.
 * Never logs bot tokens or tokenized file URLs.
 */
class TelegramBotClient(
    private val client: OkHttpClient = OkHttpClient()
) {

    suspend fun verifyBot(config: TelegramBotConfig): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalArgumentException("Bot token is empty"))
        }
        val base = config.normalizedBaseUrl
        val url = "$base/bot${config.botToken.trim()}/getMe"
        runCatching {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: throw IOException("Empty response from Telegram API")
                if (!resp.isSuccessful) throw IOException("Telegram API returned HTTP ${resp.code}")
                val json = JSONObject(body)
                if (!json.optBoolean("ok", false)) {
                    throw IOException(json.optString("description", "Invalid bot token"))
                }
                val result = json.getJSONObject("result")
                val username = result.optString("username", "").ifBlank {
                    result.optString("first_name", "Bot")
                }
                "@$username"
            }
        }
    }

    suspend fun fetchUpdates(config: TelegramBotConfig): Result<TelegramSyncResult> =
        withContext(Dispatchers.IO) {
            if (!config.isConfigured) {
                return@withContext Result.failure(IllegalArgumentException("Configure your Telegram Bot Token in Settings first"))
            }
            val base = config.normalizedBaseUrl
            val offsetParam = if (config.lastUpdateOffset > 0L) "&offset=${config.lastUpdateOffset}" else ""
            val url = "$base/bot${config.botToken.trim()}/getUpdates?limit=50&timeout=0$offsetParam"

            runCatching {
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: throw IOException("Empty response from Telegram API")
                    if (!resp.isSuccessful) {
                        throw IOException("Telegram API returned HTTP ${resp.code}. Check your bot token.")
                    }
                    parseUpdatesJson(body, config)
                }
            }
        }

    suspend fun resolveFileDownloadUrl(config: TelegramBotConfig, fileId: String): Result<String> =
        withContext(Dispatchers.IO) {
            if (!config.isConfigured) {
                return@withContext Result.failure(IllegalArgumentException("Bot token is not configured"))
            }
            val base = config.normalizedBaseUrl
            val token = config.botToken.trim()
            val url = "$base/bot$token/getFile?file_id=${java.net.URLEncoder.encode(fileId, "UTF-8")}"

            runCatching {
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: throw IOException("Empty response from getFile")
                    if (!resp.isSuccessful) {
                        val hint = if (config.isUsingStandardApi) {
                            " (Standard Telegram Bot API limits files to 20 MB.)"
                        } else ""
                        throw IOException("Telegram could not resolve file (HTTP ${resp.code})$hint")
                    }
                    val json = JSONObject(body)
                    if (!json.optBoolean("ok", false)) {
                        throw IOException(json.optString("description", "Failed to resolve file"))
                    }
                    val filePath = json.getJSONObject("result").optString("file_path", "")
                    if (filePath.isBlank()) throw IOException("Telegram returned an empty file_path")
                    // Support self-hosted Local Bot API servers returning absolute paths or relative paths
                    val normalizedPath = filePath.trimStart('/')
                    "$base/file/bot$token/$normalizedPath"
                }
            }
        }

    internal fun parseUpdatesJson(rawJson: String, config: TelegramBotConfig): TelegramSyncResult {
        val root = JSONObject(rawJson)
        if (!root.optBoolean("ok", false)) {
            throw IOException(root.optString("description", "Telegram API error"))
        }
        val arr = root.optJSONArray("result") ?: return TelegramSyncResult(emptyList(), config.lastUpdateOffset)
        val allowedId = config.allowedUserId.trim().toLongOrNull()
        val parsed = mutableListOf<TelegramInboxItem>()
        var nextOffset = config.lastUpdateOffset

        for (i in 0 until arr.length()) {
            val update = arr.optJSONObject(i) ?: continue
            val updateId = update.optLong("update_id", 0L)
            if (updateId >= nextOffset) nextOffset = updateId + 1L

            val msg = update.optJSONObject("message")
                ?: update.optJSONObject("channel_post")
                ?: continue
            val messageId = msg.optLong("message_id", updateId)
            val dateSec = msg.optLong("date", System.currentTimeMillis() / 1000L)
            val senderId = msg.optJSONObject("from")?.optLong("id", 0L)
                ?: msg.optJSONObject("chat")?.optLong("id", 0L)
                ?: 0L

            // Privacy filter: if user configured their numeric User ID, ignore all other senders
            if (allowedId != null && senderId != allowedId) {
                continue
            }

            // 1. Video attachment
            val video = msg.optJSONObject("video")
            if (video != null) {
                val fileId = video.optString("file_id", "")
                if (fileId.isNotBlank()) {
                    val size = video.optLong("file_size", -1L)
                    val mime = video.optString("mime_type", "video/mp4").ifBlank { "video/mp4" }
                    val rawName = video.optString("file_name", "").ifBlank { "telegram_video_$messageId.mp4" }
                    val caption = msg.optString("caption", "").trim()
                    parsed.add(
                        TelegramInboxItem(
                            id = "tg_${updateId}_vid",
                            updateId = updateId,
                            messageId = messageId,
                            kind = TelegramItemKind.VIDEO,
                            title = caption.ifBlank { rawName },
                            fileName = SecurityUtils.sanitizeFileName(rawName),
                            fileSizeBytes = size,
                            mimeType = mime,
                            fileId = fileId,
                            senderUserId = senderId,
                            timestampSec = dateSec,
                            exceedsStandardLimit = config.isUsingStandardApi &&
                                size > TelegramBotConfig.STANDARD_MAX_FILE_BYTES
                        )
                    )
                    continue
                }
            }

            // 2. Document attachment (APKs, XAPKs, ZIPs, MKVs, MP4s, PDFs, etc.)
            val doc = msg.optJSONObject("document")
            if (doc != null) {
                val fileId = doc.optString("file_id", "")
                if (fileId.isNotBlank()) {
                    val size = doc.optLong("file_size", -1L)
                    val mime = doc.optString("mime_type", "application/octet-stream")
                        .ifBlank { "application/octet-stream" }
                    val rawName = doc.optString("file_name", "")
                        .ifBlank { "telegram_file_$messageId${SecurityUtils.guessExtensionFromMime(mime)}" }
                    val caption = msg.optString("caption", "").trim()
                    parsed.add(
                        TelegramInboxItem(
                            id = "tg_${updateId}_doc",
                            updateId = updateId,
                            messageId = messageId,
                            kind = TelegramItemKind.DOCUMENT,
                            title = caption.ifBlank { rawName },
                            fileName = SecurityUtils.sanitizeFileName(rawName),
                            fileSizeBytes = size,
                            mimeType = mime,
                            fileId = fileId,
                            senderUserId = senderId,
                            timestampSec = dateSec,
                            exceedsStandardLimit = config.isUsingStandardApi &&
                                size > TelegramBotConfig.STANDARD_MAX_FILE_BYTES
                        )
                    )
                    continue
                }
            }

            // 3. Audio attachment
            val audio = msg.optJSONObject("audio")
            if (audio != null) {
                val fileId = audio.optString("file_id", "")
                if (fileId.isNotBlank()) {
                    val size = audio.optLong("file_size", -1L)
                    val mime = audio.optString("mime_type", "audio/mpeg").ifBlank { "audio/mpeg" }
                    val rawName = audio.optString("file_name", "")
                        .ifBlank { audio.optString("title", "telegram_audio_$messageId") + ".mp3" }
                    parsed.add(
                        TelegramInboxItem(
                            id = "tg_${updateId}_aud",
                            updateId = updateId,
                            messageId = messageId,
                            kind = TelegramItemKind.AUDIO,
                            title = audio.optString("title", rawName).ifBlank { rawName },
                            fileName = SecurityUtils.sanitizeFileName(rawName),
                            fileSizeBytes = size,
                            mimeType = mime,
                            fileId = fileId,
                            senderUserId = senderId,
                            timestampSec = dateSec,
                            exceedsStandardLimit = config.isUsingStandardApi &&
                                size > TelegramBotConfig.STANDARD_MAX_FILE_BYTES
                        )
                    )
                    continue
                }
            }

            // 4. Plain text or caption containing an HTTP/HTTPS download link
            val text = msg.optString("text", "").ifBlank { msg.optString("caption", "") }
            val extractedUrl = SecurityUtils.extractUrlFromText(text)
            if (!extractedUrl.isNullOrBlank() && SecurityUtils.validateDownloadUrl(extractedUrl).isSuccess) {
                val inferred = SecurityUtils.inferFileNameFromUrl(extractedUrl)
                parsed.add(
                    TelegramInboxItem(
                        id = "tg_${updateId}_url",
                        updateId = updateId,
                        messageId = messageId,
                        kind = TelegramItemKind.LINK,
                        title = inferred,
                        fileName = inferred,
                        directUrl = extractedUrl,
                        senderUserId = senderId,
                        timestampSec = dateSec
                    )
                )
            }
        }

        return TelegramSyncResult(items = parsed.reversed(), nextOffset = nextOffset)
    }
}
