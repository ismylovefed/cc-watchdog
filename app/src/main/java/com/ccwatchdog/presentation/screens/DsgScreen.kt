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
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.vag.GroupRead
import com.ccwatchdog.vag.KwpGroups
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
    val ready = session.phase == Phase.READY
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SelectorPanel(app)
        ClutchCard(ready = ready)
        DsgFaultConditionsCard(ready = ready)
        Spacer(Modifier.height(12.dp))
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

/** Условия двух последних ошибок DSG (группы 235–254 по SSP 94, только чтение 21 xx). */
@Composable
private fun DsgFaultConditionsCard(ready: Boolean, vm: GroupsViewModel = viewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current
    val faultGroups = remember(ui.results, ui.resultsAddress) {
        if (ui.resultsAddress == 0x02) ui.results.filterKeys { it in 235..254 }.toSortedMap() else emptyMap()
    }
    Panel(Modifier.fillMaxWidth()) {
        Text("Условия последних ошибок (235–254)", style = MaterialTheme.typography.titleLarge)
        Text(
            "По Škoda SSP 94 коробка 0AM хранит параметры двух последних ошибок (235–244 и 245–254: пробег, давление, селектор, сцепления, напряжения, температура). Только чтение.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.running && ui.address == 0x02) {
                Button(
                    onClick = vm::stop,
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Остановить · ${ui.progress ?: ""}") }
            } else {
                OutlinedButton(onClick = vm::readFaultConditions, enabled = ready && !ui.running, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text("Прочитать 235–254")
                }
            }
            if (!ui.running && faultGroups.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report()
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить группы 235–254")) }
                            .onFailure {
                                val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить…") }
            }
        }
        if (faultGroups.isNotEmpty()) {
            faultGroups.values.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("%03d".format(r.group), fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.live, modifier = Modifier.width(44.dp))
                    when (r) {
                        is GroupRead.Ok -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            r.fields.forEachIndexed { idx, f ->
                                val label = KwpGroups.LABELS[Triple(0x02, r.group, idx + 1)]?.first
                                Text(
                                    "${idx + 1}. " + (label?.let { "$it: " } ?: "") + f.display + " [${f.raw}]",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        is GroupRead.Negative -> Text(KwpGroups.negativeText(r.code), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        is GroupRead.Failed -> Text(r.reason, style = MaterialTheme.typography.bodyMedium, color = c.error)
                    }
                }
            }
        }
    }
}
