package com.velocityx.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.velocityx.app.core.database.BookmarkEntity
import com.velocityx.app.core.database.BrowserHistoryEntity
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.security.SecurityUtils
import com.velocityx.app.service.DownloadRecoveryWorker
import com.velocityx.app.ui.components.AddDownloadDialog
import com.velocityx.app.ui.screens.AnalyticsScreen
import com.velocityx.app.ui.screens.BrowserScreen
import com.velocityx.app.ui.screens.DownloadsScreen
import com.velocityx.app.ui.screens.HomeScreen
import com.velocityx.app.ui.screens.QueueScreen
import com.velocityx.app.ui.screens.SettingsScreen
import com.velocityx.app.ui.theme.VelocityColors
import com.velocityx.app.ui.theme.VelocityXTheme
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class VelocityTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    BROWSER("Browser", Icons.Rounded.Public),
    DOWNLOADS("Downloads", Icons.Rounded.Download),
    QUEUE("Queue", Icons.Rounded.Queue),
    ANALYTICS("Analytics", Icons.Rounded.Analytics),
    SETTINGS("Settings", Icons.Rounded.Settings)
}

class MainActivity : ComponentActivity() {

    private var sharedUrlState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        val app = application as VelocityApp

        setContent {
            VelocityXTheme {
                VelocityXRoot(
                    app = app,
                    incomingUrl = sharedUrlState.value,
                    onConsumeIncomingUrl = { sharedUrlState.value = null },
                    onOpenCompletedFile = { openCompletedFile(it) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val extracted = when (intent.action) {
            Intent.ACTION_SEND -> SecurityUtils.extractUrlFromText(intent.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_VIEW -> intent.dataString?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }
            else -> null
        }
        if (!extracted.isNullOrBlank()) {
            sharedUrlState.value = extracted
        }
    }

    private fun openCompletedFile(item: DownloadItem) {
        val targetUri = when {
            !item.publicUri.isNullOrBlank() -> android.net.Uri.parse(item.publicUri)
            item.status == com.velocityx.app.core.model.DownloadStatus.COMPLETED -> {
                val file = File(item.savePath)
                if (!file.exists()) {
                    Toast.makeText(this, "File not found in Velocity X folder", Toast.LENGTH_SHORT).show()
                    return
                }
                FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            }
            else -> android.net.Uri.parse(item.finalUrl?.ifBlank { null } ?: item.url)
        }

        runCatching {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(targetUri, item.mimeType.ifBlank { "*/*" })
                if (targetUri.scheme == "content") addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(viewIntent, "Open with"))
        }.onFailure {
            Toast.makeText(this, "No app available to open this file type", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun VelocityXRoot(
    app: VelocityApp,
    incomingUrl: String?,
    onConsumeIncomingUrl: () -> Unit,
    onOpenCompletedFile: (DownloadItem) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val downloads by app.downloadManager.downloads.collectAsState()
    val speedHistory by app.downloadManager.speedHistory.collectAsState()
    val diagnostics by app.downloadManager.diagnostics.collectAsState()
    val queuePaused by app.downloadManager.queuePaused.collectAsState()
    val network by app.networkMonitor.snapshot.collectAsState()
    val settings by app.settingsRepository.settings.collectAsState()
    val telegramConfig by app.telegramBotStore.config.collectAsState()
    val telegramInbox by app.telegramBotStore.inbox.collectAsState()

    val browserDao = remember { app.database.browserDao() }
    val bookmarksFlow = remember { browserDao.observeBookmarks().map { list -> list.map { it.toModel() } } }
    val historyFlow = remember { browserDao.observeHistory().map { list -> list.map { it.toModel() } } }
    val bookmarks by bookmarksFlow.collectAsState(initial = emptyList())
    val browserHistory by historyFlow.collectAsState(initial = emptyList())

    var selectedTab by remember { mutableStateOf(VelocityTab.HOME) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showBotInbox by remember { mutableStateOf(false) }
    var playingDownloadId by remember { mutableStateOf<String?>(null) }
    var isBotSyncing by remember { mutableStateOf(false) }
    var telegramStatusMessage by remember { mutableStateOf<String?>(null) }
    var prefillUrl by remember { mutableStateOf("") }
    var browserLaunchUrl by remember { mutableStateOf<String?>(null) }

    var hasNotifPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }

    // Automatically open Add Download dialog when a URL arrives via Share Sheet or VIEW intent
    if (incomingUrl != null && !showAddDialog) {
        prefillUrl = incomingUrl
        showAddDialog = true
        onConsumeIncomingUrl()
    }

    Scaffold(
        containerColor = VelocityColors.Background,
        bottomBar = {
            NavigationBar(
                containerColor = VelocityColors.NavBackground,
                tonalElevation = 0.dp
            ) {
                VelocityTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        label = {
                            Text(
                                text = tab.label,
                                fontSize = 9.sp,
                                maxLines = 1
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = VelocityColors.ElectricBlueLight,
                            selectedTextColor = VelocityColors.ElectricBlueLight,
                            indicatorColor = VelocityColors.ElectricBlueDim,
                            unselectedIconColor = VelocityColors.TextMuted,
                            unselectedTextColor = VelocityColors.TextMuted
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(VelocityColors.Background)
                .padding(innerPadding)
        ) {
            val startBridgePairing: () -> Unit = {
                val bridge = app.telegramBotStore.config.value.bridgeUrl
                if (bridge.isBlank()) {
                    telegramStatusMessage = "No server configured yet. Open Developer Setup below once to add your Cloud Bridge URL."
                } else scope.launch {
                    isBotSyncing = true
                    telegramStatusMessage = "Opening Telegram..."
                    app.cloudBridgeClient.startPairing(bridge)
                        .onSuccess { res ->
                            app.telegramBotStore.updateConfig {
                                it.copy(deviceToken = res.deviceToken)
                            }
                            telegramStatusMessage = "Tap Start in @${res.botUsername}, then return and tap 'I Pressed Start'."
                            runCatching {
                                val tgIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(res.deepLink))
                                context.startActivity(tgIntent)
                            }.onFailure {
                                Toast.makeText(context, "Open Telegram: ${res.deepLink}", Toast.LENGTH_LONG).show()
                            }
                        }
                        .onFailure { err ->
                            telegramStatusMessage = err.message ?: "Could not reach server"
                        }
                    isBotSyncing = false
                }
            }

            val checkBridgePairing: () -> Unit = {
                val cfg = app.telegramBotStore.config.value
                if (cfg.bridgeUrl.isNotBlank() && cfg.deviceToken.isNotBlank()) {
                    scope.launch {
                        isBotSyncing = true
                        telegramStatusMessage = "Checking pairing status..."
                        app.cloudBridgeClient.checkPairStatus(cfg.bridgeUrl, cfg.deviceToken)
                            .onSuccess { status ->
                                if (status.linked) {
                                    app.telegramBotStore.updateConfig {
                                        it.copy(
                                            linkedUsername = status.telegramUsername,
                                            linkedFirstName = status.telegramFirstName
                                        )
                                    }
                                    telegramStatusMessage = "Connected as ${status.telegramUsername.ifBlank { status.telegramFirstName }}!"
                                    // Immediately sync inbox once linked
                                    app.cloudBridgeClient.fetchInbox(cfg.bridgeUrl, cfg.deviceToken)
                                        .onSuccess { list -> app.telegramBotStore.replaceInbox(list) }
                                } else {
                                    telegramStatusMessage = "Not linked yet — tap Start inside Telegram first."
                                }
                            }
                            .onFailure { err ->
                                telegramStatusMessage = err.message ?: "Failed to verify pairing"
                            }
                        isBotSyncing = false
                    }
                }
            }

            val playingItem = playingDownloadId?.let { id -> downloads.firstOrNull { it.id == id } }
            if (playingItem != null) {
                com.velocityx.app.ui.screens.VideoPlayerScreen(
                    item = playingItem,
                    onBack = { playingDownloadId = null },
                    onOpenExternal = onOpenCompletedFile
                )
            } else if (showBotInbox) {
                com.velocityx.app.ui.screens.BotInboxScreen(
                    config = telegramConfig,
                    items = telegramInbox,
                    isSyncing = isBotSyncing,
                    statusMessage = telegramStatusMessage,
                    onBack = { showBotInbox = false },
                    onConnectBridge = startBridgePairing,
                    onCheckBridgePair = checkBridgePairing,
                    onRefresh = {
                        scope.launch {
                            isBotSyncing = true
                            if (telegramConfig.isBridgeLinked) {
                                telegramStatusMessage = "Syncing Velocity X Cloud Bridge..."
                                app.cloudBridgeClient.fetchInbox(telegramConfig.bridgeUrl, telegramConfig.deviceToken)
                                    .onSuccess { items ->
                                        app.telegramBotStore.replaceInbox(items)
                                        telegramStatusMessage = if (items.isNotEmpty()) {
                                            "Synced ${items.size} item(s)"
                                        } else {
                                            "Up to date — send a file or link to your bot"
                                        }
                                    }
                                    .onFailure { err ->
                                        telegramStatusMessage = err.message ?: "Bridge sync failed"
                                    }
                            } else {
                                telegramStatusMessage = "Checking Telegram bot..."
                                app.telegramBotClient.fetchUpdates(telegramConfig)
                                    .onSuccess { res ->
                                        app.telegramBotStore.appendItems(res.items, res.nextOffset)
                                        telegramStatusMessage = if (res.items.isNotEmpty()) {
                                            "Received ${res.items.size} new item(s)"
                                        } else {
                                            "Up to date — no new messages"
                                        }
                                    }
                                    .onFailure { err ->
                                        telegramStatusMessage = err.message ?: "Sync failed"
                                    }
                            }
                            isBotSyncing = false
                        }
                    },
                    onOpenSettings = {
                        showBotInbox = false
                        selectedTab = VelocityTab.SETTINGS
                    },
                    onClearInbox = {
                        app.telegramBotStore.clearInbox()
                        telegramStatusMessage = "Inbox cleared"
                    },
                    onDownloadItem = { inboxItem ->
                        scope.launch {
                            val targetUrlResult = if (!inboxItem.directUrl.isNullOrBlank()) {
                                Result.success(inboxItem.directUrl)
                            } else if (!inboxItem.fileId.isNullOrBlank()) {
                                isBotSyncing = true
                                val resolved = app.telegramBotClient.resolveFileDownloadUrl(
                                    telegramConfig,
                                    inboxItem.fileId
                                )
                                isBotSyncing = false
                                resolved
                            } else {
                                Result.failure(IllegalArgumentException("No downloadable URL or file found"))
                            }

                            targetUrlResult
                                .onSuccess { url ->
                                    app.downloadManager.enqueueDownload(
                                        rawUrl = url,
                                        customFileName = inboxItem.fileName,
                                        mode = com.velocityx.app.core.model.EngineMode.TURBO
                                    ).onSuccess {
                                        Toast.makeText(context, "Added to Velocity X TURBO queue", Toast.LENGTH_SHORT).show()
                                        showBotInbox = false
                                        selectedTab = VelocityTab.DOWNLOADS
                                    }.onFailure { err ->
                                        Toast.makeText(context, err.message ?: "Unable to start download", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Could not resolve Telegram file", Toast.LENGTH_SHORT).show()
                                }
                        }
                    },
                    onWatchItem = { inboxItem ->
                        val url = inboxItem.directUrl
                        if (!url.isNullOrBlank()) {
                            app.downloadManager.enqueueDownload(
                                rawUrl = url,
                                customFileName = inboxItem.fileName,
                                mode = com.velocityx.app.core.model.EngineMode.TURBO
                            ).onSuccess { enqueued ->
                                showBotInbox = false
                                playingDownloadId = enqueued.id
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "Unable to play stream", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onDismissItem = { itemId ->
                        app.telegramBotStore.removeItem(itemId)
                        if (telegramConfig.isBridgeLinked) {
                            scope.launch {
                                app.cloudBridgeClient.deleteItem(
                                    telegramConfig.bridgeUrl,
                                    telegramConfig.deviceToken,
                                    itemId
                                )
                            }
                        }
                    }
                )
            } else when (selectedTab) {
                VelocityTab.HOME -> HomeScreen(
                    downloads = downloads,
                    speedHistory = speedHistory,
                    network = network,
                    settings = settings,
                    peakSpeedBps = app.downloadManager.getPeakAggregateSpeedBps(),
                    onAddClick = {
                        prefillUrl = ""
                        showAddDialog = true
                    },
                    onSelectMode = { mode ->
                        app.settingsRepository.update { it.copy(defaultMode = mode) }
                    },
                    onPause = { app.downloadManager.pauseDownload(it) },
                    onResume = { app.downloadManager.resumeDownload(it) },
                    onOpenDownloads = { selectedTab = VelocityTab.DOWNLOADS },
                    botInboxCount = telegramInbox.size,
                    onOpenBotInbox = { showBotInbox = true },
                    onShowAbout = { showAboutDialog = true }
                )

                VelocityTab.BROWSER -> BrowserScreen(
                    bookmarks = bookmarks,
                    history = browserHistory,
                    safeBrowsingEnabled = settings.safeBrowsingEnabled,
                    externalUrlToOpen = browserLaunchUrl,
                    onConsumeExternalUrl = { browserLaunchUrl = null },
                    onToggleBookmark = { url, title ->
                        scope.launch {
                            if (bookmarks.any { it.url == url }) {
                                browserDao.deleteBookmarkByUrl(url)
                            } else {
                                browserDao.upsertBookmark(
                                    BookmarkEntity(
                                        id = UUID.randomUUID().toString(),
                                        url = url,
                                        title = title,
                                        createdAt = System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                    },
                    onRecordHistory = { url, title ->
                        scope.launch {
                            browserDao.insertHistory(
                                BrowserHistoryEntity(
                                    id = UUID.randomUUID().toString(),
                                    url = url,
                                    title = title,
                                    visitedAt = System.currentTimeMillis()
                                )
                            )
                        }
                    },
                    onEnqueueDownload = { url, fileName, referer, cookieHeader, userAgent ->
                        app.downloadManager.enqueueDownload(
                            rawUrl = url,
                            customFileName = fileName,
                            referer = referer,
                            cookieHeader = cookieHeader,
                            requestUserAgent = userAgent
                        ).onSuccess {
                            Toast.makeText(context, "Added to Velocity X queue", Toast.LENGTH_SHORT).show()
                            selectedTab = VelocityTab.DOWNLOADS
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Unable to start download", Toast.LENGTH_SHORT).show()
                        }
                    }
                )

                VelocityTab.DOWNLOADS -> DownloadsScreen(
                    downloads = downloads,
                    onAddClick = {
                        prefillUrl = ""
                        showAddDialog = true
                    },
                    onPause = { app.downloadManager.pauseDownload(it) },
                    onResume = { app.downloadManager.resumeDownload(it) },
                    onRetry = { app.downloadManager.retryDownload(it) },
                    onCancel = { app.downloadManager.cancelDownload(it) },
                    onRename = { id, name ->
                        app.downloadManager.renameDownload(id, name).onFailure {
                            Toast.makeText(context, it.message ?: "Rename failed", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenFile = onOpenCompletedFile,
                    onWatch = { item -> playingDownloadId = item.id },
                    onDelete = { id, deleteDisk -> app.downloadManager.deleteDownload(id, deleteDisk) }
                )

                VelocityTab.QUEUE -> QueueScreen(
                    downloads = downloads,
                    queuePaused = queuePaused,
                    settings = settings,
                    network = network,
                    canStartOnNetwork = app.downloadManager.canStartOnCurrentNetwork(),
                    onPauseAll = { app.downloadManager.pauseAll() },
                    onResumeAll = { app.downloadManager.resumeAll() },
                    onSetPriority = { id, p -> app.downloadManager.setPriority(id, p) },
                    onPause = { app.downloadManager.pauseDownload(it) },
                    onResume = { app.downloadManager.resumeDownload(it) }
                )

                VelocityTab.ANALYTICS -> AnalyticsScreen(
                    downloads = downloads,
                    speedHistory = speedHistory,
                    network = network,
                    diagnostics = diagnostics,
                    peakSpeedBps = app.downloadManager.getPeakAggregateSpeedBps()
                )

                VelocityTab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    hasNotificationPermission = hasNotifPermission,
                    downloadPath = com.velocityx.app.core.util.DeviceStorageManager.folderDisplayPath(),
                    telegramConfig = telegramConfig,
                    telegramStatusMessage = telegramStatusMessage,
                    onSaveBridgeUrl = { url ->
                        app.telegramBotStore.updateConfig { it.copy(bridgeUrl = url) }
                    },
                    onConnectBridge = {
                        showBotInbox = true
                        startBridgePairing()
                    },
                    onUnlinkBridge = {
                        app.telegramBotStore.updateConfig {
                            it.copy(deviceToken = "", linkedUsername = "", linkedFirstName = "")
                        }
                        app.telegramBotStore.clearInbox()
                        telegramStatusMessage = "Telegram account unlinked"
                    },
                    onSaveTelegramConfig = { token, userId, apiUrl ->
                        app.telegramBotStore.updateConfig {
                            it.copy(
                                botToken = token,
                                allowedUserId = userId,
                                apiBaseUrl = apiUrl
                            )
                        }
                    },
                    onTestTelegramBot = {
                        scope.launch {
                            telegramStatusMessage = "Testing bot connection..."
                            app.telegramBotClient.verifyBot(app.telegramBotStore.config.value)
                                .onSuccess { botName ->
                                    telegramStatusMessage = "Connected to $botName"
                                }
                                .onFailure { err ->
                                    telegramStatusMessage = err.message ?: "Connection failed"
                                }
                        }
                    },
                    onOpenBotInbox = { showBotInbox = true },
                    onUpdateSettings = { transform ->
                        val prevWifi = settings.wifiOnly
                        app.settingsRepository.update(transform)
                        val newWifi = app.settingsRepository.settings.value.wifiOnly
                        if (prevWifi != newWifi) {
                            DownloadRecoveryWorker.schedule(context, newWifi)
                        }
                    },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onClearCompletedHistory = {
                        app.downloadManager.clearCompletedHistory()
                        Toast.makeText(context, "Completed history cleared", Toast.LENGTH_SHORT).show()
                    },
                    onClearBrowserHistory = {
                        scope.launch {
                            browserDao.clearHistory()
                            Toast.makeText(context, "Browser history cleared", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }

    if (showAddDialog) {
        AddDownloadDialog(
            initialUrl = prefillUrl,
            defaultMode = settings.defaultMode,
            onDismiss = { showAddDialog = false },
            onOpenInBrowser = { targetUrl ->
                showAddDialog = false
                browserLaunchUrl = targetUrl
                selectedTab = VelocityTab.BROWSER
            },
            onAdd = { url, fileName, mode, priority, sha256 ->
                showAddDialog = false
                app.downloadManager.enqueueDownload(
                    rawUrl = url,
                    customFileName = fileName,
                    mode = mode,
                    priority = priority,
                    expectedSha256 = sha256
                ).onSuccess {
                    selectedTab = VelocityTab.DOWNLOADS
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "Failed to queue download", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    if (showAboutDialog) {
        com.velocityx.app.ui.components.AboutCreditsDialog(
            onDismiss = { showAboutDialog = false }
        )
    }
}
