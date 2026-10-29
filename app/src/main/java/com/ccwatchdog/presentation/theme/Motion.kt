package com.ccwatchdog.presentation.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Движение «ночной приборной панели» (DESIGN.md → Движение). Длительности учитывают системную
 * «Скорость анимации»: при отключённых анимациях Compose завершает их сразу, значения не теряются.
 */
object Motion {
    /** Уверенное прибытие: экспоненциальное замедление. Появление, переходы, стрелки. */
    val Arrive = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    /** Стандартная смена состояния Material 3. */
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    /** Уход — быстрее и с ускорением. */
    val Exit = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    const val FEEDBACK = 120
    const val STATE = 240
    const val VIEW = 380
    /** Проход стрелки «зажигание»: до упора и обратно к значению. */
    const val SWEEP_UP = 560
    const val SWEEP_DOWN = 640
}

/**
 * «Зажигание»: как стрелки щитка VW при включении, дуги и шкалы приборов один раз проходят всю шкалу.
 * [wake] — при каждом успешном подключении к машине; каждая плитка показывает проход один раз на подключение,
 * даже если экран «Приборы» откроют позже. До первого подключения прохода нет.
 */
object Ignition {
    private val _token = mutableIntStateOf(0)
    val token: Int get() = _token.intValue
    private val seen = HashMap<String, Int>()

    fun wake() { _token.intValue++ }

    /** true — плитке [key] проход для текущего подключения ещё не показан (и теперь считается показанным). */
    fun claim(key: String): Boolean {
        val t = token
        if (t == 0 || seen[key] == t) return false
        seen[key] = t
        return true
    }
}

/**
 * Положение «стрелки» 0..1 с проходом «зажигания» и плавным следованием за значением.
 * Значение на экране (число) всегда настоящее — анимируется только графика.
 */
@Composable
fun rememberNeedle(target: Float?, key: String): Float {
    val a = remember { Animatable(0f) }
    var sweeping by remember { mutableStateOf(false) }
    val token = Ignition.token
    LaunchedEffect(token) {
        if (!Ignition.claim(key)) return@LaunchedEffect
        sweeping = true
        a.animateTo(1f, tween(Motion.SWEEP_UP, easing = Motion.Standard))
        sweeping = false
    }
    LaunchedEffect(target, sweeping) {
        if (sweeping) return@LaunchedEffect
        val to = target ?: 0f
        val far = kotlin.math.abs(a.value - to) > 0.5f
        a.animateTo(to, tween(if (far) Motion.SWEEP_DOWN else Motion.STATE, easing = Motion.Arrive))
    }
    return a.value
}

/**
 * Появление элемента списка: подъём на 16 dp с проявлением. Задержка по [index] — короткая волна,
 * не больше 6 шагов (общая задержка ≤ 240 мс). Только для обычных колонок, не для прокручиваемых Lazy-списков.
 */
fun Modifier.riseIn(index: Int = 0): Modifier = composed {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index.coerceIn(0, 6) * 40L)
        p.animateTo(1f, tween(Motion.VIEW, easing = Motion.Arrive))
    }
    graphicsLayer {
        alpha = 0.001f + 0.999f * p.value
        translationY = (1f - p.value) * 16.dp.toPx()
    }
}

/** Отклик на нажатие: лёгкое «утапливание» кнопки, как физической клавиши. */
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.96f): Modifier = composed {
    val down by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (down) pressed else 1f, tween(Motion.FEEDBACK, easing = Motion.Standard), label = "press")
    graphicsLayer { scaleX = s; scaleY = s }
}
