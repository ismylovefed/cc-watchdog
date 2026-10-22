package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel

@Composable
fun HomeScreen(onOpenConnection: () -> Unit) {
    BoxWithConstraints {
        val wide = maxWidth >= 720.dp
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    AdapterPanel(onOpenConnection, Modifier.weight(1f))
                    VehiclePanel(Modifier.weight(1f))
                }
            } else {
                AdapterPanel(onOpenConnection, Modifier.fillMaxWidth())
                VehiclePanel(Modifier.fillMaxWidth())
            }
            RecentEvents()
        }
    }
}

@Composable
private fun AdapterPanel(onOpenConnection: () -> Unit, modifier: Modifier) {
    Panel(modifier) {
        val app = LocalContext.current.applicationContext as WatchdogApp
        val session by app.session.state.collectAsStateWithLifecycle()
        Text("Адаптер", style = MaterialTheme.typography.titleLarge)
        PhaseChip(session.phase)
        Text(
            when {
                session.device != null && session.adapterId != null -> "${session.device?.name ?: "Адаптер"} · ${session.adapterId}"
                session.device != null -> session.device?.name ?: "Адаптер без имени"
                else -> "VIECAR ещё не проверялся с этим приложением. Модель и тип связи (Bluetooth Classic или BLE) пока неизвестны."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) {
            Text("Открыть подключение")
        }
    }
}

@Composable
private fun VehiclePanel(modifier: Modifier) {
    Panel(modifier) {
        Text("Автомобиль", style = MaterialTheme.typography.titleLarge)
        InfoLine("Модель", "Volkswagen Passat CC, 2013")
        InfoLine("Двигатель", "1.8 TSI CDAB · Stage 1")
        InfoLine("Коробка", "DSG DQ200, 7 ступеней")
        val app = LocalContext.current.applicationContext as WatchdogApp
        val session by app.session.state.collectAsStateWithLifecycle()
        InfoLine("Протокол OBD", session.protocol ?: "не определён")
    }
}

@Composable
internal fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
        Text(value, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(0.6f))
    }
}

@Composable
private fun RecentEvents(vm: EventsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()) {
    val events by vm.events.collectAsStateWithLifecycle()
    val fmt = remember { java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()) }
    Panel(Modifier.fillMaxWidth()) {
        Text("Последние события", style = MaterialTheme.typography.titleLarge)
        if (events.isEmpty()) {
            EmptyState(
                Icons.Outlined.EventNote,
                "Событий пока нет",
                "Здесь появятся отмеченные вами эпизоды: рывок DSG, звук, предупреждение (экран «DSG»).",
            )
        } else {
            events.take(3).forEach { e ->
                InfoLine(
                    "${EventsViewModel.typeTitle(e.type)}, ${fmt.format(java.util.Date(e.timestamp))}",
                    e.comment ?: e.moment?.let(EventsViewModel::momentText) ?: "без данных",
                )
            }
        }
    }
}
