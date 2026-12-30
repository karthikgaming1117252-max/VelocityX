package com.velocityx.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.core.model.AppSettings
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.SpeedSample
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.components.ArcProgressGauge
import com.velocityx.app.ui.components.ChunkMapVisualizer
import com.velocityx.app.ui.components.GlassCard
import com.velocityx.app.ui.components.ModeSelectorRow
import com.velocityx.app.ui.components.SpeedSparkline
import com.velocityx.app.ui.components.StatusBadge
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun HomeScreen(
    downloads: List<DownloadItem>,
    speedHistory: List<SpeedSample>,
    network: NetworkSnapshot,
    settings: AppSettings,
    peakSpeedBps: Long,
    onAddClick: () -> Unit,
    onSelectMode: (EngineMode) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenBatch: () -> Unit = {},
    detectedClipboardUrl: String? = null,
    onDownloadClipboardUrl: (String) -> Unit = {},
    onDismissClipboardUrl: () -> Unit = {},
    onShowAbout: () -> Unit = {}
) {
    val activeDownloads = downloads.filter { it.status.isActive }
    val queuedCount = downloads.count { it.status == DownloadStatus.QUEUED }
    val completedCount = downloads.count { it.status == DownloadStatus.COMPLETED }
    val currentSpeedBps = activeDownloads.sumOf { it.currentSpeedBps }
    val activeConnections = activeDownloads.sumOf { it.activeConnections }
    val totalKnown = activeDownloads.filter { it.totalBytes > 0L }
    val aggregateProgress = if (totalKnown.isNotEmpty()) {
        val total = totalKnown.sumOf { it.totalBytes }.coerceAtLeast(1L)
        val done = totalKnown.sumOf { it.downloadedBytes }
        (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    } else 0f

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "VELOCITY",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.6.sp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "X",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            color = VelocityColors.ElectricBlue
                        )
                    }
                    Text(
                        text = "Adaptive Multi-Connection Engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // About & Credits (i) icon
                    IconButton(
                        onClick = onShowAbout,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(VelocityColors.SurfaceElevated)
                    ) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Rounded.Info,
                            contentDescription = "About & Credits",
                            tint = VelocityColors.ElectricBlueLight,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    // Batch Multi-URL shortcut
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(VelocityColors.ElectricBlueDim)
                            .clickable { onOpenBatch() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Batch",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = VelocityColors.ElectricBlueLight
                        )
                    }

                    // Live network & battery pill
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(VelocityColors.SurfaceElevated)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (network.isConnected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = if (network.isConnected) VelocityColors.Success else VelocityColors.Danger,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = network.displayLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = VelocityColors.TextPrimary
                        )
                        if (network.isCharging) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.BatteryChargingFull,
                                contentDescription = null,
                                tint = VelocityColors.ElectricBlueLight,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        if (!detectedClipboardUrl.isNullOrBlank()) {
            item {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.55f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Copied Link Detected",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = VelocityColors.ElectricBlueLight
                            )
                            Text(
                                text = detectedClipboardUrl,
                                fontSize = 11.sp,
                                color = VelocityColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = { onDownloadClipboardUrl(detectedClipboardUrl) },
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                        ) {
                            Text("TURBO", color = Color(0xFF031326), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "✕",
                            fontSize = 14.sp,
                            color = VelocityColors.TextMuted,
                            modifier = Modifier
                                .clickable { onDismissClipboardUrl() }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // Hero live throughput card
        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.35f),
                backgroundColor = VelocityColors.Surface
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(VelocityColors.GlassHighlight, Color.Transparent),
                                radius = 520f
                            )
                        )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(
                            modifier = Modifier.size(116.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            ArcProgressGauge(
                                progress = if (activeDownloads.isNotEmpty()) aggregateProgress else 0f,
                                modifier = Modifier.fillMaxSize(),
                                strokeWidth = 9.dp
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = if (activeDownloads.isNotEmpty()) "${(aggregateProgress * 100).toInt()}%" else "IDLE",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = VelocityColors.TextPrimary
                                )
                                Text(
                                    text = "$activeConnections conn",
                                    fontSize = 10.sp,
                                    color = VelocityColors.ElectricBlueLight
                                )
                            }
                        }

                        Spacer(Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "LIVE THROUGHPUT",
                                fontSize = 10.sp,
                                letterSpacing = 1.sp,
                                fontWeight = FontWeight.Bold,
                                color = VelocityColors.TextMuted
                            )
                            Text(
                                text = FormatUtils.formatSpeed(currentSpeedBps),
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = VelocityColors.TextPrimary
                            )
                            Spacer(Modifier.height(6.dp))
                            SpeedSparkline(
                                samples = speedHistory.takeLast(40),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Peak: ${FormatUtils.formatSpeed(peakSpeedBps)}",
                                fontSize = 11.sp,
                                color = VelocityColors.TextSecondary
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Button(
                    onClick = onAddClick,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = Color(0xFF031326))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Add Download URL",
                        color = Color(0xFF031326),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Turbo engine mode selector
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = VelocityColors.ElectricBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Intelligent Turbo Mode", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = "Up to ${settings.defaultMode.maxCap} streams",
                        fontSize = 11.sp,
                        color = VelocityColors.ElectricBlueLight
                    )
                }
                Spacer(Modifier.height(10.dp))
                ModeSelectorRow(selected = settings.defaultMode, onSelect = onSelectMode)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = settings.defaultMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = VelocityColors.TextSecondary
                )
            }
        }

        // Quick metric tiles
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile("ACTIVE", activeDownloads.size.toString(), VelocityColors.ElectricBlueLight, Modifier.weight(1f))
                MetricTile("QUEUED", queuedCount.toString(), VelocityColors.Warning, Modifier.weight(1f))
                MetricTile("DONE", completedCount.toString(), VelocityColors.Success, Modifier.weight(1f))
            }
        }

        // Active downloads preview
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Active Transfers", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "View all",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = VelocityColors.ElectricBlueLight,
                    modifier = Modifier.clickable { onOpenDownloads() }
                )
            }
        }

        if (activeDownloads.isEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No active transfers",
                        style = MaterialTheme.typography.titleMedium,
                        color = VelocityColors.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Paste an HTTP/HTTPS URL, share a link from another app, or browse to a file inside the built-in browser.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                }
            }
        } else {
            items(activeDownloads.take(4), key = { it.id }) { item ->
                CompactActiveDownloadCard(item = item, onPause = onPause, onResume = onResume)
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun MetricTile(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier, cornerRadius = 14.dp) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = VelocityColors.TextMuted
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = accent
        )
    }
}

