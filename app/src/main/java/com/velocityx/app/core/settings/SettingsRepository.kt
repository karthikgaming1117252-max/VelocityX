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
        val allowlist = prefs.getStringSet("ad_block_allowlist", emptySet())
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
        return AppSettings(
            defaultMode = runCatching { EngineMode.valueOf(modeName) }.getOrDefault(EngineMode.TURBO),
            maxConnectionsPerDownload = prefs.getInt("max_connections", 48).coerceIn(1, 64),
            maxConcurrentDownloads = prefs.getInt("max_concurrent", 4).coerceIn(1, 8),
            customConnectionLimit = prefs.getInt("custom_connections", 32).coerceIn(1, 64),
            customConcurrentLimit = prefs.getInt("custom_concurrent", 3).coerceIn(1, 8),
            wifiOnly = prefs.getBoolean("wifi_only", false),
            allowMobileData = prefs.getBoolean("allow_mobile_data", true),
            chargingOnly = prefs.getBoolean("charging_only", false),
            speedLimitKbps = prefs.getInt("speed_limit_kbps", 0).coerceIn(0, 51_200),
            autoResumeOnReconnect = prefs.getBoolean("auto_resume", true),
            batteryAwareThrottle = prefs.getBoolean("battery_throttle", false),
            safeBrowsingEnabled = prefs.getBoolean("safe_browsing", true),
            adBlockerEnabled = prefs.getBoolean("ad_blocker_enabled", true),
            adBlockAllowlist = allowlist,
            dualNetworkBoost = prefs.getBoolean("dual_network_boost", false),
            boostMobileCapMb = prefs.getInt("boost_mobile_cap_mb", 500).coerceIn(50, 50_000),
            autoSortFolders = prefs.getBoolean("auto_sort_folders", true),
            nightOwlEnabled = prefs.getBoolean("night_owl_enabled", false),
            nightOwlStartHour = prefs.getInt("night_owl_start_hour", 2).coerceIn(0, 23),
            nightOwlEndHour = prefs.getInt("night_owl_end_hour", 6).coerceIn(0, 23),
            nightOwlLastReport = prefs.getString("night_owl_last_report", "").orEmpty(),
            customUserAgent = prefs.getString("user_agent", "VelocityX/3.2 (Android)")
                ?.ifBlank { "VelocityX/3.2 (Android)" } ?: "VelocityX/3.2 (Android)"
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value).let {
            it.copy(
                maxConnectionsPerDownload = it.maxConnectionsPerDownload.coerceIn(1, 64),
                maxConcurrentDownloads = it.maxConcurrentDownloads.coerceIn(1, 8),
                customConnectionLimit = it.customConnectionLimit.coerceIn(1, 64),
                customConcurrentLimit = it.customConcurrentLimit.coerceIn(1, 8),
                speedLimitKbps = it.speedLimitKbps.coerceIn(0, 51_200),
                boostMobileCapMb = it.boostMobileCapMb.coerceIn(50, 50_000),
                nightOwlStartHour = it.nightOwlStartHour.coerceIn(0, 23),
                nightOwlEndHour = it.nightOwlEndHour.coerceIn(0, 23)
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
            .putBoolean("charging_only", next.chargingOnly)
            .putInt("speed_limit_kbps", next.speedLimitKbps)
            .putBoolean("auto_resume", next.autoResumeOnReconnect)
            .putBoolean("battery_throttle", next.batteryAwareThrottle)
            .putBoolean("safe_browsing", next.safeBrowsingEnabled)
            .putBoolean("ad_blocker_enabled", next.adBlockerEnabled)
            .putStringSet("ad_block_allowlist", next.adBlockAllowlist)
            .putBoolean("dual_network_boost", next.dualNetworkBoost)
            .putInt("boost_mobile_cap_mb", next.boostMobileCapMb)
            .putBoolean("auto_sort_folders", next.autoSortFolders)
            .putBoolean("night_owl_enabled", next.nightOwlEnabled)
            .putInt("night_owl_start_hour", next.nightOwlStartHour)
            .putInt("night_owl_end_hour", next.nightOwlEndHour)
            .putString("night_owl_last_report", next.nightOwlLastReport)
            .putString("user_agent", next.customUserAgent)
            .apply()
        _settings.value = next
    }
}
