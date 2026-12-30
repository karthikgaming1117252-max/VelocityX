package com.velocityx.app.core.telegram

enum class TelegramItemKind(val label: String) {
    LINK("LINK"),
    VIDEO("VIDEO"),
    DOCUMENT("FILE"),
    AUDIO("AUDIO")
}

data class TelegramBotConfig(
    val botToken: String = "",
    val allowedUserId: String = "",
    val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    val lastUpdateOffset: Long = 0L,
    val bridgeUrl: String = "",
    val deviceToken: String = "",
    val linkedUsername: String = "",
    val linkedFirstName: String = ""
) {
    val isBridgeConfigured: Boolean
        get() = bridgeUrl.isNotBlank()

    val isBridgeLinked: Boolean
        get() = bridgeUrl.isNotBlank() && deviceToken.isNotBlank() &&
            (linkedUsername.isNotBlank() || linkedFirstName.isNotBlank())

    val isConfigured: Boolean
        get() = isBridgeConfigured || botToken.isNotBlank()

    val isUsingStandardApi: Boolean
        get() = apiBaseUrl.trimEnd('/').equals(DEFAULT_API_BASE_URL, ignoreCase = true)

    val normalizedBaseUrl: String
        get() = apiBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_API_BASE_URL }

    companion object {
        const val DEFAULT_API_BASE_URL = "https://api.telegram.org"
        const val STANDARD_MAX_FILE_BYTES = 20L * 1024L * 1024L // 20 MB Telegram Bot API limit
    }
}

data class TelegramInboxItem(
    val id: String,
    val updateId: Long,
    val messageId: Long,
    val kind: TelegramItemKind,
    val title: String,
    val fileName: String,
    val fileSizeBytes: Long = -1L,
    val mimeType: String = "application/octet-stream",
    val directUrl: String? = null,
    val fileId: String? = null,
    val senderUserId: Long = 0L,
    val timestampSec: Long = 0L,
    val exceedsStandardLimit: Boolean = false
)
