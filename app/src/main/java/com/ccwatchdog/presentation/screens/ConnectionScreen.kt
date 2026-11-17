package com.ccwatchdog.presentation.screens

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.logging.ReportExporter
import androidx.compose.material3.AlertDialog
import com.ccwatchdog.logging.LogEntry
import com.ccwatchdog.logging.LogKind
import com.ccwatchdog.obd.Check
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.SessionState
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.BluetoothPermissions
import com.ccwatchdog.obd.transport.BondedDevices
import com.ccwatchdog.obd.transport.TransportKind
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class BtSnapshot(val hasAdapter: Boolean, val enabled: Boolean, val permissionsGranted: Boolean)

private fun readSnapshot(context: Context): BtSnapshot {
    val granted = BluetoothPermissions.required(Build.VERSION.SDK_INT).all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    // isEnabled не требует BLUETOOTH_CONNECT; на API ≤ 30 нужен BLUETOOTH, он выдаётся при установке.
    val enabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
    return BtSnapshot(adapter != null, enabled, granted)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ConnectionScreen() {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("OBD-адаптер (Bluetooth)", "Шина CAN (USB)").forEachIndexed { i, t ->
                SegmentedButton(
                    selected = tab == i,
                    onClick = { tab = i },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text(t) }
            }
        }
        if (tab == 0) ObdConnectionSection() else CanBusSection()
    }
}

