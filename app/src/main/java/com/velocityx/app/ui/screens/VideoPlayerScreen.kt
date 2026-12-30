package com.velocityx.app.ui.screens

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.DownloadStatus
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.components.StatusBadge
import com.velocityx.app.ui.theme.VelocityColors

/**
 * In-app Watch While Downloading video/audio player.
 * Completed files play directly from local storage (publicUri).
 * Active/paused downloads stream live from the remote URL while Velocity X
 * keeps downloading the full file in parallel in the background.
 */
@Composable
fun VideoPlayerScreen(
    item: DownloadItem,
    onBack: () -> Unit,
    onOpenExternal: (DownloadItem) -> Unit
) {
    val context = LocalContext.current
    var isBuffering by remember { mutableStateOf(true) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    val playbackUri: Uri = remember(item.id, item.status, item.publicUri, item.finalUrl, item.url) {
        when {
            item.status == DownloadStatus.COMPLETED && !item.publicUri.isNullOrBlank() ->
                Uri.parse(item.publicUri)
            else -> Uri.parse(item.finalUrl?.ifBlank { null } ?: item.url)
        }
    }

    val requestHeaders: Map<String, String> = remember(item.id, item.status) {
        if (item.status == DownloadStatus.COMPLETED && !item.publicUri.isNullOrBlank()) {
            emptyMap()
        } else {
            buildMap {
                if (!item.requestUserAgent.isNullOrBlank()) put("User-Agent", item.requestUserAgent)
                if (!item.referer.isNullOrBlank()) put("Referer", item.referer)
                if (!item.cookieHeader.isNullOrBlank()) put("Cookie", item.cookieHeader)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            videoViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Top header bar with live download telemetry
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VelocityColors.NavBackground)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = VelocityColors.TextPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusBadge(item.status)
                            if (item.status.isActive) {
                                Text(
                                    text = "${FormatUtils.formatSpeed(item.currentSpeedBps)} • ${(item.progress * 100).toInt()}%",
                                    fontSize = 11.sp,
                                    color = VelocityColors.ElectricBlueLight,
                                    fontWeight = FontWeight.SemiBold
                                )
                            } else if (item.status == DownloadStatus.COMPLETED) {
                                Text(
                                    text = "Playing from Velocity X folder",
                                    fontSize = 11.sp,
                                    color = VelocityColors.Success
                                )
                            } else {
                                Text(
                                    text = "Live streaming while paused (${(item.progress * 100).toInt()}%)",
                                    fontSize = 11.sp,
                                    color = VelocityColors.TextSecondary
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = { onOpenExternal(item) }) {
                    Icon(
                        Icons.Rounded.OpenInNew,
                        contentDescription = "Open External Player",
                        tint = VelocityColors.ElectricBlueLight
                    )
                }
            }

            if (item.status != DownloadStatus.COMPLETED) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = VelocityColors.ElectricBlue,
                    trackColor = VelocityColors.SurfaceElevated
                )
            }
        }

        // Video player area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            if (playbackError == null) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            val controller = MediaController(ctx)
                            controller.setAnchorView(this)
                            setMediaController(controller)
                            setOnPreparedListener { mp ->
                                isBuffering = false
                                mp.isLooping = false
                                start()
                            }
                            setOnInfoListener { _, what, _ ->
                                when (what) {
                                    android.media.MediaPlayer.MEDIA_INFO_BUFFERING_START -> isBuffering = true
                                    android.media.MediaPlayer.MEDIA_INFO_BUFFERING_END,
                                    android.media.MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> isBuffering = false
                                }
                                false
                            }
                            setOnErrorListener { _, what, extra ->
                                isBuffering = false
                                playbackError = "Unable to play this video format inside the built-in player (code $what/$extra). Try opening in an external player like VLC or MX Player."
                                true
                            }
                            if (requestHeaders.isNotEmpty()) {
                                setVideoURI(playbackUri, requestHeaders)
                            } else {
                                setVideoURI(playbackUri)
                            }
                            videoViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (isBuffering) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = VelocityColors.ElectricBlueLight)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (item.status == DownloadStatus.COMPLETED) "Loading video..." else "Buffering live stream...",
                            fontSize = 12.sp,
                            color = VelocityColors.TextSecondary
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = playbackError!!,
                        fontSize = 13.sp,
                        color = VelocityColors.Warning
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { onOpenExternal(item) },
                        colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
                    ) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = Color(0xFF031326), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open External Player", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
