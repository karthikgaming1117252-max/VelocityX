package com.velocityx.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.core.model.ChunkStatus
import com.velocityx.app.core.model.DownloadChunk
import com.velocityx.app.core.model.DownloadPriority
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.SpeedSample
import com.velocityx.app.core.security.SecurityUtils
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    borderColor: Color = VelocityColors.GlassBorder,
    backgroundColor: Color = VelocityColors.Surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content
        )
    }
}

@Composable
fun StatusBadge(status: DownloadStatus, modifier: Modifier = Modifier) {
    val (bg, fg, label) = when (status) {
        DownloadStatus.DOWNLOADING -> Triple(VelocityColors.ElectricBlueDim, VelocityColors.ElectricBlueLight, "ACTIVE")
        DownloadStatus.PROBING -> Triple(VelocityColors.ElectricBlueDim, VelocityColors.ElectricBlueLight, "PROBING")
        DownloadStatus.MERGING -> Triple(Color(0x33F59E0B), VelocityColors.Warning, "MERGING")
        DownloadStatus.VERIFYING -> Triple(Color(0x33F59E0B), VelocityColors.Warning, "VERIFYING")
        DownloadStatus.QUEUED -> Triple(Color(0x2294A3B8), VelocityColors.TextSecondary, "QUEUED")
        DownloadStatus.PAUSED -> Triple(Color(0x2294A3B8), VelocityColors.TextSecondary, "PAUSED")
        DownloadStatus.COMPLETED -> Triple(Color(0x2622C55E), VelocityColors.Success, "DONE")
        DownloadStatus.FAILED -> Triple(Color(0x26EF4444), VelocityColors.Danger, "FAILED")
        DownloadStatus.CANCELED -> Triple(Color(0x225B6B82), VelocityColors.TextMuted, "CANCELED")
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            color = fg
        )
    }
}

@Composable
fun ModeSelectorRow(
    selected: EngineMode,
    onSelect: (EngineMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        EngineMode.entries.forEach { mode ->
            val isSelected = mode == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSelected) VelocityColors.ElectricBlueDim else VelocityColors.SurfaceElevated
                    )
                    .border(
                        width = 1.dp,
                        color = if (isSelected) VelocityColors.ElectricBlue else VelocityColors.GlassBorder,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable { onSelect(mode) }
                    .padding(vertical = 9.dp, horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = mode.displayName,
                    fontSize = 9.sp,
                    maxLines = 1,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) VelocityColors.ElectricBlueLight else VelocityColors.TextSecondary
                )
            }
        }
    }
}

@Composable
fun SpeedSparkline(
    samples: List<SpeedSample>,
    modifier: Modifier = Modifier,
    lineColor: Color = VelocityColors.ElectricBlue
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Subtle baseline grid lines
        drawLine(
            color = VelocityColors.GlassBorder.copy(alpha = 0.5f),
            start = Offset(0f, h * 0.5f),
            end = Offset(w, h * 0.5f),
            strokeWidth = 1f
        )
        drawLine(
            color = VelocityColors.GlassBorder.copy(alpha = 0.8f),
            start = Offset(0f, h - 1f),
            end = Offset(w, h - 1f),
            strokeWidth = 1f
        )

        if (samples.size < 2) return@Canvas
        val maxSpeed = (samples.maxOfOrNull { it.speedBps } ?: 1L).coerceAtLeast(1L).toFloat()
        val stepX = w / (samples.size - 1).coerceAtLeast(1)

        val linePath = Path()
        val fillPath = Path()

        samples.forEachIndexed { idx, sample ->
            val x = idx * stepX
            val norm = (sample.speedBps.toFloat() / maxSpeed).coerceIn(0f, 1f)
            val y = h - 4f - (norm * (h - 12f))
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.25f), Color.Transparent)
            )
        )
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 3f, cap = StrokeCap.Round)
        )
    }
}

