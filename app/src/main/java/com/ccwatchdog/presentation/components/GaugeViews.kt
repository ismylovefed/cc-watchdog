package com.ccwatchdog.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import com.ccwatchdog.data.GaugeStyle
import com.ccwatchdog.domain.ChartPoint
import com.ccwatchdog.obd.protocol.PidDef
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import com.ccwatchdog.presentation.theme.LocalStatusColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * Прибор в одном из видов: число, шкала, циферблат, график.
 * Свежее значение — янтарь; устаревшее — приглушено с меткой; нет значения — «—», не ноль.
 */
@Composable
fun GaugeTile(
    def: PidDef,
    style: GaugeStyle,
    r: Reading?,
    history: List<ChartPoint>,
    now: Long,
    compact: Boolean,
    ecuLabel: String?,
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
    val (chipText, chipColor) = statusChip(r, fresh, now, def.verified)

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 150.dp else 176.dp)
            .clip(PanelShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(if (compact) 14.dp else 18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(def.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when (effective) {
            GaugeStyle.NUMBER -> BigValue(valueText, def.unit, valueColor, compact)
            GaugeStyle.BAR -> {
                BigValue(valueText, def.unit, valueColor, compact)
                Bar(r?.value, range!!, valueColor, def)
            }
            GaugeStyle.DIAL -> Dial(r?.value, range!!, valueText, def.unit, valueColor, def)
            GaugeStyle.TREND -> {
                BigValue(valueText, def.unit, valueColor, compact)
                if (history.count { it.value != null } >= 2) {
                    LineChart(history, history.first().t, { def.format(it) }, height = if (compact) 72.dp else 96.dp, showAxes = false)
                } else {
                    Box(Modifier.fillMaxWidth().height(if (compact) 72.dp else 96.dp), contentAlignment = Alignment.Center) {
                        Text("накопление данных…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        StatusChip(chipText, chipColor)
        Text(
            def.source + (ecuLabel?.takeIf { def.canId == null }?.let { " · $it" } ?: "") +
                if (!def.verified) " · по документации, не сверено" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun statusChip(r: Reading?, fresh: Boolean, now: Long, verified: Boolean): Pair<String, Color> {
    val c = LocalStatusColors.current
    return when {
        r == null -> "Нет данных" to c.unsupported
        fresh && !verified -> "Не подтверждено" to c.unverified
        fresh -> "Свежее" to c.ok
        r.status == ReadingStatus.OK || r.status == ReadingStatus.TIMEOUT && r.value != null ->
            "Устарело · ${((now - (r.valueAtMillis ?: now)) / 1000).coerceAtLeast(0)} с" to c.unsupported
        r.status == ReadingStatus.NO_DATA -> "Нет ответа" to c.unverified
        r.status == ReadingStatus.TIMEOUT -> "Тайм-аут" to c.unverified
        r.status == ReadingStatus.DECODE_ERROR -> "Ошибка разбора" to c.error
        else -> "Ошибка" to c.error
    }
}

@Composable
private fun BigValue(text: String, unit: String, color: Color, compact: Boolean) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text, style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium, color = color, maxLines = 1)
        if (unit.isNotEmpty()) {
            Text(unit, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

private fun fraction(v: Double?, range: ClosedFloatingPointRange<Double>): Float? =
    v?.let { ((it - range.start) / (range.endInclusive - range.start)).coerceIn(0.0, 1.0).toFloat() }

@Composable
private fun Bar(v: Double?, range: ClosedFloatingPointRange<Double>, color: Color, def: PidDef) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val f = fraction(v, range)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(track)) {
            if (f != null && f > 0f) {
                Box(Modifier.fillMaxWidth(f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(color))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(def.format(range.start), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(def.format(range.endInclusive), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Циферблат 240°: дорожка, заполнение до значения, риски, стрелка; число — под дугой, не перекрывая стрелку. */
@Composable
private fun Dial(v: Double?, range: ClosedFloatingPointRange<Double>, text: String, unit: String, color: Color, def: PidDef) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val tick = MaterialTheme.colorScheme.outline
    val needle = MaterialTheme.colorScheme.onSurface
    val f = fraction(v, range)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth(0.82f).aspectRatio(1.75f)) {
            val stroke = size.width * 0.06f
            // Дуга 240°: по высоте занимает 1.5 радиуса.
            val radius = minOf(size.width / 2f - stroke, (size.height - stroke * 1.5f) / 1.5f)
            val center = Offset(size.width / 2f, stroke + radius)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            val start = 150f
            val sweep = 240f
            drawArc(track, start, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (f != null) drawArc(color, start, sweep * f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            for (i in 0..10) {
                val a = Math.toRadians((start + sweep * i / 10f).toDouble())
                val inner = radius - stroke * (if (i % 5 == 0) 1.8f else 1.3f)
                val outer = radius - stroke * 0.8f
                drawLine(
                    tick,
                    Offset(center.x + inner * cos(a).toFloat(), center.y + inner * sin(a).toFloat()),
                    Offset(center.x + outer * cos(a).toFloat(), center.y + outer * sin(a).toFloat()),
                    strokeWidth = if (i % 5 == 0) 3f else 1.5f,
                )
            }
            if (f != null) {
                val a = Math.toRadians((start + sweep * f).toDouble())
                val len = radius - stroke * 2.1f
                drawLine(needle, center, Offset(center.x + len * cos(a).toFloat(), center.y + len * sin(a).toFloat()), strokeWidth = 5f, cap = StrokeCap.Round)
            }
            drawCircle(needle, radius = stroke * 0.5f, center = center)
        }
        Row(Modifier.fillMaxWidth(0.82f)) {
            Text(def.format(range.start), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1)
            Text(def.format(range.endInclusive), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(text, style = MaterialTheme.typography.displaySmall, color = color, maxLines = 1)
            Text(
                unit,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                maxLines = 1,
            )
        }
    }
}
