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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.velocityx.app.core.database.BookmarkEntity
import com.velocityx.app.core.database.BrowserHistoryEntity
import com.velocityx.app.core.engine.MediaUrlInspector
import com.velocityx.app.core.engine.UrlKind
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.security.SecurityUtils
import com.velocityx.app.service.DownloadRecoveryWorker
import com.velocityx.app.ui.components.AddDownloadDialog
import com.velocityx.app.ui.components.BatchDownloadDialog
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
    val dualBoostStatus by app.downloadManager.dualNetworkBooster.status.collectAsState()
    val domainProfiles by app.downloadManager.domainSpeedMemory.profiles.collectAsState()
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val browserDao = remember { app.database.browserDao() }
    val bookmarksFlow = remember { browserDao.observeBookmarks().map { list -> list.map { it.toModel() } } }
    val historyFlow = remember { browserDao.observeHistory().map { list -> list.map { it.toModel() } } }
    val bookmarks by bookmarksFlow.collectAsState(initial = emptyList())
    val browserHistory by historyFlow.collectAsState(initial = emptyList())

    var selectedTab by remember { mutableStateOf(VelocityTab.HOME) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showBatchDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var playingDownloadId by remember { mutableStateOf<String?>(null) }
    var activeShareSession by remember { mutableStateOf<com.velocityx.app.core.share.ActiveShareSession?>(null) }
    var inspectionTarget by remember { mutableStateOf<Pair<String, com.velocityx.app.core.security.FileInspectionResult>?>(null) }
    var webCockpitUrl by remember { mutableStateOf<String?>(app.webCockpitServer.currentUrl()) }
    var xRayReport by remember { mutableStateOf<com.velocityx.app.core.engine.UrlXRayReport?>(null) }
    var showSpeedRaceDialog by remember { mutableStateOf(false) }
    var prefillUrl by remember { mutableStateOf("") }
    var browserLaunchUrl by remember { mutableStateOf<String?>(null) }
    var detectedClipboardUrl by remember { mutableStateOf<String?>(null) }
    var lastDismissedClipboardUrl by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val clipText = runCatching { clipboard.getText()?.text }.getOrNull()
                val extracted = SecurityUtils.extractUrlFromText(clipText)
                if (!extracted.isNullOrBlank() && extracted != lastDismissedClipboardUrl) {
                    val info = MediaUrlInspector.inspect(extracted)
                    if (info.kind == UrlKind.DIRECT_FILE || info.kind == UrlKind.HLS_STREAM) {
                        detectedClipboardUrl = extracted
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val json = com.velocityx.app.core.util.BackupManager.exportToJson(
                    settings = app.settingsRepository.settings.value,
                    downloads = app.downloadManager.downloads.value
                )
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Unable to open backup file")
            }.onSuccess {
                Toast.makeText(context, "Backup exported successfully!", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "Backup export failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val json = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Unable to read backup file")
                com.velocityx.app.core.util.BackupManager.importFromJson(json).getOrThrow()
            }.onSuccess { payload ->
                app.settingsRepository.update { payload.settings }
                app.downloadManager.applySpeedLimit(payload.settings.speedLimitKbps)
                DownloadRecoveryWorker.schedule(context, payload.settings.wifiOnly)
                Toast.makeText(
                    context,
                    "Restored settings (${payload.historyCount} download records in backup)",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "Invalid backup file", Toast.LENGTH_SHORT).show()
            }
        }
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
            val playingItem = playingDownloadId?.let { id -> downloads.firstOrNull { it.id == id } }
            if (playingItem != null) {
                com.velocityx.app.ui.screens.VideoPlayerScreen(
                    item = playingItem,
                    onBack = { playingDownloadId = null },
                    onOpenExternal = onOpenCompletedFile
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
                    onOpenBatch = { showBatchDialog = true },
                    detectedClipboardUrl = detectedClipboardUrl,
                    onDownloadClipboardUrl = { url ->
                        lastDismissedClipboardUrl = url
                        detectedClipboardUrl = null
                        app.downloadManager.enqueueDownload(
                            rawUrl = url,
                            mode = com.velocityx.app.core.model.EngineMode.TURBO
                        ).onSuccess {
                            Toast.makeText(context, "Queued in MAX TURBO mode", Toast.LENGTH_SHORT).show()
                            selectedTab = VelocityTab.DOWNLOADS
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Unable to start download", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDismissClipboardUrl = {
                        lastDismissedClipboardUrl = detectedClipboardUrl
                        detectedClipboardUrl = null
                    },
                    onShowAbout = { showAboutDialog = true }
                )

                VelocityTab.BROWSER -> BrowserScreen(
                    bookmarks = bookmarks,
                    history = browserHistory,
                    safeBrowsingEnabled = settings.safeBrowsingEnabled,
                    adBlockerEnabled = settings.adBlockerEnabled,
                    adBlockAllowlist = settings.adBlockAllowlist,
                    onToggleAdBlockForSite = { host ->
                        app.settingsRepository.update { s ->
                            val clean = host.lowercase().removePrefix("www.")
                            val nextSet = if (clean in s.adBlockAllowlist) {
                                s.adBlockAllowlist - clean
                            } else {
                                s.adBlockAllowlist + clean
                            }
                            s.copy(adBlockAllowlist = nextSet)
                        }
                        val allowed = host.lowercase().removePrefix("www.") in app.settingsRepository.settings.value.adBlockAllowlist
                        Toast.makeText(
                            context,
                            if (allowed) "Ads allowed on $host" else "Ad blocker enabled on $host",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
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
                    onSwapLink = { id, newUrl ->
                        app.downloadManager.replaceDownloadUrl(id, newUrl)
                            .onSuccess {
                                Toast.makeText(context, "Link updated — resuming progress!", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure { err ->
                                Toast.makeText(context, err.message ?: "Invalid URL", Toast.LENGTH_SHORT).show()
                            }
                    },
                    onShareQr = { item ->
                        val uri = item.publicUri?.takeIf { it.isNotBlank() }?.let { android.net.Uri.parse(it) }
                        val localFile = File(item.savePath).takeIf { it.exists() }
                        app.localFileShareServer.startSharing(
                            context = context,
                            fileName = item.fileName,
                            mimeType = item.mimeType,
                            totalBytes = item.totalBytes,
                            localFile = localFile,
                            contentUri = uri
                        ).onSuccess { session ->
                            activeShareSession = session
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Unable to start QR share", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onInspectFile = { item ->
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val localFile = File(item.savePath)
                            val targetFile = if (localFile.exists()) {
                                localFile
                            } else {
                                val temp = File(context.cacheDir, "inspect_${item.id}")
                                runCatching {
                                    val uri = item.publicUri?.let { android.net.Uri.parse(it) }
                                    if (uri != null) {
                                        context.contentResolver.openInputStream(uri)?.use { input ->
                                            temp.outputStream().use { out ->
                                                val buf = ByteArray(64 * 1024)
                                                val n = input.read(buf)
                                                if (n > 0) out.write(buf, 0, n)
                                            }
                                        }
                                    }
                                }
                                temp
                            }
                            val result = com.velocityx.app.core.security.FileInspector.inspectFile(
                                file = targetFile,
                                fileName = item.fileName,
                                computeSha256 = targetFile == localFile
                            )
                            if (targetFile != localFile) targetFile.delete()
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                inspectionTarget = item.fileName to result
                            }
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
                    peakSpeedBps = app.downloadManager.getPeakAggregateSpeedBps(),
                    domainProfiles = domainProfiles,
                    onClearDomainProfiles = {
                        app.downloadManager.domainSpeedMemory.clearAll()
                        Toast.makeText(context, "Domain speed memory cleared", Toast.LENGTH_SHORT).show()
                    },
                    onOpenSpeedRace = { showSpeedRaceDialog = true }
                )

                VelocityTab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    hasNotificationPermission = hasNotifPermission,
                    downloadPath = com.velocityx.app.core.util.DeviceStorageManager.folderDisplayPath(),
                    dualBoostStatus = dualBoostStatus,
                    onResetBoostUsage = {
                        app.downloadManager.dualNetworkBooster.resetMobileUsage()
                        Toast.makeText(context, "Boost mobile usage reset", Toast.LENGTH_SHORT).show()
                    },
                    webCockpitUrl = webCockpitUrl,
                    onToggleWebCockpit = {
                        if (app.webCockpitServer.isRunning()) {
                            app.webCockpitServer.stop()
                            webCockpitUrl = null
                            Toast.makeText(context, "Web Cockpit stopped", Toast.LENGTH_SHORT).show()
                        } else {
                            app.webCockpitServer.start(
                                object : com.velocityx.app.core.share.WebCockpitCallbacks {
                                    override fun getDownloads() = app.downloadManager.downloads.value
                                    override fun onAddUrl(url: String): Boolean {
                                        return app.downloadManager.enqueueDownload(rawUrl = url).isSuccess
                                    }
                                    override fun onPause(id: String) {
                                        app.downloadManager.pauseDownload(id)
                                    }
                                    override fun onResume(id: String) {
                                        app.downloadManager.resumeDownload(id)
                                    }
                                    override fun onFileDropped(fileName: String, savedPath: String) {
                                        // Toast on main thread
                                    }
                                }
                            ).onSuccess { url ->
                                webCockpitUrl = url
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
                                Toast.makeText(context, "Web Cockpit URL copied!", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "Failed to start Web Cockpit", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onCopyWebCockpitUrl = { url ->
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
                        Toast.makeText(context, "Copied Web Cockpit URL", Toast.LENGTH_SHORT).show()
                    },
                    onUpdateSettings = { transform ->
                        val prevWifi = settings.wifiOnly
                        val prevNight = settings.nightOwlEnabled
                        app.settingsRepository.update(transform)
                        val updated = app.settingsRepository.settings.value
                        app.downloadManager.applySpeedLimit(updated.speedLimitKbps)
                        app.downloadManager.applyDualBoost(updated.dualNetworkBoost, updated.boostMobileCapMb)
                        if (prevWifi != updated.wifiOnly) {
                            DownloadRecoveryWorker.schedule(context, updated.wifiOnly)
                        }
                        if (prevNight != updated.nightOwlEnabled || prevWifi != updated.wifiOnly) {
                            com.velocityx.app.core.scheduler.NightOwlWorker.schedule(
                                context,
                                updated.nightOwlEnabled,
                                updated.wifiOnly
                            )
                        }
                    },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onExportBackup = {
                        exportBackupLauncher.launch("velocityx_backup.json")
                    },
                    onImportBackup = {
                        importBackupLauncher.launch(arrayOf("application/json", "*/*"))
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
            existingDownloads = downloads,
            onRunXRay = { targetUrl ->
                scope.launch {
                    Toast.makeText(context, "Running Pre-Flight X-Ray...", Toast.LENGTH_SHORT).show()
                    com.velocityx.app.core.engine.UrlXRay.inspect(
                        url = targetUrl,
                        client = app.downloadManager.sharedHttpClient,
                        referenceSpeedBps = app.downloadManager.getPeakAggregateSpeedBps()
                    ).onSuccess { report ->
                        xRayReport = report
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "X-Ray failed", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = { showAddDialog = false },
            onOpenInBrowser = { targetUrl ->
                showAddDialog = false
                browserLaunchUrl = targetUrl
                selectedTab = VelocityTab.BROWSER
            },
            onAdd = { url, fileName, mode, priority, sha256, mirrors ->
                showAddDialog = false
                app.downloadManager.enqueueDownload(
                    rawUrl = url,
                    customFileName = fileName,
                    mode = mode,
                    priority = priority,
                    expectedSha256 = sha256,
                    mirrorUrls = mirrors
                ).onSuccess {
                    selectedTab = VelocityTab.DOWNLOADS
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "Failed to queue download", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    xRayReport?.let { report ->
        com.velocityx.app.ui.components.UrlXRayDialog(
            report = report,
            onDismiss = { xRayReport = null }
        )
    }

    if (showSpeedRaceDialog) {
        com.velocityx.app.ui.components.SpeedRaceDialog(
            client = app.downloadManager.sharedHttpClient,
            onDismiss = { showSpeedRaceDialog = false }
        )
    }

    if (showBatchDialog) {
        BatchDownloadDialog(
            defaultMode = settings.defaultMode,
            onDismiss = { showBatchDialog = false },
            onAddBatch = { urls, mode ->
                showBatchDialog = false
                var queued = 0
                urls.forEach { u ->
                    if (app.downloadManager.enqueueDownload(rawUrl = u, mode = mode).isSuccess) {
                        queued++
                    }
                }
                Toast.makeText(
                    context,
                    "Queued $queued of ${urls.size} link(s) in ${mode.displayName} mode",
                    Toast.LENGTH_SHORT
                ).show()
                if (queued > 0) selectedTab = VelocityTab.DOWNLOADS
            }
        )
    }

    activeShareSession?.let { session ->
        com.velocityx.app.ui.components.QrShareDialog(
            session = session,
            onStopSharing = {
                app.localFileShareServer.stop()
                activeShareSession = null
            }
        )
    }

    inspectionTarget?.let { (name, result) ->
        com.velocityx.app.ui.components.FileInspectorDialog(
            fileName = name,
            result = result,
            onDismiss = { inspectionTarget = null }
        )
    }

    if (showAboutDialog) {
        com.velocityx.app.ui.components.AboutCreditsDialog(
            onDismiss = { showAboutDialog = false }
        )
    }
}
