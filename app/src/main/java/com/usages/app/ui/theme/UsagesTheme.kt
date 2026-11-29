package com.usages.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.usages.app.core.model.ThemeMode

@Immutable
data class UsagesExtraColors(
    val healthy: Color,
    val warning: Color,
    val danger: Color,
    val accent: Color,
    val progressTrack: Color,
    val chartGrid: Color
)

private val DarkExtraColors = UsagesExtraColors(
    healthy = Color(0xFF10B981),
    warning = Color(0xFFF59E0B),
    danger = Color(0xFFF43F5E),
    accent = Color(0xFF38BDF8),
    progressTrack = Color(0xFF24324D),
    chartGrid = Color(0xFF263550)
)

private val LightExtraColors = UsagesExtraColors(
    healthy = Color(0xFF059669),
    warning = Color(0xFFD97706),
    danger = Color(0xFFE11D48),
    accent = Color(0xFF0284C7),
    progressTrack = Color(0xFFE2E8F0),
    chartGrid = Color(0xFFDCE4F0)
)

private val UsagesDarkColorScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF042235),
    primaryContainer = Color(0xFF0C3550),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = Color(0xFF10B981),
    onSecondary = Color(0xFF042419),
    secondaryContainer = Color(0xFF123632),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = Color(0xFFF59E0B),
    onTertiary = Color(0xFF2B1B02),
    tertiaryContainer = Color(0xFF3A2A0E),
    onTertiaryContainer = Color(0xFFFDE68A),
    background = Color(0xFF0B1120),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0F172A),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1C2A45),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = Color(0xFF080D1A),
    surfaceContainerLow = Color(0xFF111A2E),
    surfaceContainer = Color(0xFF152036),
    surfaceContainerHigh = Color(0xFF1C2A45),
    surfaceContainerHighest = Color(0xFF243454),
    outline = Color(0xFF3B4D6E),
    outlineVariant = Color(0xFF263550),
    error = Color(0xFFF43F5E),
    onError = Color(0xFF3B0812),
    errorContainer = Color(0xFF4C1421),
    onErrorContainer = Color(0xFFFECDD3)
)

private val UsagesLightColorScheme = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF059669),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF065F46),
    tertiary = Color(0xFFD97706),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF78350F),
    background = Color(0xFFF4F7FB),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE8EFF7),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF1F5F9),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = Color(0xFF94A3B8),
    outlineVariant = Color(0xFFDCE4F0),
    error = Color(0xFFE11D48),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF881337)
)

val LocalUsagesExtraColors = staticCompositionLocalOf { DarkExtraColors }

object UsagesThemeExtras {
    val colors: UsagesExtraColors
        @Composable get() = LocalUsagesExtraColors.current
}

@Composable
fun resolveDarkTheme(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun UsagesTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) UsagesDarkColorScheme else UsagesLightColorScheme
    val extraColors = if (darkTheme) DarkExtraColors else LightExtraColors
    CompositionLocalProvider(LocalUsagesExtraColors provides extraColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
