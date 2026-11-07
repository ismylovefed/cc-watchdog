package com.ccwatchdog.presentation.theme

import android.content.SharedPreferences
import androidx.compose.material3.ColorScheme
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Мир «Боковина шины» (DESIGN.md): матовая резина и выпуклая маркировка. Рельеф кодирует правду —
 * живое значение выступает над поверхностью, устаревшее утоплено в неё. Статус — точка балансировки:
 * белая (проверено), жёлтая (не проверено), красная (ошибка). Один цвет действия — мел — только на том,
 * что можно нажать. Оранжевого и янтаря в мире нет.
 */
@Immutable
data class Palette(
    val id: String,
    val title: String,
    val hint: String,
    /** Мел: кнопки, переключатели, выбранный раздел — всё, что можно нажать. */
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    /** Выпуклая маркировка: живые числа и дуги. */
    val live: Color,
    val ok: Color,
    val unverified: Color,
    val error: Color,
    val background: Color,
    val surface: Color,
    val container: Color,
    val containerHigh: Color,
    val containerHighest: Color,
    val outline: Color,
    val outlineVariant: Color,
)

object Palettes {
    val RUBBER = Palette(
        "rubber", "Резина", "Матовая резина, светлая маркировка",
        primary = Color(0xFF3FA9F5), onPrimary = Color(0xFF04213A), primaryContainer = Color(0xFF16344D), onPrimaryContainer = Color(0xFFBEE3FF),
        live = Color(0xFFE6E8E3), ok = Color(0xFFE6E8E3), unverified = Color(0xFFFFD400), error = Color(0xFFF0433A),
        background = Color(0xFF141412), surface = Color(0xFF181816), container = Color(0xFF1C1C19), containerHigh = Color(0xFF22221F),
        containerHighest = Color(0xFF2A2A27), outline = Color(0xFF33332F), outlineVariant = Color(0xFF262623),
    )
    val ALL = listOf(RUBBER)
    fun byId(id: String?) = ALL.firstOrNull { it.id == id } ?: RUBBER
}

/** Стиль экрана «Панель» — как виды цифрового щитка VAG. */
enum class CockpitStyle(val title: String) { CLASSIC("Классика"), PROGRESSIVE("Прогрессив"), SPORT("Спорт"), MINIMAL("Минимум") }

/** Выбор стиля панели (prefs «behavior», ключ cockpit). Палитра одна; ключ theme остаётся для совместимости. */
class ThemeStore(private val prefs: SharedPreferences) {
    private val _p = MutableStateFlow(Palettes.byId(prefs.getString("theme", null)))
    val palette: StateFlow<Palette> = _p
    private val _c = MutableStateFlow(CockpitStyle.entries.firstOrNull { it.name == prefs.getString("cockpit", null) } ?: CockpitStyle.CLASSIC)
    val cockpit: StateFlow<CockpitStyle> = _c

    fun set(p: Palette) {
        _p.value = p
        prefs.edit().putString("theme", p.id).apply()
    }

    fun setCockpit(s: CockpitStyle) {
        _c.value = s
        prefs.edit().putString("cockpit", s.name).apply()
    }
}

/** Цвета резины и маркировки, которых нет в схеме Material. */
@Immutable
data class Rubber(
    /** Утопленная маркировка — темнее резины. */
    val sunk: Color = Color(0xFF5C5E58),
    /** Блик кромки (свет сверху-слева). */
    val highlight: Color = Color(0x2EFFFFFF),
    /** Тень кромки (снизу-справа). */
    val shadow: Color = Color(0xE6000000),
    /** Второстепенная маркировка: подписи, коды. */
    val dim: Color = Color(0xFF8A8D88),
)

val LocalRubber = staticCompositionLocalOf { Rubber() }

/** Демо-режим: значения — расчёт, точки балансировки жёлтые, даже у «проверенных» PID. */
val LocalDemoMode = staticCompositionLocalOf { false }