@Composable
fun ArcProgressGauge(
    progress: Float,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 9.dp
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 350),
        label = "arcGauge"
    )
    Canvas(modifier = modifier) {
        val stroke = strokeWidth.toPx()
        val arcSize = Size(size.width - stroke, size.height - stroke)
        val topLeft = Offset(stroke / 2f, stroke / 2f)
        drawArc(
            color = VelocityColors.SurfaceElevated,
            startAngle = 140f,
            sweepAngle = 260f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        if (animated > 0f) {
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        VelocityColors.ElectricBlue,
                        VelocityColors.ElectricBlueLight,
                        VelocityColors.ElectricBlue
                    )
                ),
                startAngle = 140f,
                sweepAngle = 260f * animated,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * Real-time visualizer showing each independent byte-range chunk's actual progress.
 */
@Composable
fun ChunkMapVisualizer(
    chunks: List<DownloadChunk>,
    modifier: Modifier = Modifier
) {
    if (chunks.isEmpty()) return
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(VelocityColors.SurfaceElevated)
    ) {
        val count = chunks.size
        val gap = if (count > 16) 1.5f else 3f
        val totalGap = gap * (count - 1).coerceAtLeast(0)
        val cellWidth = ((size.width - totalGap) / count).coerceAtLeast(1f)

        chunks.forEachIndexed { idx, chunk ->
            val x = idx * (cellWidth + gap)
            drawRoundRect(
                color = Color(0xFF1A2433),
                topLeft = Offset(x, 0f),
                size = Size(cellWidth, size.height),
                cornerRadius = CornerRadius(3f, 3f)
            )
            val fillColor = when (chunk.status) {
                ChunkStatus.COMPLETED -> VelocityColors.Success
                ChunkStatus.ACTIVE -> VelocityColors.ElectricBlue
                ChunkStatus.FAILED -> VelocityColors.Danger
                ChunkStatus.PENDING -> VelocityColors.TextMuted.copy(alpha = 0.35f)
            }
            val pct = when {
                chunk.status == ChunkStatus.COMPLETED -> 1f
                chunk.progress > 0f -> chunk.progress
                else -> 0f
            }
            if (pct > 0f) {
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(x, 0f),
                    size = Size(cellWidth * pct.coerceIn(0.05f, 1f), size.height),
                    cornerRadius = CornerRadius(3f, 3f)
                )
            }
        }
    }
}

