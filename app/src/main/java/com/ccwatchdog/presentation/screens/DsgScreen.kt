package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.vag.GroupRead
import com.ccwatchdog.vag.KwpGroups

/** Коробка: состояние коробки и сцеплений по TP2.0. */
@Composable
fun DsgScreen() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    val ready = session.phase == Phase.READY
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ClutchCard(ready = ready)
        DsgFaultConditionsCard(ready = ready)
        Spacer(Modifier.height(12.dp))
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
