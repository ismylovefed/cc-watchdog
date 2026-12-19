package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.OperationLog
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.vag.BcmCodingReader
import com.ccwatchdog.vag.BcmDidProbe
import com.ccwatchdog.vag.BcmVerifiedBits
import com.ccwatchdog.vag.CodingBackup
import com.ccwatchdog.vag.CodingReader
import com.ccwatchdog.vag.DidProbe
import com.ccwatchdog.vag.DidProbeReport
import com.ccwatchdog.vag.RlsCoding
import com.ccwatchdog.vag.VagModules
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val codingDate = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

/**
 * Кодирование блоков (Этап 6):
 *  - чтение и резервные копии 08/17 (UDS 22 0600), 09 (TP2.0 20, 22 0600) и RLS (22 0612);
 *  - пробная/пошаговая запись RLS (0612) и проверенных бит комфорта 3AA937087R (0600) с подтверждением,
 *    бэкапом, проверкой номера детали, перечитыванием, журналом операций и откатом «Вернуть исходное».
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CodingScreen(vm: CodingViewModel = viewModel()) {
    val context = LocalContext.current
    val app = context.applicationContext as WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val backups by vm.backups.collectAsStateWithLifecycle()
    val ops by vm.operations.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current
    val ready = session.phase == Phase.READY

    val modules = remember { VagModules.ALL.filter { it.address in CodingReader.ALLOWED } }
    val bcm = BcmCodingReader.VCDS_ADDRESS
    val panels = remember(modules) { modules.map { it.address to it.label } + (bcm to "09 Центральная электроника (TP2.0 20)") }

    var pending by remember { mutableStateOf<CodingWriteRequest?>(null) }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            Text("Кодирование и резервные копии", style = MaterialTheme.typography.titleLarge)
            Text(
                "Сначала прочитайте текущие значения — они сохранятся в копию с датой для этой машины. " +
                    "Запись разрешена только в подтверждённый BCM 3AA937087R (TP2.0 20, без Security Access), с проверкой до/после и кнопкой отката.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = vm::readAll, enabled = !ui.busy && ready, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text(if (ui.busy) "Обмен с блоком…" else "Прочитать 08, 17 и 09")
                }
                if (backups.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            val (name, text) = codingReport(panels, backups, ui.bcmPart)
                            runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить кодирование")) }
                                .onFailure { Toast.makeText(context, "Нет приложения для отправки", Toast.LENGTH_LONG).show() }
                        },
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("Отправить…") }
                    OutlinedButton(
                        onClick = {
                            val (name, text) = codingReport(panels, backups, ui.bcmPart)
                            val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { "Не удалось сохранить: ${it.message}" }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("В «Загрузки»") }
                }
            }
            ui.message?.let { StatusChip(it, c.ok) }
            if (ui.unknownAfterWrite) {
                StatusChip("Связь оборвалась после записи — перечитайте блок!", c.error)
            }
            ui.errors.forEach { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
        }

        val rlsList = backups.filter { it.address == BcmCodingReader.RLS_STORAGE_ADDRESS }
        val bcmList = backups.filter { it.address == bcm }
        val partOk = ui.bcmPart == null || ui.bcmPart == BcmCodingReader.EXPECTED_PART

        BcmOptionsPanel(
            ready = ready && !ui.busy && partOk,
            current = bcmList.firstOrNull(),
            baseline = bcmList.lastOrNull(),
            partNumber = ui.bcmPart ?: bcmList.firstOrNull()?.partNumber,
            onRequestWrite = { pending = it },
        )

        if (ops.isNotEmpty()) {
            CodingOperationsPanel(ops)
        }

        panels.forEach { (address, label) ->
            val list = backups.filter { it.address == address }
            Panel(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.titleLarge)
                if (address == bcm) {
                    (ui.bcmPart ?: list.firstOrNull()?.partNumber)?.let {
                        Text("Номер детали: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val last = list.firstOrNull()
                if (last == null) {
                    Text("Ещё не читалось.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Текущее (${codingDate.format(Date(last.at))}), ${last.bytes.size} байт:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(last.hex, fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.live)
                    last.bytes.forEachIndexed { i, b ->
                        Text(
                            "байт %2d: %02X = %s".format(i, b, (7 downTo 0).joinToString(" ") { bit -> if (b and (1 shl bit) != 0) "1" else "0" }),
                            fontFamily = GaugeFont,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (list.size > 1) {
                        Text("Резервные копии: ${list.size}", style = MaterialTheme.typography.titleSmall)
                        list.drop(1).take(5).forEach { b ->
                            Text("${codingDate.format(Date(b.at))}: ${b.hex}" + if (b.bytes != last.bytes) " — отличается" else "", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        RlsPanel(
            ready = ready && !ui.busy && partOk,
            canRead = ready && !ui.busy,
            current = rlsList.firstOrNull(),
            baseline = rlsList.lastOrNull(),
            onRead = vm::readRls,
            onRequestWrite = { pending = it },
        )

        BcmDidProbePanel(ready && !ui.busy)
        Spacer(Modifier.height(12.dp))
    }

    pending?.let { req ->
        WriteConfirmDialog(
            req = req,
            onDismiss = { pending = null },
            onConfirm = {
                pending = null
                vm.write(req)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RlsPanel(
    ready: Boolean,
    canRead: Boolean,
    current: CodingBackup?,
    baseline: CodingBackup?,
    onRead: () -> Unit,
    onRequestWrite: (CodingWriteRequest) -> Unit,
) {
    val c = LocalStatusColors.current
    val bytes = current?.bytes
    val rainNow = bytes?.let { RlsCoding.rainByte(it) }
    var targetRain by remember(bytes) { mutableIntStateOf(rainNow ?: 0xDD) }
    var expanded by remember(bytes != null) { mutableStateOf(bytes != null) }

    Panel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Датчик дождя и света (RLS · DID 0612)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            StatusChip(if (bytes != null) "Не сверено" else "Блок не отдаёт", if (bytes != null) c.unverified else c.unsupported)
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded) {
            Text(
                "BCM 3AA937087R на этой машине не отдаёт DID 0612 (7F 22 31, в том числе после сессии 10 03). " +
                    "Без чтения текущего значения запись заблокирована; чувствительность в движении регулируется кольцом на рычаге дворников.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (bytes == null) {
                OutlinedButton(onClick = onRead, enabled = canRead, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text("Проверить 0612 вручную")
                }
            } else {
            Text(bytes.joinToString(" ") { "%02X".format(it) }, fontFamily = GaugeFont, style = MaterialTheme.typography.headlineSmall, color = c.live)
            Text(RlsCoding.describe(bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (rainNow != null) {
                Text(
                    "Пробный 3-й байт: %02X (%d)".format(targetRain, targetRain) + if (targetRain != rainNow) "  (сейчас %02X)".format(rainNow) else "  (текущее)",
                    style = MaterialTheme.typography.titleMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-20, -10, 10, 20).forEach { delta ->
                        OutlinedButton(
                            onClick = { targetRain = (targetRain + delta).coerceIn(0, 255) },
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) { Text(if (delta > 0) "+$delta" else "$delta") }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = {
                            onRequestWrite(
                                CodingWriteRequest(
                                    did = RlsCoding.DID,
                                    title = "Пробная запись того же значения RLS",
                                    description = "Запишет ровно то, что уже лежит в блоке (${current.hex}), чтобы проверить, принимает ли BCM 3AA937087R команду 10 03 + 2E без кода доступа.",
                                    before = bytes,
                                    target = bytes,
                                ),
                            )
                        },
                        enabled = ready,
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("Пробная запись того же значения") }

                    val nextBytes = RlsCoding.withRainByte(bytes, targetRain)
                    Button(
                        onClick = {
                            if (nextBytes != null) {
                                onRequestWrite(
                                    CodingWriteRequest(
                                        did = RlsCoding.DID,
                                        title = "Изменение байта дождя RLS",
                                        description = "Байты 0 и 1 (02 28) не меняются. Меняется только 3-й байт: %02X (%d) → %02X (%d).".format(rainNow, rainNow, targetRain, targetRain),
                                        before = bytes,
                                        target = nextBytes,
                                    ),
                                )
                            }
                        },
                        enabled = ready && nextBytes != null && targetRain != rainNow,
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("Записать %02X".format(targetRain)) }

                    if (baseline != null && baseline.bytes != bytes) {
                        OutlinedButton(
                            onClick = {
                                onRequestWrite(
                                    CodingWriteRequest(
                                        did = RlsCoding.DID,
                                        title = "Откат RLS к исходной копии",
                                        description = "Вернёт значение первой резервной копии: ${baseline.hex}.",
                                        before = bytes,
                                        target = baseline.bytes,
                                        isRollback = true,
                                    ),
                                )
                            },
                            enabled = ready,
                            modifier = Modifier.heightIn(min = 56.dp),
                        ) { Text("Вернуть ${baseline.hex}") }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun BcmOptionsPanel(
    ready: Boolean,
    current: CodingBackup?,
    baseline: CodingBackup?,
    partNumber: String?,
    onRequestWrite: (CodingWriteRequest) -> Unit,
) {
    val c = LocalStatusColors.current
    val bytes = current?.bytes
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Опции BCM 3AA937087R (DID 0600)", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            StatusChip(if (bytes != null) "Сверено 18.11" else "Не читалось", if (bytes != null) c.ok else c.unverified)
        }
        Text(
            "Только биты, подтверждённые по оснащению этой машины 18.11.2026 (байт 16 исключён — раскладка у R отличается)." +
                (partNumber?.let { " Блок: $it." } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (bytes == null) {
            Text("Нажмите «Прочитать 08, 17 и 09» выше.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            BcmVerifiedBits.ALL.forEachIndexed { i, opt ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val on = opt.isSet(bytes)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(opt.title, style = MaterialTheme.typography.bodyLarge)
                        Text(opt.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (opt.editable && on != null) {
                        Switch(
                            checked = on,
                            enabled = ready,
                            onCheckedChange = { enable ->
                                opt.toggled(bytes, enable)?.let { target ->
                                    onRequestWrite(
                                        CodingWriteRequest(
                                            did = 0x0600,
                                            title = "${opt.title}: ${if (enable) "включить" else "выключить"}",
                                            description = "Байт ${opt.byteIndex}, бит ${opt.bit}: ${if (on) "1" else "0"} → ${if (enable) "1" else "0"}.",
                                            before = bytes,
                                            target = target,
                                        ),
                                    )
                                }
                            },
                            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                        )
                    } else {
                        StatusChip(
                            when (on) {
                                true -> "Вкл."
                                false -> "Выкл."
                                null -> "—"
                            },
                            if (on == true) c.ok else c.unsupported,
                        )
                    }
                }
            }
            if (baseline != null && baseline.bytes != bytes) {
                OutlinedButton(
                    onClick = {
                        onRequestWrite(
                            CodingWriteRequest(
                                did = 0x0600,
                                title = "Откат BCM 0600 к исходной копии",
                                description = "Вернёт все 30 байт первой сохранённой копии (${codingDate.format(Date(baseline.at))}).",
                                before = bytes,
                                target = baseline.bytes,
                                isRollback = true,
                            ),
                        )
                    },
                    enabled = ready,
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Вернуть исходное кодирование 0600") }
            }
        }
    }
}

@Composable
private fun CodingOperationsPanel(ops: List<OperationLog>) {
    val c = LocalStatusColors.current
    Panel(Modifier.fillMaxWidth()) {
        Text("Журнал записи кодирования", style = MaterialTheme.typography.titleLarge)
        ops.take(10).forEachIndexed { i, op ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${codingDate.format(Date(op.timestamp))} · ${op.operation}", style = MaterialTheme.typography.titleSmall)
                Text("До: ${op.before ?: "—"} → После: ${op.after ?: "—"}", fontFamily = GaugeFont, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(op.result, style = MaterialTheme.typography.bodySmall, color = if (op.error == null) c.ok else c.error)
            }
        }
    }
}

@Composable
private fun WriteConfirmDialog(req: CodingWriteRequest, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val c = LocalStatusColors.current
    var understood by remember { mutableStateOf(false) }
    val beforeHex = req.before.joinToString(" ") { "%02X".format(it) }
    val targetHex = req.target.joinToString(" ") { "%02X".format(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(if (req.isRollback) "Вернуть исходное значение?" else "Подтвердите запись в BCM") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(req.title, style = MaterialTheme.typography.titleMedium)
                Text(req.description, style = MaterialTheme.typography.bodyMedium)
                Text("DID %04X · До: $beforeHex".format(req.did), fontFamily = GaugeFont, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Цель: $targetHex", fontFamily = GaugeFont, style = MaterialTheme.typography.bodySmall, color = c.live)
                Row(
                    Modifier.fillMaxWidth().clickable { understood = !understood }.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(understood, { understood = it }, colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary))
                    Text("Понимаю: изменения пишутся в блок машины; при отказе/проблеме верну копию", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = understood, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Записать", color = c.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отмена") } },
    )
}

/**
 * Поиск DID центральной электроники (TP2.0 20, 22 — только чтение, согласие 18.11.2026).
 * Свёрнут по умолчанию (RLS уже найден на 0612), раскрывается нажатием.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BcmDidProbePanel(ready: Boolean) {
    val context = LocalContext.current
    val app = context.applicationContext as WatchdogApp
    val scope = rememberCoroutineScope()
    val c = LocalStatusColors.current
    var expanded by remember { mutableStateOf(false) }
    var range by remember { mutableStateOf("%04X–%04X".format(BcmDidProbe.DEFAULT_FROM, BcmDidProbe.DEFAULT_TO)) }
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<DidProbeReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Panel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Поиск DID (исследование 0600–06FF)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded) {
            Text(
                "У центральной электроники (адрес 20) перебираются номера данных (DID) запросом чтения 22. Ничего не пишется. 256 номеров — около 1–2 минут.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = range, onValueChange = { range = it }, singleLine = true, enabled = job == null,
                label = { Text("Диапазон DID (hex)") }, modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (job != null) {
                    OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Стоп") }
                } else {
                    Button(
                        onClick = {
                            val r = DidProbe.parseRange(range)
                            if (r == null) { error = "диапазон не разобран"; return@Button }
                            error = null
                            report = null
                            job = scope.launch {
                                try {
                                    report = app.liveData.exclusive { proto ->
                                        BcmDidProbe(proto, app.exchangeLog).probe(r.first, r.second) { did, hits ->
                                            progress = "DID %04X · найдено %d".format(did, hits)
                                        }
                                    }
                                    if (report == null) error = "нет связи с адаптером"
                                } finally {
                                    progress = null
                                    job = null
                                }
                            }
                        },
                        enabled = ready,
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("Искать") }
                }
                report?.let { rep ->
                    OutlinedButton(
                        onClick = {
                            val name = "ccwatchdog-did-09-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(rep.startedAt)) + ".txt"
                            val text = BcmDidProbe.report(rep)
                            runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить DID")) }
                                .onFailure {
                                    val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                        },
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("Отправить отчёт…") }
                }
            }
            progress?.let { StatusChip(it, c.unverified, pulse = true) }
            error?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
            report?.let { rep ->
                Text(
                    "Опрошено ${rep.asked}, ответили ${rep.hits.size}" + if (rep.disconnected) " — связь потеряна, список неполный" else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                rep.hits.take(40).forEach { h ->
                    Text("%04X: %s".format(h.did, h.hex), fontFamily = GaugeFont, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Текст отчёта о кодировании: по каждому блоку — текущее побайтно и побитно, затем прошлые копии. */
