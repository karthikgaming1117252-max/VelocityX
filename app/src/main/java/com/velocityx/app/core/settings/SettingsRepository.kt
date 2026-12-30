package com.velocityx.app.core.settings

import android.content.Context
import com.velocityx.app.core.model.AppSettings
import com.velocityx.app.core.model.EngineMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("velocity_x_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun loadSettings(): AppSettings {
        val modeName = prefs.getString("default_mode", EngineMode.TURBO.name) ?: EngineMode.TURBO.name
        return AppSettings(
            defaultMode = runCatching { EngineMode.valueOf(modeName) }.getOrDefault(EngineMode.TURBO),
            maxConnectionsPerDownload = prefs.getInt("max_connections", 32).coerceIn(1, 32),
            maxConcurrentDownloads = prefs.getInt("max_concurrent", 4).coerceIn(1, 8),
            customConnectionLimit = prefs.getInt("custom_connections", 16).coerceIn(1, 32),
            customConcurrentLimit = prefs.getInt("custom_concurrent", 3).coerceIn(1, 8),
            wifiOnly = prefs.getBoolean("wifi_only", false),
            allowMobileData = prefs.getBoolean("allow_mobile_data", true),
            autoResumeOnReconnect = prefs.getBoolean("auto_resume", true),
            batteryAwareThrottle = prefs.getBoolean("battery_throttle", false),
            safeBrowsingEnabled = prefs.getBoolean("safe_browsing", true),
            customUserAgent = prefs.getString("user_agent", "VelocityX/2.1 (Android)")
                ?.ifBlank { "VelocityX/2.1 (Android)" } ?: "VelocityX/2.1 (Android)"
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value).let {
            it.copy(
                maxConnectionsPerDownload = it.maxConnectionsPerDownload.coerceIn(1, 32),
                maxConcurrentDownloads = it.maxConcurrentDownloads.coerceIn(1, 8),
                customConnectionLimit = it.customConnectionLimit.coerceIn(1, 32),
                customConcurrentLimit = it.customConcurrentLimit.coerceIn(1, 8)
            )
        }
        prefs.edit()
            .putString("default_mode", next.defaultMode.name)
            .putInt("max_connections", next.maxConnectionsPerDownload)
            .putInt("max_concurrent", next.maxConcurrentDownloads)
            .putInt("custom_connections", next.customConnectionLimit)
            .putInt("custom_concurrent", next.customConcurrentLimit)
            .putBoolean("wifi_only", next.wifiOnly)
            .putBoolean("allow_mobile_data", next.allowMobileData)
            .putBoolean("auto_resume", next.autoResumeOnReconnect)
            .putBoolean("battery_throttle", next.batteryAwareThrottle)
            .putBoolean("safe_browsing", next.safeBrowsingEnabled)
            .putString("user_agent", next.customUserAgent)
            .apply()
        _settings.value = next
    }
}
