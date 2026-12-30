package com.velocityx.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.core.engine.SpeedRaceArena
import com.velocityx.app.core.engine.SpeedRaceReport
import com.velocityx.app.core.engine.UrlXRayReport
import com.velocityx.app.core.util.FormatUtils
import com.velocityx.app.ui.theme.VelocityColors
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale

@Composable
fun UrlXRayDialog(
    report: UrlXRayReport,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VelocityColors.Surface,
        title = { Text("Pre-Flight URL X-Ray", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(report.suggestedFileName, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VelocityColors.ElectricBlueLight)
                XRayLine("HTTP Status", "${report.statusCode}")
                XRayLine("File Size", if (report.totalBytes > 0L) FormatUtils.formatBytes(report.totalBytes) else "Unknown")
                XRayLine("Content-Type", report.mimeType)
                XRayLine("Range / Resume", if (report.acceptsRanges) "Yes (multi-stream ready)" else "No (single stream)")
                XRayLine("Redirects", "${report.redirectCount}")
                if (report.estimatedSeconds > 0L) {
                    XRayLine("Est. ETA", "${report.estimatedSeconds}s (at recent speed)")
                }
                if (!report.eTag.isNullOrBlank()) {
                    XRayLine("ETag", report.eTag.take(28))
                }
                if (!report.warning.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(report.warning, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = VelocityColors.Danger)
                }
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
private fun XRayLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 11.sp, color = VelocityColors.TextMuted)
        Spacer(Modifier.width(8.dp))
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = VelocityColors.TextPrimary)
    }
}

@Composable
fun SpeedRaceDialog(
    client: OkHttpClient,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<SpeedRaceReport?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = VelocityColors.ElectricBlue,
        unfocusedBorderColor = VelocityColors.GlassBorder,
        focusedTextColor = VelocityColors.TextPrimary,
        unfocusedTextColor = VelocityColors.TextPrimary
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VelocityColors.Surface,
        title = { Text("Speed Race Arena", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Races 1 vs 8 vs 32 vs 64 real HTTP/1.1 TCP streams on a 2 MB sample.",
                    fontSize = 12.sp,
                    color = VelocityColors.TextSecondary
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it; errorMsg = null },
                    label = { Text("Direct HTTP/HTTPS URL") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                if (running) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(color = VelocityColors.ElectricBlue, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Racing 1 → 8 → 32 → 64 streams...", fontSize = 12.sp, color = VelocityColors.ElectricBlueLight)
                    }
                }
                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg.orEmpty(), fontSize = 12.sp, color = VelocityColors.Danger)
                }
                report?.let { r ->
                    val maxSpeed = (r.rows.maxOfOrNull { it.speedBps } ?: 1L).coerceAtLeast(1L)
                    Text(
                        text = "Winner: ${r.bestConnections} streams (${FormatUtils.formatSpeed(r.bestSpeedBps)})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = VelocityColors.Success
                    )
                    r.rows.forEach { row ->
                        val frac = (row.speedBps.toFloat() / maxSpeed.toFloat()).coerceIn(0.05f, 1f)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${row.connections} conn", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = VelocityColors.TextPrimary)
                                Text(
                                    text = "${FormatUtils.formatSpeed(row.speedBps)} (${String.format(Locale.US, "%.2fx", row.speedupVsSingle)})",
                                    fontSize = 11.sp,
                                    color = VelocityColors.ElectricBlueLight
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(VelocityColors.SurfaceElevated)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(frac)
                                        .height(7.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (row.connections == r.bestConnections) VelocityColors.Success else VelocityColors.ElectricBlue)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !running && urlInput.isNotBlank(),
                onClick = {
                    running = true
                    errorMsg = null
                    report = null
                    scope.launch {
                        SpeedRaceArena.runRace(urlInput.trim(), client)
                            .onSuccess { report = it }
                            .onFailure { errorMsg = it.message ?: "Race failed" }
                        running = false
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
            ) {
                Text("Run Race", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = VelocityColors.TextSecondary)
            }
        }
    )
}
