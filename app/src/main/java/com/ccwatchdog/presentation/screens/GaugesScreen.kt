package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.ccwatchdog.presentation.components.PanelShape
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors

/** Кандидаты стандартного OBD-II. Поддержка каждого будет определена опросом поддерживаемых PID (этап 2). */
private data class GaugeSlot(val title: String, val unit: String)

private val slots = listOf(
    GaugeSlot("Обороты", "об/мин"),
    GaugeSlot("Скорость", "км/ч"),
    GaugeSlot("Охлаждающая жидкость", "°C"),
    GaugeSlot("Впускной воздух", "°C"),
    GaugeSlot("Нагрузка двигателя", "%"),
    GaugeSlot("Дроссель", "%"),
    GaugeSlot("Давление во впуске (абс.)", "кПа"),
    GaugeSlot("Топл. коррекция, краткоср.", "%"),
)

@Composable
fun GaugesScreen() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Нет связи с автомобилем. Значения не показываются, пока не получен свежий ответ ЭБУ.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 240.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(slots) { GaugeTile(it) }
        }
    }
}

@Composable
private fun GaugeTile(slot: GaugeSlot) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 168.dp)
            .clip(PanelShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(slot.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // «—» вместо нуля: значения нет (ТЗ §6 — не подменять нулём).
            Text("—", style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.outline)
            Text(slot.unit, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
        }
        StatusChip("Нет данных", LocalStatusColors.current.unsupported)
    }
}
