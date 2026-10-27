package com.ccwatchdog.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.ccwatchdog.presentation.theme.LocalStatusColors
import kotlin.math.cos
import kotlin.math.sin

/** Высота плитки прибора — одинаковая для всех видов, чтобы сетка была ровной. */
fun gaugeTileHeight(compact: Boolean): Dp = if (compact) 168.dp else 196.dp

/**
 * Прибор в одном из видов: число, шкала, циферблат, график. Все плитки одного размера.
 * Свежее значение — янтарь; устаревшее — приглушено с меткой; нет значения — «—», не ноль.
 * [peak] — строка «мин · макс» внизу (приборы двигателя по группам).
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
) {
    val c = LocalStatusColors.current
    val fresh = r?.isFresh(now) == true
    val range = Pids.RANGES[def.pid]
    val effective = if (range == null && (style == GaugeStyle.BAR || style == GaugeStyle.DIAL)) GaugeStyle.NUMBER else style
    val valueColor = when {
        r?.value == null -> MaterialTheme.colorScheme.outline
        fresh -> c.live
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }
    val valueText = r?.value?.let { def.format(it) } ?: "—"
    val note = statusNote(r, fresh, now, def.verified)
    // Цвет значка — тоже статус: на узкой плитке подписи нет, остаётся только он.
    val badge = when {
        fresh && def.verified -> c.live
        note != null -> note.second
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier
            .fillMaxWidth()
            .height(gaugeTileHeight(compact))
            .clip(PanelShape)
            .background(if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer)
            .then(if (dragging) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, PanelShape) else Modifier)
            .padding(if (compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .size(if (compact) 34.dp else 38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (r?.value != null) badge.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    GaugeIcons.forPid(def.pid),
                    contentDescription = null,
                    tint = badge,
                    modifier = Modifier.size(if (compact) 20.dp else 22.dp),
                )
            }
            Text(
                def.name,
                style = MaterialTheme.typography.titleSmall.copy(lineHeight = MaterialTheme.typography.titleSmall.fontSize * 1.15f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!compact) note?.let { (text, color) -> Text(text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1) }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (effective) {
                GaugeStyle.NUMBER -> BigValue(valueText, def, valueColor, compact, Modifier.align(Alignment.CenterStart))
                GaugeStyle.BAR -> Column(Modifier.align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BigValue(valueText, def, valueColor, compact)
                    Bar(r?.value, range!!, valueColor)
                }
                GaugeStyle.DIAL -> Dial(r?.value, range!!, valueText, def.unit, valueColor, compact)
                GaugeStyle.TREND -> Column(Modifier.align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BigValue(valueText, def, valueColor, compact)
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
                "мин ${def.format(it.min)}  ·  макс ${def.format(it.max)}",
                style = MaterialTheme.typography.labelMedium,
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
private fun BigValue(text: String, def: PidDef, color: Color, compact: Boolean, modifier: Modifier = Modifier) {
    // Текстовые значения («закрыты», «нажата») — мельче, чтобы помещались.
    val textual = def.text != null && text.length > 3
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text,
            style = when {
                textual -> MaterialTheme.typography.headlineSmall
                compact -> MaterialTheme.typography.displaySmall
                else -> MaterialTheme.typography.displayMedium
            },
            color = color,
            maxLines = if (textual) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (def.unit.isNotEmpty()) {
            Text(def.unit, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

private fun fraction(v: Double?, range: ClosedFloatingPointRange<Double>): Float? =
    v?.let { ((it - range.start) / (range.endInclusive - range.start)).coerceIn(0.0, 1.0).toFloat() }

@Composable
private fun Bar(v: Double?, range: ClosedFloatingPointRange<Double>, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val f = fraction(v, range)
    Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(track)) {
        if (f != null && f > 0f) {
            Box(Modifier.fillMaxWidth(f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(color))
        }
    }
}

/** Циферблат 240°: дорожка, заполнение до значения, риски; число — в проёме дуги снизу. */
@Composable
private fun Dial(v: Double?, range: ClosedFloatingPointRange<Double>, text: String, unit: String, color: Color, compact: Boolean) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val tick = MaterialTheme.colorScheme.outline
    val f = fraction(v, range)
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = (if (compact) 9.dp else 11.dp).toPx()
            // Дуга 240° по высоте занимает 1.5 радиуса.
            val radius = minOf(size.width / 2f - stroke, (size.height - stroke) / 1.5f)
            val center = Offset(size.width / 2f, stroke / 2f + radius)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            val start = 150f
            val sweep = 240f
            drawArc(track, start, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (f != null) drawArc(color, start, sweep * f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            for (i in 0..8) {
                val a = Math.toRadians((start + sweep * i / 8f).toDouble())
                val inner = radius - stroke * 1.6f
                val outer = radius - stroke * 1.05f
                drawLine(
                    tick,
                    Offset(center.x + inner * cos(a).toFloat(), center.y + inner * sin(a).toFloat()),
                    Offset(center.x + outer * cos(a).toFloat(), center.y + outer * sin(a).toFloat()),
                    strokeWidth = 2f,
                    cap = StrokeCap.Round,
                )
            }
        }
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall, color = color, maxLines = 1)
            if (unit.isNotEmpty()) Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
