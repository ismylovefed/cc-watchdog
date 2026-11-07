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
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.presentation.theme.Motion
import com.ccwatchdog.vehicle.CarModel
import kotlin.math.cos
import kotlin.math.sin

/** Сетка рисования силуэта (как в tools/cars.py): 1000×340, земля на 330; перед машины — слева. */
private const val GRID_W = 1000f
private const val GRID_H = 340f
private const val GROUND = 330f

/**
 * Разобранные контуры модели: кузов, стёкла, детали (швы, ручки, зеркало, фары, фонарь, лючок).
 * [art] — трассированная с чертежа линейная графика 1:1 (одним путём, even-odd); тогда [body] — её внешний контур,
 * а стёкла, детали и колёса уже внутри [art].
 */
class CarGeometry(
    val body: Path, val glass: Path, val details: Path, val wheels: List<Offset>, val wheelR: Float, val head: Offset, val tail: Offset,
    val art: Path? = null,
)

/** Контуры по модели: трассировка чертежа ([CarArt], `tools/trace.py`) или генератор по пропорциям ([CarOutlines], `tools/cars.py`). */
fun carGeometry(model: CarModel): CarGeometry {
    fun parse(d: String) = PathParser().parsePathString(d).toPath()
    CarArt.ALL[model.name]?.let { a ->
        val art = parse(a.art).apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd }
        return CarGeometry(parse(a.outer), Path(), Path(), emptyList(), 0f, Offset(a.head.first, a.head.second), Offset(a.tail.first, a.tail.second), art)
    }
    val o = CarOutlines.ALL[model.name] ?: CarOutlines.ALL.getValue(CarModel.PASSAT_CC.name)
    return CarGeometry(
        parse(o.body), parse(o.glass), parse(o.details),
        o.wheels.map { Offset(it.first, it.second) }, o.wheelR, Offset(o.head.first, o.head.second), Offset(o.tail.first, o.tail.second),
    )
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
    val geo = remember(model) { carGeometry(model) }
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
        val k = minOf(size.width / GRID_W, size.height / GRID_H)
        val dx = (size.width - GRID_W * k) / 2f
        val dy = (size.height - GRID_H * k) / 2f
        val p = lit.value
        val g = glow.value
        // Толщины в dp, чтобы на любом экране контур был одинаково тонким; детали — тоньше кузова.
        val main = Stroke(1.8.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thin = Stroke(1.1.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val tone = lerp(base, live, p)
        val detail = tone.copy(alpha = 0.55f + 0.25f * p)
        scale(k, k, pivot = Offset.Zero) {
            translate(dx / k, dy / k) {
                if (g > 0f) {
                    // Луч фары вперёд и отсвет на дороге.
                    val hx = geo.head.x
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, live.copy(alpha = 0.22f * g)), hx - 200f, hx),
                        topLeft = Offset(hx - 200f, geo.head.y - 22f), size = Size(200f, 44f),
                    )
                    drawOval(Brush.radialGradient(listOf(live.copy(alpha = 0.16f * g), Color.Transparent), Offset(500f, GROUND), 450f), Offset(60f, GROUND - 28f), Size(880f, 56f))
                }
                if (geo.art != null) {
                    // Линейная графика с чертежа: лёгкая заливка кузова, затем сами линии (светлеют при подключении).
                    drawPath(geo.body, Brush.verticalGradient(listOf(tone.copy(alpha = 0.06f + 0.05f * p), Color.Transparent), 0f, GROUND))
                    drawPath(geo.art, lerp(base, live, 0.35f + 0.65f * p))
                } else {
                // Кузов: лёгкая заливка сверху вниз, контур.
                drawPath(geo.body, Brush.verticalGradient(listOf(tone.copy(alpha = 0.07f + 0.06f * p), Color.Transparent), 0f, GROUND - geo.wheelR * 0.5f))
                drawPath(geo.body, base.copy(alpha = 1f - 0.55f * p), style = main)
                // Стёкла: тон темнее кузова, тонкая кромка.
                drawPath(geo.glass, tone.copy(alpha = 0.10f + 0.06f * p))
                drawPath(geo.glass, tone.copy(alpha = 0.75f), style = thin)
                drawPath(geo.details, detail, style = thin)
                }
                for (w in geo.wheels) {
                    val r = geo.wheelR
                    drawCircle(tone, radius = r, center = w, style = Stroke(2.2.dp.toPx() / k))
                    drawCircle(tone.copy(alpha = 0.7f), radius = r * 0.64f, center = w, style = thin)
                    for (i in 0 until 5) {
                        val a = Math.toRadians((-90 + 72 * i).toDouble())
                        drawLine(
                            tone.copy(alpha = 0.7f),
                            Offset(w.x + r * 0.14f * cos(a).toFloat(), w.y + r * 0.14f * sin(a).toFloat()),
                            Offset(w.x + r * 0.58f * cos(a).toFloat(), w.y + r * 0.58f * sin(a).toFloat()),
                            strokeWidth = thin.width,
                            cap = StrokeCap.Round,
                        )
                    }
                    drawCircle(tone.copy(alpha = 0.6f), radius = r * 0.12f, center = w)
                }
                if (p > 0f) {
                    measure.setPath(geo.body, false)
                    segment.reset()
                    measure.getSegment(0f, measure.length * p, segment, true)
                    drawPath(segment, live.copy(alpha = 0.25f), style = Stroke(6.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(segment, live, style = main)
                }
                if (g > 0f) {
                    drawCircle(Brush.radialGradient(listOf(live.copy(alpha = 0.9f * g), Color.Transparent), geo.head, 40f), radius = 40f, center = geo.head)
                    drawCircle(Brush.radialGradient(listOf(tailColor.copy(alpha = 0.8f * g), Color.Transparent), geo.tail, 28f), radius = 28f, center = geo.tail)
                }
                drawLine(tone.copy(alpha = 0.35f), Offset(0f, GROUND), Offset(GRID_W, GROUND), strokeWidth = 1.dp.toPx() / k)
            }
        }
    }
}
