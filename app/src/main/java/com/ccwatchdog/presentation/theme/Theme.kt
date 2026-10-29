package com.ccwatchdog.presentation.theme

import android.content.SharedPreferences
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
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
 * Цветовая тема — подсветка щитка (DESIGN.md → Цвет). Мир один — «ночная приборная панель»: графит и светящаяся
 * информация; темы меняют цвет подсветки и оттенок графита. Логотипов и фирменных знаков нет — только цвет.
 * Цвет статуса никогда не совпадает с цветом подсветки: в «Audi» ошибка — оранжевая, в «Škoda» «проверено» — бирюзовое.
 */
@Immutable
data class Palette(
    val id: String,
    val title: String,
    val hint: String,
    /** Хром: выбранный раздел, кнопки, переключатели. */
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    /** Живое значение: числа и дуги приборов. */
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
    val AMBER = Palette(
        "amber", "Янтарь", "Тёплая подсветка, по умолчанию",
        primary = Color(0xFFFFB547), onPrimary = Color(0xFF241600), primaryContainer = Color(0xFF3A2A0E), onPrimaryContainer = Color(0xFFFFDDA8),
        live = Color(0xFFFFB547), ok = Color(0xFF5FD38D), unverified = Color(0xFF8E9BFF), error = Color(0xFFFF6B5E),
        background = Color(0xFF0B0D10), surface = Color(0xFF12151A), container = Color(0xFF181C22), containerHigh = Color(0xFF20252D),
        containerHighest = Color(0xFF272D36), outline = Color(0xFF2C323B), outlineVariant = Color(0xFF22272E),
    )
    val VW = Palette(
        "vw", "Volkswagen", "Синяя подсветка, холодный графит",
        primary = Color(0xFF4DA6FF), onPrimary = Color(0xFF001A33), primaryContainer = Color(0xFF0E2A47), onPrimaryContainer = Color(0xFFCFE5FF),
        live = Color(0xFF6CC0FF), ok = Color(0xFF5FD38D), unverified = Color(0xFFB79CFF), error = Color(0xFFFF6B5E),
        background = Color(0xFF080B11), surface = Color(0xFF0F141C), container = Color(0xFF151B25), containerHigh = Color(0xFF1D2531),
        containerHighest = Color(0xFF243041), outline = Color(0xFF2A3546), outlineVariant = Color(0xFF1E2633),
    )
    val AUDI = Palette(
        "audi", "Audi", "Белые цифры, красные акценты",
        primary = Color(0xFFE8362D), onPrimary = Color(0xFF1F0302), primaryContainer = Color(0xFF3A1210), onPrimaryContainer = Color(0xFFFFD6D2),
        live = Color(0xFFF2F2F0), ok = Color(0xFF5FD38D), unverified = Color(0xFF8E9BFF), error = Color(0xFFFF9F43),
        background = Color(0xFF09090A), surface = Color(0xFF111113), container = Color(0xFF18181B), containerHigh = Color(0xFF212125),
        containerHighest = Color(0xFF29292E), outline = Color(0xFF333339), outlineVariant = Color(0xFF232327),
    )
    val SKODA = Palette(
        "skoda", "Škoda", "Зелёная подсветка, графит с зеленью",
        primary = Color(0xFF78FAAE), onPrimary = Color(0xFF00210F), primaryContainer = Color(0xFF0F3324), onPrimaryContainer = Color(0xFFC9FFE0),
        live = Color(0xFF78FAAE), ok = Color(0xFF5CC8FF), unverified = Color(0xFFB79CFF), error = Color(0xFFFF6B5E),
        background = Color(0xFF080D0B), surface = Color(0xFF0F1613), container = Color(0xFF151D19), containerHigh = Color(0xFF1C2621),
        containerHighest = Color(0xFF23302A), outline = Color(0xFF2A3A32), outlineVariant = Color(0xFF1E2923),
    )
    val ALL = listOf(AMBER, VW, AUDI, SKODA)
    fun byId(id: String?) = ALL.firstOrNull { it.id == id } ?: AMBER
}

/** Стиль экрана «Панель» — как виды цифрового щитка VAG. */
enum class CockpitStyle(val title: String) { CLASSIC("Классика"), PROGRESSIVE("Прогрессив"), SPORT("Спорт"), MINIMAL("Минимум") }

/** Выбор темы и стиля панели (prefs «behavior», ключи theme, cockpit). */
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

private fun scheme(p: Palette) = darkColorScheme(
    primary = p.primary,
    onPrimary = p.onPrimary,
    primaryContainer = p.primaryContainer,
    onPrimaryContainer = p.onPrimaryContainer,
    secondary = Color(0xFF9AA3AE),
    onSecondary = p.background,
    secondaryContainer = p.containerHigh,
    onSecondaryContainer = Color(0xFFE8EAED),
    background = p.background,
    onBackground = Color(0xFFE8EAED),
    surface = p.surface,
    onSurface = Color(0xFFE8EAED),
    surfaceVariant = p.container,
    onSurfaceVariant = Color(0xFF9AA3AE),
    surfaceContainerLowest = p.background,
    surfaceContainerLow = p.surface,
    surfaceContainer = p.container,
    surfaceContainerHigh = p.containerHigh,
    surfaceContainerHighest = p.containerHighest,
    outline = p.outline,
    outlineVariant = p.outlineVariant,
    error = p.error,
    onError = Color(0xFF2B0603),
    errorContainer = p.error.copy(alpha = 0.22f).compositeOverDark(p.surface),
    onErrorContainer = Color(0xFFFFE2DC),
)

private fun Color.compositeOverDark(bg: Color) = Color(
    red = red * alpha + bg.red * (1 - alpha),
    green = green * alpha + bg.green * (1 - alpha),
    blue = blue * alpha + bg.blue * (1 - alpha),
)

/** Цвета статусов проверки — первичный элемент интерфейса. */
@Immutable
data class StatusColors(
    val ok: Color = Palettes.AMBER.ok,
    val unverified: Color = Palettes.AMBER.unverified,
    val unsupported: Color = Color(0xFF6B7480),
    val error: Color = Palettes.AMBER.error,
    val live: Color = Palettes.AMBER.live,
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

/** Смена темы — плавный перелив подсветки (как регулировка подсветки щитка), не мгновенная подмена. */
@Composable
private fun animated(c: Color, label: String): Color =
    animateColorAsState(c, tween(Motion.VIEW + 220, easing = Motion.Standard), label = label).value

@Composable
fun WatchdogTheme(palette: Palette = Palettes.AMBER, content: @Composable () -> Unit) {
    val p = palette.copy(
        primary = animated(palette.primary, "primary"),
        onPrimary = animated(palette.onPrimary, "onPrimary"),
        primaryContainer = animated(palette.primaryContainer, "primaryContainer"),
        live = animated(palette.live, "live"),
        ok = animated(palette.ok, "ok"),
        error = animated(palette.error, "error"),
        background = animated(palette.background, "background"),
        surface = animated(palette.surface, "surface"),
        container = animated(palette.container, "container"),
        containerHigh = animated(palette.containerHigh, "containerHigh"),
        containerHighest = animated(palette.containerHighest, "containerHighest"),
        outline = animated(palette.outline, "outline"),
    )
    val s: ColorScheme = scheme(p)
    CompositionLocalProvider(LocalStatusColors provides StatusColors(ok = p.ok, unverified = p.unverified, error = p.error, live = p.live)) {
        MaterialTheme(colorScheme = s, typography = AppTypography) {
            CompositionLocalProvider(LocalContentColor provides s.onBackground, content = content)
        }
    }
}
