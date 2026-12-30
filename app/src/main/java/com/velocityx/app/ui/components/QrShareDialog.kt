package com.velocityx.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.velocityx.app.core.share.ActiveShareSession
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun QrShareDialog(
    session: ActiveShareSession,
    onStopSharing: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val qrBitmap = remember(session.shareUrl) { generateQrBitmap(session.shareUrl, 512) }

    AlertDialog(
        onDismissRequest = onStopSharing,
        containerColor = VelocityColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Wifi, contentDescription = null, tint = VelocityColors.ElectricBlue)
                Spacer(Modifier.width(8.dp))
                Text("QR Quick Share (No Internet)", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Scan with any iPhone, Android, or laptop on the same Wi-Fi/hotspot to download directly from your phone.",
                    fontSize = 12.sp,
                    color = VelocityColors.TextSecondary
                )
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .padding(12.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR code for ${session.fileName}",
                            modifier = Modifier.size(190.dp)
                        )
                    }
                }
                Text(
                    text = session.fileName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = VelocityColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = session.shareUrl,
                    fontSize = 10.sp,
                    color = VelocityColors.ElectricBlueLight,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Size: ${FormatUtils.formatBytes(session.totalBytes)} • Served: ${FormatUtils.formatBytes(session.bytesServed)}",
                    fontSize = 11.sp,
                    color = VelocityColors.TextMuted
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onStopSharing,
                colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.Danger)
            ) {
                Text("Stop Sharing", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = { clipboard.setText(AnnotatedString(session.shareUrl)) }) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = VelocityColors.ElectricBlueLight, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy URL", color = VelocityColors.ElectricBlueLight)
            }
        }
    )
}

private fun generateQrBitmap(text: String, sizePx: Int): Bitmap? {
    return runCatching {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
            }
        }
        Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }.getOrNull()
}
