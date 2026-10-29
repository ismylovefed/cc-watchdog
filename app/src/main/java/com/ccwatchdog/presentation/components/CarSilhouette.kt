package com.ccwatchdog.presentation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.presentation.theme.Motion
import com.ccwatchdog.vehicle.BodySpec
import com.ccwatchdog.vehicle.CarModel
import com.ccwatchdog.vehicle.Rear

/** Сетка рисования силуэта: 200×56, земля на 55.5; перед машины — слева. */
private const val GRID_W = 200f
private const val GROUND = 55.5f
/**
 * Масштаб: единиц сетки на метр по длине и по высоте (силуэт чуть «вытянут» — так читается на широком экране).
 * Общий для всех моделей, чтобы размеры сравнивались честно; самый высокий кузов (Yeti, 1,69 м) помещается в сетку.
 */
private const val SH = 36.5f
private const val SV = 31f

/** Геометрия силуэта в координатах сетки (уже со сдвигом к центру). */
class CarGeometry(val body: Path, val windows: Path, val wheels: List<Offset>, val wheelR: Float, val head: Offset, val tail: Offset)

/**
 * Силуэт по паспортным пропорциям [BodySpec]: капот, лобовое стекло, крыша и задняя часть по типу кузова,
 * арки колёс. Одна функция на все модели — линии согласованы между собой.
 */
fun carGeometry(s: BodySpec): CarGeometry {
    val l = (s.length * SH).toFloat()
    val h = (s.height * SV).toFloat()
    val x0 = (GRID_W - l) / 2f
    val r = (s.wheel * SV).toFloat()
    val cy = GROUND - r
    val suv = s.rear == Rear.SUV
    val sill = cy - if (suv) 2.5f else 1f
    val fx = (s.frontOverhang * SH).toFloat()
    val rx = ((s.frontOverhang + s.wheelbase) * SH).toFloat()
    val ar = r + 3f
    val roofY = GROUND - h
    val noseY = GROUND - (s.nose * h).toFloat()
    val beltY = GROUND - (s.belt * h).toFloat()
    val deckY = GROUND - (s.deckH * h).toFloat()
    val cowlX = (s.cowl * l).toFloat()
    val r1 = (s.roofStart * l).toFloat()
    val r2 = (s.roofEnd * l).toFloat()
    val deckX = (s.deck * l).toFloat()

    val body = Path().apply {
        moveTo(1.5f, sill)
        lineTo(0.5f, noseY + 6f)
        quadraticTo(0f, noseY + 1f, 5f, noseY)
        quadraticTo(cowlX * 0.5f, noseY - 1.5f, cowlX, beltY)
        quadraticTo(cowlX + (r1 - cowlX) * 0.55f, roofY + 2.5f, r1, roofY)
        quadraticTo((r1 + r2) / 2f, roofY - 0.8f, r2, roofY + 0.3f)
        when (s.rear) {
            Rear.SEDAN -> {
                quadraticTo(r2 + (deckX - r2) * 0.7f, roofY + (deckY - roofY) * 0.25f, deckX, deckY)
                lineTo(l - 3f, deckY - 0.5f)
                quadraticTo(l, deckY, l, deckY + 4f)
            }
            Rear.FASTBACK -> {
                quadraticTo(r2 + (l - r2) * 0.55f, roofY + 1.5f, l - 4f, deckY)
                quadraticTo(l, deckY + 0.5f, l, deckY + 4f)
            }
            Rear.HATCH -> {
                quadraticTo(r2 + (l - r2) * 0.75f, roofY + 0.8f, l - 1f, roofY + h * 0.22f)
                lineTo(l, GROUND - 0.55f * h)
            }
            Rear.WAGON, Rear.SUV -> {
                quadraticTo(l - 1f, roofY + 1f, l - 0.5f, roofY + h * 0.18f)
                lineTo(l, GROUND - 0.5f * h)
            }
        }
        lineTo(l - 0.5f, sill)
        lineTo(rx + ar, sill)
        arcTo(Rect(rx - ar, cy - ar, rx + ar, cy + ar), 0f, -180f, false)
        lineTo(fx + ar, sill)
        arcTo(Rect(fx - ar, cy - ar, fx + ar, cy + ar), 0f, -180f, false)
        close()
        translate(Offset(x0, 0f))
    }

    val wTop = roofY + 3.2f
    val wBelt = beltY - 0.5f
    val bx = (r1 + r2) / 2f + if (s.rear == Rear.SEDAN || s.rear == Rear.FASTBACK) 0f else -2f
    val windows = Path().apply {
        moveTo(cowlX + 5f, wBelt)
        quadraticTo(cowlX + (r1 - cowlX) * 0.65f, wTop + 1.5f, r1 + 2.5f, wTop)
        lineTo(r2 - 1.5f, wTop)
        when (s.rear) {
            Rear.SEDAN -> quadraticTo(r2 + (deckX - r2) * 0.55f, wTop + 1f, deckX - 4f, wBelt)
            Rear.FASTBACK -> quadraticTo(r2 + (l - r2) * 0.4f, wTop + 1f, l * 0.84f, wBelt)
            Rear.HATCH -> { lineTo(l - 9f, wTop + 1.5f); lineTo(l - 8f, wBelt) }
            Rear.WAGON, Rear.SUV -> { lineTo(l - 6f, wTop + 0.5f); lineTo(l - 5f, wBelt) }
        }
        close()
        moveTo(bx + 1f, wTop)
        lineTo(bx - 0.5f, wBelt)
        translate(Offset(x0, 0f))
    }
    val tailY = when (s.rear) {
        Rear.SEDAN, Rear.FASTBACK -> deckY + 3f
        else -> GROUND - 0.58f * h
    }
    return CarGeometry(body, windows, listOf(Offset(x0 + fx, cy), Offset(x0 + rx, cy)), r, Offset(x0 + 2.5f, noseY + 2.5f), Offset(x0 + l - 1f, tailY))
}

