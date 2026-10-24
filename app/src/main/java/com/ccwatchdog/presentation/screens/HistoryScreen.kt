package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.data.PidStats
import com.ccwatchdog.data.SessionSummary
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.LineChart
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.PanelShape
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dateFmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

private fun duration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d ч %02d мин".format(s / 3600, s % 3600 / 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun HistoryScreen(vm: HistoryViewModel = viewModel()) {
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    val detail by vm.detail.collectAsStateWithLifecycle()
    LaunchedEffect(openId) { openId?.let(vm::open) }

    if (openId != null && detail != null) {
        BackHandler { openId = null; vm.close() }
        SessionDetailView(vm, detail!!, onBack = { openId = null; vm.close() })
    } else {
        SessionList(vm) { openId = it }
    }
}

@Composable
private fun SessionList(vm: HistoryViewModel, onOpen: (Long) -> Unit) {
    val list by vm.summaries.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Запись сохраняет каждый опрос выбранных приборов, включая пропуски.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            RecordButton()
        }
        // Заправки и записи прокручиваются вместе — на Teyes (500 dp по высоте) списку иначе не хватает места.
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "fuel") { FuelPanel() }
            if (list.isEmpty()) {
                item(key = "empty") {
                    Panel(Modifier.fillMaxWidth()) {
                        EmptyState(Icons.Outlined.Route, "Записей нет", "Подключитесь к автомобилю и нажмите «Запись» здесь или на экране «Приборы».")
                    }
                }
            } else {
                items(list, key = { it.id }) { SessionRow(it) { onOpen(it.id) } }
            }
        }
    }
}

