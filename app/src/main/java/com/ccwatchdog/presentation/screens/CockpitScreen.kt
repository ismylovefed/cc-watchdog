package com.ccwatchdog.presentation.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.LiveState
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import com.ccwatchdog.presentation.components.PanelShape
import com.ccwatchdog.presentation.theme.CockpitStyle
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.presentation.theme.Motion
import com.ccwatchdog.presentation.theme.rememberNeedle
import kotlin.math.cos
import kotlin.math.sin

/**
 * Основные данные одним взглядом. Каждое значение — первый свежий из источников по порядку (шина CAN → OBD → TP2.0);
 * нет свежего — null и «—», не ноль.
 */
data class CockpitData(
    val rpm: Double?, val speed: Double?, val selector: String?, val gear: Int?,
    val coolant: Double?, val oil: Double?, val fuel: Double?, val boost: Double?,
    val voltage: Double?, val outside: Double?, val dsgOil: Double?, val knock: Double?,
) {
    /** «D3», «P», «R»; без номера передачи (его нет на шине) — только буква. */
    val gearText: String? get() = when {
        selector == null && gear == null -> null
        selector == "D" || selector == "S" -> selector + (gear?.toString() ?: "")
        selector != null -> selector
        else -> gear.toString()
    }

    companion object {
        fun from(live: LiveState, now: Long): CockpitData {
            fun v(vararg keys: ReadKey): Double? = keys.firstNotNullOfOrNull { k -> live.readings[k]?.takeIf { it.isFresh(now) }?.value }
            val can = CanPids.CAN_ECU
            val sel = v(ReadKey(can, CanPids.SELECTOR))?.let { CanPids.selectorText(it) }
                ?: v(ReadKey(TpPids.GEARBOX, TpPids.pid(22, 1)))?.toInt()?.toChar()?.toString()?.trim()?.ifEmpty { null }
            val gear = v(ReadKey(TpPids.GEARBOX, TpPids.pid(22, 2)))?.toInt()?.toChar()?.digitToIntOrNull()
            val boostAbs = v(ReadKey(can, CanPids.BOOST))?.times(1000) ?: v(ReadKey(TpPids.ENGINE, TpPids.pid(115, 4)))
            val knock = (1..4).mapNotNull { v(ReadKey(TpPids.ENGINE, TpPids.pid(20, it))) }.minOrNull()
            return CockpitData(
                rpm = v(ReadKey(can, CanPids.RPM), ReadKey("7E8", 0x0C), ReadKey(TpPids.ENGINE, TpPids.pid(115, 1))),
                speed = v(ReadKey(can, CanPids.SPEED), ReadKey("7E8", 0x0D)),
                selector = sel, gear = gear,
                coolant = v(ReadKey(can, CanPids.COOLANT), ReadKey("7E8", 0x05)),
                oil = v(ReadKey(can, CanPids.OIL)),
                fuel = v(ReadKey(can, CanPids.FUEL)),
                // Избыточное давление, бар: абсолютное минус атмосферное (~1013 мбар).
                boost = boostAbs?.let { (it - 1013) / 1000 },
                voltage = v(ReadKey(can, CanPids.VOLTAGE), ReadKey("7E8", 0x42)),
                outside = v(ReadKey(can, CanPids.OUTSIDE)),
                dsgOil = v(ReadKey(TpPids.GEARBOX, TpPids.pid(11, 1))),
                knock = knock,
            )
        }

        /** OBD-параметры, которые экран просит у двигателя, если нет шины CAN. */
        val OBD_KEYS = setOf(ReadKey("7E8", 0x0C), ReadKey("7E8", 0x0D), ReadKey("7E8", 0x05), ReadKey("7E8", 0x42))
    }
}

private fun fmt(v: Double?, decimals: Int = 0) = v?.let { "%.${decimals}f".format(it) } ?: "—"

