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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors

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
            Panel(Modifier.fillMaxWidth()) {
                Text("Последние события", style = MaterialTheme.typography.titleLarge)
                EmptyState(
                    Icons.Outlined.EventNote,
                    "Событий пока нет",
                    "Здесь появятся сеансы связи, найденные ошибки и отмеченные вами эпизоды.",
                )
            }
        }
    }
}

@Composable
private fun AdapterPanel(onOpenConnection: () -> Unit, modifier: Modifier) {
    Panel(modifier) {
        Text("Адаптер", style = MaterialTheme.typography.titleLarge)
        StatusChip("Не подключён", LocalStatusColors.current.unsupported)
        Text(
            "VIECAR ещё не проверялся с этим приложением. Модель и тип связи (Bluetooth Classic или BLE) пока неизвестны.",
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
        InfoLine("Протокол OBD", "не определён")
    }
}

@Composable
internal fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
        Text(value, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(0.6f))
    }
}
