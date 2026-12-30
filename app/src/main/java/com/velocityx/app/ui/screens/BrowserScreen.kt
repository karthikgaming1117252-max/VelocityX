package com.velocityx.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.velocityx.app.core.model.BookmarkItem
import com.velocityx.app.core.model.BrowserHistoryItem
import com.velocityx.app.core.model.BrowserTab
import com.velocityx.app.core.security.SecurityUtils
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.theme.VelocityColors
import java.net.URLEncoder
import java.util.UUID

private data class DetectedDownload(
    val url: String,
    val suggestedName: String,
    val contentLength: Long,
    val mimeType: String,
    val referer: String?,
    val cookieHeader: String?,
    val userAgent: String?
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    bookmarks: List<BookmarkItem>,
    history: List<BrowserHistoryItem>,
    safeBrowsingEnabled: Boolean,
    adBlockerEnabled: Boolean = true,
    adBlockAllowlist: Set<String> = emptySet(),
    onToggleAdBlockForSite: (String) -> Unit = {},
    externalUrlToOpen: String? = null,
    onConsumeExternalUrl: () -> Unit = {},
    onToggleBookmark: (url: String, title: String) -> Unit,
    onRecordHistory: (url: String, title: String) -> Unit,
    onEnqueueDownload: (url: String, fileName: String?, referer: String?, cookieHeader: String?, userAgent: String?) -> Unit
) {
    val context = LocalContext.current
    val tabs = remember {
        mutableStateListOf(BrowserTab(id = UUID.randomUUID().toString(), url = "https://duckduckgo.com", title = "DuckDuckGo"))
    }
    var activeTabId by remember { mutableStateOf(tabs.first().id) }
    val webViews = remember { mutableStateMapOf<String, WebView>() }

    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    var addressInput by remember(activeTab.id, activeTab.url) { mutableStateOf(activeTab.url) }
    var detectedDownload by remember { mutableStateOf<DetectedDownload?>(null) }
    val detectedMediaUrls = remember { mutableStateListOf<String>() }
    var blockedAdsCount by remember(activeTab.id) { mutableStateOf(0) }
    var showMediaSheet by remember { mutableStateOf(false) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    val isBookmarked = bookmarks.any { it.url == activeTab.url }
    val currentHost = remember(activeTab.url) { com.velocityx.app.core.browser.AdBlocker.extractHost(activeTab.url) }
    val isSiteShieldActive = adBlockerEnabled && !com.velocityx.app.core.browser.AdBlocker.isSiteAllowlisted(activeTab.url, adBlockAllowlist)

    androidx.compose.runtime.LaunchedEffect(externalUrlToOpen) {
        if (!externalUrlToOpen.isNullOrBlank()) {
            val view = webViews[activeTab.id]
            if (view != null) {
                view.loadUrl(externalUrlToOpen)
            } else {
                val idx = tabs.indexOfFirst { it.id == activeTab.id }
                if (idx >= 0) tabs[idx] = tabs[idx].copy(url = externalUrlToOpen)
            }
            addressInput = externalUrlToOpen
            onConsumeExternalUrl()
        }
    }

    fun normalizeInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "https://duckduckgo.com"
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${URLEncoder.encode(trimmed, "UTF-8")}"
        }
    }

    fun updateTab(id: String, transform: (BrowserTab) -> BrowserTab) {
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx >= 0) tabs[idx] = transform(tabs[idx])
    }

    fun createOrGetWebView(tabId: String, initialUrl: String): WebView {
        return webViews.getOrPut(tabId) {
            WebView(context).apply {
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    setSafeBrowsingEnabled(safeBrowsingEnabled)
                }
                setBackgroundColor(0xFF07090E.toInt())

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase() ?: return false
                        if (safeBrowsingEnabled && scheme != "http" && scheme != "https") {
                            return true // Block unsafe schemes like file://, javascript://, intent://
                        }
                        return false
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): android.webkit.WebResourceResponse? {
                        val reqUrl = request?.url?.toString()
                        val pageUrl = activeTab.url
                        if (com.velocityx.app.core.browser.AdBlocker.shouldBlock(
                                requestUrl = reqUrl,
                                pageUrl = pageUrl,
                                globalEnabled = adBlockerEnabled,
                                allowlist = adBlockAllowlist
                            )
                        ) {
                            view?.post { blockedAdsCount++ }
                            return android.webkit.WebResourceResponse(
                                "text/plain",
                                "UTF-8",
                                java.io.ByteArrayInputStream(ByteArray(0))
                            )
                        }
                        if (reqUrl != null &&
                            com.velocityx.app.core.engine.MediaUrlInspector.isDirectMediaUrl(reqUrl)
                        ) {
                            view?.post {
                                if (reqUrl !in detectedMediaUrls && detectedMediaUrls.size < 25) {
                                    detectedMediaUrls.add(0, reqUrl)
                                }
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        val safeUrl = url ?: return
                        updateTab(tabId) {
                            it.copy(
                                url = safeUrl,
                                isLoading = true,
                                isSecure = safeUrl.startsWith("https://"),
                                canGoBack = view?.canGoBack() == true,
                                canGoForward = view?.canGoForward() == true
                            )
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        val safeUrl = url ?: return
                        val pageTitle = view?.title?.ifBlank { safeUrl } ?: safeUrl
                        updateTab(tabId) {
                            it.copy(
                                url = safeUrl,
                                title = pageTitle,
                                isLoading = false,
                                isSecure = safeUrl.startsWith("https://"),
                                canGoBack = view?.canGoBack() == true,
                                canGoForward = view?.canGoForward() == true
                            )
                        }
                        onRecordHistory(safeUrl, pageTitle)
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        updateTab(tabId) { it.copy(progress = newProgress) }
                    }

                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        if (!title.isNullOrBlank()) {
                            updateTab(tabId) { it.copy(title = title) }
                        }
                    }
                }

                setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                    val validated = SecurityUtils.validateDownloadUrl(url)
                    if (validated.isSuccess) {
                        val validUrl = validated.getOrThrow()
                        val name = SecurityUtils.parseContentDispositionFilename(contentDisposition)
                            ?: SecurityUtils.inferFileNameFromUrl(url, mimeType)
                        val cookies = runCatching {
                            android.webkit.CookieManager.getInstance().getCookie(validUrl)
                        }.getOrNull()
                        detectedDownload = DetectedDownload(
                            url = validUrl,
                            suggestedName = name,
                            contentLength = contentLength,
                            mimeType = mimeType ?: "application/octet-stream",
                            referer = this.url,
                            cookieHeader = cookies,
                            userAgent = userAgent?.ifBlank { null }
                        )
                    }
                })

                loadUrl(initialUrl)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViews.values.forEach { it.destroy() }
            webViews.clear()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VelocityColors.Background)
    ) {
        // Tab bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VelocityColors.NavBackground)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                tabs.forEach { tab ->
                    val selected = tab.id == activeTab.id
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) VelocityColors.SurfaceElevated else Color.Transparent)
                            .clickable { activeTabId = tab.id }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tab.title.take(18),
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) VelocityColors.TextPrimary else VelocityColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (tabs.size > 1) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Close Tab",
                                tint = VelocityColors.TextMuted,
                                modifier = Modifier
                                    .size(13.dp)
                                    .clickable {
                                        webViews.remove(tab.id)?.destroy()
                                        tabs.remove(tab)
                                        if (activeTabId == tab.id) {
                                            activeTabId = tabs.first().id
                                        }
                                    }
                            )
                        }
                    }
                }
            }
            IconButton(
                onClick = {
                    val newTab = BrowserTab(id = UUID.randomUUID().toString())
                    tabs.add(newTab)
                    activeTabId = newTab.id
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "New Tab", tint = VelocityColors.ElectricBlueLight, modifier = Modifier.size(18.dp))
            }
        }

        // Address & navigation toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VelocityColors.Surface)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { webViews[activeTab.id]?.goBack() },
                enabled = activeTab.canGoBack,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    Icons.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = if (activeTab.canGoBack) VelocityColors.TextPrimary else VelocityColors.TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { webViews[activeTab.id]?.goForward() },
                enabled = activeTab.canGoForward,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    Icons.Rounded.ArrowForward,
                    contentDescription = "Forward",
                    tint = if (activeTab.canGoForward) VelocityColors.TextPrimary else VelocityColors.TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(VelocityColors.SurfaceElevated)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (activeTab.isSecure) Icons.Rounded.Lock else Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = if (activeTab.isSecure) VelocityColors.Success else VelocityColors.Warning,
                    modifier = Modifier.size(14.dp)
                )
                if (currentHost != null) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isSiteShieldActive) {
                            if (blockedAdsCount > 0) "🛡$blockedAdsCount" else "🛡"
                        } else "⊘",
                        fontSize = 11.sp,
                        color = if (isSiteShieldActive) VelocityColors.ElectricBlueLight else VelocityColors.TextMuted,
                        modifier = Modifier.clickable {
                            onToggleAdBlockForSite(currentHost)
                            webViews[activeTab.id]?.reload()
                        }
                    )
                }
                Spacer(Modifier.width(6.dp))
                BasicTextField(
                    value = addressInput,
                    onValueChange = { addressInput = it },
                    singleLine = true,
                    textStyle = TextStyle(color = VelocityColors.TextPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(VelocityColors.ElectricBlue),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            val target = normalizeInput(addressInput)
                            addressInput = target
                            webViews[activeTab.id]?.loadUrl(target)
                        }
                    ),
                    modifier = Modifier.weight(1f)
                )
            }

            IconButton(
                onClick = { webViews[activeTab.id]?.reload() },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = VelocityColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = { onToggleBookmark(activeTab.url, activeTab.title) },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    contentDescription = "Bookmark",
                    tint = if (isBookmarked) VelocityColors.ElectricBlueLight else VelocityColors.TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { showBookmarksDialog = true },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(Icons.Rounded.Bookmark, contentDescription = "Bookmarks", tint = VelocityColors.TextSecondary, modifier = Modifier.size(17.dp))
            }
            IconButton(
                onClick = { showHistoryDialog = true },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(Icons.Rounded.History, contentDescription = "History", tint = VelocityColors.TextSecondary, modifier = Modifier.size(17.dp))
            }
            if (detectedMediaUrls.isNotEmpty()) {
                IconButton(
                    onClick = { showMediaSheet = true },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = "Detected Media",
                        tint = VelocityColors.ElectricBlueLight,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        if (activeTab.isLoading && activeTab.progress in 1..99) {
            LinearProgressIndicator(
                progress = { activeTab.progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = VelocityColors.ElectricBlue,
                trackColor = VelocityColors.Surface
            )
        }

        // WebView container
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val currentView = remember(activeTab.id) { createOrGetWebView(activeTab.id, activeTab.url) }
            AndroidView(
                factory = { currentView },
                update = { view ->
                    if (view.parent == null) view.requestLayout()
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    // Download confirmation dialog
    detectedDownload?.let { dl ->
        AlertDialog(
            onDismissRequest = { detectedDownload = null },
            containerColor = VelocityColors.Surface,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Download, contentDescription = null, tint = VelocityColors.ElectricBlue)
                    Spacer(Modifier.width(8.dp))
                    Text("Download with Velocity X?", style = MaterialTheme.typography.titleMedium)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(dl.suggestedName, fontWeight = FontWeight.SemiBold, color = VelocityColors.TextPrimary)
                    Text("Size: ${FormatUtils.formatBytes(dl.contentLength)}", fontSize = 12.sp, color = VelocityColors.TextSecondary)
                    Text("Type: ${dl.mimeType}", fontSize = 12.sp, color = VelocityColors.TextMuted)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onEnqueueDownload(dl.url, dl.suggestedName, dl.referer, dl.cookieHeader, dl.userAgent)
                        detectedDownload = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    Text("Download", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { detectedDownload = null }) {
                    Text("Cancel", color = VelocityColors.TextSecondary)
                }
            }
        )
    }

    if (showBookmarksDialog) {
        AlertDialog(
            onDismissRequest = { showBookmarksDialog = false },
            containerColor = VelocityColors.Surface,
            title = { Text("Bookmarks", style = MaterialTheme.typography.titleMedium) },
            text = {
                if (bookmarks.isEmpty()) {
                    Text("No bookmarks saved yet.", color = VelocityColors.TextSecondary, fontSize = 13.sp)
                } else {
                    LazyColumn(modifier = Modifier.height(260.dp)) {
                        items(bookmarks, key = { it.id }) { bm ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        webViews[activeTab.id]?.loadUrl(bm.url)
                                        showBookmarksDialog = false
                                    }
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(bm.title, fontSize = 13.sp, color = VelocityColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(bm.url, fontSize = 11.sp, color = VelocityColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBookmarksDialog = false }) {
                    Text("Close", color = VelocityColors.ElectricBlueLight)
                }
            }
        )
    }

    if (showHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showHistoryDialog = false },
            containerColor = VelocityColors.Surface,
            title = { Text("Browser History", style = MaterialTheme.typography.titleMedium) },
            text = {
                if (history.isEmpty()) {
                    Text("No browsing history yet.", color = VelocityColors.TextSecondary, fontSize = 13.sp)
                } else {
                    LazyColumn(modifier = Modifier.height(260.dp)) {
                        items(history, key = { it.id }) { entry ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        webViews[activeTab.id]?.loadUrl(entry.url)
                                        showHistoryDialog = false
                                    }
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(entry.title, fontSize = 13.sp, color = VelocityColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.url, fontSize = 11.sp, color = VelocityColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistoryDialog = false }) {
                    Text("Close", color = VelocityColors.ElectricBlueLight)
                }
            }
        )
    }

    if (showMediaSheet) {
        AlertDialog(
            onDismissRequest = { showMediaSheet = false },
            containerColor = VelocityColors.Surface,
            title = { Text("Detected Media (${detectedMediaUrls.size})", style = MaterialTheme.typography.titleMedium) },
            text = {
                if (detectedMediaUrls.isEmpty()) {
                    Text("No direct media URLs detected yet.", color = VelocityColors.TextSecondary, fontSize = 13.sp)
                } else {
                    LazyColumn(modifier = Modifier.height(260.dp)) {
                        items(detectedMediaUrls, key = { it }) { mediaUrl ->
                            val label = SecurityUtils.inferFileNameFromUrl(mediaUrl)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val cookies = runCatching {
                                            android.webkit.CookieManager.getInstance().getCookie(mediaUrl)
                                        }.getOrNull()
                                        onEnqueueDownload(
                                            mediaUrl,
                                            label,
                                            activeTab.url,
                                            cookies,
                                            webViews[activeTab.id]?.settings?.userAgentString
                                        )
                                        showMediaSheet = false
                                    }
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(label, fontSize = 13.sp, color = VelocityColors.ElectricBlueLight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(mediaUrl, fontSize = 10.sp, color = VelocityColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    detectedMediaUrls.clear()
                    showMediaSheet = false
                }) {
                    Text("Clear", color = VelocityColors.TextSecondary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMediaSheet = false }) {
                    Text("Close", color = VelocityColors.ElectricBlueLight)
                }
            }
        )
    }
}
