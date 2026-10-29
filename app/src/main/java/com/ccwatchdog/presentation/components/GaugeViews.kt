package com.ccwatchdog.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.CornerRadius
import com.ccwatchdog.presentation.theme.Motion
import com.ccwatchdog.presentation.theme.rememberNeedle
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
    /** Ключ плитки для прохода «зажигания» ([Ignition]); один проход на подключение. */
    sweepKey: String = "pid:${def.pid}",
) {
    val c = LocalStatusColors.current
    val fresh = r?.isFresh(now) == true
    val range = Pids.RANGES[def.pid]
    val effective = if (range == null && (style == GaugeStyle.BAR || style == GaugeStyle.DIAL)) GaugeStyle.NUMBER else style
    // Свежее → устаревшее гаснет плавно: заметно, но без мигания.
    val valueColor by animateColorAsState(
        when {
            r?.value == null -> MaterialTheme.colorScheme.outline
            fresh -> c.live
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        },
        tween(Motion.VIEW, easing = Motion.Standard),
        label = "value",
    )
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
                    Bar(rememberNeedle(fraction(r?.value, range!!), sweepKey), r?.value != null, valueColor, c.live)
                }
                GaugeStyle.DIAL -> Dial(rememberNeedle(fraction(r?.value, range!!), sweepKey), r?.value != null, valueText, def.unit, valueColor, c.live, compact)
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

/**
 * Шкала: заполнение до положения [f] (уже анимированного). Без значения заполнение видно только во время
 * прохода «зажигания» — приглушённым цветом подсветки.
 */
@Composable
private fun Bar(f: Float, hasValue: Boolean, color: Color, live: Color) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = if (hasValue) color else live.copy(alpha = 0.45f)
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val h = size.height
        drawRoundRect(track, cornerRadius = CornerRadius(h / 2))
        if (f > 0.002f) {
            val w = (size.width * f).coerceAtLeast(h)
            drawRoundRect(fill, size = Size(w, h), cornerRadius = CornerRadius(h / 2))
            // Светящийся край — «кончик стрелки» шкалы.
            drawCircle(Color.White.copy(alpha = 0.8f * fill.alpha), radius = h * 0.22f, center = Offset(w - h / 2, h / 2))
        }
    }
}

/**
 * Циферблат 240°: дорожка, светящееся заполнение до положения [f] с огоньком на конце, риски;
 * число — в проёме дуги снизу. [hasValue] = false — дуга видна только во время прохода «зажигания».
 */
@Composable
private fun Dial(f: Float, hasValue: Boolean, text: String, unit: String, color: Color, live: Color, compact: Boolean) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val tick = MaterialTheme.colorScheme.outline
    val arc = if (hasValue) color else live.copy(alpha = 0.45f)
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = (if (compact) 9.dp else 11.dp).toPx()
            // Дуга 240° по высоте занимает 1.5 радиуса (с запасом на свечение).
            val radius = minOf(size.width / 2f - stroke * 1.4f, (size.height - stroke * 1.4f) / 1.5f)
            val center = Offset(size.width / 2f, stroke * 0.7f + radius)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            val start = 150f
            val sweep = 240f
            drawArc(track, start, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            for (i in 0..8) {
                val a = Math.toRadians((start + sweep * i / 8f).toDouble())
                val inner = radius - stroke * 1.6f
                val outer = radius - stroke * 1.05f
                // Риски, которые уже прошла стрелка, подсвечены.
                val passed = i / 8f <= f + 0.001f && f > 0.002f
                drawLine(
                    if (passed) arc.copy(alpha = arc.alpha * 0.55f) else tick,
                    Offset(center.x + inner * cos(a).toFloat(), center.y + inner * sin(a).toFloat()),
                    Offset(center.x + outer * cos(a).toFloat(), center.y + outer * sin(a).toFloat()),
                    strokeWidth = 2f,
                    cap = StrokeCap.Round,
                )
            }
            if (f > 0.002f) {
                drawArc(arc, start, sweep * f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                // Огонёк на конце дуги — «кончик стрелки».
                val a = Math.toRadians((start + sweep * f).toDouble())
                val tip = Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
                drawCircle(Color.White.copy(alpha = 0.85f * arc.alpha), radius = stroke * 0.24f, center = tip)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall, color = color, maxLines = 1)
            if (unit.isNotEmpty()) Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
