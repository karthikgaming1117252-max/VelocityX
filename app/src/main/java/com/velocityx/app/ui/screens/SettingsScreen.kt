package com.velocityx.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.BuildConfig
import com.velocityx.app.core.model.AppSettings
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.ui.components.GlassCard
import com.velocityx.app.ui.components.ModeSelectorRow
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun SettingsScreen(
    settings: AppSettings,
    hasNotificationPermission: Boolean,
    downloadPath: String,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    dualBoostStatus: com.velocityx.app.core.network.DualBoostStatus = com.velocityx.app.core.network.DualBoostStatus(),
    onResetBoostUsage: () -> Unit = {},
    webCockpitUrl: String? = null,
    onToggleWebCockpit: () -> Unit = {},
    onCopyWebCockpitUrl: (String) -> Unit = {},
    onClearCompletedHistory: () -> Unit,
    onClearBrowserHistory: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "Configure MAX-speed engine, reliability & storage",
                style = MaterialTheme.typography.bodySmall,
                color = VelocityColors.TextSecondary
            )
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Download Engine (MAX 64 Streams)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Text("Default Mode", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                ModeSelectorRow(
                    selected = settings.defaultMode,
                    onSelect = { mode: EngineMode ->
                        onUpdateSettings { it.copy(defaultMode = mode) }
                    }
                )
                Spacer(Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Max Connections per Download", fontSize = 13.sp, color = VelocityColors.TextPrimary)
                    Text("${settings.maxConnectionsPerDownload}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VelocityColors.ElectricBlueLight)
                }
                Slider(
                    value = settings.maxConnectionsPerDownload.toFloat(),
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(maxConnectionsPerDownload = value.toInt().coerceIn(1, 64)) }
                    },
                    valueRange = 1f..64f,
                    colors = SliderDefaults.colors(
                        thumbColor = VelocityColors.ElectricBlue,
                        activeTrackColor = VelocityColors.ElectricBlue
                    )
                )
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Max Concurrent Downloads", fontSize = 13.sp, color = VelocityColors.TextPrimary)
                    Text("${settings.maxConcurrentDownloads}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VelocityColors.ElectricBlueLight)
                }
                Slider(
                    value = settings.maxConcurrentDownloads.toFloat(),
                    onValueChange = { value ->
                        onUpdateSettings { it.copy(maxConcurrentDownloads = value.toInt().coerceIn(1, 8)) }
                    },
                    valueRange = 1f..8f,
                    steps = 6,
                    colors = SliderDefaults.colors(
                        thumbColor = VelocityColors.ElectricBlue,
                        activeTrackColor = VelocityColors.ElectricBlue
                    )
                )
                if (settings.defaultMode == EngineMode.CUSTOM) {
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CUSTOM Connections Limit", fontSize = 13.sp, color = VelocityColors.ElectricBlueLight)
                        Text("${settings.customConnectionLimit}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VelocityColors.ElectricBlueLight)
                    }
                    Slider(
                        value = settings.customConnectionLimit.toFloat(),
                        onValueChange = { value ->
                            onUpdateSettings { it.copy(customConnectionLimit = value.toInt().coerceIn(1, 64)) }
                        },
                        valueRange = 1f..64f,
                        colors = SliderDefaults.colors(
                            thumbColor = VelocityColors.ElectricBlueLight,
                            activeTrackColor = VelocityColors.ElectricBlueLight
                        )
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CUSTOM Concurrency Limit", fontSize = 13.sp, color = VelocityColors.ElectricBlueLight)
                        Text("${settings.customConcurrentLimit}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VelocityColors.ElectricBlueLight)
                    }
                    Slider(
                        value = settings.customConcurrentLimit.toFloat(),
                        onValueChange = { value ->
                            onUpdateSettings { it.copy(customConcurrentLimit = value.toInt().coerceIn(1, 8)) }
                        },
                        valueRange = 1f..8f,
                        steps = 6,
                        colors = SliderDefaults.colors(
                            thumbColor = VelocityColors.ElectricBlueLight,
                            activeTrackColor = VelocityColors.ElectricBlueLight
                        )
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Network & Reliability", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Allow Mobile Data",
                    subtitle = "Permit downloading over 4G / 5G cellular connections",
                    checked = settings.allowMobileData,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(allowMobileData = checked) } }
                )
                SettingToggleRow(
                    title = "Wi-Fi Only Downloads",
                    subtitle = "Pause queue when on metered cellular networks",
                    checked = settings.wifiOnly,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(wifiOnly = checked) } }
                )
                SettingToggleRow(
                    title = "Auto-Resume on Reconnect",
                    subtitle = "Automatically resume interrupted queued transfers",
                    checked = settings.autoResumeOnReconnect,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(autoResumeOnReconnect = checked) } }
                )
                SettingToggleRow(
                    title = "Battery-Aware Throttling",
                    subtitle = "Reduce stream count on low battery or power saver",
                    checked = settings.batteryAwareThrottle,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(batteryAwareThrottle = checked) } }
                )
                SettingToggleRow(
                    title = "Charging-Only Downloads",
                    subtitle = "Pause queue automatically when unplugged",
                    checked = settings.chargingOnly,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(chargingOnly = checked) } }
                )
                SettingToggleRow(
                    title = "Browser Ad & Tracker Blocker",
                    subtitle = "Block ads, trackers & pop-ups (tap shield in Browser per site)",
                    checked = settings.adBlockerEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(adBlockerEnabled = checked) } }
                )
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Speed Limit", fontSize = 13.sp, color = VelocityColors.TextPrimary)
                    Text(
                        text = if (settings.speedLimitKbps <= 0) "Unlimited" else "${settings.speedLimitKbps} KB/s",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = VelocityColors.ElectricBlueLight
                    )
                }
                Slider(
                    value = settings.speedLimitKbps.toFloat(),
                    onValueChange = { value ->
                        val snapped = (value.toInt() / 256) * 256
                        onUpdateSettings { it.copy(speedLimitKbps = snapped.coerceIn(0, 20_480)) }
                    },
                    valueRange = 0f..20_480f,
                    colors = SliderDefaults.colors(
                        thumbColor = VelocityColors.ElectricBlue,
                        activeTrackColor = VelocityColors.ElectricBlue
                    )
                )
                SettingToggleRow(
                    title = "Safe Browsing Controls",
                    subtitle = "Block unsafe schemes and warn on insecure HTTP links",
                    checked = settings.safeBrowsingEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(safeBrowsingEnabled = checked) } }
                )
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Notifications", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (hasNotificationPermission) {
                        "Permission granted — foreground progress notifications enabled."
                    } else {
                        "Permission required on Android 13+ for live download progress notifications."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasNotificationPermission) VelocityColors.Success else VelocityColors.Warning
                )
                if (!hasNotificationPermission) {
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onRequestNotificationPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                    ) {
                        Text("Grant Permission", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = if (dualBoostStatus.isDualActive) VelocityColors.Success.copy(alpha = 0.55f) else VelocityColors.ElectricBlue.copy(alpha = 0.35f)
            ) {
                Text("Dual-Network Boost (Wi-Fi + 5G)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = dualBoostStatus.note,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (dualBoostStatus.isDualActive) VelocityColors.Success else VelocityColors.ElectricBlueLight
                )
                SettingToggleRow(
                    title = "Enable Bonded Boost",
                    subtitle = "Use Wi-Fi and Mobile Data simultaneously for one file",
                    checked = settings.dualNetworkBoost,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(dualNetworkBoost = checked) } }
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Mobile Data Cap", fontSize = 13.sp, color = VelocityColors.TextPrimary)
                    Text("${settings.boostMobileCapMb} MB", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VelocityColors.ElectricBlueLight)
                }
                Slider(
                    value = settings.boostMobileCapMb.toFloat(),
                    onValueChange = { value ->
                        val snapped = ((value.toInt() / 50) * 50).coerceIn(50, 5_000)
                        onUpdateSettings { it.copy(boostMobileCapMb = snapped) }
                    },
                    valueRange = 50f..5_000f,
                    colors = SliderDefaults.colors(
                        thumbColor = VelocityColors.ElectricBlue,
                        activeTrackColor = VelocityColors.ElectricBlue
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Used: ${com.velocityx.app.core.util.FormatUtils.formatBytes(dualBoostStatus.cellularBytesUsed)}",
                        fontSize = 11.sp,
                        color = VelocityColors.TextMuted
                    )
                    Button(
                        onClick = onResetBoostUsage,
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated)
                    ) {
                        Text("Reset Usage", fontSize = 11.sp, color = VelocityColors.TextPrimary)
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = if (webCockpitUrl != null) VelocityColors.Success.copy(alpha = 0.55f) else VelocityColors.ElectricBlue.copy(alpha = 0.35f)
            ) {
                Text("PC / Laptop Web Cockpit & Sync Drop", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (webCockpitUrl != null) {
                        "LIVE on Wi-Fi: $webCockpitUrl"
                    } else {
                        "Open a live dark-mode Velocity X dashboard on any laptop/phone browser on your Wi-Fi to send links or drop files straight into Velocity X."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (webCockpitUrl != null) VelocityColors.Success else VelocityColors.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onToggleWebCockpit,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (webCockpitUrl != null) VelocityColors.Danger else VelocityColors.ElectricBlue
                        )
                    ) {
                        Text(
                            text = if (webCockpitUrl != null) "Stop Cockpit" else "Start Cockpit",
                            fontSize = 12.sp,
                            color = if (webCockpitUrl != null) Color.White else Color(0xFF031326),
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (webCockpitUrl != null) {
                        Button(
                            onClick = { onCopyWebCockpitUrl(webCockpitUrl) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated)
                        ) {
                            Text("Copy URL", fontSize = 12.sp, color = VelocityColors.TextPrimary)
                        }
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Night-Owl Autopilot & Auto-Folders", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                SettingToggleRow(
                    title = "Smart Auto-Folders",
                    subtitle = "Auto-sort into Velocity X/{Videos,Apps,Archives,Docs}/",
                    checked = settings.autoSortFolders,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(autoSortFolders = checked) } }
                )
                SettingToggleRow(
                    title = "Night-Owl Off-Peak Scheduler",
                    subtitle = "Auto-resume queue between ${settings.nightOwlStartHour}:00 and ${settings.nightOwlEndHour}:00",
                    checked = settings.nightOwlEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(nightOwlEnabled = checked) } }
                )
                if (settings.nightOwlLastReport.isNotBlank()) {
                    Text(
                        text = settings.nightOwlLastReport,
                        fontSize = 11.sp,
                        color = VelocityColors.ElectricBlueLight
                    )
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Backup & Restore", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Export or restore all Velocity X settings, ad-block allowlist, and download history as a single JSON file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VelocityColors.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onExportBackup,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                    ) {
                        Text("Export JSON", fontSize = 12.sp, color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onImportBackup,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated)
                    ) {
                        Text("Restore JSON", fontSize = 12.sp, color = VelocityColors.TextPrimary)
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Storage & Privacy", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Save location: $downloadPath",
                    style = MaterialTheme.typography.bodySmall,
                    color = VelocityColors.TextSecondary
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onClearCompletedHistory,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated)
                    ) {
                        Text("Clear Done", fontSize = 12.sp, color = VelocityColors.TextPrimary)
                    }
                    Button(
                        onClick = onClearBrowserHistory,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated)
                    ) {
                        Text("Clear Browser", fontSize = 12.sp, color = VelocityColors.TextPrimary)
                    }
                }
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("About Velocity X", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) • Created by KARTHIK • Up to 64 parallel HTTP/1.1 TCP streams, 4 MB socket buffers, 512 KB chunk / 1 MB merge I/O, auto clipboard detection & batch queue.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VelocityColors.TextMuted
                )
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = VelocityColors.TextPrimary)
            Text(subtitle, fontSize = 11.sp, color = VelocityColors.TextMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF031326),
                checkedTrackColor = VelocityColors.ElectricBlue
            )
        )
    }
}
