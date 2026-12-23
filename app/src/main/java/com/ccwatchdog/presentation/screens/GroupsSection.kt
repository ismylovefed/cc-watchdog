package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.vag.DsgOilCalibration
import com.ccwatchdog.vag.GroupRead
import com.ccwatchdog.vag.KwpGroups

/** Группы измерений двигателя (01) и DSG (02) по TP2.0 — только чтение. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupsSection(ready: Boolean, vm: GroupsViewModel = viewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current

    Panel(Modifier.fillMaxWidth()) {
        Text("Группы измерений", style = MaterialTheme.typography.titleLarge)
        Text(
            "Как в VAG-COM: блок считает значения сам и отдаёт по запросу. Только чтение, приборы на это время на паузе. " +
                "«Записывать» — группы читаются по кругу до «Стоп» (до 10 мин), получается CSV.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val blocks = listOf(0x01 to "01 Двигатель", 0x02 to "02 DSG")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            blocks.forEachIndexed { i, (a, title) ->
                SegmentedButton(
                    selected = ui.address == a,
                    onClick = { vm.setAddress(a) },
                    enabled = !ui.running,
                    shape = SegmentedButtonDefaults.itemShape(i, blocks.size),
                    modifier = Modifier.heightIn(min = 52.dp),
                ) { Text(title) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRESETS.getValue(ui.address).forEach { (title, groups) ->
                FilterChip(
                    selected = ui.groups == groups,
                    onClick = { vm.setGroups(groups) },
                    enabled = !ui.running,
                    label = { Text(title) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        OutlinedTextField(
            ui.groups, vm::setGroups,
            label = { Text("Группы (например: 1, 3, 20-23)") },
            singleLine = true,
            enabled = !ui.running,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.running) {
                Button(
                    onClick = vm::stop,
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text(if (ui.recording) "Стоп записи" else "Остановить") }
            } else {
                Button(onClick = vm::read, enabled = ready, modifier = Modifier.heightIn(min = 56.dp)) { Text("Прочитать") }
                OutlinedButton(onClick = vm::record, enabled = ready, modifier = Modifier.heightIn(min = 56.dp)) { Text("Записывать") }
            }
            if (!ui.running && ui.recorded != null) {
                OutlinedButton(
                    onClick = {
                        vm.recordingFile()?.let { (name, text) ->
                            runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/csv", "Отправить запись")) }
                                .onFailure {
                                    val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                        }
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить запись (${ui.recorded} строк)…") }
            }
            OutlinedButton(
                onClick = {
                    val (name, text) = vm.report()
                    runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить группы")) }
                        .onFailure {
                            val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                },
                enabled = !ui.running && (ui.results.isNotEmpty() || ui.error != null),
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text("Отправить…") }
        }
        if (!ui.running) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = vm::readDtcs, enabled = ready, modifier = Modifier.heightIn(min = 56.dp)) { Text("Ошибки блока (как VAG-COM)") }
                if (ui.address == 0x01) {
                    OutlinedButton(onClick = vm::checkFormulas, enabled = ready, modifier = Modifier.heightIn(min = 56.dp)) { Text("Сверить формулы с OBD (на холостых)") }
                }
            }
        }
        ui.dtcs?.let { (addr, r) -> DtcList(addr, r) }
        ui.progress?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.live) }
        ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }
        ui.check?.let { rows ->
            Text("Сверка с OBD", style = MaterialTheme.typography.titleMedium)
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(r.pair.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(
                        "${r.group?.let { "%.1f".format(it) } ?: "—"} / ${r.obd?.let { "%.1f".format(it) } ?: "—"}",
                        fontFamily = GaugeFont,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        when (r.ok) { true -> "совпадает"; false -> "расходится"; null -> "нет данных" },
                        color = when (r.ok) { true -> c.ok; false -> c.error; null -> MaterialTheme.colorScheme.onSurfaceVariant },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Text("Слева — группа (наша формула), справа — стандартный OBD.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(
                onClick = {
                    vm.checkReport()?.let { (name, text) ->
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить сверку")) }
                            .onFailure {
                                val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                    }
                },
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text("Отправить сверку…") }
        }

        if (ui.resultsAddress == 0x02) {
            val (k1, k2) = KwpGroups.clutchReserve(ui.results)
            val (g1, g2) = KwpGroups.clutchGap(ui.results)
            fun mm(v: Double?) = v?.let { "%.1f мм".format(it) } ?: "—"
            if (k1 != null || k2 != null) {
                Text("Запас хода сцеплений: K1 ${mm(k1)} · K2 ${mm(k2)}", style = MaterialTheme.typography.titleMedium, color = c.live)
                Text("97.2−96.3 / 117.2−116.3, норма больше 1 мм.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (g1 != null || g2 != null) {
                Text("Зазор: K1 ${mm(g1)} · K2 ${mm(g2)}", style = MaterialTheme.typography.titleMedium, color = c.live)
                Text("95.1−97.1 / 115.1−117.1, норма больше 2 мм.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (k1 != null || k2 != null || g1 != null || g2 != null) {
                Text("Нормы и порядок расчёта — Škoda SSP 94. Сверьте с VAG-COM / VAGLauncher.", style = MaterialTheme.typography.bodySmall, color = c.unverified)
            }
        }

        ui.results.toSortedMap().values.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GroupRow(ui.resultsAddress ?: ui.address, r)
        }
    }
}

/**
 * Карточка «Сцепления» для экрана DSG: одна кнопка, итог по K1/K2 с нормами и прошлые проверки.
 * Тот же GroupsViewModel (на уровне активности), что и в «Группах измерений».
 */