internal fun codingReport(panels: List<Pair<Int, String>>, backups: List<CodingBackup>, bcmPart: String?): Pair<String, String> {
    val now = System.currentTimeMillis()
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
    val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
    return "ccwatchdog-coding-$stamp.txt" to buildString {
        appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — кодирование блоков (22 0600 / 0612)")
        appendLine("Время: ${fmt.format(Date(now))}")
        val hasRls = backups.any { it.address == BcmCodingReader.RLS_STORAGE_ADDRESS }
        val allPanels = if (hasRls) panels + (BcmCodingReader.RLS_STORAGE_ADDRESS to "09 Подблок RLS (DID 0612)") else panels
        allPanels.forEach { (address, label) ->
            val list = backups.filter { it.address == address }
            appendLine()
            appendLine(label)
            if (address == BcmCodingReader.VCDS_ADDRESS) appendLine("номер детали: ${bcmPart ?: list.firstOrNull()?.partNumber ?: "не читался"}")
            val last = list.firstOrNull()
            if (last == null) {
                appendLine("ещё не читалось")
                return@forEach
            }
            appendLine("текущее (${fmt.format(Date(last.at))}), ${last.bytes.size} байт:")
            appendLine(last.hex)
            last.bytes.forEachIndexed { i, b ->
                appendLine("байт %2d: %02X = %s".format(i, b, (7 downTo 0).joinToString(" ") { bit -> if (b and (1 shl bit) != 0) "1" else "0" }))
            }
            list.drop(1).forEach { b -> appendLine("копия ${fmt.format(Date(b.at))}: ${b.hex}" + if (b.bytes != last.bytes) " — отличается" else "") }
        }
        appendLine()
        appendLine("Биты: слева бит 7, справа бит 0.")
    }
}
