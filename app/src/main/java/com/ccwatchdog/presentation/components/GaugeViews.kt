package com.ccwatchdog.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ccwatchdog.data.GaugeStyle
import com.ccwatchdog.data.Peak
import com.ccwatchdog.domain.ChartPoint
import com.ccwatchdog.obd.protocol.PidDef
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import com.ccwatchdog.presentation.theme.LocalRubber
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.presentation.theme.Relief
import com.ccwatchdog.presentation.theme.ReliefText
import com.ccwatchdog.presentation.theme.groove
import com.ccwatchdog.presentation.theme.plate
import com.ccwatchdog.presentation.theme.rememberNeedle
import kotlin.math.cos
import kotlin.math.sin

/** Высота плитки прибора — одинаковая для всех видов, чтобы сетка была ровной. */
fun gaugeTileHeight(compact: Boolean): Dp = if (compact) 168.dp else 196.dp

/**
 * Прибор на пластине резины: подпись капителью с точкой балансировки и кодом источника, число маркировкой,
 * шкала — канавка с выпуклым заполнением. Рельеф — статус свежести: свежее выпукло, устаревшее утоплено;
 * нет значения — «—», не ноль. [peak] — «мин · макс» внизу (приборы двигателя по группам).
 */
@Composable
fun GaugeTile(
    def: PidDef,
    style: GaugeStyle,
    r: Reading?,
    history: List<ChartPoint>,
    now: Long,
    compact: Boolean,
    modifier: Modifier = Modifier,
    dragging: Boolean = false,
    peak: Peak? = null,
    /** Ключ плитки для прохода «зажигания» ([Ignition]); один проход на подключение. */
    sweepKey: String = "pid:${def.pid}",
) {
    val c = LocalStatusColors.current
    val fresh = r?.isFresh(now) == true
    val range = Pids.RANGES[def.pid]
    val effective = if (range == null && (style == GaugeStyle.BAR || style == GaugeStyle.DIAL)) GaugeStyle.NUMBER else style
    val relief = when {
        r?.value == null -> Relief.SUNK
        fresh -> Relief.RAISED
        else -> Relief.SUNK
    }
    val valueText = r?.value?.let { def.format(it) } ?: "—"
    val note = statusNote(r, fresh, now, def.verified)
    // Точка балансировки — статус плитки; на узкой плитке подписи нет, остаётся только она.
    val demo = com.ccwatchdog.presentation.theme.LocalDemoMode.current
    val dot = when {
        r?.value == null -> c.unsupported
        demo -> c.unverified
        fresh && def.verified -> c.ok
        note != null -> note.second
        else -> c.unsupported
    }
    val source = when {
        def.canId != null -> "CAN ${def.canId}"
        def.did != null -> "ЩИТОК %04X".format(def.did)
        com.ccwatchdog.obd.protocol.TpPids.group(def.pid) != null ->
            "TP2.0 ${com.ccwatchdog.obd.protocol.TpPids.group(def.pid)}.${com.ccwatchdog.obd.protocol.TpPids.field(def.pid) + 1}"
        else -> "OBD %02X".format(def.pid)
    }

    Column(
        modifier
            .fillMaxWidth()
            .height(gaugeTileHeight(compact))
            .plate(PanelShape, if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer)
            .then(if (dragging) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, PanelShape) else Modifier)
            .padding(if (compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BalanceDot(dot)
            Text(
                def.name.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!compact) {
                val (text, color) = note ?: (source to MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (effective) {
                GaugeStyle.NUMBER -> BigValue(valueText, def, relief, compact, Modifier.align(Alignment.CenterStart))
                GaugeStyle.BAR -> Column(Modifier.align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BigValue(valueText, def, relief, compact)
                    Bar(rememberNeedle(fraction(r?.value, range!!), sweepKey), r?.value != null, relief == Relief.RAISED)
                }
                GaugeStyle.DIAL -> Dial(rememberNeedle(fraction(r?.value, range!!), sweepKey), r?.value != null, valueText, def.unit, relief, compact)
                GaugeStyle.TREND -> Column(Modifier.align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BigValue(valueText, def, relief, compact)
                    val h = if (compact) 40.dp else 52.dp
                    if (history.count { it.value != null } >= 2) {
                        LineChart(history, history.first().t, { def.format(it) }, height = h, showAxes = false)
                    } else {
                        Box(Modifier.fillMaxWidth().height(h))
                    }
                }
            }
        }
        peak?.let {
            Text(
                "МИН ${def.format(it.min)}  ·  МАКС ${def.format(it.max)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Метка только когда что-то не так; свежее подтверждённое значение — без подписей. */
@Composable
private fun statusNote(r: Reading?, fresh: Boolean, now: Long, verified: Boolean): Pair<String, Color>? {
    val c = LocalStatusColors.current
    return when {
        r == null -> null
        fresh && !verified -> "не подтв." to c.unverified
        fresh -> null
        r.status == ReadingStatus.OK || r.status == ReadingStatus.TIMEOUT && r.value != null ->
            "${((now - (r.valueAtMillis ?: now)) / 1000).coerceAtLeast(0)} с назад" to c.unsupported
        r.status == ReadingStatus.NO_DATA -> "нет ответа" to c.unverified
        r.status == ReadingStatus.TIMEOUT -> "тайм-аут" to c.unverified
        else -> "ошибка" to c.error
    }
}

@Composable
private fun BigValue(text: String, def: PidDef, relief: Relief, compact: Boolean, modifier: Modifier = Modifier) {
    // Текстовые значения («закрыты», «нажата») — мельче, чтобы помещались.
    val textual = def.text != null && text.length > 3
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ReliefText(
            text,
            style = when {
                textual -> MaterialTheme.typography.headlineSmall
                compact -> MaterialTheme.typography.displaySmall
                else -> MaterialTheme.typography.displayMedium
            },
            relief = relief,
            maxLines = if (textual) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (def.unit.isNotEmpty()) {
            Text(def.unit, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 7.dp))
        }
    }
}

private fun fraction(v: Double?, range: ClosedFloatingPointRange<Double>): Float? =
    v?.let { ((it - range.start) / (range.endInclusive - range.start)).coerceIn(0.0, 1.0).toFloat() }

/**
 * Шкала: канавка в резине, заполнение — выпуклая полоса маркировки до положения [f] (уже анимированного).
 * Без значения заполнение видно только во время прохода «зажигания» — приглушённое.
 */
@Composable
private fun Bar(f: Float, hasValue: Boolean, raised: Boolean) {
    val c = LocalStatusColors.current
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val rubber = LocalRubber.current
    val fill = when {
        !hasValue -> c.live.copy(alpha = 0.4f)
        raised -> c.live
        else -> rubber.dim.copy(alpha = 0.55f)
    }
    Canvas(Modifier.fillMaxWidth().height(14.dp).groove(track)) {
        val h = size.height
        // Риски четвертей шкалы — выштампованы в канавке.
        for (i in 1..3) {
            val x = size.width * i / 4f
            drawLine(Color.Black.copy(alpha = 0.7f), Offset(x, h * 0.25f), Offset(x, h * 0.75f), strokeWidth = 2f)
            drawLine(Color.White.copy(alpha = 0.1f), Offset(x + 2f, h * 0.25f), Offset(x + 2f, h * 0.75f), strokeWidth = 1f)
        }
        if (f > 0.002f) {
            val w = (size.width * f).coerceAtLeast(h)
            drawRoundRect(fill, size = Size(w, h), cornerRadius = CornerRadius(h / 2))
            // Кромка выпуклой полосы: блик сверху, тень снизу.
            drawRoundRect(Color.White.copy(alpha = 0.22f * fill.alpha), size = Size(w, h * 0.28f), cornerRadius = CornerRadius(h / 2))
            drawRoundRect(Color.Black.copy(alpha = 0.35f * fill.alpha), topLeft = Offset(0f, h * 0.72f), size = Size(w, h * 0.28f), cornerRadius = CornerRadius(h / 2))
        }
    }
}

/**
 * Циферблат 240°: канавка-дорожка, выпуклая дуга маркировки до положения [f], риски;
 * число — в проёме дуги снизу. [hasValue] = false — дуга видна только во время прохода «зажигания».
 */
@Composable
private fun Dial(f: Float, hasValue: Boolean, text: String, unit: String, relief: Relief, compact: Boolean) {
    val c = LocalStatusColors.current
    val rubber = LocalRubber.current
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val tick = MaterialTheme.colorScheme.outline
    val arc = when {
        !hasValue -> c.live.copy(alpha = 0.4f)
        relief == Relief.RAISED -> c.live
        else -> rubber.dim.copy(alpha = 0.55f)
    }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = (if (compact) 9.dp else 11.dp).toPx()
            // Дуга 240° по высоте занимает 1.5 радиуса.
            val radius = minOf(size.width / 2f - stroke * 1.4f, (size.height - stroke * 1.4f) / 1.5f)
            val center = Offset(size.width / 2f, stroke * 0.7f + radius)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            val start = 150f
            val sweep = 240f
            // Канавка: тёмная дорожка с тенью по верхнему краю.
            drawArc(track, start, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(Color.Black.copy(alpha = 0.55f), start, sweep, false, Offset(topLeft.x, topLeft.y - 1.5f), arcSize, style = Stroke(stroke * 0.3f, cap = StrokeCap.Round))
            for (i in 0..8) {
                val a = Math.toRadians((start + sweep * i / 8f).toDouble())
                val inner = radius - stroke * 1.6f
                val outer = radius - stroke * 1.05f
                val passed = i / 8f <= f + 0.001f && f > 0.002f
                drawLine(
                    if (passed) arc.copy(alpha = arc.alpha * 0.6f) else tick,
                    Offset(center.x + inner * cos(a).toFloat(), center.y + inner * sin(a).toFloat()),
                    Offset(center.x + outer * cos(a).toFloat(), center.y + outer * sin(a).toFloat()),
                    strokeWidth = 2f,
                    cap = StrokeCap.Round,
                )
            }
            if (f > 0.002f) {
                // Тень дуги снизу-справа, потом сама дуга: выпуклая маркировка.
                drawArc(Color.Black.copy(alpha = 0.7f * arc.alpha), start, sweep * f, false, Offset(topLeft.x + 2f, topLeft.y + 2.5f), arcSize, style = Stroke(stroke * 0.8f, cap = StrokeCap.Round))
                drawArc(arc, start, sweep * f, false, topLeft, arcSize, style = Stroke(stroke * 0.8f, cap = StrokeCap.Round))
            }
        }
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            ReliefText(text, if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall, relief = relief)
            if (unit.isNotEmpty()) Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
