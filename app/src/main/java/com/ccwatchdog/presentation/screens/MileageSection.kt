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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.vag.MileageCheck
import com.ccwatchdog.vag.MileageRef
import com.ccwatchdog.vag.MileageReport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val mileageDate = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

/** Проверка пробега: записи двигателя и коробки против щитка, только чтение. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MileageSection(ready: Boolean, onOpenConnection: () -> Unit, vm: MileageViewModel = viewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current

    Panel(Modifier.fillMaxWidth()) {
        Text("Проверка пробега", style = MaterialTheme.typography.titleLarge)
        Text(
            "Собирает записи пробега из двигателя и коробки и сравнивает со щитком. Зажигание включено, машина стоит. " +
                "Только чтение, приборы на это время на паузе. На незнакомом моторе или коробке поиск может занять несколько минут.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            ui.manual, vm::setManual,
            label = { Text("Пробег на щитке, км") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        when {
            ui.running -> OutlinedButton(onClick = vm::stop, modifier = Modifier.heightIn(min = 56.dp)) { Text("Стоп") }
            ready -> Button(onClick = vm::run, modifier = Modifier.heightIn(min = 56.dp)) { Text("Проверить пробег") }
            else -> OutlinedButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Подключить адаптер") }
        }
        ui.progress?.let { StatusChip(it, c.unverified, pulse = true) }
        ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }
    }

    ui.report?.let { r ->
        MileageResult(r, ui.manualKm) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report() ?: return@OutlinedButton
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить проверку")) }
                            .onFailure { Toast.makeText(context, "Нет приложения для отправки", Toast.LENGTH_LONG).show() }
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить отчёт") }
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report() ?: return@OutlinedButton
                        val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { "Не удалось сохранить: ${it.message}" }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("В «Загрузки»") }
            }
        }
    }
}

@Composable
internal fun MileageResult(r: MileageReport, manual: Int?, actions: @Composable () -> Unit = {}) {
    val c = LocalStatusColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val ref = r.reference(manual)
    Panel(Modifier.fillMaxWidth()) {
        Text("Проверка ${mileageDate.format(Date(r.at))}", style = MaterialTheme.typography.titleLarge)
        if (ref != null) {
            MileageLine("Щиток", ref.source, ref.km, null)
        } else {
            Text("Сравнивать не с чем. Впишите пробег со щитка в поле выше.", style = MaterialTheme.typography.bodyMedium, color = c.unverified)
        }
        // Щиток ответил, но сравниваем с другим источником: показываем рядом — так DID и сверяется.
        r.clusterKm?.takeIf { it != ref?.km }?.let { MileageLine("Ответ щитка", r.clusterSource, it, ref.takeIf { r.clusterKnown }) }
        r.max?.let { m -> MileageLine("Самая большая запись", "%02X · ${m.source}".format(m.address), m.km, ref) }
        for ((address, title) in MileageCheck.BLOCKS) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(title.uppercase(), style = MaterialTheme.typography.labelLarge, color = muted)
            val rows = r.rows(address)
            if (rows.isEmpty()) Text("Записей пробега нет", style = MaterialTheme.typography.bodyMedium, color = muted)
            rows.forEach { MileageLine(null, it.sources, it.km, ref) }
        }
        r.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = c.unverified) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(MileageCheck.HINT, style = MaterialTheme.typography.bodySmall, color = muted)
        actions()
    }
}

@Composable
private fun MileageLine(title: String?, source: String, km: Int, ref: MileageRef?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            title?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            Text(source, style = MaterialTheme.typography.labelMedium, color = muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${MileageCheck.format(km)} км", style = MaterialTheme.typography.titleMedium.copy(fontFamily = GaugeFont))
            ref?.let { Text(MileageCheck.delta(km, it), style = MaterialTheme.typography.labelMedium, color = muted) }
        }
    }
}
