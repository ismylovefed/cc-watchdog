package com.ccwatchdog.presentation.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.Motion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.theme.LocalStatusColors
import kotlinx.coroutines.delay

/** Коробка: селектор и тормоз с шины CAN, состояние коробки и сцеплений по TP2.0. Блок «рывок» убран по просьбе владельца (24.10.2026). */
@Composable
fun DsgScreen() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SelectorPanel(app)
        ClutchCard(ready = session.phase == Phase.READY)
    }
}

/** Селектор и тормоз с шины CAN (подтверждены записями владельца 23.10.2026). */
@Composable
private fun SelectorPanel(app: WatchdogApp) {
    val live by app.liveData.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    val c = LocalStatusColors.current
    val sel = live.readings[ReadKey(CanPids.CAN_ECU, CanPids.SELECTOR)]
    val brake = live.readings[ReadKey(CanPids.CAN_ECU, CanPids.BRAKE)]
    val selText = sel?.takeIf { it.isFresh(now) }?.value?.let { CanPids.selectorText(it) }
    val brakeOn = brake?.takeIf { it.isFresh(now) }?.value?.let { it > 0 }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Селектор", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectorStrip(selText)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Тормоз", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val col by animateColorAsState(
                    when (brakeOn) { true -> c.error; false -> MaterialTheme.colorScheme.onSurface; null -> MaterialTheme.colorScheme.outline },
                    tween(Motion.FEEDBACK), label = "brake",
                )
                Text(
                    when (brakeOn) { true -> "нажат"; false -> "отпущен"; null -> "—" },
                    style = MaterialTheme.typography.headlineMedium,
                    color = col,
                )
            }
        }
        if (sel?.isFresh(now) != true) {
            Text(
                "Нет данных с шины CAN: «Связь» → «Шина CAN (USB)» → «Слушать».",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val SELECTOR = listOf("P", "R", "N", "D", "S")

/**
 * Кулиса P R N D S, как индикатор на щитке: подсветка переезжает к текущему положению.
 * Нет данных — все буквы приглушены, подсветки нет; промежуточное положение («→», L) — показываем текстом рядом.
 */
@Composable
private fun SelectorStrip(current: String?) {
    val c = LocalStatusColors.current
    val idx = SELECTOR.indexOf(current)
    val pos by animateFloatAsState(if (idx >= 0) idx.toFloat() else 0f, tween(Motion.VIEW, easing = Motion.Arrive), label = "sel")
    val shown by animateFloatAsState(if (idx >= 0) 1f else 0f, tween(Motion.STATE), label = "selOn")
    androidx.compose.foundation.layout.BoxWithConstraints {
    // На телефоне ячейки сжимаются под ширину, на Teyes — 64 dp.
    val cell = (maxWidth / (SELECTOR.size + if (current != null && idx < 0) 1 else 0)).coerceIn(40.dp, 64.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            Modifier
                .height(cell)
                .width(cell * SELECTOR.size)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(
                Modifier
                    .graphicsLayer { translationX = pos * cell.toPx(); alpha = shown }
                    .size(cell)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.live.copy(alpha = 0.18f))
                    .border(2.dp, c.live, RoundedCornerShape(12.dp)),
            )
            Row {
                SELECTOR.forEachIndexed { i, s ->
                    val on = i == idx
                    val col by animateColorAsState(if (on) c.live else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (idx >= 0) 0.6f else 0.4f), tween(Motion.STATE), label = "l$s")
                    Box(Modifier.size(cell), contentAlignment = Alignment.Center) {
                        Text(s, fontFamily = GaugeFont, style = MaterialTheme.typography.headlineMedium, color = col)
                    }
                }
            }
        }
        if (current != null && idx < 0) Text(current, fontFamily = GaugeFont, style = MaterialTheme.typography.headlineMedium, color = c.live)
    }
    }
}
