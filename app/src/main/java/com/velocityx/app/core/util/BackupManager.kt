package com.velocityx.app.core.util

import com.velocityx.app.core.model.AppSettings
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadPriority
import com.velocityx.app.core.model.EngineMode
import org.json.JSONArray
import org.json.JSONObject

data class BackupPayload(
    val version: Int,
    val exportedAtMs: Long,
    val settings: AppSettings,
    val historyCount: Int,
    val historyUrls: List<Pair<String, String>> // (url, fileName)
)

object BackupManager {

    private const val BACKUP_VERSION = 1

    fun exportToJson(settings: AppSettings, downloads: List<DownloadItem>): String {
        val settingsObj = JSONObject()
            .put("defaultMode", settings.defaultMode.name)
            .put("maxConnectionsPerDownload", settings.maxConnectionsPerDownload)
            .put("maxConcurrentDownloads", settings.maxConcurrentDownloads)
            .put("customConnectionLimit", settings.customConnectionLimit)
            .put("customConcurrentLimit", settings.customConcurrentLimit)
            .put("wifiOnly", settings.wifiOnly)
            .put("allowMobileData", settings.allowMobileData)
            .put("chargingOnly", settings.chargingOnly)
            .put("speedLimitKbps", settings.speedLimitKbps)
            .put("autoResumeOnReconnect", settings.autoResumeOnReconnect)
            .put("batteryAwareThrottle", settings.batteryAwareThrottle)
            .put("safeBrowsingEnabled", settings.safeBrowsingEnabled)
            .put("adBlockerEnabled", settings.adBlockerEnabled)
            .put("adBlockAllowlist", JSONArray(settings.adBlockAllowlist.toList()))
            .put("customUserAgent", settings.customUserAgent)

        val historyArr = JSONArray()
        downloads.forEach { item ->
            historyArr.put(
                JSONObject()
                    .put("url", item.url)
                    .put("fileName", item.fileName)
                    .put("totalBytes", item.totalBytes)
                    .put("status", item.status.name)
                    .put("mode", item.mode.name)
                    .put("priority", item.priority.name)
                    .put("sha256", item.expectedSha256 ?: JSONObject.NULL)
                    .put("completedAt", item.completedAt ?: JSONObject.NULL)
            )
        }

        return JSONObject()
            .put("app", "VelocityX")
            .put("backupVersion", BACKUP_VERSION)
            .put("exportedAtMs", System.currentTimeMillis())
            .put("settings", settingsObj)
            .put("downloads", historyArr)
            .toString(2)
    }

    fun importFromJson(json: String): Result<BackupPayload> = runCatching {
        val root = JSONObject(json)
        val app = root.optString("app")
        require(app.equals("VelocityX", ignoreCase = true)) {
            "Not a valid Velocity X backup file."
        }
        val s = root.optJSONObject("settings") ?: JSONObject()
        val allowlist = mutableSetOf<String>()
        val allowArr = s.optJSONArray("adBlockAllowlist")
        if (allowArr != null) {
            for (i in 0 until allowArr.length()) {
                val host = allowArr.optString(i).trim().lowercase()
                if (host.isNotEmpty()) allowlist.add(host)
            }
        }
        val mode = runCatching {
            EngineMode.valueOf(s.optString("defaultMode", EngineMode.TURBO.name))
        }.getOrDefault(EngineMode.TURBO)

        val settings = AppSettings(
            defaultMode = mode,
            maxConnectionsPerDownload = s.optInt("maxConnectionsPerDownload", 48).coerceIn(1, 64),
            maxConcurrentDownloads = s.optInt("maxConcurrentDownloads", 4).coerceIn(1, 8),
            customConnectionLimit = s.optInt("customConnectionLimit", 32).coerceIn(1, 64),
            customConcurrentLimit = s.optInt("customConcurrentLimit", 3).coerceIn(1, 8),
            wifiOnly = s.optBoolean("wifiOnly", false),
            allowMobileData = s.optBoolean("allowMobileData", true),
            chargingOnly = s.optBoolean("chargingOnly", false),
            speedLimitKbps = s.optInt("speedLimitKbps", 0).coerceIn(0, 51_200),
            autoResumeOnReconnect = s.optBoolean("autoResumeOnReconnect", true),
            batteryAwareThrottle = s.optBoolean("batteryAwareThrottle", false),
            safeBrowsingEnabled = s.optBoolean("safeBrowsingEnabled", true),
            adBlockerEnabled = s.optBoolean("adBlockerEnabled", true),
            adBlockAllowlist = allowlist,
            customUserAgent = s.optString("customUserAgent", "VelocityX/3.0 (Android)")
                .ifBlank { "VelocityX/3.0 (Android)" }
        )

        val history = mutableListOf<Pair<String, String>>()
        val dArr = root.optJSONArray("downloads")
        if (dArr != null) {
            for (i in 0 until dArr.length()) {
                val obj = dArr.optJSONObject(i) ?: continue
                val url = obj.optString("url").trim()
                val name = obj.optString("fileName").trim()
                if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                    history.add(url to name)
                }
            }
        }

        BackupPayload(
            version = root.optInt("backupVersion", BACKUP_VERSION),
            exportedAtMs = root.optLong("exportedAtMs", 0L),
            settings = settings,
            historyCount = history.size,
            historyUrls = history
        )
    }
}
