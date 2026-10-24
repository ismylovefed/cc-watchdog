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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.data.VagModuleEntity
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.obd.protocol.DtcDescriptions
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.vag.UdsDtc
import com.ccwatchdog.vag.VagModules
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

/** Раздел «Блоки VAG»: сканирование согласованного списка блоков, только чтение. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VagSection(ready: Boolean, onOpenConnection: () -> Unit, vm: VagViewModel = viewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val modules by vm.modules.collectAsStateWithLifecycle()
    val caps by vm.capabilities.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            Text("Сканирование блоков", style = MaterialTheme.typography.titleLarge)
            Text(
                "Только чтение: идентификация (UDS 22 F187/F189/F197) и ошибки (UDS 19 02). Для не ответивших — попытка VW TP2.0 (KWP 1A 9B). " +
                    "Адреса — из таблицы сообщества, подтверждаются только ответом. На время сканирования опрос приборов приостановлен.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Option("Читать ошибки блоков", ui.readDtc, vm::setReadDtc)
            Option("Пробовать TP2.0 для не ответивших", ui.tp20, vm::setTp20)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = vm::scan, enabled = ready && !ui.scanning, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text(if (ui.scanning) "Сканирование…" else "Сканировать блоки")
                }
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report()
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить отчёт")) }
                            .onFailure {
                                val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                    },
                    enabled = modules.isNotEmpty(),
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить отчёт…") }
                if (!ready) OutlinedButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Подключение") }
            }
            ui.progress?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.live) }
            ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }
        }

        GroupsSection(ready)

        if (modules.isEmpty()) {
            Panel(Modifier.fillMaxWidth()) {
                EmptyState(Icons.Outlined.Memory, "Блоки ещё не сканировались", "В списке: " + VagModules.ALL.joinToString(", ") { it.label })
            }
        } else {
            modules.forEach { ModuleCard(it) }
        }

        if (caps.isNotEmpty()) {
            Panel(Modifier.fillMaxWidth()) {
                Text("Реестр возможностей", style = MaterialTheme.typography.titleLarge)
                caps.forEachIndexed { i, cap ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(cap.target, style = MaterialTheme.typography.bodyLarge)
                            Text(cap.evidence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusChip(capText(cap.status), capColor(cap.status))
                    }
                }
            }
        }
    }
}

@Composable
private fun Option(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onChange(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(value, onChange, colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

private fun capText(s: String) = when (s) {
    SupportStatus.SUPPORTED.name -> "Проверено"
    SupportStatus.UNVERIFIED.name -> "Не подтверждено"
    SupportStatus.UNSUPPORTED.name -> "Не поддерживается"
    else -> "Ошибка"
}

@Composable
private fun capColor(s: String) = LocalStatusColors.current.let {
    when (s) {
        SupportStatus.SUPPORTED.name -> it.ok
        SupportStatus.UNVERIFIED.name -> it.unverified
        SupportStatus.UNSUPPORTED.name -> it.unsupported
        else -> it.error
    }
}

/** Карточка блока: статус, идентификация, ошибки, замечания. */
@Composable
fun ModuleCard(m: VagModuleEntity) {
    val c = LocalStatusColors.current
    val critical = VagModules.ALL.firstOrNull { it.address == m.address }?.critical == true
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("%02X".format(m.address), fontFamily = GaugeFont, style = MaterialTheme.typography.headlineSmall, color = c.live)
            Text(m.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            StatusChip(
                when (m.status) {
                    SupportStatus.SUPPORTED.name -> "Отвечает · ${m.protocol}"
                    SupportStatus.UNVERIFIED.name -> "Не ответил"
                    else -> "Ошибка проверки"
                },
                capColor(m.status),
            )
        }
        if (critical) Text("Критическая система — только чтение.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        m.partNumber?.let { InfoLine("Номер детали", it) }
        m.swVersion?.let { InfoLine("Версия ПО", it) }
        m.systemName?.let { InfoLine("Система", it) }
        m.identification?.let { InfoLine("Идентификация", it) }
        when {
            m.dtcs == null -> Unit
            m.dtcs.isEmpty() -> InfoLine("Ошибки", "нет")
            else -> m.dtcs.split(";").forEach { entry ->
                val code = entry.substringBefore("|")
                val status = entry.substringAfter("|").toIntOrNull() ?: 0
                val desc = DtcDescriptions.describe(code.substringBefore(" "))
                Column(Modifier.padding(vertical = 2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(code, fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.error)
                        Text(
                            desc ?: "описание отсутствует",
                            style = MaterialTheme.typography.bodyMedium,
                            fontStyle = if (desc == null) FontStyle.Italic else FontStyle.Normal,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(UdsDtc(code, 0, status).statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        m.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(
            "Проверено ${fmt.format(Date(m.checkedAt))}" + (m.lastOkAt?.let { " · последний ответ ${fmt.format(Date(it))}" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
