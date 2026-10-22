package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.components.SupportStatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors

@Composable
fun DiagnosticsScreen() {
    Panel(Modifier.fillMaxWidth()) {
        EmptyState(
            Icons.Outlined.ErrorOutline,
            "Блоки не опрошены",
            "Чтение стандартных ошибок двигателя появится на этапе 4, после подтверждения связи с ЭБУ. " +
                "Отсутствие ответа не означает отсутствия блока или неисправности.",
        )
    }
}

private val codingSections = listOf(
    "Свет и наружное освещение",
    "Центральный замок",
    "Комфортное открытие и закрытие окон",
    "Зеркала",
    "Комбинация приборов и предупреждения",
    "Комфорт и прочее",
    "Сервисные функции",
)

@Composable
fun CodingScreen() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Показываются только функции, подтверждённые на блоках этой машины. Пока подтверждённых нет.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 300.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(codingSections) { title ->
                Panel(Modifier.fillMaxWidth().heightIn(min = 120.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text("Функций: 0", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun DsgScreen() {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Блок коробки DQ200", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                SupportStatusChip(SupportStatus.UNVERIFIED)
            }
            Text(
                "Доступность блока через VIECAR не проверена. Если блок не ответит, это может быть ограничением адаптера, а не неисправностью.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Panel(Modifier.fillMaxWidth()) {
            EmptyState(
                Icons.Outlined.SwapVert,
                "Фиксация рывков — этап 7",
                "Кнопка сохранит время, скорость, обороты, передачу и ошибки — только реально полученные значения, с явной отметкой пропусков.",
            )
        }
    }
}

@Composable
fun TripsScreen() {
    Panel(Modifier.fillMaxWidth()) {
        EmptyState(
            Icons.Outlined.Route,
            "Записей нет",
            "Запись сессий, история и экспорт CSV появятся на этапе 3.",
        )
    }
}

@Composable
fun SettingsScreen() {
    Panel(Modifier.fillMaxWidth()) {
        val rows = listOf(
            "Единицы измерения" to "метрические",
            "Профиль опроса" to "консервативный",
            "Не гасить экран" to "выключено",
            "Журнал обмена" to "в памяти",
        )
        rows.forEachIndexed { i, (k, v) ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(v, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        StatusChip("Изменение настроек — в следующих этапах", LocalStatusColors.current.unverified)
    }
}