@Composable
fun AddDownloadDialog(
    initialUrl: String = "",
    defaultMode: EngineMode = EngineMode.TURBO,
    existingDownloads: List<com.velocityx.app.core.model.DownloadItem> = emptyList(),
    onRunXRay: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit = {},
    onAdd: (url: String, fileName: String?, mode: EngineMode, priority: DownloadPriority, sha256: String?, mirrorUrls: List<String>) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var fileName by remember { mutableStateOf("") }
    var sha256 by remember { mutableStateOf("") }
    var mirrorText by remember { mutableStateOf("") }
    var mode by remember(defaultMode) { mutableStateOf(defaultMode) }
    var priority by remember { mutableStateOf(DownloadPriority.NORMAL) }
    var error by remember { mutableStateOf<String?>(null) }

    val duplicateMatch = remember(url, fileName, existingDownloads) {
        if (url.isBlank()) null else com.velocityx.app.core.util.SmartFolderRouter.findDuplicate(existingDownloads, url, fileName)
    }

    val inspection = remember(url) {
        if (url.isBlank()) null else com.velocityx.app.core.engine.MediaUrlInspector.inspect(url)
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = VelocityColors.ElectricBlue,
        unfocusedBorderColor = VelocityColors.GlassBorder,
        focusedTextColor = VelocityColors.TextPrimary,
        unfocusedTextColor = VelocityColors.TextPrimary,
        focusedLabelColor = VelocityColors.ElectricBlueLight,
        unfocusedLabelColor = VelocityColors.TextSecondary,
        cursorColor = VelocityColors.ElectricBlue
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VelocityColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bolt, contentDescription = null, tint = VelocityColors.ElectricBlue)
                Spacer(Modifier.width(8.dp))
                Text("New Download", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        error = null
                    },
                    label = { Text("HTTP / HTTPS / .m3u8 URL") },
                    singleLine = true,
                    colors = fieldColors,
                    trailingIcon = {
                        IconButton(onClick = {
                            val pasted = clipboard.getText()?.text
                            if (!pasted.isNullOrBlank()) {
                                url = SecurityUtils.extractUrlFromText(pasted) ?: pasted.trim()
                                error = null
                            }
                        }) {
                            Icon(
                                Icons.Rounded.ContentPaste,
                                contentDescription = "Paste URL",
                                tint = VelocityColors.ElectricBlueLight
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (inspection?.kind == com.velocityx.app.core.engine.UrlKind.HLS_STREAM) {
                    Text(
                        text = "HLS (.m3u8) stream detected — non-DRM segments will download in parallel and merge.",
                        color = VelocityColors.ElectricBlueLight,
                        fontSize = 11.sp
                    )
                } else if (inspection?.kind == com.velocityx.app.core.engine.UrlKind.SOCIAL_PLATFORM_PAGE) {
                    Text(
                        text = inspection.message ?: "This is a webpage link, not a direct video file.",
                        color = VelocityColors.Warning,
                        fontSize = 11.sp
                    )
                }
                if (duplicateMatch != null) {
                    Text(
                        text = "Duplicate warning: \"${duplicateMatch.fileName}\" already exists (${duplicateMatch.status.name}).",
                        color = VelocityColors.Warning,
                        fontSize = 11.sp
                    )
                }
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("Filename (optional)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = mirrorText,
                    onValueChange = { mirrorText = it },
                    label = { Text("Mirror URLs (optional, one per line)") },
                    minLines = 1,
                    maxLines = 3,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = sha256,
                    onValueChange = {
                        sha256 = it
                        error = null
                    },
                    label = { Text("Expected SHA-256 (optional)") },
                    singleLine = true,
                    leadingIcon = {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = VelocityColors.TextMuted)
                    },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Engine Mode", style = MaterialTheme.typography.labelMedium)
                ModeSelectorRow(selected = mode, onSelect = { mode = it })

                Text("Priority", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    DownloadPriority.entries.forEach { p ->
                        val active = p == priority
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) VelocityColors.ElectricBlueDim else VelocityColors.SurfaceElevated)
                                .border(
                                    1.dp,
                                    if (active) VelocityColors.ElectricBlue else VelocityColors.GlassBorder,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { priority = p }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = p.label,
                                fontSize = 12.sp,
                                color = if (active) VelocityColors.ElectricBlueLight else VelocityColors.TextSecondary,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                if (error != null) {
                    Text(error!!, color = VelocityColors.Danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (inspection?.kind == com.velocityx.app.core.engine.UrlKind.SOCIAL_PLATFORM_PAGE) {
                Button(
                    onClick = {
                        val validUrl = SecurityUtils.validateDownloadUrl(url)
                        if (validUrl.isSuccess) {
                            onOpenInBrowser(validUrl.getOrThrow())
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                ) {
                    Text("Open in Browser", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = {
                            val validUrl = SecurityUtils.validateDownloadUrl(url)
                            if (validUrl.isSuccess) onRunXRay(validUrl.getOrThrow())
                            else error = validUrl.exceptionOrNull()?.message ?: "Invalid URL"
                        }
                    ) {
                        Text("X-Ray", color = VelocityColors.ElectricBlueLight, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val validUrl = SecurityUtils.validateDownloadUrl(url)
                            if (validUrl.isFailure) {
                                error = validUrl.exceptionOrNull()?.message ?: "Invalid URL"
                                return@Button
                            }
                            val cleanHash = sha256.trim().takeIf { it.isNotEmpty() }
                            if (cleanHash != null && !SecurityUtils.isValidSha256(cleanHash)) {
                                error = "SHA-256 must be 64 hex characters"
                                return@Button
                            }
                            val mirrors = mirrorText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                            onAdd(validUrl.getOrThrow(), fileName.trim().ifBlank { null }, mode, priority, cleanHash, mirrors)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                    ) {
                        Text("Start Download", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = VelocityColors.TextSecondary)
            }
        }
    )
}

@Composable
fun AboutCreditsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VelocityColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = VelocityColors.ElectricBlue)
                Spacer(Modifier.width(8.dp))
                Text("About Velocity X", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 12.dp,
                    borderColor = VelocityColors.ElectricBlue.copy(alpha = 0.35f)
                ) {
                    Text(
                        text = "CREATED BY",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = VelocityColors.TextMuted
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "KARTHIK",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.2.sp,
                        color = VelocityColors.ElectricBlueLight
                    )
                    Text(
                        text = "GitHub: karthikgaming1117252-max/VelocityX",
                        fontSize = 11.sp,
                        color = VelocityColors.TextMuted
                    )
                }

                Text(
                    text = "BUILD DETAILS",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = VelocityColors.TextMuted
                )
                BuildDetailLine("Version", "v${com.velocityx.app.BuildConfig.VERSION_NAME} (build ${com.velocityx.app.BuildConfig.VERSION_CODE})")
                BuildDetailLine("Android", "Min Android 10 (API 29) • Target Android 16 (API 36)")
                BuildDetailLine("Engine", "HTTP/1.1 Parallel Range (up to 64 TCP streams)")
                BuildDetailLine("TCP Tuning", "4 MB SO_RCVBUF • 512 KB SO_SNDBUF • TCP_NODELAY")
                BuildDetailLine("I/O Buffers", "512 KB chunk • 1 MB merge • Zero-copy single")
                BuildDetailLine("Large Files", "64-bit offsets (4 GB+ / 50 GB+ supported)")
                BuildDetailLine("Power Tools", "Dual Boost • QR Share • Speed Memory • Inspector")
                BuildDetailLine("Media", "Non-DRM HLS (.m3u8) • Watch While Downloading")
                BuildDetailLine("Storage", "Auto-save to Downloads/Velocity X/ • Synced delete")
                BuildDetailLine("Security", "SHA-256 verification • Path-traversal protection")
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
            ) {
                Text("Close", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun BuildDetailLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 11.sp, color = VelocityColors.TextMuted)
        Spacer(Modifier.width(8.dp))
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = VelocityColors.TextPrimary)
    }
}

@Composable
fun BatchDownloadDialog(
    defaultMode: EngineMode = EngineMode.TURBO,
    onDismiss: () -> Unit,
    onAddBatch: (urls: List<String>, mode: EngineMode) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var rawText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val parsedUrls = remember(rawText) {
        rawText.lineSequence()
            .mapNotNull { line -> SecurityUtils.extractUrlFromText(line.trim()) ?: line.trim().takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) } }
            .distinct()
            .toList()
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = VelocityColors.ElectricBlue,
        unfocusedBorderColor = VelocityColors.GlassBorder,
        focusedTextColor = VelocityColors.TextPrimary,
        unfocusedTextColor = VelocityColors.TextPrimary,
        focusedLabelColor = VelocityColors.ElectricBlueLight,
        unfocusedLabelColor = VelocityColors.TextSecondary,
        cursorColor = VelocityColors.ElectricBlue
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VelocityColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bolt, contentDescription = null, tint = VelocityColors.ElectricBlue)
                Spacer(Modifier.width(8.dp))
                Text("Batch Download Queue", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Paste multiple HTTP/HTTPS/.m3u8 links (one per line) to queue all of them in ${defaultMode.displayName} mode.",
                    fontSize = 12.sp,
                    color = VelocityColors.TextSecondary
                )
                OutlinedTextField(
                    value = rawText,
                    onValueChange = {
                        rawText = it
                        error = null
                    },
                    label = { Text("Download URLs (one per line)") },
                    minLines = 4,
                    maxLines = 8,
                    colors = fieldColors,
                    trailingIcon = {
                        IconButton(onClick = {
                            val pasted = clipboard.getText()?.text
                            if (!pasted.isNullOrBlank()) {
                                rawText = if (rawText.isBlank()) pasted else "$rawText\n$pasted"
                                error = null
                            }
                        }) {
                            Icon(
                                Icons.Rounded.ContentPaste,
                                contentDescription = "Paste URLs",
                                tint = VelocityColors.ElectricBlueLight
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "${parsedUrls.size} valid link(s) detected",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (parsedUrls.isNotEmpty()) VelocityColors.Success else VelocityColors.TextMuted
                )
                if (!error.isNullOrBlank()) {
                    Text(error.orEmpty(), fontSize = 11.sp, color = VelocityColors.Danger)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (parsedUrls.isEmpty()) {
                        error = "Paste at least one valid HTTP/HTTPS URL."
                        return@Button
                    }
                    onAddBatch(parsedUrls, defaultMode)
                },
                colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
            ) {
                Text(
                    text = if (parsedUrls.size > 1) "Queue ${parsedUrls.size} Links" else "Queue All",
                    color = Color(0xFF031326),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = VelocityColors.TextSecondary)
            }
        }
    )
}