/**
 * Силуэт выбранной модели. [active] — связь с машиной: от фары по контуру бежит свет подсветки, затем загораются
 * фара и фонарь; связь пропала — гаснет. [animate] = false — статичный образец (список моделей).
 */
@Composable
fun CarSilhouette(model: CarModel, active: Boolean, modifier: Modifier = Modifier, animate: Boolean = true) {
    val c = LocalStatusColors.current
    val base = MaterialTheme.colorScheme.onSurfaceVariant
    val live = c.live
    val tailColor = c.error
    val geo = remember(model) { carGeometry(model.spec) }
    val lit = remember { Animatable(if (active) 1f else 0f) }
    val glow = remember { Animatable(if (active) 1f else 0f) }
    LaunchedEffect(active, model) {
        if (!animate) { lit.snapTo(if (active) 1f else 0f); glow.snapTo(if (active) 1f else 0f); return@LaunchedEffect }
        if (active) {
            lit.snapTo(0f)
            lit.animateTo(1f, tween(1100, easing = Motion.Arrive))
            glow.animateTo(1f, tween(Motion.VIEW, easing = Motion.Standard))
        } else {
            glow.animateTo(0f, tween(Motion.STATE, easing = Motion.Exit))
            lit.animateTo(0f, tween(Motion.VIEW, easing = Motion.Exit))
        }
    }
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }
    Canvas(modifier) {
        val k = minOf(size.width / GRID_W, size.height / 56f)
        val dx = (size.width - GRID_W * k) / 2f
        val p = lit.value
        val g = glow.value
        val main = Stroke(2.2.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thin = Stroke(1.6.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val tone = lerp(base, live, p)
        scale(k, k, pivot = Offset.Zero) {
            translate(dx / k, 0f) {
                if (g > 0f) {
                    // Луч фары вперёд и отсвет на дороге.
                    val hx = geo.head.x
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, live.copy(alpha = 0.22f * g)), hx - 40f, hx),
                        topLeft = Offset(hx - 40f, geo.head.y - 4f), size = Size(40f, 8f),
                    )
                    drawOval(Brush.radialGradient(listOf(live.copy(alpha = 0.16f * g), Color.Transparent), Offset(100f, 56f), 90f), Offset(10f, 50f), Size(180f, 10f))
                }
                drawPath(geo.body, Brush.verticalGradient(listOf(tone.copy(alpha = 0.06f + 0.06f * p), Color.Transparent), 0f, GROUND - geo.wheelR))
                drawPath(geo.body, base.copy(alpha = 1f - 0.55f * p), style = main)
                drawPath(geo.windows, tone.copy(alpha = 0.7f), style = thin)
                for (w in geo.wheels) {
                    drawCircle(tone, radius = geo.wheelR, center = w, style = Stroke(2.2.dp.toPx() / k))
                    drawCircle(tone.copy(alpha = 0.5f), radius = geo.wheelR * 0.36f, center = w)
                }
                if (p > 0f) {
                    measure.setPath(geo.body, false)
                    segment.reset()
                    measure.getSegment(0f, measure.length * p, segment, true)
                    drawPath(segment, live.copy(alpha = 0.25f), style = Stroke(6.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(segment, live, style = main)
                }
                if (g > 0f) {
                    drawCircle(Brush.radialGradient(listOf(live.copy(alpha = 0.9f * g), Color.Transparent), geo.head, 9f), radius = 9f, center = geo.head)
                    drawCircle(Brush.radialGradient(listOf(tailColor.copy(alpha = 0.8f * g), Color.Transparent), geo.tail, 6f), radius = 6f, center = geo.tail)
                }
                drawLine(tone.copy(alpha = 0.35f), Offset(0f, GROUND), Offset(GRID_W, GROUND), strokeWidth = 1.dp.toPx() / k)
            }
        }
    }
}
