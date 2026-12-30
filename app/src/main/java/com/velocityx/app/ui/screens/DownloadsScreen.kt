package com.velocityx.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.components.ChunkMapVisualizer
import com.velocityx.app.ui.components.GlassCard
import com.velocityx.app.ui.components.StatusBadge
import com.velocityx.app.ui.theme.VelocityColors

enum class DownloadFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    PAUSED("Paused"),
    COMPLETED("Done"),
    FAILED("Failed"),
    HISTORY("History")
}

@Composable
fun DownloadsScreen(
    downloads: List<DownloadItem>,
    onAddClick: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onSwapLink: (String, String) -> Unit = { _, _ -> },
    onShareQr: (DownloadItem) -> Unit = {},
    onInspectFile: (DownloadItem) -> Unit = {},
    onOpenFile: (DownloadItem) -> Unit,
    onWatch: (DownloadItem) -> Unit = {},
    onDelete: (String, Boolean) -> Unit
) {
    var selectedFilter by remember { mutableStateOf(DownloadFilter.ALL) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var swapLinkTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var deleteTarget by remember { mutableStateOf<DownloadItem?>(null) }

    val filtered = remember(downloads, selectedFilter) {
        when (selectedFilter) {
            DownloadFilter.ALL -> downloads
            DownloadFilter.ACTIVE -> downloads.filter { it.status.isActive || it.status == DownloadStatus.QUEUED }
            DownloadFilter.PAUSED -> downloads.filter { it.status == DownloadStatus.PAUSED }
            DownloadFilter.COMPLETED -> downloads.filter { it.status == DownloadStatus.COMPLETED }
            DownloadFilter.FAILED -> downloads.filter { it.status == DownloadStatus.FAILED }
            DownloadFilter.HISTORY -> downloads.filter { it.status.isTerminal || it.status == DownloadStatus.FAILED }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Downloads", style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = "${downloads.size} total • ${downloads.count { it.status.isActive }} active",
                    style = MaterialTheme.typography.bodySmall,
                    color = VelocityColors.TextSecondary
                )
            }
            IconButton(
                onClick = onAddClick,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(VelocityColors.ElectricBlue)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add URL", tint = Color(0xFF031326))
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DownloadFilter.entries.forEach { filter ->
                val active = filter == selectedFilter
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (active) VelocityColors.ElectricBlueDim else VelocityColors.SurfaceElevated)
                        .clickable { selectedFilter = filter }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = filter.label,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) VelocityColors.ElectricBlueLight else VelocityColors.TextSecondary
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Spacer(Modifier.height(4.dp)) }

            if (filtered.isEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text("No downloads in this view", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Tap + to add a URL or use the share sheet from any browser.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VelocityColors.TextSecondary
                        )
                    }
                }
            } else {
                items(filtered, key = { it.id }) { item ->
                    DownloadDetailCard(
                        item = item,
                        expanded = expandedId == item.id,
                        onToggleExpand = { expandedId = if (expandedId == item.id) null else item.id },
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                        onRename = { renameTarget = item },
                        onSwapLink = { swapLinkTarget = item },
                        onShareQr = { onShareQr(item) },
                        onInspect = { onInspectFile(item) },
                        onOpen = { onOpenFile(item) },
                        onWatch = { onWatch(item) },
                        onDelete = { deleteTarget = item }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    // Swap Expired Link dialog
    swapLinkTarget?.let { target ->
        var newUrl by remember(target.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { swapLinkTarget = null },
            containerColor = VelocityColors.Surface,
            title = { Text("Swap Expired Link", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Paste a fresh HTTP/HTTPS link for \"${target.fileName}\" to resume from existing progress without losing downloaded data.",
                        fontSize = 12.sp,
                        color = VelocityColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = newUrl,
                        onValueChange = { newUrl = it },
                        label = { Text("New download URL") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = VelocityColors.ElectricBlue,
                            unfocusedBorderColor = VelocityColors.GlassBorder,
                            focusedTextColor = VelocityColors.TextPrimary,
                            unfocusedTextColor = VelocityColors.TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newUrl.isNotBlank()) {
                            onSwapLink(target.id, newUrl.trim())
                            swapLinkTarget = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    Text("Swap & Resume", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { swapLinkTarget = null }) {
                    Text("Cancel", color = VelocityColors.TextSecondary)
                }
            }
        )
    }

    // Rename dialog
    renameTarget?.let { target ->
        var newName by remember(target.id) { mutableStateOf(target.fileName) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = VelocityColors.Surface,
            title = { Text("Rename File", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New filename") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = VelocityColors.ElectricBlue,
                        unfocusedBorderColor = VelocityColors.GlassBorder,
                        focusedTextColor = VelocityColors.TextPrimary,
                        unfocusedTextColor = VelocityColors.TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRename(target.id, newName)
                        renameTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    Text("Rename", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = VelocityColors.TextSecondary)
                }
            }
        )
    }

    // Delete confirmation dialog
    deleteTarget?.let { target ->
        var deleteFromDisk by remember(target.id) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = VelocityColors.Surface,
            title = { Text("Delete Download?", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    Text(
                        text = target.fileName,
                        color = VelocityColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { deleteFromDisk = !deleteFromDisk }
                    ) {
                        Checkbox(
                            checked = deleteFromDisk,
                            onCheckedChange = { deleteFromDisk = it },
                            colors = CheckboxDefaults.colors(checkedColor = VelocityColors.Danger)
                        )
                        Text("Also delete file from device storage", fontSize = 13.sp, color = VelocityColors.TextSecondary)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(target.id, deleteFromDisk)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.Danger)
                ) {
                    Text("Delete", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel", color = VelocityColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun DownloadDetailCard(
    item: DownloadItem,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onRename: () -> Unit,
    onSwapLink: () -> Unit = {},
    onShareQr: () -> Unit = {},
    onInspect: () -> Unit = {},
    onOpen: () -> Unit,
    onWatch: () -> Unit,
    onDelete: () -> Unit
) {
    GlassCard(modifier = Modifier.fillMaxWidth().clickable { onToggleExpand() }) {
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
                        text = item.mode.displayName,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VelocityColors.TextMuted
                    )
                    if (item.acceptsRanges) {
                        Text(
                            text = "RANGE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = VelocityColors.ElectricBlueLight
                        )
                    }
                    if (item.sha256Verified == true) {
                        Icon(
                            Icons.Rounded.VerifiedUser,
                            contentDescription = "SHA-256 Verified",
                            tint = VelocityColors.Success,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            if (item.status == DownloadStatus.COMPLETED) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = VelocityColors.Success)
            } else {
                Text(
                    text = if (item.totalBytes > 0L) "${(item.progress * 100).toInt()}%" else "--",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = VelocityColors.ElectricBlueLight
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (item.chunks.size > 1) {
            ChunkMapVisualizer(chunks = item.chunks)
        } else {
            LinearProgressIndicator(
                progress = { if (item.status == DownloadStatus.COMPLETED) 1f else item.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = when (item.status) {
                    DownloadStatus.COMPLETED -> VelocityColors.Success
                    DownloadStatus.FAILED -> VelocityColors.Danger
                    else -> VelocityColors.ElectricBlue
                },
                trackColor = VelocityColors.SurfaceElevated
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "${FormatUtils.formatBytes(item.downloadedBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}",
                fontSize = 11.sp,
                color = VelocityColors.TextSecondary
            )
            if (item.status.isActive) {
                Text(
                    text = "${FormatUtils.formatSpeed(item.currentSpeedBps)} • ${item.activeConnections} conn • ETA ${FormatUtils.formatEta(item.etaSeconds)}",
                    fontSize = 11.sp,
                    color = VelocityColors.ElectricBlueLight
                )
            } else if (item.averageSpeedBps > 0L) {
                Text(
                    text = "Avg ${FormatUtils.formatSpeed(item.averageSpeedBps)}",
                    fontSize = 11.sp,
                    color = VelocityColors.TextMuted
                )
            }
        }

        if (!item.errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = item.errorMessage,
                fontSize = 11.sp,
                color = VelocityColors.Danger,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } else if (!item.fallbackReason.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = item.fallbackReason,
                fontSize = 11.sp,
                color = VelocityColors.Warning,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(8.dp))

        // Action row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when {
                item.status.isActive || item.status == DownloadStatus.QUEUED -> {
                    ActionPill(Icons.Rounded.Pause, "Pause", onPause)
                    if (com.velocityx.app.core.security.SecurityUtils.isPlayableMedia(item.fileName, item.mimeType)) {
                        ActionPill(Icons.Rounded.PlayArrow, "Watch", onWatch, VelocityColors.ElectricBlueLight)
                    } else {
                        ActionPill(Icons.Rounded.Cancel, "Cancel", onCancel, VelocityColors.Warning)
                    }
                }
                item.status == DownloadStatus.PAUSED -> {
                    ActionPill(Icons.Rounded.PlayArrow, "Resume", onResume, VelocityColors.ElectricBlueLight)
                    ActionPill(Icons.Rounded.Refresh, "Link", onSwapLink, VelocityColors.Warning)
                    if (com.velocityx.app.core.security.SecurityUtils.isPlayableMedia(item.fileName, item.mimeType)) {
                        ActionPill(Icons.Rounded.PlayArrow, "Watch", onWatch, VelocityColors.Success)
                    } else {
                        ActionPill(Icons.Rounded.Cancel, "Cancel", onCancel, VelocityColors.Warning)
                    }
                }
                item.status == DownloadStatus.FAILED || item.status == DownloadStatus.CANCELED -> {
                    ActionPill(Icons.Rounded.Refresh, "Retry", onRetry, VelocityColors.ElectricBlueLight)
                    ActionPill(Icons.Rounded.Refresh, "Swap Link", onSwapLink, VelocityColors.Warning)
                }
                item.status == DownloadStatus.COMPLETED -> {
                    if (com.velocityx.app.core.security.SecurityUtils.isPlayableMedia(item.fileName, item.mimeType)) {
                        ActionPill(Icons.Rounded.PlayArrow, "Watch", onWatch, VelocityColors.ElectricBlueLight)
                    }
                    ActionPill(Icons.Rounded.FolderOpen, "Open", onOpen, VelocityColors.Success)
                    ActionPill(Icons.Rounded.Refresh, "QR", onShareQr, VelocityColors.ElectricBlueLight)
                    ActionPill(Icons.Rounded.Refresh, "Check", onInspect, VelocityColors.Warning)
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onRename, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Edit, contentDescription = "Rename", tint = VelocityColors.TextSecondary, modifier = Modifier.size(17.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = VelocityColors.Danger.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    text = "Chunks: ${item.chunks.size} (${item.chunks.count { it.status.name == "COMPLETED" }} complete)",
                    fontSize = 11.sp,
                    color = VelocityColors.TextSecondary
                )
                Text(
                    text = "Peak Speed: ${FormatUtils.formatSpeed(item.peakSpeedBps)}",
                    fontSize = 11.sp,
                    color = VelocityColors.TextSecondary
                )
                if (!item.actualSha256.isNullOrBlank()) {
                    Text(
                        text = "SHA-256: ${item.actualSha256.take(24)}… (${if (item.sha256Verified == true) "verified" else "mismatch"})",
                        fontSize = 11.sp,
                        color = if (item.sha256Verified == true) VelocityColors.Success else VelocityColors.Danger
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = VelocityColors.TextPrimary
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(VelocityColors.SurfaceElevated)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}
