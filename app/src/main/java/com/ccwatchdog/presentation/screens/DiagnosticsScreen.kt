package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.CodeHistory
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.DtcDescriptions
import com.ccwatchdog.obd.protocol.DtcKind
import com.ccwatchdog.obd.protocol.DtcList
import com.ccwatchdog.obd.protocol.DtcReadResult
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dtFmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onOpenConnection: () -> Unit) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val tabs = listOf("Ошибки OBD-II", "Блоки VAG", "Здоровье", "Пробег")
        // На телефоне четыре вкладки в ряд не помещаются — два ряда по две.
        val perRow = if (LocalConfiguration.current.screenWidthDp < 600) 2 else tabs.size
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.withIndex().chunked(perRow).forEach { row ->
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    row.forEachIndexed { pos, (i, t) ->
                        SegmentedButton(
                            selected = tab == i,
                            onClick = { tab = i },
                            shape = SegmentedButtonDefaults.itemShape(pos, row.size),
                            modifier = Modifier.heightIn(min = 56.dp),
                        ) { Text(t) }
                    }
                }
            }
        }
        when (tab) {
            0 -> ObdDiagnosticsSection(onOpenConnection)
            1 -> VagSection(session.phase == Phase.READY, onOpenConnection)
            2 -> HealthSection(session.phase == Phase.READY, onOpenConnection)
            else -> MileageSection(session.phase == Phase.READY, onOpenConnection)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObdDiagnosticsSection(onOpenConnection: () -> Unit, vm: DiagnosticsViewModel = viewModel()) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val ops by vm.operations.collectAsStateWithLifecycle()
    val ready = session.phase == Phase.READY
    var exportOpen by remember { mutableStateOf(false) }
    var clearOpen by remember { mutableStateOf(false) }
    var noteFor by remember { mutableStateOf<String?>(null) }
    val c = LocalStatusColors.current

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = vm::read, enabled = ready && ui.busy == null, modifier = Modifier.heightIn(min = 56.dp)) {
                Text(if (ui.busy == DiagBusy.READING) "Чтение…" else "Прочитать ошибки")
            }
            OutlinedButton(onClick = { exportOpen = true }, enabled = ui.result != null, modifier = Modifier.heightIn(min = 56.dp)) { Text("Отчёт") }
            if (!ready) OutlinedButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Подключение") }
        }
        ui.error?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
        ui.clearSummary?.let { s ->
            Panel(Modifier.fillMaxWidth()) {
                Text("Результат очистки", style = MaterialTheme.typography.titleLarge)
                Text(s, style = MaterialTheme.typography.bodyLarge)
            }
        }

        val r = ui.result
        if (r == null) {
            Panel(Modifier.fillMaxWidth()) {
                EmptyState(
                    Icons.Outlined.ErrorOutline,
                    if (ready) "Ошибки ещё не читались" else "Нет связи с автомобилем",
                    "Чтение — безопасная операция: запрашиваются сохранённые, ожидающие и постоянные коды стандарта OBD-II, " +
                        "состояние лампы MIL и готовность мониторов. Отсутствие ответа не означает отсутствие ошибок.",
                )
            }
        } else {
            ResultView(r, notes, history, onNote = { noteFor = it })
            if (ready) {
                Panel(Modifier.fillMaxWidth()) {
                    Text("Стирание ошибок", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Отдельная операция с подтверждением. Не устраняет причину неисправности.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { clearOpen = true }, enabled = ui.busy == null, modifier = Modifier.heightIn(min = 56.dp)) {
                        Text(if (ui.busy == DiagBusy.CLEARING) "Стирание…" else "Стереть ошибки…", color = c.error)
                    }
                }
            }
        }

        if (ops.isNotEmpty()) {
            Panel(Modifier.fillMaxWidth()) {
                Text("Журнал операций записи", style = MaterialTheme.typography.titleLarge)
                ops.take(5).forEachIndexed { i, o ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("${dtFmt.format(Date(o.timestamp))} · ${o.operation}", style = MaterialTheme.typography.bodyLarge)
                    Text("Результат: ${o.result}" + (o.error?.let { "; ошибка: $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                    Text("До: ${o.before ?: "—"}\nПосле: ${o.after ?: "—"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (exportOpen) ExportReportDialog(vm) { exportOpen = false }
    if (clearOpen) ClearDialog(onDismiss = { clearOpen = false }, onSaveReport = { clearOpen = false; exportOpen = true }, onConfirm = { clearOpen = false; vm.clear() })
    noteFor?.let { code ->
        var text by remember(code) { mutableStateOf(notes[code].orEmpty()) }
        AlertDialog(
            onDismissRequest = { noteFor = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Комментарий к $code") },
            text = { OutlinedTextField(text, { text = it }, minLines = 3, label = { Text("Например: после замены свечей") }) },
            confirmButton = { TextButton(onClick = { vm.setNote(code, text); noteFor = null }) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { noteFor = null }) { Text("Отмена") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultView(r: DtcReadResult, notes: Map<String, String>, history: List<CodeHistory>, onNote: (String) -> Unit) {
    val c = LocalStatusColors.current
    val hist = history.associateBy { it.code }
    Text("Прочитано ${dtFmt.format(Date(r.atMillis))}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    r.monitor?.let { m ->
        Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Лампа MIL", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                StatusChip(if (m.mil) "Горит" else "Не горит", if (m.mil) c.error else c.ok)
                StatusChip("Кодов: ${m.dtcCount}", c.unverified)
            }
            Text("Готовность мониторов (блок ${r.monitorEcu ?: "?"})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                m.monitors.filter { it.available }.forEach { mon ->
                    StatusChip("${mon.name}: ${if (mon.complete) "готов" else "не готов"}", if (mon.complete) c.ok else c.unverified)
                }
            }
        }
    }

    if (r.ecus.isEmpty()) {
        Panel(Modifier.fillMaxWidth()) {
            EmptyState(Icons.Outlined.ErrorOutline, "Ни один блок не ответил", "Это не означает отсутствие ошибок. Проверьте зажигание и связь.")
        }
    }
    r.ecus.forEach { e ->
        Panel(Modifier.fillMaxWidth()) {
            Text("Блок ${e.ecu}", style = MaterialTheme.typography.titleLarge)
            DtcKind.entries.forEach { k ->
                when (val l = e.lists[k]) {
                    null -> KindLine(k.title, "нет ответа", c.unsupported)
                    is DtcList.Unsupported -> KindLine(k.title, "не поддерживается", c.unsupported)
                    is DtcList.Codes -> if (l.codes.isEmpty()) KindLine(k.title, "кодов нет", c.ok) else {
                        KindLine(k.title, "кодов: ${l.codes.size}", if (k == DtcKind.PENDING) c.unverified else c.error)
                        l.codes.forEach { code -> CodeRow(code, notes[code], hist[code], onNote) }
                    }
                }
            }
        }
    }

    r.freezeFrame?.let { ff ->
        Panel(Modifier.fillMaxWidth()) {
            Text("Стоп-кадр: ${ff.dtc} (блок ${ff.ecu})", style = MaterialTheme.typography.titleLarge)
            Text("Значения на момент фиксации кода.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (ff.values.isEmpty()) Text("Параметры не получены", style = MaterialTheme.typography.bodyMedium)
            ff.values.forEach { (pid, v) ->
                val d = Pids.all.getValue(pid)
                InfoLine(d.name, "${d.format(v)} ${d.unit}")
            }
        }
    }

    if (r.notes.isNotEmpty()) {
        Panel(Modifier.fillMaxWidth()) {
            Text("Без ответа", style = MaterialTheme.typography.titleMedium)
            r.notes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    if (history.isNotEmpty()) {
        Panel(Modifier.fillMaxWidth()) {
            Text("История кодов", style = MaterialTheme.typography.titleLarge)
            history.forEachIndexed { i, h ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(h.code, fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(0.2f))
                    Text(
                        "впервые ${dtFmt.format(Date(h.firstSeen))} · последний раз ${dtFmt.format(Date(h.lastSeen))} · чтений с кодом: ${h.times}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(0.8f),
                    )
                }
            }
        }
    }
}

@Composable
private fun KindLine(title: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        StatusChip(value, color)
    }
}

@Composable
private fun CodeRow(code: String, note: String?, h: CodeHistory?, onNote: (String) -> Unit) {
    val entry = DtcDescriptions.lookup(code)
    val desc = entry?.text
    Column(
        Modifier.fillMaxWidth().clickable { onNote(code) }.padding(start = 12.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(code, fontFamily = GaugeFont, style = MaterialTheme.typography.headlineSmall, color = LocalStatusColors.current.live)
            Text(
                desc ?: "описание отсутствует",
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = if (desc == null) FontStyle.Italic else FontStyle.Normal,
                color = if (desc == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            listOfNotNull(
                entry?.source,
                h?.let { "впервые ${dtFmt.format(Date(it.firstSeen))}, чтений с кодом: ${it.times}" },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            note?.let { "Комментарий: $it" } ?: "Нажмите, чтобы добавить комментарий",
            style = MaterialTheme.typography.bodySmall,
            color = if (note != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ExportReportDialog(vm: DiagnosticsViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    fun save(json: Boolean) {
        val (name, text) = vm.report(json) ?: return
        val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text, if (json) "application/json" else "text/plain") }
            .getOrElse { "Не удалось сохранить: ${it.message}" }
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }
    fun share() {
        val (name, text) = vm.report(false) ?: return
        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить отчёт")) }
            .onFailure { Toast.makeText(context, "Нет приложения для отправки", Toast.LENGTH_LONG).show() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Отчёт об ошибках") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Текст — для диагноста, JSON — для технического разбора. Персональных данных нет.")
                TextButton(onClick = { save(false); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Текст в «Загрузки»") }
                TextButton(onClick = { save(true); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("JSON в «Загрузки»") }
                TextButton(onClick = { share(); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отправить текст…") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun ClearDialog(onDismiss: () -> Unit, onSaveReport: () -> Unit, onConfirm: () -> Unit) {
    var understood by remember { mutableStateOf(false) }
    val c = LocalStatusColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Стереть ошибки?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("• Очистка не устраняет причину — код вернётся, если неисправность осталась.")
                Text("• Будут стёрты стоп-кадр и данные, полезные для диагностики.")
                Text("• Готовность мониторов сбросится до завершения ездовых циклов.")
                Text("• Команда (OBD-II сервис 04) уходит всем блокам, поддерживающим OBD: двигатель и, возможно, коробка.")
                Text("• Зажигание включено, двигатель заглушён.")
                TextButton(onClick = onSaveReport, modifier = Modifier.heightIn(min = 48.dp)) { Text("Сначала сохранить отчёт") }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { understood = !understood },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(understood, { understood = it }, colors = CheckboxDefaults.colors(checkedColor = c.error))
                    Text("Понимаю последствия", style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = understood, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Стереть", color = if (understood) c.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отмена") } },
    )
}