@Composable
fun ClutchCard(ready: Boolean, vm: GroupsViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current
    val fmt = remember { java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()) }
    // Свежие результаты этого запуска, иначе — последняя сохранённая проверка.
    val fresh = ui.resultsAddress == 0x02 && !ui.running
    val (k1r, k2r) = if (fresh) KwpGroups.clutchReserve(ui.results) else (history.firstOrNull()?.let { it.k1Reserve to it.k2Reserve } ?: (null to null))
    val (k1g, k2g) = if (fresh) KwpGroups.clutchGap(ui.results) else (history.firstOrNull()?.let { it.k1Gap to it.k2Gap } ?: (null to null))
    val shown = listOf(k1r, k2r, k1g, k2g).any { it != null }

    Panel(Modifier.fillMaxWidth()) {
        Text("Коробка и сцепления", style = MaterialTheme.typography.titleLarge)
        if (ui.running && ui.address == 0x02) {
            Button(onClick = vm::stop, colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = MaterialTheme.colorScheme.onError), modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
                Text("Остановить · ${ui.progress ?: ""}")
            }
        } else {
            Button(onClick = vm::readClutch, enabled = ready && !ui.running, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
                Text("Проверить коробку", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (!ready) Text("Нужна связь с автомобилем (VIECAR).", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ui.error?.takeIf { ui.resultsAddress == 0x02 }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }

        if (fresh) {
            val oil = KwpGroups.dsgOil(ui.results)
            val selector = KwpGroups.field(ui.results, 22, 1)?.display?.trim()
            val gear = KwpGroups.field(ui.results, 22, 2)?.display?.trim()
            if (oil != null || selector != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    BoxValue("Масло коробки", oil?.let { "%.0f °C".format(it) } ?: "—", Modifier.weight(1f))
                    BoxValue("Селектор", selector?.ifEmpty { "—" } ?: "—", Modifier.weight(1f))
                    BoxValue("Передача", gear?.ifEmpty { "—" } ?: "—", Modifier.weight(1f))
                }
            }
            if (oil != null && DsgOilCalibration.current.kind != DsgOilCalibration.Kind.TABLE) {
                Text(
                    "Масло коробки: ${DsgOilCalibration.current.text} (не сверено с ВАСЕЙ).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val temps = (1..4).mapNotNull { KwpGroups.field(ui.results, 26, it)?.number }
            if (temps.isNotEmpty()) {
                Text(
                    "Температуры в группе 26 (сцепления, расчёт блока): " + temps.joinToString(" / ") { "%.0f".format(it) } + " °C",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (shown) {
            if (!fresh) history.firstOrNull()?.let { Text("Последняя проверка: ${fmt.format(java.util.Date(it.at))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            ClutchLine("", "K1 (1, 3, 5, 7)", "K2 (2, 4, 6, R)", null, header = true)
            ClutchLine("Запас хода", mm(k1r), mm(k2r), 1.0, values = k1r to k2r)
            ClutchLine("Зазор", mm(k1g), mm(k2g), 2.0, values = k1g to k2g)
            Text(
                "Запас хода — сколько ещё может пройти выжимной механизм до предела износа (норма больше 1 мм). " +
                    "Зазор — норма больше 2 мм. Расчёт и нормы — по документу Škoda SSP 94; с VAG-COM пока не сверено.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Тренд износа: запас хода по всем проверкам (старые слева).
        if (history.size >= 2) {
            val asc = history.reversed()
            listOf("K1" to asc.map { com.ccwatchdog.domain.ChartPoint(it.at, it.k1Reserve) }, "K2" to asc.map { com.ccwatchdog.domain.ChartPoint(it.at, it.k2Reserve) })
                .forEach { (name, pts) ->
                    if (pts.count { it.value != null } >= 2) {
                        Text("Запас хода $name по проверкам, мм", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // Проверки — за дни и недели: подписи датами, а не «минуты:секунды» (было «17498:28», 08.11.2026).
                        val day = java.text.SimpleDateFormat("dd.MM", java.util.Locale("ru"))
                        com.ccwatchdog.presentation.components.LineChart(
                            pts, pts.first().t, { "%.1f".format(it) }, height = 96.dp, showAxes = true,
                            formatTime = { day.format(java.util.Date(it)) },
                        )
                    }
                }
        }
        // Первая запись истории — это и есть показанная выше проверка.
        val past = history.drop(1)
        if (past.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("Прошлые проверки (запас хода K1 / K2)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            past.take(5).forEach { r ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(fmt.format(java.util.Date(r.at)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text("${mm(r.k1Reserve)} / ${mm(r.k2Reserve)}", fontFamily = GaugeFont, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

private fun mm(v: Double?) = v?.let { "%.1f мм".format(it) } ?: "—"

/** Ошибки блока по KWP 18: номер VAG (и P-код, где соответствие известно), статус — байтом. */
@Composable
private fun DtcList(address: Int, r: com.ccwatchdog.vag.KwpDtcRead) {
    val c = LocalStatusColors.current
    Text("Ошибки блока %02X".format(address), style = MaterialTheme.typography.titleMedium)
    when (r) {
        is com.ccwatchdog.vag.KwpDtcRead.Ok ->
            if (r.codes.isEmpty()) {
                Text("Ошибок нет", style = MaterialTheme.typography.bodyLarge, color = c.ok)
            } else {
                r.codes.forEach { d ->
                    val desc = d.description
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(d.number, fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.error)
                        Column(Modifier.weight(1f)) {
                            Text(
                                listOfNotNull(d.pCode, desc?.text ?: "описание не найдено").joinToString(" — "),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            desc?.let { Text(it.source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        Text("стат. %02X".format(d.status), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text("Стирание ошибок здесь не делается.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        is com.ccwatchdog.vag.KwpDtcRead.Negative -> Text("Блок отказал: код %02X".format(r.code), color = c.unverified)
        is com.ccwatchdog.vag.KwpDtcRead.Failed -> Text(r.reason, color = c.error)
    }
}

@Composable
private fun BoxValue(title: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontFamily = GaugeFont, style = MaterialTheme.typography.headlineMedium, color = LocalStatusColors.current.live)
    }
}

@Composable
private fun ClutchLine(title: String, k1: String, k2: String, norm: Double?, header: Boolean = false, values: Pair<Double?, Double?> = null to null) {
    val c = LocalStatusColors.current
    @Composable
    fun cell(text: String, v: Double?, m: Modifier) = Text(
        text,
        fontFamily = if (header) null else GaugeFont,
        style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.headlineSmall,
        color = when {
            header -> MaterialTheme.colorScheme.onSurfaceVariant
            v == null || norm == null -> MaterialTheme.colorScheme.onSurfaceVariant
            v > norm -> c.ok
            else -> c.error
        },
        modifier = m,
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1.2f))
        cell(k1, values.first, Modifier.weight(1f))
        cell(k2, values.second, Modifier.weight(1f))
    }
}

@Composable
private fun GroupRow(address: Int, r: GroupRead) {
    val c = LocalStatusColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("%03d".format(r.group), fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.live, modifier = Modifier.width(44.dp))
        when (r) {
            is GroupRead.Ok -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                r.fields.forEachIndexed { i, f ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val label = KwpGroups.LABELS[Triple(address, r.group, i + 1)]
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            (label?.let { "${it.first}: " } ?: "") + KwpGroups.fieldDisplay(address, r.group, i + 1, f) + (label?.second?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Text(f.raw, fontFamily = GaugeFont, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            is GroupRead.Negative -> {
                val hint = if (address == 0x01 && r.group in 128..254 && (r.code == 0x12 || r.code == 0x31)) {
                    " — на MED17 группа ${r.group} обычно в полях 5–8 группы ${r.group - 127}"
                } else ""
                Text(KwpGroups.negativeText(r.code) + hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
            is GroupRead.Failed -> Text(r.reason, style = MaterialTheme.typography.bodyMedium, color = c.error, modifier = Modifier.weight(1f))
        }
    }
}
