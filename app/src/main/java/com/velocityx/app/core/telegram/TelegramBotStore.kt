package com.velocityx.app.core.telegram

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists Telegram Bot configuration and cached inbox items in app-private SharedPreferences
 * (allowBackup="false" in AndroidManifest). Never logs the bot token.
 */
class TelegramBotStore(context: Context) {
    private val prefs = context.getSharedPreferences("velocity_x_telegram_bot", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<TelegramBotConfig> = _config.asStateFlow()

    private val _inbox = MutableStateFlow(loadInbox())
    val inbox: StateFlow<List<TelegramInboxItem>> = _inbox.asStateFlow()

    private fun loadConfig(): TelegramBotConfig {
        val defaultBridge = com.velocityx.app.BuildConfig.CLOUD_BRIDGE_URL.trim().trimEnd('/')
        val savedBridge = prefs.getString("bridge_url", "")?.trim()?.trimEnd('/') ?: ""
        return TelegramBotConfig(
            botToken = prefs.getString("bot_token", "") ?: "",
            allowedUserId = prefs.getString("allowed_user_id", "") ?: "",
            apiBaseUrl = prefs.getString("api_base_url", TelegramBotConfig.DEFAULT_API_BASE_URL)
                ?.ifBlank { TelegramBotConfig.DEFAULT_API_BASE_URL }
                ?: TelegramBotConfig.DEFAULT_API_BASE_URL,
            lastUpdateOffset = prefs.getLong("last_update_offset", 0L),
            bridgeUrl = savedBridge.ifBlank { defaultBridge },
            deviceToken = prefs.getString("device_token", "") ?: "",
            linkedUsername = prefs.getString("linked_username", "") ?: "",
            linkedFirstName = prefs.getString("linked_first_name", "") ?: ""
        )
    }

    fun updateConfig(transform: (TelegramBotConfig) -> TelegramBotConfig) {
        val prev = _config.value
        val next = transform(prev).let {
            it.copy(
                botToken = it.botToken.trim(),
                allowedUserId = it.allowedUserId.trim(),
                apiBaseUrl = it.apiBaseUrl.trim().trimEnd('/')
                    .ifBlank { TelegramBotConfig.DEFAULT_API_BASE_URL },
                bridgeUrl = it.bridgeUrl.trim().trimEnd('/'),
                deviceToken = it.deviceToken.trim(),
                linkedUsername = it.linkedUsername.trim(),
                linkedFirstName = it.linkedFirstName.trim()
            )
        }
        val offset = if (prev.botToken != next.botToken || prev.apiBaseUrl != next.apiBaseUrl) {
            0L
        } else {
            next.lastUpdateOffset
        }
        val finalConfig = next.copy(lastUpdateOffset = offset)
        prefs.edit()
            .putString("bot_token", finalConfig.botToken)
            .putString("allowed_user_id", finalConfig.allowedUserId)
            .putString("api_base_url", finalConfig.apiBaseUrl)
            .putLong("last_update_offset", finalConfig.lastUpdateOffset)
            .putString("bridge_url", finalConfig.bridgeUrl)
            .putString("device_token", finalConfig.deviceToken)
            .putString("linked_username", finalConfig.linkedUsername)
            .putString("linked_first_name", finalConfig.linkedFirstName)
            .apply()
        _config.value = finalConfig
    }

    fun replaceInbox(items: List<TelegramInboxItem>) {
        _inbox.value = items.take(150)
        saveInbox(_inbox.value)
    }

    fun appendItems(newItems: List<TelegramInboxItem>, nextOffset: Long) {
        updateConfig { it.copy(lastUpdateOffset = nextOffset) }
        if (newItems.isEmpty()) return
        _inbox.update { existing ->
            val existingIds = existing.map { it.id }.toSet()
            val merged = newItems.filterNot { it.id in existingIds } + existing
            merged.take(150).also { saveInbox(it) }
        }
    }

    fun removeItem(id: String) {
        _inbox.update { list ->
            list.filterNot { it.id == id }.also { saveInbox(it) }
        }
    }

    fun clearInbox() {
        _inbox.value = emptyList()
        prefs.edit().remove("inbox_json").apply()
    }

    private fun saveInbox(items: List<TelegramInboxItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("updateId", item.updateId)
                    put("messageId", item.messageId)
                    put("kind", item.kind.name)
                    put("title", item.title)
                    put("fileName", item.fileName)
                    put("fileSizeBytes", item.fileSizeBytes)
                    put("mimeType", item.mimeType)
                    if (item.directUrl != null) put("directUrl", item.directUrl)
                    if (item.fileId != null) put("fileId", item.fileId)
                    put("senderUserId", item.senderUserId)
                    put("timestampSec", item.timestampSec)
                    put("exceedsStandardLimit", item.exceedsStandardLimit)
                }
            )
        }
        prefs.edit().putString("inbox_json", arr.toString()).apply()
    }

    private fun loadInbox(): List<TelegramInboxItem> {
        val raw = prefs.getString("inbox_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        TelegramInboxItem(
                            id = o.getString("id"),
                            updateId = o.optLong("updateId", 0L),
                            messageId = o.optLong("messageId", 0L),
                            kind = runCatching { TelegramItemKind.valueOf(o.getString("kind")) }
                                .getOrDefault(TelegramItemKind.LINK),
                            title = o.optString("title", "Item"),
                            fileName = o.optString("fileName", "download.bin"),
                            fileSizeBytes = o.optLong("fileSizeBytes", -1L),
                            mimeType = o.optString("mimeType", "application/octet-stream"),
                            directUrl = o.optString("directUrl", "").ifBlank { null },
                            fileId = o.optString("fileId", "").ifBlank { null },
                            senderUserId = o.optLong("senderUserId", 0L),
                            timestampSec = o.optLong("timestampSec", 0L),
                            exceedsStandardLimit = o.optBoolean("exceedsStandardLimit", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
