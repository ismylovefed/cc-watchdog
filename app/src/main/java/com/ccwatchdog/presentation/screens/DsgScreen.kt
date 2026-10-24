package com.ccwatchdog.presentation.screens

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
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Селектор", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    sel?.takeIf { it.isFresh(now) }?.value?.let { CanPids.selectorText(it) } ?: "—",
                    style = MaterialTheme.typography.displayMedium,
                    color = if (sel?.isFresh(now) == true) c.live else MaterialTheme.colorScheme.outline,
                )
            }
            Column(Modifier.weight(1f)) {
                Text("Тормоз", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    brake?.takeIf { it.isFresh(now) }?.value?.let { if (it > 0) "нажат" else "отпущен" } ?: "—",
                    style = MaterialTheme.typography.headlineMedium,
                    color = if (brake?.isFresh(now) == true) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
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