@Composable
private fun SessionRow(s: SessionSummary, onClick: () -> Unit) {
    val c = LocalStatusColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(PanelShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(s.title ?: "Запись ${dateFmt.format(Date(s.startedAtMillis))}", style = MaterialTheme.typography.titleMedium)
            val end = s.endedAtMillis ?: s.lastSampleMillis
            Text(
                listOfNotNull(
                    if (s.title != null) dateFmt.format(Date(s.startedAtMillis)) else null,
                    end?.let { duration(it - s.startedAtMillis) },
                    "${s.sampleCount} измерений",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            s.endedAtMillis == null -> StatusChip("Идёт запись", c.error)
            s.interrupted -> StatusChip("Прервана", c.unverified)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionDetailView(vm: HistoryViewModel, d: SessionDetail, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    val s = d.session

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null)
                Text("Все записи", modifier = Modifier.padding(start = 8.dp))
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Text(s.title ?: "Запись ${dateFmt.format(Date(s.startedAtMillis))}", style = MaterialTheme.typography.titleLarge)
            InfoLine("Начало", dateFmt.format(Date(s.startedAtMillis)))
            InfoLine("Длительность", s.endedAtMillis?.let { duration(it - s.startedAtMillis) } ?: "запись идёт")
            InfoLine("Адаптер / ЭБУ", listOfNotNull(s.adapterName, s.ecu).joinToString(" · ").ifEmpty { "—" })
            InfoLine("Протокол", s.protocol ?: "—")
            d.trip?.let { t ->
                t.distanceKm?.let { km ->
                    InfoLine("Расстояние", "%.1f км (%s)".format(km, d.speedSource ?: "по скорости") + if (t.gapSeconds > 0) ", пропуски ${t.gapSeconds} с — может быть больше" else "")
                }
                t.odometerKm?.let { InfoLine("По пробегу с шины", "%.0f км (шаг 1 км)".format(it)) }
                t.avgSpeedKmh?.let { InfoLine("Средняя скорость", "%.0f км/ч".format(it)) }
                t.maxSpeedKmh?.let { InfoLine("Максимальная скорость", "%.0f км/ч".format(it)) }
                if (t.distanceKm == null && t.odometerKm == null) InfoLine("Расстояние", "нет данных скорости в записи (поставьте скорость на экран «Приборы» или слушайте шину CAN)")
            }
            d.pulls?.let { p ->
                InfoLine("Разгоны (полный газ)", if (p.count > 0) "${p.count}" else "не было")
                p.maxActualMbar?.let { InfoLine("Наддув макс.", "%.0f мбар абс.".format(it)) }
                p.maxDeficitMbar?.let { InfoLine("Недобор макс.", "%.0f мбар".format(it)) }
                p.maxKnockDeg?.let { InfoLine("Откат макс.", "%.1f°".format(it)) }
                p.maxRpm?.let { InfoLine("Обороты макс.", "%.0f".format(it)) }
            }
            if (s.interrupted) InfoLine("Состояние", "прервана (без «Стоп»)")
            if (s.comment != null) InfoLine("Комментарий", s.comment)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { exportOpen = true }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Экспорт CSV") }
                OutlinedButton(onClick = { renameOpen = true }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Название и комментарий") }
                TextButton(onClick = { deleteOpen = true }, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text("Удалить", color = LocalStatusColors.current.error)
                }
            }
        }

        if (d.stats.isEmpty()) {
            Panel(Modifier.fillMaxWidth()) { EmptyState(Icons.Outlined.Route, "Измерений нет", "За время записи не пришло ни одного ответа.") }
        } else {
            Panel(Modifier.fillMaxWidth()) {
                Text("График", style = MaterialTheme.typography.titleLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    d.stats.forEach { st ->
                        FilterChip(
                            selected = st.pid == d.chartPid,
                            onClick = { vm.selectPid(st.pid) },
                            label = { Text(Pids.all[st.pid]?.name ?: "PID %02X".format(st.pid)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                val def = d.chartPid?.let { Pids.all[it] }
                LineChart(
                    points = d.chart,
                    startMillis = s.startedAtMillis,
                    formatValue = { v -> (def?.format(v) ?: "%.1f".format(v)) + (def?.unit?.let { " $it" } ?: "") },
                )
                Text(
                    "Щипок — масштаб, перетаскивание — сдвиг, двойное касание — сброс. Риски внизу — нет ответа.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Panel(Modifier.fillMaxWidth()) {
                Text("Сводка", style = MaterialTheme.typography.titleLarge)
                d.stats.forEachIndexed { i, st ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    StatsRow(st)
                }
            }
        }
    }

    if (exportOpen) {
        AlertDialog(
            onDismissRequest = { exportOpen = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Экспорт CSV") },
            text = { Text("Одна строка — одно измерение: время, PID, значение, единица, статус, исходные байты, формула.") },
            confirmButton = {
                TextButton(onClick = {
                    exportOpen = false
                    scope.launch {
                        val (name, text) = vm.csv() ?: return@launch
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/csv", "Отправить запись")) }
                            .onFailure { Toast.makeText(context, "Нет приложения для отправки", Toast.LENGTH_LONG).show() }
                    }
                }) { Text("Отправить…") }
            },
            dismissButton = {
                TextButton(onClick = {
                    exportOpen = false
                    scope.launch {
                        val (name, text) = vm.csv() ?: return@launch
                        val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text, "text/csv") }
                            .getOrElse { "Не удалось сохранить: ${it.message}" }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }) { Text("В «Загрузки»") }
            },
        )
    }
    if (renameOpen) {
        var title by remember { mutableStateOf(s.title.orEmpty()) }
        var comment by remember { mutableStateOf(s.comment.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Название и комментарий") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Название") }, singleLine = true)
                    OutlinedTextField(comment, { comment = it }, label = { Text("Комментарий") }, minLines = 2)
                }
            },
            confirmButton = { TextButton(onClick = { renameOpen = false; vm.rename(title, comment) }) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { renameOpen = false }) { Text("Отмена") } },
        )
    }
    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Удалить запись?") },
            text = { Text("Запись и все её измерения будут удалены с устройства без возможности восстановления. Сначала можно сделать экспорт CSV.") },
            confirmButton = {
                TextButton(onClick = { deleteOpen = false; vm.delete(); onBack() }) {
                    Text("Удалить", color = LocalStatusColors.current.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteOpen = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun StatsRow(st: PidStats) {
    val def = Pids.all[st.pid]
    fun f(v: Double?) = v?.let { def?.format(it) ?: "%.1f".format(it) } ?: "—"
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(def?.name ?: "PID %02X".format(st.pid), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(0.4f))
        Text(
            "мин ${f(st.min)} · ср ${f(st.avg)} · макс ${f(st.max)} ${def?.unit.orEmpty()}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.45f),
        )
        Text(
            "${st.ok}/${st.total}",
            style = MaterialTheme.typography.labelMedium,
            color = if (st.ok == st.total) LocalStatusColors.current.ok else LocalStatusColors.current.unverified,
            modifier = Modifier.weight(0.15f),
        )
    }
}
