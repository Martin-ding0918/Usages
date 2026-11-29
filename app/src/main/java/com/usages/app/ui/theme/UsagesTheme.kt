package com.usages.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object UsagesColors {
    val Background = Color(0xFF0B1120)
    val Surface = Color(0xFF0F172A)
    val CardSurface = Color(0xFF152036)
    val CardSurfaceHigh = Color(0xFF1C2A45)
    val CardBorder = Color(0xFF263550)
    val SkyAccent = Color(0xFF38BDF8)
    val HealthyGreen = Color(0xFF10B981)
    val WarningAmber = Color(0xFFF59E0B)
    val DangerRose = Color(0xFFF43F5E)
    val TrackDark = Color(0xFF24324D)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
}

private val UsagesDarkColorScheme = darkColorScheme(
    primary = UsagesColors.SkyAccent,
    onPrimary = Color(0xFF042235),
    primaryContainer = Color(0xFF0C3550),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = UsagesColors.HealthyGreen,
    onSecondary = Color(0xFF042419),
    secondaryContainer = Color(0xFF123632),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = UsagesColors.WarningAmber,
    onTertiary = Color(0xFF2B1B02),
    tertiaryContainer = Color(0xFF3A2A0E),
    onTertiaryContainer = Color(0xFFFDE68A),
    background = UsagesColors.Background,
    onBackground = UsagesColors.TextPrimary,
    surface = UsagesColors.Surface,
    onSurface = UsagesColors.TextPrimary,
    surfaceVariant = UsagesColors.CardSurfaceHigh,
    onSurfaceVariant = UsagesColors.TextSecondary,
    surfaceContainerLowest = Color(0xFF080D1A),
    surfaceContainerLow = Color(0xFF111A2E),
    surfaceContainer = UsagesColors.CardSurface,
    surfaceContainerHigh = UsagesColors.CardSurfaceHigh,
    surfaceContainerHighest = Color(0xFF243454),
    outline = Color(0xFF3B4D6E),
    outlineVariant = UsagesColors.CardBorder,
    error = UsagesColors.DangerRose,
    onError = Color(0xFF3B0812),
    errorContainer = Color(0xFF4C1421),
    onErrorContainer = Color(0xFFFECDD3)
)

@Composable
fun UsagesTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = UsagesDarkColorScheme,
        content = content
    )
}
