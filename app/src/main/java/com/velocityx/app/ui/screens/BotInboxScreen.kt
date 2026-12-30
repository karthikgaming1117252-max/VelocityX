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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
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
    onOpenSettings: () -> Unit,
    onClearInbox: () -> Unit,
    onDownloadItem: (TelegramInboxItem) -> Unit,
    onDismissItem: (String) -> Unit
) {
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
                        Text("Bot Inbox", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = if (config.isConfigured) {
                            if (config.isUsingStandardApi) "api.telegram.org (20 MB file limit)" else "Custom Bot API Server"
                        } else {
                            "Not configured"
                        },
                        fontSize = 11.sp,
                        color = VelocityColors.TextSecondary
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
                } else {
                    IconButton(onClick = onRefresh, enabled = config.isConfigured) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "Refresh",
                            tint = if (config.isConfigured) VelocityColors.ElectricBlueLight else VelocityColors.TextMuted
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

            if (!config.isConfigured) {
                item {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.4f)
                    ) {
                        Text("Connect Your Telegram Bot", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "1. Create a bot with @BotFather in Telegram.\n" +
                                "2. Copy your Bot Token and your numeric User ID from @userinfobot.\n" +
                                "3. Paste them in Settings → Telegram Bot Inbox.\n" +
                                "4. Send links (any size) or files (up to 20 MB, or 2 GB with a Local Bot API Server) to your bot.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VelocityColors.TextSecondary
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onOpenSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Open Bot Settings", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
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

                if (items.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${items.size} item(s) in inbox",
                                fontSize = 12.sp,
                                color = VelocityColors.TextSecondary
                            )
                            Text(
                                text = "Clear",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VelocityColors.Danger,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .background(Color.Transparent)
                                    .let { mod ->
                                        mod
                                    }
                            )
                        }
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
                                Text("Check Bot Messages", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    items(items, key = { it.id }) { inboxItem ->
                        BotInboxItemCard(
                            item = inboxItem,
                            onDownload = { onDownloadItem(inboxItem) },
                            onDismiss = { onDismissItem(inboxItem.id) }
                        )
                    }
                }

                if (items.isNotEmpty()) {
                    item {
                        Button(
                            onClick = onClearInbox,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.SurfaceElevated),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Clear Inbox Cache", color = VelocityColors.TextSecondary, fontSize = 12.sp)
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
    onDismiss: () -> Unit
) {
    val badgeColor = when (item.kind) {
        TelegramItemKind.LINK -> VelocityColors.ElectricBlueLight
        TelegramItemKind.VIDEO -> VelocityColors.Success
        TelegramItemKind.DOCUMENT -> VelocityColors.Warning
        TelegramItemKind.AUDIO -> Color(0xFFA78BFA)
    }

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
                    text = "Exceeds standard 20 MB Telegram Bot API limit. Use a Local Bot API Server or send a direct link.",
                    fontSize = 11.sp,
                    color = VelocityColors.Warning
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onDownload,
            enabled = !item.exceedsStandardLimit,
            modifier = Modifier.fillMaxWidth(),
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
                text = if (!item.exceedsStandardLimit) "Download in TURBO Mode" else "Over 20 MB Limit",
                color = if (!item.exceedsStandardLimit) Color(0xFF031326) else VelocityColors.TextMuted,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}
