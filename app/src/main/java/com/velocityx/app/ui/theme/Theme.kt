package com.velocityx.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object VelocityColors {
    val Background = Color(0xFF07090E)
    val Surface = Color(0xFF0D1117)
    val SurfaceElevated = Color(0xFF131A24)
    val GlassBorder = Color(0xFF1F2B3D)
    val GlassHighlight = Color(0x1A2E9BFF)

    val ElectricBlue = Color(0xFF2E9BFF)
    val ElectricBlueLight = Color(0xFF66B8FF)
    val ElectricBlueDim = Color(0x332E9BFF)

    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF5B6B82)

    val Success = Color(0xFF22C55E)
    val Warning = Color(0xFFF59E0B)
    val Danger = Color(0xFFEF4444)
    val NavBackground = Color(0xFF090D14)
}

private val VelocityDarkColorScheme = darkColorScheme(
    primary = VelocityColors.ElectricBlue,
    onPrimary = Color(0xFF031326),
    primaryContainer = Color(0xFF122C4A),
    onPrimaryContainer = VelocityColors.ElectricBlueLight,
    secondary = VelocityColors.ElectricBlueLight,
    onSecondary = Color(0xFF031326),
    background = VelocityColors.Background,
    onBackground = VelocityColors.TextPrimary,
    surface = VelocityColors.Surface,
    onSurface = VelocityColors.TextPrimary,
    surfaceVariant = VelocityColors.SurfaceElevated,
    onSurfaceVariant = VelocityColors.TextSecondary,
    outline = VelocityColors.GlassBorder,
    error = VelocityColors.Danger
)

private val VelocityTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        letterSpacing = (-0.5).sp,
        color = VelocityColors.TextPrimary
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        letterSpacing = (-0.25).sp,
        color = VelocityColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        color = VelocityColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        color = VelocityColors.TextSecondary
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        color = VelocityColors.TextMuted
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.4.sp,
        color = VelocityColors.TextSecondary
    )
)

@Composable
fun VelocityXTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VelocityDarkColorScheme,
        typography = VelocityTypography,
        content = content
    )
}