@Composable
private fun CompactActiveDownloadCard(
    item: DownloadItem,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusBadge(item.status)
                    Text(
                        text = FormatUtils.formatSpeed(item.currentSpeedBps),
                        fontSize = 11.sp,
                        color = VelocityColors.ElectricBlueLight,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "ETA ${FormatUtils.formatEta(item.etaSeconds)}",
                        fontSize = 11.sp,
                        color = VelocityColors.TextSecondary
                    )
                }
            }
            IconButton(
                onClick = { if (item.status.isActive) onPause(item.id) else onResume(item.id) },
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(VelocityColors.SurfaceElevated)
            ) {
                Icon(
                    imageVector = if (item.status.isActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (item.status.isActive) "Pause" else "Resume",
                    tint = VelocityColors.ElectricBlueLight,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (item.chunks.size > 1) {
            ChunkMapVisualizer(chunks = item.chunks)
        } else {
            LinearProgressIndicator(
                progress = { item.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = VelocityColors.ElectricBlue,
                trackColor = VelocityColors.SurfaceElevated
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}",
                fontSize = 11.sp,
                color = VelocityColors.TextSecondary
            )
            Text(
                text = "${item.activeConnections}/${item.targetConnections} streams • ${item.mode.displayName}",
                fontSize = 11.sp,
                color = VelocityColors.TextMuted
            )
        }
    }
}
