package com.velocityx.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import com.velocityx.app.core.security.SecurityUtils
import com.velocityx.app.core.telegram.TelegramBotConfig
import com.velocityx.app.core.telegram.TelegramInboxItem
import com.velocityx.app.core.telegram.TelegramItemKind
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.components.GlassCard
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun BotInboxScreen(
    config: TelegramBotConfig,
    items: List<TelegramInboxItem>,
    isSyncing: Boolean,
    statusMessage: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onConnectBridge: () -> Unit = {},
    onCheckBridgePair: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onClearInbox: () -> Unit,
    onDownloadItem: (TelegramInboxItem) -> Unit,
    onWatchItem: (TelegramInboxItem) -> Unit = {},
    onDismissItem: (String) -> Unit
) {
    val canSync = config.isBridgeLinked || (!config.isBridgeConfigured && config.botToken.isNotBlank())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VelocityColors.NavBackground)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = VelocityColors.TextPrimary)
                }
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Send,
                            contentDescription = null,
                            tint = VelocityColors.ElectricBlueLight,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Velocity X Bot", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = when {
                            config.isBridgeLinked -> "Connected as ${config.linkedUsername.ifBlank { config.linkedFirstName }}"
                            config.isBridgeConfigured -> "Tap Connect Telegram to pair"
                            config.botToken.isNotBlank() -> "Personal Bot Token mode"
                            else -> "Not connected"
                        },
                        fontSize = 11.sp,
                        color = if (config.isBridgeLinked) VelocityColors.Success else VelocityColors.TextSecondary
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = VelocityColors.ElectricBlueLight
                    )
                    Spacer(Modifier.width(12.dp))
                } else if (canSync) {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "Refresh",
                            tint = VelocityColors.ElectricBlueLight
                        )
                    }
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Bot Settings", tint = VelocityColors.TextSecondary)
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

            if (config.isBridgeConfigured && !config.isBridgeLinked) {
                // One-tap Cloud Bridge pairing (no Gmail, no Drive, no token typing!)
                item {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.5f)
                    ) {
                        Text("Link Your Telegram Account", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "One-tap connection — no Gmail or Google Drive needed. " +
                                "Tap Connect Telegram, press Start in the bot, then forward any file or link to download at full TURBO speed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VelocityColors.TextSecondary
                        )
                        if (!statusMessage.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(statusMessage, fontSize = 11.sp, color = VelocityColors.ElectricBlueLight)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = onConnectBridge,
                                enabled = !isSyncing,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.Send, contentDescription = null, tint = Color(0xFF031326), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Connect Telegram", color = Color(0xFF031326), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            if (config.deviceToken.isNotBlank()) {
                                Button(
                                    onClick = onCheckBridgePair,
                                    enabled = !isSyncing,
                                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("I Pressed Start", color = VelocityColors.TextPrimary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            } else if (!config.isConfigured) {
                item {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.4f)
                    ) {
                        Text("Connect Telegram", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Link your Telegram account once to send files or links to the Velocity X bot and watch or download them at full speed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VelocityColors.TextSecondary
                        )
                        if (!statusMessage.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(statusMessage, fontSize = 11.sp, color = VelocityColors.ElectricBlueLight)
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onOpenSettings,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Connect in Settings", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                if (config.isBridgeLinked) {
                    item {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            borderColor = VelocityColors.Success.copy(alpha = 0.35f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = VelocityColors.Success, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Linked to ${config.linkedUsername.ifBlank { config.linkedFirstName }} — forward files or links to the bot!",
                                    fontSize = 12.sp,
                                    color = VelocityColors.TextPrimary
                                )
                            }
                        }
                    }
                }

                if (!statusMessage.isNullOrBlank()) {
                    item {
                        Text(
                            text = statusMessage,
                            fontSize = 12.sp,
                            color = VelocityColors.ElectricBlueLight,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }

                if (items.isEmpty()) {
                    item {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("Inbox is empty", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Send a direct download link or file to your Telegram bot, then tap Refresh above.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VelocityColors.TextSecondary
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = onRefresh,
                                enabled = !isSyncing,
                                colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color(0xFF031326), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Check Bot Inbox", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    items(items, key = { it.id }) { inboxItem ->
                        BotInboxItemCard(
                            item = inboxItem,
                            onDownload = { onDownloadItem(inboxItem) },
                            onWatch = { onWatchItem(inboxItem) },
                            onDismiss = { onDismissItem(inboxItem.id) }
                        )
                    }
                    item {
                        Button(
                            onClick = onClearInbox,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Clear Inbox", color = VelocityColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun BotInboxItemCard(
    item: TelegramInboxItem,
    onDownload: () -> Unit,
    onWatch: () -> Unit,
    onDismiss: () -> Unit
) {
    val badgeColor = when (item.kind) {
        TelegramItemKind.LINK -> VelocityColors.ElectricBlueLight
        TelegramItemKind.VIDEO -> VelocityColors.Success
        TelegramItemKind.DOCUMENT -> VelocityColors.Warning
        TelegramItemKind.AUDIO -> Color(0xFFA78BFA)
    }
    val canWatch = !item.exceedsStandardLimit &&
        !item.directUrl.isNullOrBlank() &&
        SecurityUtils.isPlayableMedia(item.fileName, item.mimeType)

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(item.kind.label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = badgeColor)
                    }
                    if (item.fileSizeBytes > 0L) {
                        Text(
                            text = FormatUtils.formatBytes(item.fileSizeBytes),
                            fontSize = 11.sp,
                            color = VelocityColors.TextSecondary
                        )
                    }
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = VelocityColors.TextMuted, modifier = Modifier.size(18.dp))
            }
        }

        if (item.exceedsStandardLimit) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = VelocityColors.Warning, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Over Telegram's 20 MB hosted Bot API limit. Use a Local Bot API Server or send a direct link.",
                    fontSize = 11.sp,
                    color = VelocityColors.Warning
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onDownload,
                enabled = !item.exceedsStandardLimit,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (!item.exceedsStandardLimit) VelocityColors.ElectricBlue else VelocityColors.SurfaceElevated
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    Icons.Rounded.Download,
                    contentDescription = null,
                    tint = if (!item.exceedsStandardLimit) Color(0xFF031326) else VelocityColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (!item.exceedsStandardLimit) "TURBO Download" else "Over 20 MB",
                    color = if (!item.exceedsStandardLimit) Color(0xFF031326) else VelocityColors.TextMuted,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
            if (canWatch) {
                Button(
                    onClick = onWatch,
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VelocityColors.ElectricBlueLight, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Watch", color = VelocityColors.ElectricBlueLight, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}
