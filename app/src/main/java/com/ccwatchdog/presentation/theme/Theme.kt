package com.ccwatchdog.presentation.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ccwatchdog.R

// Палитра «ночная приборная панель» — см. DESIGN.md
private val Background = Color(0xFF0B0D10)
private val Surface = Color(0xFF12151A)
private val SurfaceContainer = Color(0xFF181C22)
private val SurfaceContainerHigh = Color(0xFF20252D)
private val Outline = Color(0xFF2C323B)
private val OnSurface = Color(0xFFE8EAED)
private val OnSurfaceVariant = Color(0xFF9AA3AE)
private val Amber = Color(0xFFFFB547)
private val OnAmber = Color(0xFF241600)
private val Red = Color(0xFFFF6B5E)

private val Scheme = darkColorScheme(
    primary = Amber,
    onPrimary = OnAmber,
    primaryContainer = Color(0xFF3A2A0E),
    onPrimaryContainer = Color(0xFFFFDDA8),
    secondary = OnSurfaceVariant,
    onSecondary = Background,
    secondaryContainer = SurfaceContainerHigh,
    onSecondaryContainer = OnSurface,
    background = Background,
    onBackground = OnSurface,
    surface = Surface,
    onSurface = OnSurface,
    surfaceVariant = SurfaceContainer,
    onSurfaceVariant = OnSurfaceVariant,
    surfaceContainerLowest = Background,
    surfaceContainerLow = Surface,
    surfaceContainer = SurfaceContainer,
    surfaceContainerHigh = SurfaceContainerHigh,
    surfaceContainerHighest = Color(0xFF272D36),
    outline = Outline,
    outlineVariant = Color(0xFF22272E),
    error = Red,
    onError = Color(0xFF2B0603),
    errorContainer = Color(0xFF3D1512),
    onErrorContainer = Color(0xFFFFD2CC),
)

/** Цвета статусов проверки — первичный элемент интерфейса. */
@Immutable
data class StatusColors(
    val ok: Color = Color(0xFF5FD38D),
    val unverified: Color = Color(0xFF8E9BFF),
    val unsupported: Color = Color(0xFF6B7480),
    val error: Color = Red,
    val live: Color = Amber,
)

val LocalStatusColors = staticCompositionLocalOf { StatusColors() }

// IBM Plex Sans: технический характер и полноценная кириллица.
private val Plex = FontFamily(
    Font(R.font.plex_regular, FontWeight.Normal),
    Font(R.font.plex_medium, FontWeight.Medium),
    Font(R.font.plex_semibold, FontWeight.SemiBold),
)

/** Цифры приборов: IBM Plex Sans Condensed. */
val GaugeFont = FontFamily(
    Font(R.font.plex_condensed_medium, FontWeight.Medium),
    Font(R.font.plex_condensed_semibold, FontWeight.SemiBold),
)

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0, family: FontFamily = Plex) =
    TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)

private val AppTypography = Typography(
    displayLarge = style(72, 76, FontWeight.SemiBold, -1.0, GaugeFont),
    displayMedium = style(56, 60, FontWeight.SemiBold, -0.5, GaugeFont),
    displaySmall = style(40, 44, FontWeight.SemiBold, 0.0, GaugeFont),
    headlineLarge = style(32, 38, FontWeight.SemiBold),
    headlineMedium = style(28, 34, FontWeight.SemiBold),
    headlineSmall = style(24, 30, FontWeight.SemiBold),
    titleLarge = style(22, 28, FontWeight.SemiBold),
    titleMedium = style(18, 24, FontWeight.Medium, 0.1),
    titleSmall = style(16, 22, FontWeight.Medium, 0.1),
    bodyLarge = style(18, 26, FontWeight.Normal),
    bodyMedium = style(16, 22, FontWeight.Normal),
    bodySmall = style(14, 20, FontWeight.Normal),
    labelLarge = style(16, 20, FontWeight.Medium, 0.2),
    labelMedium = style(14, 18, FontWeight.Medium, 0.3),
    labelSmall = style(12, 16, FontWeight.Medium, 0.4),
)

@Composable
fun WatchdogTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStatusColors provides StatusColors()) {
        MaterialTheme(colorScheme = Scheme, typography = AppTypography) {
            CompositionLocalProvider(LocalContentColor provides Scheme.onBackground, content = content)
        }
    }
}
