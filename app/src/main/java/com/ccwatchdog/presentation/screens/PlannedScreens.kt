package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import com.ccwatchdog.presentation.theme.pressScale
import com.ccwatchdog.presentation.theme.riseIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ccwatchdog.domain.SupportStatus
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.components.SupportStatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors

private val codingSections = listOf(
    "Свет и наружное освещение",
    "Центральный замок",
    "Комфортное открытие и закрытие окон",
    "Зеркала",
    "Комбинация приборов и предупреждения",
    "Комфорт и прочее",
    "Сервисные функции",
)

/**
 * Кодирование, шаг 1: только чтение и резервные копии — 08 и 17 (UDS 22 0600), 09 центральная электроника
 * (TP2.0 20, 22 0600 — согласие владельца 18.11.2026).
 * Изменение кодирования — отдельным этапом, по каждому изменению с подтверждением владельца.
 */
@Composable
fun CodingScreen() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ccwatchdog.WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    val backups by app.coding.list.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var errors by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<String>>(emptyList()) }
    val c = LocalStatusColors.current
    val fmt = androidx.compose.runtime.remember { java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()) }
    val modules = com.ccwatchdog.vag.VagModules.ALL.filter { it.address in com.ccwatchdog.vag.CodingReader.ALLOWED }
    var bcmPart by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val bcm = com.ccwatchdog.vag.BcmCodingReader.VCDS_ADDRESS
    // Подписи панелей: 08/17 из списка блоков; 09 — центральная электроника по TP2.0 20 (адрес «09» в списке на этой машине — усилитель руля).
    val panels = modules.map { it.address to it.label } + (bcm to "09 Центральная электроника (TP2.0 20)")

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            Text("Кодирование блоков — только чтение", style = MaterialTheme.typography.titleLarge)
            Text(
                "Читается текущее кодирование климата (08), приборной панели (17) и центральной электроники (09) и сохраняется резервной копией с датой. " +
                    "В блоки ничего не записывается. Изменение кодирования — следующим этапом и только с вашим подтверждением каждого изменения.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.material3.Button(
                onClick = {
                    busy = true
                    errors = emptyList()
                    scope.launch {
                        val errs = mutableListOf<String>()
                        app.liveData.exclusive { proto ->
                            modules.forEach { m ->
                                com.ccwatchdog.vag.CodingReader(proto).read(m)
                                    .onSuccess { app.coding.add(com.ccwatchdog.vag.CodingBackup(m.address, System.currentTimeMillis(), it)) }
                                    .onFailure { e -> errs += "${m.label}: ${e.message}" }
                            }
                            com.ccwatchdog.vag.BcmCodingReader(proto, app.exchangeLog).read()
                                .onSuccess { r ->
                                    bcmPart = r.partNumber
                                    if (r.partNumber != null && r.partNumber != com.ccwatchdog.vag.BcmCodingReader.EXPECTED_PART) {
                                        errs += "09: номер детали ${r.partNumber}, а не ${com.ccwatchdog.vag.BcmCodingReader.EXPECTED_PART} — блок другой, копия сохранена, проверьте"
                                    }
                                    app.coding.add(com.ccwatchdog.vag.CodingBackup(bcm, System.currentTimeMillis(), r.bytes))
                                }
                                .onFailure { e -> errs += "09 Центральная электроника: ${e.message}" }
                        } ?: errs.add("нет связи с адаптером")
                        errors = errs
                        busy = false
                    }
                },
                enabled = !busy && session.phase == com.ccwatchdog.obd.Phase.READY,
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text(if (busy) "Чтение…" else "Прочитать кодирование 08, 17 и 09") }
            // Отчёт файлом (владелец 18.11.2026: «фото не понятно будет»): все копии побайтно и побитно.
            val context = androidx.compose.ui.platform.LocalContext.current
            if (backups.isNotEmpty()) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            val (name, text) = codingReport(panels, backups, bcmPart)
                            runCatching { context.startActivity(com.ccwatchdog.logging.ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить кодирование")) }
                                .onFailure { android.widget.Toast.makeText(context, "Нет приложения для отправки", android.widget.Toast.LENGTH_LONG).show() }
                        },
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("Отправить…") }
                    androidx.compose.material3.OutlinedButton(
                        onClick = {
                            val (name, text) = codingReport(panels, backups, bcmPart)
                            val msg = runCatching { "Сохранено: " + com.ccwatchdog.logging.ReportExporter.saveToDownloads(context, name, text) }.getOrElse { "Не удалось сохранить: ${it.message}" }
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) { Text("В «Загрузки»") }
                }
            }
            errors.forEach { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
        }
        BcmDidProbePanel(session.phase == com.ccwatchdog.obd.Phase.READY && !busy)
        panels.forEach { (address, label) ->
            val list = backups.filter { it.address == address }
            Panel(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.titleLarge)
                if (address == bcm) bcmPart?.let { Text("Номер детали: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                val last = list.firstOrNull()
                if (last == null) {
                    Text("Ещё не читалось.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Текущее (${fmt.format(java.util.Date(last.at))}), ${last.bytes.size} байт:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(last.hex, fontFamily = com.ccwatchdog.presentation.theme.GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.live)
                    // Побитно — чтобы сравнить с описаниями в инструкциях (Long Coding Helper в VAG-COM).
                    last.bytes.forEachIndexed { i, b ->
                        Text(
                            "байт %2d: %02X = %s".format(i, b, (7 downTo 0).joinToString(" ") { bit -> if (b and (1 shl bit) != 0) "1" else "0" }),
                            fontFamily = com.ccwatchdog.presentation.theme.GaugeFont,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (list.size > 1) {
                        Text("Резервные копии: ${list.size}", style = MaterialTheme.typography.titleSmall)
                        list.drop(1).take(5).forEach { b ->
                            Text("${fmt.format(java.util.Date(b.at))}: ${b.hex}" + if (b.bytes != last.bytes) " — отличается" else "", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Поиск кодирования датчика дождя: перебор DID центральной электроники (TP2.0 20, 22 — только чтение, согласие 18.11.2026).
 * Пока идёт — не уходить с экрана (перебор привязан к нему).
 */
@Composable
private fun BcmDidProbePanel(ready: Boolean) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ccwatchdog.WatchdogApp
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val c = LocalStatusColors.current
    var range by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf("%04X–%04X".format(com.ccwatchdog.vag.BcmDidProbe.DEFAULT_FROM, com.ccwatchdog.vag.BcmDidProbe.DEFAULT_TO))
    }
    var job by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var progress by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var report by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.ccwatchdog.vag.DidProbeReport?>(null) }
    var error by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    Panel(Modifier.fillMaxWidth()) {
        Text("Поиск кодирования датчика дождя", style = MaterialTheme.typography.titleLarge)
        Text(
            "У центральной электроники (адрес 20) перебираются номера данных (DID) запросом чтения 22 — ищем, где лежит кодирование подблока датчика дождя. " +
                "Ничего не пишется. 256 номеров — около 1–2 минут, не уходите с экрана.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.material3.OutlinedTextField(
            value = range, onValueChange = { range = it }, singleLine = true, enabled = job == null,
            label = { Text("Диапазон DID (hex)") }, modifier = Modifier.fillMaxWidth(),
        )
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (job != null) {
                androidx.compose.material3.OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Стоп") }
            } else {
                androidx.compose.material3.Button(
                    onClick = {
                        val r = com.ccwatchdog.vag.DidProbe.parseRange(range)
                        if (r == null) { error = "диапазон не разобран"; return@Button }
                        error = null
                        report = null
                        job = scope.launch {
                            try {
                                report = app.liveData.exclusive { proto ->
                                    com.ccwatchdog.vag.BcmDidProbe(proto, app.exchangeLog).probe(r.first, r.second) { did, hits ->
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
                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        val name = "ccwatchdog-did-09-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date(rep.startedAt)) + ".txt"
                        val text = com.ccwatchdog.vag.BcmDidProbe.report(rep)
                        runCatching { context.startActivity(com.ccwatchdog.logging.ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить DID")) }
                            .onFailure {
                                val msg = runCatching { "Сохранено: " + com.ccwatchdog.logging.ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                            }
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить отчёт…") }
            }
        }
        progress?.let { com.ccwatchdog.presentation.components.StatusChip(it, c.unverified, pulse = true) }
        error?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
        report?.let { rep ->
            Text(
                "Опрошено ${rep.asked}, ответили ${rep.hits.size}" + if (rep.disconnected) " — связь потеряна, список неполный" else "",
                style = MaterialTheme.typography.bodyMedium,
            )
            rep.hits.take(40).forEach { h ->
                Text("%04X: %s".format(h.did, h.hex), fontFamily = com.ccwatchdog.presentation.theme.GaugeFont, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Текст отчёта о кодировании: по каждому блоку — текущее побайтно и побитно, затем прошлые копии. */
internal fun codingReport(panels: List<Pair<Int, String>>, backups: List<com.ccwatchdog.vag.CodingBackup>, bcmPart: String?): Pair<String, String> {
    val now = System.currentTimeMillis()
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date(now))
    val fmt = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault())
    return "ccwatchdog-coding-$stamp.txt" to buildString {
        appendLine("CC Watchdog ${com.ccwatchdog.BuildConfig.VERSION_NAME} — кодирование блоков (только чтение, 22 0600)")
        appendLine("Время: ${fmt.format(java.util.Date(now))}")
        panels.forEach { (address, label) ->
            val list = backups.filter { it.address == address }
            appendLine()
            appendLine(label)
            if (address == com.ccwatchdog.vag.BcmCodingReader.VCDS_ADDRESS) appendLine("номер детали: ${bcmPart ?: "не читался в этом запуске (ожидается ${com.ccwatchdog.vag.BcmCodingReader.EXPECTED_PART})"}")
            val last = list.firstOrNull()
            if (last == null) {
                appendLine("ещё не читалось")
                return@forEach
            }
            appendLine("текущее (${fmt.format(java.util.Date(last.at))}), ${last.bytes.size} байт:")
            appendLine(last.hex)
            last.bytes.forEachIndexed { i, b ->
                appendLine("байт %2d: %02X = %s".format(i, b, (7 downTo 0).joinToString(" ") { bit -> if (b and (1 shl bit) != 0) "1" else "0" }))
            }
            list.drop(1).forEach { b -> appendLine("копия ${fmt.format(java.util.Date(b.at))}: ${b.hex}" + if (b.bytes != last.bytes) " — отличается" else "") }
        }
        appendLine()
        appendLine("Биты: слева бит 7, справа бит 0.")
    }
}

@Composable
fun SettingsScreen() {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BehaviorPanel()
        AlertSettingsPanel()
        OtherSettings()
    }
}

@Composable
private fun BehaviorPanel() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ccwatchdog.WatchdogApp
    val b by app.behavior.behavior.collectAsStateWithLifecycle()
    Panel(Modifier.fillMaxWidth()) {
        Text("Автоматически", style = MaterialTheme.typography.titleLarge)
        ToggleRow(
            "Подключаться сам",
            "К последнему адаптеру при запуске; если связь оборвалась — снова через 3, 5, 10, 20, затем каждые 30 с",
            b.autoConnect, app.behavior::setAutoConnect,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow(
            "Записывать поездку",
            "Старт — едем быстрее 5 км/ч 10 с; стоп — стоим 5 минут. Ручную запись не останавливает.",
            b.autoRecord, app.behavior::setAutoRecord,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow(
            "Быстрое подтверждение TP2.0 (опыт)",
            "Группы двигателя и коробки обновляются чаще. Если блок не принял подтверждение — само выключится до переподключения.",
            b.fastAck, app.behavior::setFastAck,
        )
    }
}

@Composable
private fun ToggleRow(title: String, hint: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onChange(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(value, onChange, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun OtherSettings() {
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
