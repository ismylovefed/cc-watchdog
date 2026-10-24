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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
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
            "Как в VAG-COM: блок считает значения сам и отдаёт по запросу. Только чтение, приборы на это время на паузе.",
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
                ) { Text("Остановить") }
            } else {
                Button(onClick = vm::read, enabled = ready, modifier = Modifier.heightIn(min = 56.dp)) { Text("Прочитать") }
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
        ui.progress?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.live) }
        ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }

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
            GroupRow(r)
        }
    }
}

@Composable
private fun GroupRow(r: GroupRead) {
    val c = LocalStatusColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("%03d".format(r.group), fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.live, modifier = Modifier.width(44.dp))
        when (r) {
            is GroupRead.Ok -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                r.fields.forEachIndexed { i, f ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(f.display, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(f.raw, fontFamily = GaugeFont, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            is GroupRead.Negative -> Text(KwpGroups.negativeText(r.code), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            is GroupRead.Failed -> Text(r.reason, style = MaterialTheme.typography.bodyMedium, color = c.error, modifier = Modifier.weight(1f))
        }
    }
}
