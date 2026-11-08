package com.ccwatchdog.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ccwatchdog.domain.ChartPoint
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.presentation.theme.Motion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.clipRect

/**
 * Линейный график по времени. Щипок — масштаб по оси времени, перетаскивание — сдвиг,
 * двойное касание — сброс. Пропуски не соединяются линией и отмечаются внизу.
 */
@Composable
fun LineChart(
    points: List<ChartPoint>,
    startMillis: Long,
    formatValue: (Double) -> String,
    modifier: Modifier = Modifier,
    height: Dp = 240.dp,
    showAxes: Boolean = true,
    /** Время события — вертикальная линия на графике. */
    markerT: Long? = null,
    /** Подпись времени на оси; по умолчанию — минуты:секунды от [startMillis] (запись поездки). */
    formatTime: ((Long) -> String)? = null,
) {
    var zoom by remember(points) { mutableFloatStateOf(1f) }
    var offset by remember(points) { mutableFloatStateOf(0f) } // доля полной шкалы слева
    val measurer = rememberTextMeasurer()
    val line = LocalStatusColors.current.live
    val gap = LocalStatusColors.current.unsupported
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(Motion.SWEEP_UP + 200, easing = Motion.Arrive)) }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(points) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val z = (zoom * gestureZoom).coerceIn(1f, 50f)
                    val visible = 1f / z
                    offset = (offset - pan.x / size.width * visible).coerceIn(0f, 1f - visible)
                    zoom = z
                    offset = offset.coerceIn(0f, 1f - 1f / zoom)
                }
            }
            .pointerInput(points) {
                detectTapGestures(onDoubleTap = { zoom = 1f; offset = 0f })
            },
    ) {
        if (points.isEmpty()) return@Canvas
        val t0 = points.first().t
        val t1 = maxOf(points.last().t, t0 + 1)
        val span = (t1 - t0).toFloat()
        val visStart = t0 + (span * offset).toLong()
        val visEnd = t0 + (span * (offset + 1f / zoom)).toLong()
        val visible = points.filter { it.t in visStart..visEnd }
        val values = visible.mapNotNull { it.value }
        val leftPad = if (showAxes) 64f else 0f
        val bottomPad = if (showAxes) 28f else 4f
        val w = size.width - leftPad
        val h = size.height - bottomPad

        var vMin = values.minOrNull() ?: 0.0
        var vMax = values.maxOrNull() ?: 1.0
        if (vMax - vMin < 1e-6) { vMin -= 1.0; vMax += 1.0 }

        fun x(t: Long) = leftPad + (t - visStart).toFloat() / maxOf(1L, visEnd - visStart) * w
        fun y(v: Double) = (h - (v - vMin) / (vMax - vMin) * h).toFloat()

        for (i in 0..2) {
            val gy = h * i / 2f
            drawLine(grid, Offset(leftPad, gy), Offset(size.width, gy), strokeWidth = 1f)
        }
        if (showAxes) {
            drawText(measurer, formatValue(vMax), Offset(0f, 0f), label)
            drawText(measurer, formatValue(vMin), Offset(0f, h - 16f), label)
        }

        val path = Path()
        var penDown = false
        visible.forEach { p ->
            val v = p.value
            if (v == null) {
                penDown = false
                drawLine(gap, Offset(x(p.t), h + 4f), Offset(x(p.t), h + 12f), strokeWidth = 2f)
            } else {
                if (penDown) path.lineTo(x(p.t), y(v)) else path.moveTo(x(p.t), y(v))
                penDown = true
            }
        }
        // Линия «прочерчивается» слева направо при первом показе.
        clipRect(right = leftPad + w * reveal.value) {
            drawPath(path, line, style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (markerT != null && markerT in visStart..visEnd) {
            drawLine(gap, Offset(x(markerT), 0f), Offset(x(markerT), h), strokeWidth = 2f)
        }

        fun mmss(t: Long): String {
            formatTime?.let { return it(t) }
            val s = (t - startMillis) / 1000
            return "%d:%02d".format(s / 60, s % 60)
        }
        if (showAxes) {
            drawText(measurer, mmss(visStart), Offset(leftPad, h + 10f), label)
            val endLabel = measurer.measure(mmss(visEnd), label)
            drawText(endLabel, topLeft = Offset(size.width - endLabel.size.width, h + 10f))
        }
    }
}
