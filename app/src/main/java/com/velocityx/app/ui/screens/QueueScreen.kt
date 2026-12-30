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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.velocityx.app.core.model.AppSettings
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadPriority
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.components.GlassCard
import com.velocityx.app.ui.components.StatusBadge
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun QueueScreen(
    downloads: List<DownloadItem>,
    queuePaused: Boolean,
    settings: AppSettings,
    network: NetworkSnapshot,
    canStartOnNetwork: Boolean,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onSetPriority: (String, DownloadPriority) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit
) {
    val queuedAndActive = downloads
        .filter { it.status.isActive || it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PAUSED }
        .sortedWith(
            compareByDescending<DownloadItem> { it.status.isActive }
                .thenByDescending { it.priority.weight }
                .thenBy { it.queueOrder }
        )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Queue", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "Max ${settings.maxConcurrentDownloads} concurrent • Priority ordered",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                }
                Button(
                    onClick = if (queuePaused) onResumeAll else onPauseAll,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (queuePaused) VelocityColors.ElectricBlue else VelocityColors.SurfaceElevated
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = if (queuePaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        tint = if (queuePaused) Color(0xFF031326) else VelocityColors.TextPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (queuePaused) "Resume" else "Pause All",
                        color = if (queuePaused) Color(0xFF031326) else VelocityColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (!canStartOnNetwork) {
            item {
                GlassCard(borderColor = VelocityColors.Warning.copy(alpha = 0.5f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = VelocityColors.Warning)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (!network.isConnected) {
                                "Offline — downloads will auto-resume when network returns."
                            } else {
                                "Wi-Fi only mode is enabled — waiting for Wi-Fi connection."
                            },
                            fontSize = 12.sp,
                            color = VelocityColors.Warning
                        )
                    }
                }
            }
        }

        if (queuedAndActive.isEmpty()) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Queue is empty", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Active, queued, and paused downloads appear here for priority control.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VelocityColors.TextSecondary
                    )
                }
            }
        } else {
            items(queuedAndActive, key = { it.id }) { item ->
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
                            Spacer(Modifier.height(4.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusBadge(item.status)
                                Text(
                                    text = "${item.priority.label} priority",
                                    fontSize = 11.sp,
                                    color = when (item.priority) {
                                        DownloadPriority.HIGH -> VelocityColors.ElectricBlueLight
                                        DownloadPriority.NORMAL -> VelocityColors.TextSecondary
                                        DownloadPriority.LOW -> VelocityColors.TextMuted
                                    }
                                )
                                Text(
                                    text = FormatUtils.formatBytes(item.totalBytes),
                                    fontSize = 11.sp,
                                    color = VelocityColors.TextMuted
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val next = when (item.priority) {
                                        DownloadPriority.LOW -> DownloadPriority.NORMAL
                                        DownloadPriority.NORMAL -> DownloadPriority.HIGH
                                        DownloadPriority.HIGH -> DownloadPriority.HIGH
                                    }
                                    onSetPriority(item.id, next)
                                },
                                enabled = item.priority != DownloadPriority.HIGH
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowUpward,
                                    contentDescription = "Raise Priority",
                                    tint = if (item.priority != DownloadPriority.HIGH) VelocityColors.ElectricBlueLight else VelocityColors.TextMuted
                                )
                            }
                            IconButton(
                                onClick = {
                                    val next = when (item.priority) {
                                        DownloadPriority.HIGH -> DownloadPriority.NORMAL
                                        DownloadPriority.NORMAL -> DownloadPriority.LOW
                                        DownloadPriority.LOW -> DownloadPriority.LOW
                                    }
                                    onSetPriority(item.id, next)
                                },
                                enabled = item.priority != DownloadPriority.LOW
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowDownward,
                                    contentDescription = "Lower Priority",
                                    tint = if (item.priority != DownloadPriority.LOW) VelocityColors.TextSecondary else VelocityColors.TextMuted
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(VelocityColors.SurfaceElevated)
                                    .clickable {
                                        if (item.status.isActive || item.status == DownloadStatus.QUEUED) onPause(item.id)
                                        else onResume(item.id)
                                    }
                                    .padding(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (item.status.isActive || item.status == DownloadStatus.QUEUED)
                                        Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "Toggle",
                                    tint = VelocityColors.ElectricBlueLight,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