private fun scheme(p: Palette) = darkColorScheme(
    primary = p.primary,
    onPrimary = p.onPrimary,
    primaryContainer = p.primaryContainer,
    onPrimaryContainer = p.onPrimaryContainer,
    secondary = Color(0xFF8A8D88),
    onSecondary = p.background,
    secondaryContainer = p.containerHigh,
    onSecondaryContainer = Color(0xFFD9DBD6),
    background = p.background,
    onBackground = Color(0xFFD9DBD6),
    surface = p.surface,
    onSurface = Color(0xFFD9DBD6),
    surfaceVariant = p.container,
    onSurfaceVariant = Color(0xFF8A8D88),
    surfaceContainerLowest = p.background,
    surfaceContainerLow = p.surface,
    surfaceContainer = p.container,
    surfaceContainerHigh = p.containerHigh,
    surfaceContainerHighest = p.containerHighest,
    outline = p.outline,
    outlineVariant = p.outlineVariant,
    error = p.error,
    onError = Color(0xFF2B0603),
    errorContainer = Color(0xFF3A1A17),
    onErrorContainer = Color(0xFFFFD6D2),
)

/** Цвета статусов проверки — первичный элемент интерфейса (точки балансировки). */
@Immutable
data class StatusColors(
    val ok: Color = Palettes.RUBBER.ok,
    val unverified: Color = Palettes.RUBBER.unverified,
    val unsupported: Color = Color(0xFF6B6E69),
    val error: Color = Palettes.RUBBER.error,
    val live: Color = Palettes.RUBBER.live,
)

val LocalStatusColors = staticCompositionLocalOf { StatusColors() }

// Exo 2: индустриальный гротеск с полной кириллицей — интерфейс.
val Exo = FontFamily(
    Font(R.font.exo2_regular, FontWeight.Normal),
    Font(R.font.exo2_medium, FontWeight.Medium),
    Font(R.font.exo2_semibold, FontWeight.SemiBold),
    Font(R.font.exo2_bold, FontWeight.Bold),
)

/** Маркировка: Russo One — широкие литеры боковины, числа приборов и заголовки. */
val GaugeFont = FontFamily(Font(R.font.russo_one, FontWeight.Normal))

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0, family: FontFamily = Exo) =
    TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)

private val AppTypography = Typography(
    displayLarge = style(68, 72, FontWeight.Normal, 0.0, GaugeFont),
    displayMedium = style(52, 56, FontWeight.Normal, 0.0, GaugeFont),
    displaySmall = style(38, 42, FontWeight.Normal, 0.0, GaugeFont),
    headlineLarge = style(30, 36, FontWeight.Normal, 1.2, GaugeFont),
    headlineMedium = style(24, 30, FontWeight.Normal, 1.0, GaugeFont),
    headlineSmall = style(20, 26, FontWeight.Normal, 0.8, GaugeFont),
    titleLarge = style(22, 28, FontWeight.SemiBold),
    titleMedium = style(18, 24, FontWeight.SemiBold, 0.1),
    titleSmall = style(16, 22, FontWeight.SemiBold, 0.1),
    bodyLarge = style(18, 26, FontWeight.Normal),
    bodyMedium = style(16, 22, FontWeight.Normal),
    bodySmall = style(14, 20, FontWeight.Normal),
    labelLarge = style(15, 20, FontWeight.SemiBold, 1.2),
    labelMedium = style(13, 18, FontWeight.SemiBold, 1.2),
    labelSmall = style(12, 16, FontWeight.Medium, 1.0),
)

@Composable
fun WatchdogTheme(palette: Palette = Palettes.RUBBER, content: @Composable () -> Unit) {
    val s: ColorScheme = scheme(palette)
    CompositionLocalProvider(
        LocalStatusColors provides StatusColors(ok = palette.ok, unverified = palette.unverified, error = palette.error, live = palette.live),
        LocalRubber provides Rubber(),
    ) {
        MaterialTheme(colorScheme = s, typography = AppTypography) {
            CompositionLocalProvider(LocalContentColor provides s.onBackground, content = content)
        }
    }
}