@Composable
private fun ObdConnectionSection(vm: ConnectionViewModel = viewModel()) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    val snap = remember(refresh) { readSnapshot(context) }
    LaunchedEffect(refresh) { vm.refreshDevices() }

    val session by vm.session.collectAsStateWithLifecycle()
    val devices by vm.devices.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val scanError by vm.scanError.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    var exportOpen by remember { mutableStateOf(false) }
    if (exportOpen) {
        ExportDialog(
            onDismiss = { exportOpen = false },
            onSave = {
                exportOpen = false
                val (name, text) = vm.exportReport()
                val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }
                    .getOrElse { "Не удалось сохранить: ${it.message}" }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            },
            onShare = {
                exportOpen = false
                val (name, text) = vm.exportReport()
                runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text)) }
                    .onFailure { Toast.makeText(context, "Нет приложения для отправки: ${it.message}", Toast.LENGTH_LONG).show() }
            },
        )
    }
    val openBtSettings = {
        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            .onFailure { Toast.makeText(context, "Настройки Bluetooth недоступны", Toast.LENGTH_SHORT).show() }
        Unit
    }

    val adapterPanel: @Composable (Modifier) -> Unit = { m ->
        AdapterPanel(
            snap = snap,
            session = session,
            devices = devices,
            selected = selected,
            scanning = scanning,
            scanError = scanError,
            onScan = { if (scanning) vm.stopScan() else vm.scanBle() },
            onSelect = vm::select,
            onConnect = vm::connect,
            onDisconnect = vm::disconnect,
            onGrant = { permissionLauncher.launch(BluetoothPermissions.required(Build.VERSION.SDK_INT).toTypedArray()) },
            onBtSettings = openBtSettings,
            modifier = m,
        )
    }
    val checklist: @Composable (Modifier) -> Unit = { m -> Checklist(snap, session, devices.firstOrNull { it.device.address == selected }?.device, m) }
    val logPanel: @Composable (Modifier) -> Unit = { m ->
        LogPanel(
            entries = log,
            onExport = { exportOpen = true },
            onClear = vm::clearLog,
            modifier = m,
        )
    }

    BoxWithConstraints {
        if (maxWidth >= 840.dp) {
            Row(Modifier.fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    adapterPanel(Modifier.fillMaxWidth())
                    checklist(Modifier.fillMaxWidth())
                }
                logPanel(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                adapterPanel(Modifier.fillMaxWidth())
                checklist(Modifier.fillMaxWidth())
                logPanel(Modifier.fillMaxWidth().height(420.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdapterPanel(
    snap: BtSnapshot,
    session: SessionState,
    devices: List<DeviceItem>,
    selected: String?,
    scanning: Boolean,
    scanError: String?,
    onScan: () -> Unit,
    onSelect: (DeviceItem) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onGrant: () -> Unit,
    onBtSettings: () -> Unit,
    modifier: Modifier,
) {
    Panel(modifier) {
        Text("Адаптер", style = MaterialTheme.typography.titleLarge)
        when {
            !snap.permissionsGranted -> {
                Hint("Чтобы найти адаптер, выдайте разрешения Bluetooth.")
                Button(onClick = onGrant, modifier = Modifier.heightIn(min = 56.dp)) { Text("Выдать разрешения") }
            }
            !snap.enabled -> {
                Hint("Bluetooth выключен.")
                OutlinedButton(onClick = onBtSettings, modifier = Modifier.heightIn(min = 56.dp)) { Text("Настройки Bluetooth") }
            }
            else -> {
                val busy = session.phase == Phase.CONNECTING || session.phase == Phase.INITIALIZING
                val active = busy || session.isLinkUp
                val sorted = devices
                    .sortedWith(
                        compareByDescending<DeviceItem> { it.remembered }
                            .thenByDescending { BondedDevices.looksLikeObd(it.device.name) }
                            .thenByDescending { it.device.name != null }
                            .thenByDescending { it.rssi ?: Int.MIN_VALUE },
                    )
                    .take(MAX_ROWS)
                if (sorted.isEmpty()) {
                    EmptyState(
                        Icons.Outlined.BluetoothSearching,
                        "Адаптер не найден",
                        "VIECAR работает по BLE и не появляется в системном списке сопряжённых. Нажмите «Найти BLE-адаптер».",
                    )
                } else {
                    Column {
                        sorted.forEachIndexed { i, d ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DeviceRow(d, d.device.address == selected, enabled = !active) { onSelect(d) }
                        }
                    }
                }
                if (scanError != null) Text(scanError, style = MaterialTheme.typography.bodyMedium, color = LocalStatusColors.current.error)
                if (scanning) Hint("Поиск BLE… Android 11 и ниже: должна быть включена геолокация.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!active) {
                        Button(onClick = onConnect, enabled = selected != null && devices.any { it.device.address == selected }, modifier = Modifier.heightIn(min = 56.dp)) {
                            Text(if (session.phase == Phase.FAILED) "Подключить снова" else "Подключить")
                        }
                        OutlinedButton(onClick = onScan, modifier = Modifier.heightIn(min = 56.dp)) {
                            Text(if (scanning) "Остановить поиск" else "Найти BLE-адаптер")
                        }
                    } else {
                        Button(onClick = onDisconnect, modifier = Modifier.heightIn(min = 56.dp)) { Text("Отключить") }
                        if (!busy) {
                            OutlinedButton(onClick = onConnect, modifier = Modifier.heightIn(min = 56.dp)) { Text("Переподключить") }
                        }
                    }
                }
            }
        }
    }
}

private const val MAX_ROWS = 15

@Composable
private fun DeviceRow(item: DeviceItem, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val d = item.device
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary),
        )
        Column(Modifier.weight(1f)) {
            Text(d.name ?: "Без имени", style = MaterialTheme.typography.bodyLarge)
            val extra = listOfNotNull(
                ExchangeLog.maskAddress(d.address),
                item.rssi?.let { "$it дБм" },
                if (item.remembered) "запомнен" else null,
            ).joinToString(" · ")
            Text(extra, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusChip(kindLabel(d.kind), LocalStatusColors.current.unverified)
    }
}

private fun kindLabel(k: TransportKind) = when (k) {
    TransportKind.CLASSIC_SPP -> "Classic"
    TransportKind.BLE -> "BLE"
    TransportKind.DUAL -> "Classic + BLE"
    TransportKind.UNKNOWN -> "тип неизвестен"
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private data class Row3(val title: String, val value: String, val color: Color)

@Composable
private fun Checklist(snap: BtSnapshot, s: SessionState, selectedDevice: AdapterDevice?, modifier: Modifier) {
    val c = LocalStatusColors.current
    fun bool(ok: Boolean, yes: String, no: String) = if (ok) yes to c.ok else no to c.error
    fun check(v: Check, okText: String = "да") = when (v) {
        Check.NOT_RUN -> "не выполнялось" to c.unsupported
        Check.RUNNING -> "выполняется…" to c.unverified
        Check.OK -> okText to c.ok
        Check.FAIL -> "нет" to c.error
    }
    val device = s.device ?: selectedDevice
    val rows = buildList {
        bool(snap.hasAdapter, "есть", "не найден").let { add(Row3("Bluetooth-модуль", it.first, it.second)) }
        bool(snap.enabled, "да", "нет").let { add(Row3("Bluetooth включён", it.first, it.second)) }
        bool(snap.permissionsGranted, "выданы", "не выданы").let { add(Row3("Разрешения", it.first, it.second)) }
        add(Row3("Устройство", device?.name ?: "не выбрано", if (device != null) c.ok else c.unsupported))
        add(Row3("Транспорт и адрес", device?.let { "${kindLabel(it.kind)} · ${ExchangeLog.maskAddress(it.address)}" } ?: "не определены", c.unverified))
        check(s.socket, "открыт").let { add(Row3("Соединение (сокет)", it.first, it.second)) }
        check(s.init, s.adapterId ?: "да").let { add(Row3("Инициализация адаптера", it.first, it.second)) }
        check(s.testCommand, "ответ получен").let { add(Row3("Тест-команда ATI", it.first, it.second)) }
        check(s.protocolCheck, s.protocol ?: "да").let { add(Row3("Протокол автомобиля", it.first, it.second)) }
        check(s.ecu, "отвечает").let { add(Row3("Ответ ЭБУ (0100)", it.first, it.second)) }
        add(Row3("Напряжение (ATRV)", s.voltage ?: "—", if (s.voltage != null) c.unverified else c.unsupported))
    }
    Panel(modifier) {
        Text("Проверка связи", style = MaterialTheme.typography.titleLarge)
        rows.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(r.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(0.45f))
                Box(Modifier.weight(0.55f), contentAlignment = Alignment.CenterEnd) { StatusChip(r.value, r.color) }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("Последняя ошибка", style = MaterialTheme.typography.bodyLarge)
        if (s.lastError == null) {
            Hint("нет")
        } else {
            val t = s.lastErrorAtMillis?.let { SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(it)) } ?: ""
            Text("$t  ${s.lastError}", style = MaterialTheme.typography.bodyMedium, color = c.error)
        }
        if (s.phase == Phase.NO_ECU) {
            Hint("Адаптер отвечает, но ЭБУ — нет. Проверьте, что зажигание включено. Отсутствие ответа не означает неисправность.")
        }
    }
}

@Composable
fun PhaseChip(phase: Phase, compact: Boolean = false, reconnecting: Boolean = false) {
    val c = LocalStatusColors.current
    val (text, color) = when (phase) {
        Phase.IDLE -> (if (compact) "Нет связи" else "Адаптер не подключён") to MaterialTheme.colorScheme.outline
        Phase.CONNECTING -> (if (reconnecting) "Переподключение…" else "Подключение…") to c.unverified
        Phase.INITIALIZING -> "Инициализация…" to c.unverified
        Phase.READY -> (if (compact) "ЭБУ на связи" else "Адаптер и ЭБУ на связи") to c.ok
        Phase.NO_ECU -> (if (compact) "Нет ответа ЭБУ" else "Адаптер на связи, ЭБУ молчит") to c.live
        Phase.FAILED -> (if (compact) "Ошибка связи" else "Ошибка подключения") to c.error
    }
    StatusChip(text, color, pulse = phase == Phase.CONNECTING || phase == Phase.INITIALIZING)
}

@Composable
private fun LogPanel(entries: List<LogEntry>, onExport: () -> Unit, onClear: () -> Unit, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size) { if (entries.isNotEmpty()) listState.scrollToItem(entries.lastIndex) }
    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Журнал обмена", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onClear, enabled = entries.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Очистить") }
            TextButton(onClick = onExport, enabled = entries.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) { Text("Экспорт") }
        }
        if (entries.isEmpty()) {
            EmptyState(Icons.Outlined.Terminal, "Журнал пуст", "Здесь будут команды, ответы адаптера и ошибки соединения.")
        } else {
            val c = LocalStatusColors.current
            val fmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(entries) { e ->
                    val color = when (e.kind) {
                        LogKind.TX -> c.live
                        LogKind.RX -> MaterialTheme.colorScheme.onSurface
                        LogKind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                        LogKind.ERROR -> c.error
                    }
                    Text(
                        "${fmt.format(Date(e.atMillis))} ${e.kind.name.padEnd(5)} ${e.text}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = color,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportDialog(onDismiss: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Экспорт журнала") },
        text = { Text("MAC-адрес адаптера в файле частично скрыт.", style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = onShare, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отправить…") }
        },
        dismissButton = {
            TextButton(onClick = onSave, modifier = Modifier.heightIn(min = 48.dp)) { Text("В «Загрузки»") }
        },
    )
}
