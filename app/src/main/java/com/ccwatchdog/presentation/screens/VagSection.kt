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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import com.ccwatchdog.presentation.theme.Motion
import com.ccwatchdog.presentation.theme.riseIn
import com.ccwatchdog.vag.DtcClearer
import com.ccwatchdog.vag.StoredDtc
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
                "Только чтение: идентификация (UDS 22 F187/F189/F197) и ошибки (UDS 19 02). Для остальных — VW TP2.0: опознание (KWP 1A 9B) и ошибки (KWP 18). Стирание — кнопкой на карточке блока, с подтверждением (кроме подушек). " +
                    "Адреса — из таблицы сообщества, подтверждаются только ответом. На время сканирования опрос приборов приостановлен.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Option("Читать ошибки блоков", ui.readDtc, vm::setReadDtc)
            Option("Пробовать TP2.0 (блоки без UDS)", ui.tp20, vm::setTp20)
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

        AddressSearchPanel(ready && !ui.scanning)

        GroupsSection(ready)

        ProbePanel(ready, ui, vm)

        if (modules.isEmpty()) {
            Panel(Modifier.fillMaxWidth()) {
                EmptyState(Icons.Outlined.Memory, "Блоки ещё не сканировались", "В списке %d блоков PQ46: ".format(VagModules.ALL.size) + VagModules.ALL.joinToString(", ") { "%02X".format(it.address) })
            }
        } else {
            modules.forEachIndexed { i, m ->
                ModuleCard(
                    m,
                    modifier = Modifier.riseIn(i),
                    canClear = ready && !ui.scanning && ui.clearing == null,
                    clearing = ui.clearing == m.address,
                    clearNote = ui.clearNotes[m.address],
                    onClear = { vm.clearDtcs(m.address) },
                )
            }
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

/**
 * Щиток 17 — поиск температуры масла: перебор DID сервисом 22 (только чтение, согласие владельца 07.11.2026).
 * Результат — отчёт с сырыми байтами; масло определяется сверкой с показанием щитка.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProbePanel(ready: Boolean, ui: VagUi, vm: VagViewModel) {
    val context = LocalContext.current
    val c = LocalStatusColors.current
    Panel(Modifier.fillMaxWidth()) {
        Text("Щиток 17: где температура масла", style = MaterialTheme.typography.titleLarge)
        Text(
            "Датчик масла подключён к щитку, ЭБУ двигателя его не отдаёт (PID 5C не поддерживается, группы 134 нет). " +
                "Перебираются DID щитка сервисом UDS 22 — только чтение. Запускать на прогретом двигателе, когда щиток показывает температуру масла: " +
                "в отчёте будут все ответившие DID с байтами, а подсказки — формулы, дающие 20…150 °C. Диапазон 2000–2FFF — около 10 минут.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.material3.OutlinedTextField(
            value = ui.probeRange,
            onValueChange = vm::setProbeRange,
            label = { Text("Диапазон DID (hex)") },
            singleLine = true,
            enabled = !ui.probing,
            modifier = Modifier.widthIn(max = 280.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.probing) {
                OutlinedButton(onClick = vm::stopProbe, modifier = Modifier.heightIn(min = 56.dp)) { Text("Остановить") }
            } else {
                Button(onClick = vm::probeDids, enabled = ready && !ui.scanning, modifier = Modifier.heightIn(min = 56.dp)) { Text("Искать в щитке") }
            }
            OutlinedButton(
                onClick = {
                    val (name, text) = vm.probeReportText() ?: return@OutlinedButton
                    runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить отчёт DID")) }
                        .onFailure {
                            val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                },
                enabled = ui.probeReport != null && !ui.probing,
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text("Отправить отчёт DID…") }
        }
        ui.probeProgress?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.live) }
        ui.probeError?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }
        ui.probeReport?.let { r ->
            val ids = r.hits.take(12).joinToString(", ") { "%04X".format(it.did) } + (if (r.hits.size > 12) "…" else "")
            Text("Опрошено ${r.asked}, ответили ${r.hits.size}" + (if (r.hits.isEmpty()) "" else ": $ids"), style = MaterialTheme.typography.bodyMedium)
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

/**
 * Карточка блока: статус, идентификация, ошибки, замечания; стирание ошибок — кнопкой с подтверждением
 * (кроме подушек, [DtcClearer.EXCLUDED]). [clearNote] — итог последнего стирания.
 */
@Composable
fun ModuleCard(
    m: VagModuleEntity,
    modifier: Modifier = Modifier,
    canClear: Boolean = false,
    clearing: Boolean = false,
    clearNote: String? = null,
    onClear: () -> Unit = {},
) {
    val c = LocalStatusColors.current
    // Опознание важнее подписи адреса: 08.11.2026 «09» ответил как J500 (усилитель руля).
    val actual = com.ccwatchdog.vag.ModuleIdentity.mismatch(m.name, m.identification)
    val critical = VagModules.ALL.firstOrNull { it.address == m.address }?.critical == true || actual?.critical == true
    // Стирание запрещено у подушек — и по адресу (15), и по опознанию (J234; на этой машине подушки — TP2.0 05).
    val clearAllowed = DtcClearer.allowed(m.address) && com.ccwatchdog.vag.ModuleIdentity.component(m.identification)?.code != "J234"
    var confirm by remember { mutableStateOf(false) }
    if (confirm) ClearModuleDialog(m, critical, onDismiss = { confirm = false }, onConfirm = { confirm = false; onClear() })
    Panel(modifier.fillMaxWidth().animateContentSize(tween(Motion.STATE, easing = Motion.Standard))) {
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
        actual?.let {
            Text(
                "По опознанию это не «${m.name}», а ${it.name} (${it.code}): адрес TP2.0 не совпадает с номером блока.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.unverified,
            )
        }
        if (critical) {
            Text(
                if (clearAllowed) "Критическая система — только чтение и стирание ошибок." else "Критическая система — только чтение, стирание ошибок отключено.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        m.partNumber?.let { InfoLine("Номер детали", it) }
        m.swVersion?.let { InfoLine("Версия ПО", it) }
        m.systemName?.let { InfoLine("Система", it) }
        m.identification?.let { InfoLine("Идентификация", it) }
        when {
            m.dtcs == null -> Unit
            m.dtcs.isEmpty() -> InfoLine("Ошибки", "нет")
            else -> m.dtcs.split(";").forEach { entry ->
                val d = StoredDtc.parse(m.address, entry)
                val desc = d.description?.text
                Column(Modifier.padding(vertical = 2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(d.code, fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.error)
                        Text(
                            desc ?: "описание отсутствует",
                            style = MaterialTheme.typography.bodyMedium,
                            fontStyle = if (desc == null) FontStyle.Italic else FontStyle.Normal,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(listOfNotNull(d.statusText, d.description?.source).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        m.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        clearNote?.let { Text("Стирание: $it", style = MaterialTheme.typography.bodyMedium, color = c.live) }
        if (clearAllowed && !m.dtcs.isNullOrEmpty() && m.status == SupportStatus.SUPPORTED.name) {
            OutlinedButton(onClick = { confirm = true }, enabled = canClear && !clearing, modifier = Modifier.heightIn(min = 56.dp)) {
                Text(if (clearing) "Стирание…" else "Стереть ошибки…", color = if (canClear && !clearing) c.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            "Проверено ${fmt.format(Date(m.checkedAt))}" + (m.lastOkAt?.let { " · последний ответ ${fmt.format(Date(it))}" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ClearModuleDialog(m: VagModuleEntity, critical: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var understood by remember { mutableStateOf(false) }
    val c = LocalStatusColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Стереть ошибки блока %02X?".format(m.address)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${m.name}. Команда — только этому блоку (${if (m.protocol == "UDS") DtcClearer.UDS_REQUEST else DtcClearer.KWP_REQUEST}), один раз.")
                Text("• Стирание не устраняет причину: если неисправность есть сейчас, ошибка сразу вернётся.")
                Text("• Стираются коды, их статус и стоп-кадры. Адаптации, кодирование и обучение не затрагиваются.")
                if (m.address == 0x01) Text("• Двигатель: сбросится готовность мониторов OBD до завершения ездовых циклов.")
                if (critical) Text("• Критическая система: если лампа горела, после стирания проверьте, что она погасла.", color = c.error)
                Text("• Зажигание включено, двигатель заглушён — иначе стирание не отправится.")
                Text("• Перед стиранием ошибки читаются заново; «до» и «после» сохраняются в журнале операций (раздел «Ошибки OBD-II»).")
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