/** Экран «Панель»: выбор вида сверху, вид меняется с перетеканием. */
@Composable
fun CockpitView(live: LiveState, now: Long, modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val style by app.theme.cockpit.collectAsStateWithLifecycle()
    val d = CockpitData.from(live, now)
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CockpitStyle.entries.forEach { s ->
                FilterChip(
                    selected = s == style,
                    onClick = { app.theme.setCockpit(s) },
                    label = { Text(s.title, style = MaterialTheme.typography.labelLarge) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        AnimatedContent(
            style,
            transitionSpec = {
                (fadeIn(tween(Motion.VIEW, delayMillis = 80)) + scaleIn(tween(Motion.VIEW + 120, easing = Motion.Arrive), initialScale = 0.94f))
                    .togetherWith(fadeOut(tween(Motion.FEEDBACK + 40, easing = Motion.Exit)))
            },
            label = "cockpit",
            modifier = Modifier.fillMaxWidth().weight(1f).clip(PanelShape).background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) { s ->
            Box(Modifier.fillMaxSize().padding(12.dp)) {
                when (s) {
                    CockpitStyle.CLASSIC -> Classic(d)
                    CockpitStyle.PROGRESSIVE -> Progressive(d)
                    CockpitStyle.SPORT -> Sport(d)
                    CockpitStyle.MINIMAL -> Minimal(d)
                }
            }
        }
    }
}

private const val RPM_MAX = 7000.0
private const val RPM_RED = 6000.0
private const val SPEED_MAX = 260.0

/** Классика: два круглых прибора со стрелками, между ними — передача и шкалы ОЖ/топлива. */
@Composable
private fun Classic(d: CockpitData) {
    val c = LocalStatusColors.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 560.dp
        val centerW = if (narrow) 0.dp else 170.dp
        val dial = maxOf(0.dp, minOf(if (narrow) maxWidth / 2 - 6.dp else (maxWidth - centerW) / 2 - 8.dp, if (narrow) maxHeight * 0.55f else maxHeight))
        val rpmF = rememberNeedle(d.rpm?.let { (it / RPM_MAX).toFloat().coerceIn(0f, 1f) }, "cockpit:classic:rpm")
        val spdF = rememberNeedle(d.speed?.let { (it / SPEED_MAX).toFloat().coerceIn(0f, 1f) }, "cockpit:classic:speed")
        val dials: @Composable () -> Unit = {
            RoundDial(dial, rpmF, (0..7).map { "$it" }, (RPM_RED / RPM_MAX).toFloat(), fmt(d.rpm), "об/мин", d.rpm != null)
            if (!narrow) CenterStack(d, Modifier.width(centerW))
            RoundDial(dial, spdF, (0..13).filter { it % 2 == 0 }.map { "${it * 20}" }, null, fmt(d.speed), "км/ч", d.speed != null)
        }
        if (narrow) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { dials() }
                CenterStack(d, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { dials() }
        }
    }
}

@Composable
private fun CenterStack(d: CockpitData, modifier: Modifier) {
    val c = LocalStatusColors.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(d.gearText ?: "—", fontFamily = GaugeFont, style = MaterialTheme.typography.displayMedium, color = if (d.gearText != null) c.live else MaterialTheme.colorScheme.outline)
        MiniBar("ОЖ", d.coolant, 50.0..130.0, "°C")
        MiniBar("Топливо", d.fuel, 0.0..70.0, "л")
        Text(listOfNotNull(d.outside?.let { "за бортом %.0f °C".format(it) }, d.voltage?.let { "%.1f В".format(it) }).joinToString(" · ").ifEmpty { " " },
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MiniBar(label: String, v: Double?, range: ClosedFloatingPointRange<Double>, unit: String) {
    val c = LocalStatusColors.current
    val f = rememberNeedle(v?.let { ((it - range.start) / (range.endInclusive - range.start)).toFloat().coerceIn(0f, 1f) }, "cockpit:bar:$label")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(v?.let { "%.0f %s".format(it, unit) } ?: "—", fontFamily = GaugeFont, style = MaterialTheme.typography.labelLarge, color = if (v != null) c.live else MaterialTheme.colorScheme.outline)
        }
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            if (f > 0.002f) drawRoundRect(if (v != null) c.live else c.live.copy(alpha = 0.45f), size = Size(size.width * f, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        }
    }
}

/** Круглый прибор 260° со стрелкой, рисками, цифрами и красной зоной; число — в нижнем проёме. */
@Composable
private fun RoundDial(size: Dp, f: Float, labels: List<String>, redFrom: Float?, value: String, unit: String, hasValue: Boolean) {
    val c = LocalStatusColors.current
    val measurer = rememberTextMeasurer()
    val tick = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val hub = MaterialTheme.colorScheme.surfaceContainerLowest
    val labelStyle = TextStyle(fontFamily = GaugeFont, fontWeight = FontWeight.Medium, fontSize = (size.value / 15).coerceIn(11f, 20f).sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val start = 140f
            val sweep = 260f
            val r = this.size.minDimension / 2f - 4.dp.toPx()
            val ctr = center
            drawCircle(track, r)
            drawCircle(tick.copy(alpha = 0.25f), r, style = Stroke(1.dp.toPx()))
            redFrom?.let { rf ->
                drawArc(c.error.copy(alpha = 0.8f), start + sweep * rf, sweep * (1 - rf), false, Offset(ctr.x - r * 0.9f, ctr.y - r * 0.9f), Size(r * 1.8f, r * 1.8f), style = Stroke(4.dp.toPx()))
            }
            val majors = labels.size - 1
            val minors = majors * 5
            for (i in 0..minors) {
                val major = i % 5 == 0
                val a = Math.toRadians((start + sweep * i / minors).toDouble())
                val r1 = r * (if (major) 0.80f else 0.86f)
                val r2 = r * 0.93f
                drawLine(
                    if (i.toFloat() / minors <= f && f > 0.002f) c.live else tick.copy(alpha = if (major) 0.9f else 0.45f),
                    Offset(ctr.x + r1 * cos(a).toFloat(), ctr.y + r1 * sin(a).toFloat()),
                    Offset(ctr.x + r2 * cos(a).toFloat(), ctr.y + r2 * sin(a).toFloat()),
                    strokeWidth = (if (major) 2.5f else 1.2f).dp.toPx(), cap = StrokeCap.Round,
                )
            }
            labels.forEachIndexed { i, t ->
                val a = Math.toRadians((start + sweep * i / majors).toDouble())
                val lr = r * 0.66f
                val m = measurer.measure(t, labelStyle)
                drawText(m, topLeft = Offset(ctr.x + lr * cos(a).toFloat() - m.size.width / 2f, ctr.y + lr * sin(a).toFloat() - m.size.height / 2f))
            }
            needle(ctr, r, start + sweep * f, if (hasValue) c.live else c.live.copy(alpha = 0.5f), hub)
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = size * 0.08f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontFamily = GaugeFont, fontSize = (size.value / 7).coerceIn(20f, 44f).sp, fontWeight = FontWeight.SemiBold, color = if (hasValue) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
            Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Стрелка: светящийся след и яркая линия от ступицы к краю. */
private fun DrawScope.needle(ctr: Offset, r: Float, angleDeg: Float, color: Color, hub: Color) {
    val a = Math.toRadians(angleDeg.toDouble())
    val tip = Offset(ctr.x + r * 0.9f * cos(a).toFloat(), ctr.y + r * 0.9f * sin(a).toFloat())
    val tail = Offset(ctr.x - r * 0.12f * cos(a).toFloat(), ctr.y - r * 0.12f * sin(a).toFloat())
    drawLine(color.copy(alpha = color.alpha * 0.25f), tail, tip, strokeWidth = 9.dp.toPx(), cap = StrokeCap.Round)
    drawLine(color, tail, tip, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
    drawCircle(hub, radius = 9.dp.toPx(), center = ctr)
    drawCircle(color, radius = 9.dp.toPx(), center = ctr, style = Stroke(2.dp.toPx()))
}

/** Прогрессив: огромная скорость в центре, сверху — сегментная шкала оборотов, снизу — строка показателей. */
@Composable
private fun Progressive(d: CockpitData) {
    val c = LocalStatusColors.current
    val rpmF = rememberNeedle(d.rpm?.let { (it / RPM_MAX).toFloat().coerceIn(0f, 1f) }, "cockpit:prog:rpm")
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val big = (maxHeight.value / 3.2f).coerceIn(56f, 140f).sp
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                    val n = 35
                    val gap = 3.dp.toPx()
                    val w = (size.width - gap * (n - 1)) / n
                    for (i in 0 until n) {
                        val frac = (i + 1f) / n
                        val on = frac <= rpmF + 0.0001f && rpmF > 0.002f
                        val red = frac > RPM_RED / RPM_MAX
                        val h = size.height * (0.45f + 0.55f * frac)
                        drawRoundRect(
                            when { on && red -> c.error; on -> if (d.rpm != null) c.live else c.live.copy(alpha = 0.45f); red -> c.error.copy(alpha = 0.25f); else -> track },
                            topLeft = Offset(i * (w + gap), size.height - h), size = Size(w, h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 3),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    Text("${fmt(d.rpm)} об/мин", fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = if (d.rpm != null) c.live else MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
                    Text("× 1000: 0 … 7", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(fmt(d.speed), fontFamily = GaugeFont, fontWeight = FontWeight.SemiBold, fontSize = big, color = if (d.speed != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                Column(Modifier.padding(bottom = 14.dp)) {
                    Text("км/ч", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(d.gearText ?: "—", fontFamily = GaugeFont, style = MaterialTheme.typography.displaySmall, color = if (d.gearText != null) c.live else MaterialTheme.colorScheme.outline)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Readout("ОЖ", fmt(d.coolant), "°C")
                Readout("Масло", fmt(d.oil), "°C")
                Readout("Топливо", fmt(d.fuel), "л")
                Readout("Наддув", d.boost?.let { "%+.2f".format(it) } ?: "—", "бар")
            }
        }
    }
}

@Composable
private fun Readout(label: String, value: String, unit: String) {
    val c = LocalStatusColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value, fontFamily = GaugeFont, style = MaterialTheme.typography.headlineSmall, color = if (value != "—") c.live else MaterialTheme.colorScheme.outline)
            Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Спорт: большой центральный тахометр-кольцо с цифровой скоростью и передачей; по бокам — наддув и температуры. */
@Composable
private fun Sport(d: CockpitData) {
    val c = LocalStatusColors.current
    val measurer = rememberTextMeasurer()
    val rpmF = rememberNeedle(d.rpm?.let { (it / RPM_MAX).toFloat().coerceIn(0f, 1f) }, "cockpit:sport:rpm")
    val boostF = rememberNeedle(d.boost?.let { (it / 1.2).toFloat().coerceIn(0f, 1f) }, "cockpit:sport:boost")
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val labelStyle = TextStyle(fontFamily = GaugeFont, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        SideBar("Наддув", d.boost?.let { "%+.2f бар".format(it) } ?: "—", boostF, d.boost != null)
        BoxWithConstraints(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
            val ring = minOf(maxWidth, maxHeight)
            Box(Modifier.size(ring), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 16.dp.toPx()
                    val r = size.minDimension / 2f - stroke
                    val tl = Offset(center.x - r, center.y - r)
                    val sz = Size(r * 2, r * 2)
                    val start = 135f
                    val sweep = 270f
                    drawArc(track, start, sweep, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Butt))
                    val rf = (RPM_RED / RPM_MAX).toFloat()
                    drawArc(c.error.copy(alpha = 0.35f), start + sweep * rf, sweep * (1 - rf), false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Butt))
                    if (rpmF > 0.002f) {
                        val col = if (d.rpm == null) c.live.copy(alpha = 0.45f) else if (rpmF > rf) c.error else c.live
                        drawArc(col.copy(alpha = col.alpha * 0.25f), start, sweep * rpmF, false, Offset(tl.x - 6f, tl.y - 6f), Size(sz.width + 12f, sz.height + 12f), style = Stroke(stroke * 1.6f, cap = StrokeCap.Butt))
                        drawArc(col, start, sweep * rpmF, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Butt))
                    }
                    for (i in 0..7) {
                        val a = Math.toRadians((start + sweep * i / 7).toDouble())
                        val lr = r - stroke * 1.9f
                        val m = measurer.measure("$i", labelStyle)
                        drawText(m, topLeft = Offset(center.x + lr * cos(a).toFloat() - m.size.width / 2f, center.y + lr * sin(a).toFloat() - m.size.height / 2f))
                    }
                }
                Column(Modifier.padding(bottom = ring * 0.12f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(d.gearText ?: "—", fontFamily = GaugeFont, style = MaterialTheme.typography.headlineLarge, color = if (d.gearText != null) c.live else MaterialTheme.colorScheme.outline)
                    Text(fmt(d.speed), fontFamily = GaugeFont, fontWeight = FontWeight.SemiBold, fontSize = (ring.value / 4.2f).coerceIn(36f, 96f).sp,
                        color = if (d.speed != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                    Text("км/ч", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${fmt(d.rpm)} об/мин", fontFamily = GaugeFont, style = MaterialTheme.typography.titleSmall, color = if (d.rpm != null) c.live else MaterialTheme.colorScheme.outline)
                }
            }
        }
        Column(Modifier.width(130.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Readout("ОЖ", fmt(d.coolant), "°C")
            Readout("Масло КПП", fmt(d.dsgOil), "°C")
            Readout("Откат", d.knock?.let { "%.1f".format(it) } ?: "—", "°")
        }
    }
}

@Composable
private fun SideBar(label: String, value: String, f: Float, has: Boolean) {
    val c = LocalStatusColors.current
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    Column(Modifier.width(110.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.width(18.dp).weight(1f)) {
            drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width / 2))
            if (f > 0.002f) {
                val h = size.height * f
                drawRoundRect(if (has) c.live else c.live.copy(alpha = 0.45f), topLeft = Offset(0f, size.height - h), size = Size(size.width, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.width / 2))
            }
        }
        Text(value, fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = if (has) c.live else MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Минимум: только скорость, передача и одна строка состояния — ничего лишнего за рулём. */
@Composable
private fun Minimal(d: CockpitData) {
    val c = LocalStatusColors.current
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val big = (maxHeight.value / 2.2f).coerceIn(72f, 200f).sp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Text(fmt(d.speed), fontFamily = GaugeFont, fontWeight = FontWeight.SemiBold, fontSize = big, color = if (d.speed != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                Box(
                    Modifier.clip(RoundedCornerShape(16.dp)).background(c.live.copy(alpha = 0.14f)).padding(horizontal = 18.dp, vertical = 6.dp),
                ) {
                    Text(d.gearText ?: "—", fontFamily = GaugeFont, style = MaterialTheme.typography.displayMedium, color = if (d.gearText != null) c.live else MaterialTheme.colorScheme.outline)
                }
            }
            Text(
                listOf("км/ч", d.coolant?.let { "ОЖ %.0f °C".format(it) }, d.fuel?.let { "топливо %.0f л".format(it) }).filterNotNull().joinToString("   ·   "),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
