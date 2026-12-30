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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.core.model.BottleneckKind
import com.velocityx.app.core.model.DiagnosticsSnapshot
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.SpeedSample
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.components.GlassCard
import com.velocityx.app.ui.components.SpeedSparkline
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun AnalyticsScreen(
    downloads: List<DownloadItem>,
    speedHistory: List<SpeedSample>,
    network: NetworkSnapshot,
    diagnostics: DiagnosticsSnapshot,
    peakSpeedBps: Long,
    domainProfiles: List<com.velocityx.app.core.engine.DomainSpeedProfile> = emptyList(),
    onClearDomainProfiles: () -> Unit = {},
    onOpenSpeedRace: () -> Unit = {}
) {
    val activeDownloads = downloads.filter { it.status.isActive }
    val completedDownloads = downloads.filter { it.status == DownloadStatus.COMPLETED }
    val failedDownloads = downloads.filter { it.status == DownloadStatus.FAILED }

    val currentSpeed = activeDownloads.sumOf { it.currentSpeedBps }
    val activeConnections = activeDownloads.sumOf { it.activeConnections }
    val totalDownloadedBytes = downloads.sumOf { it.downloadedBytes }
    val avgSpeed = if (speedHistory.isNotEmpty()) {
        val nonZero = speedHistory.map { it.speedBps }.filter { it > 0L }
        if (nonZero.isNotEmpty()) nonZero.average().toLong() else 0L
    } else {
        completedDownloads.map { it.averageSpeedBps }.filter { it > 0L }.average().toLong().coerceAtLeast(0L)
    }
    val remainingBytes = activeDownloads.filter { it.totalBytes > 0L }
        .sumOf { (it.totalBytes - it.downloadedBytes).coerceAtLeast(0L) }
    val etaSeconds = if (currentSpeed > 0L && remainingBytes > 0L) remainingBytes / currentSpeed else -1L

    val bottleneckColor = when (diagnostics.bottleneck) {
        BottleneckKind.NONE -> VelocityColors.TextSecondary
        BottleneckKind.INTERNET -> VelocityColors.ElectricBlueLight
        BottleneckKind.REMOTE_SERVER -> VelocityColors.Warning
        BottleneckKind.CONNECTION_MGMT -> VelocityColors.Danger
        BottleneckKind.STORAGE -> VelocityColors.Danger
        BottleneckKind.OS_RESTRICTION -> VelocityColors.Warning
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Text("Analytics & Diagnostics", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "Real measured telemetry • Never simulated",
                style = MaterialTheme.typography.bodySmall,
                color = VelocityColors.TextSecondary
            )
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.35f)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("CURRENT SPEED", fontSize = 10.sp, letterSpacing = 0.8.sp, color = VelocityColors.TextMuted, fontWeight = FontWeight.Bold)
                        Text(FormatUtils.formatSpeed(currentSpeed), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = VelocityColors.ElectricBlueLight)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("ACTIVE STREAMS", fontSize = 10.sp, letterSpacing = 0.8.sp, color = VelocityColors.TextMuted, fontWeight = FontWeight.Bold)
                        Text("$activeConnections", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = VelocityColors.TextPrimary)
                    }
                }
                Spacer(Modifier.height(12.dp))
                SpeedSparkline(
                    samples = speedHistory,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                )
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("AVERAGE", FormatUtils.formatSpeed(avgSpeed), VelocityColors.TextPrimary, Modifier.weight(1f))
                StatCard("PEAK", FormatUtils.formatSpeed(peakSpeedBps), VelocityColors.ElectricBlueLight, Modifier.weight(1f))
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("TOTAL DATA", FormatUtils.formatBytes(totalDownloadedBytes), VelocityColors.Success, Modifier.weight(1f))
                StatCard("EST. REMAINING", FormatUtils.formatEta(etaSeconds), VelocityColors.Warning, Modifier.weight(1f))
            }
        }

        // Phase 2: Internal Performance Diagnostics & Bottleneck Classifier
        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = bottleneckColor.copy(alpha = 0.45f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Performance Diagnostics", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = diagnostics.bottleneck.label.uppercase(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = bottleneckColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(bottleneckColor.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(diagnostics.bottleneckReason, fontSize = 11.sp, color = VelocityColors.TextSecondary)
                Spacer(Modifier.height(10.dp))
                InfoRow("Network Throughput", FormatUtils.formatSpeed(diagnostics.networkThroughputBps))
                InfoRow("Engine Throughput", FormatUtils.formatSpeed(diagnostics.engineThroughputBps))
                InfoRow("Disk-Write Throughput", FormatUtils.formatSpeed(diagnostics.diskWriteThroughputBps))
                InfoRow("Active Connections / Chunks", "${diagnostics.activeConnections} / ${diagnostics.activeChunks}")
                InfoRow("Connection Efficiency", "${diagnostics.connectionEfficiencyPercent}%")
                InfoRow("Average Chunk Speed", FormatUtils.formatSpeed(diagnostics.averageChunkSpeedBps))
                InfoRow("Failed Requests / Retries", "${diagnostics.failedRequests} / ${diagnostics.retryCount}")
                InfoRow(
                    "Heap Memory Usage",
                    "${FormatUtils.formatBytes(diagnostics.heapUsedBytes)} / ${FormatUtils.formatBytes(diagnostics.heapMaxBytes)}"
                )
                InfoRow("Process CPU Time", "${diagnostics.cpuTimeMs} ms")
            }
        }

        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("Environment", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                InfoRow("Network Type", "${network.displayLabel}${if (network.isMetered) " (Metered)" else ""}")
                InfoRow("Connection", if (network.isConnected) "Online" else "Offline")
                InfoRow("Battery", "${network.batteryPercent}%${if (network.isCharging) " • Charging" else ""}")
                InfoRow("Power Saver", if (network.isPowerSaveMode) "Active (throttling enabled)" else "Off")
                InfoRow("Completed / Failed", "${completedDownloads.size} completed • ${failedDownloads.size} failed")
            }
        }

        item {
            Text("Transfer History Stats", style = MaterialTheme.typography.titleMedium)
        }

        if (completedDownloads.isEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Complete a download to view per-file throughput statistics.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                }
            }
        } else {
            items(completedDownloads.take(15), key = { it.id }) { item ->
                GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.fileName,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VelocityColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${FormatUtils.formatBytes(item.totalBytes)} • ${item.chunks.size} chunk(s) • ${item.mode.displayName}",
                                fontSize = 11.sp,
                                color = VelocityColors.TextMuted
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = FormatUtils.formatSpeed(item.averageSpeedBps),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = VelocityColors.Success
                            )
                            Text(
                                text = "Peak ${FormatUtils.formatSpeed(item.peakSpeedBps)}",
                                fontSize = 10.sp,
                                color = VelocityColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }

        if (domainProfiles.isNotEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Domain Speed Memory", style = MaterialTheme.typography.titleMedium)
                        androidx.compose.material3.TextButton(onClick = onClearDomainProfiles) {
                            Text("Clear", fontSize = 11.sp, color = VelocityColors.ElectricBlueLight)
                        }
                    }
                    Text(
                        text = "Learned sweet-spot stream count per host (auto-applied on repeat downloads).",
                        fontSize = 11.sp,
                        color = VelocityColors.TextMuted
                    )
                    Spacer(Modifier.height(8.dp))
                    domainProfiles.take(6).forEach { profile ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = profile.host,
                                fontSize = 12.sp,
                                color = VelocityColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${profile.optimalConnections} streams • ${FormatUtils.formatSpeed(profile.bestSpeedBps)}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = VelocityColors.ElectricBlueLight
                            )
                        }
                    }
                }
            }
        }

        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.35f)
            ) {
                Text("Speed Race Arena", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Race 1 vs 8 vs 32 vs 64 real HTTP/1.1 TCP streams against any direct URL to see your true speedup multiplier.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VelocityColors.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.Button(
                    onClick = onOpenSpeedRace,
                    modifier = Modifier.fillMaxWidth(),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    Text(
                        text = "Launch Speed Race",
                        color = androidx.compose.ui.graphics.Color(0xFF031326),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun StatCard(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier, cornerRadius = 14.dp) {
        Text(label, fontSize = 10.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.Bold, color = VelocityColors.TextMuted)
        Spacer(Modifier.height(4.dp))
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, color = VelocityColors.TextSecondary)
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = VelocityColors.TextPrimary)
    }
}
