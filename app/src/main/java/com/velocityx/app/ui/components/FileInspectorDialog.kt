package com.velocityx.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velocityx.app.core.security.FileInspectionResult
import com.velocityx.app.core.security.InspectionStatus
import com.velocityx.app.ui.theme.VelocityColors

@Composable
fun FileInspectorDialog(
    fileName: String,
    result: FileInspectionResult,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val badgeColor = when (result.status) {
        InspectionStatus.VERIFIED -> VelocityColors.Success
        InspectionStatus.WARNING_MISMATCH, InspectionStatus.WARNING_CORRUPT -> VelocityColors.Danger
        InspectionStatus.UNKNOWN -> VelocityColors.Warning
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VelocityColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = badgeColor)
                Spacer(Modifier.width(8.dp))
                Text("File Inspector", style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(fileName, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = VelocityColors.TextPrimary)
                Text(result.headline, fontSize = 14.sp, fontWeight = FontWeight.Black, color = badgeColor)
                Text(result.details, fontSize = 12.sp, color = VelocityColors.TextSecondary)
                Text(
                    text = "Detected header: ${result.detectedType}",
                    fontSize = 11.sp,
                    color = VelocityColors.ElectricBlueLight
                )
                if (result.zipEntryCount >= 0) {
                    Text(
                        text = "Archive entries: ${result.zipEntryCount}",
                        fontSize = 11.sp,
                        color = VelocityColors.TextSecondary
                    )
                }
                if (!result.sha256.isNullOrBlank()) {
                    Text(
                        text = "SHA-256: ${result.sha256}",
                        fontSize = 10.sp,
                        color = VelocityColors.TextMuted
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = VelocityColors.ElectricBlue)
            ) {
                Text("Done", color = Color(0xFF031326), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            if (!result.sha256.isNullOrBlank()) {
                TextButton(onClick = { clipboard.setText(AnnotatedString(result.sha256)) }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = VelocityColors.ElectricBlueLight)
                    Spacer(Modifier.width(4.dp))
                    Text("Copy SHA-256", color = VelocityColors.ElectricBlueLight)
                }
            }
        }
    )
}
