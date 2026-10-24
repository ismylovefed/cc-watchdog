package com.ccwatchdog.presentation.screens

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.SessionState
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.BleScanner
import com.ccwatchdog.obd.transport.BondedDevices
import com.ccwatchdog.obd.transport.TransportKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Строка списка устройств: устройство + уровень сигнала (только для найденных BLE). */
data class DeviceItem(val device: AdapterDevice, val rssi: Int? = null, val remembered: Boolean = false)

class ConnectionViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val prefs = app.getSharedPreferences("connection", Context.MODE_PRIVATE)
    private val scanner = BleScanner(app)

    val session: StateFlow<SessionState> = wa.session.state
    val log = wa.exchangeLog.entries

    private val bonded = MutableStateFlow<List<AdapterDevice>>(emptyList())
    private val bleHits = MutableStateFlow<Map<String, DeviceItem>>(emptyMap())
    private val remembered = MutableStateFlow(loadRemembered())
    /** Последний адаптер, к которому подключались, — для кнопки «Подключиться» на главном экране. */
    val rememberedDevice: StateFlow<AdapterDevice?> = remembered

    /** Подключение к запомненному адаптеру одним нажатием. false — адаптер ещё не выбирали. */
    fun connectRemembered(): Boolean {
        val d = remembered.value ?: return false
        stopScan()
        _selected.value = d.address
        wa.session.connect(d)
        return true
    }

    private val _selected = MutableStateFlow(remembered.value?.address)
    val selected: StateFlow<String?> = _selected

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning
    private val _scanError = MutableStateFlow<String?>(null)
    val scanError: StateFlow<String?> = _scanError
    private var scanJob: Job? = null

    /** Запомненный адаптер + сопряжённые (Classic) + найденные BLE, без повторов. */
    val devices: StateFlow<List<DeviceItem>> = combine(bonded, bleHits, remembered) { b, hits, rem ->
        val out = LinkedHashMap<String, DeviceItem>()
        rem?.let { out[it.address] = DeviceItem(it, remembered = true) }
        b.forEach { d -> out[d.address] = out[d.address]?.copy(device = d) ?: DeviceItem(d) }
        hits.values.forEach { h -> out[h.device.address] = out[h.device.address]?.copy(rssi = h.rssi) ?: h }
        out.values.toList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun refreshDevices() {
        bonded.value = BondedDevices.list(getApplication())
    }

    fun scanBle() {
        if (_scanning.value) return
        _scanError.value = null
        bleHits.value = emptyMap()
        scanJob = viewModelScope.launch {
            _scanning.value = true
            wa.exchangeLog.info("BLE-поиск: старт (10 с)")
            withTimeoutOrNull(SCAN_MS) {
                scanner.scan()
                    .catch { _scanError.value = it.message; wa.exchangeLog.error("BLE-поиск: ${it.message}") }
                    .collect { hit ->
                        bleHits.update { it + (hit.device.address to DeviceItem(hit.device, hit.rssi)) }
                    }
            }
            wa.exchangeLog.info("BLE-поиск: найдено ${bleHits.value.size}")
            _scanning.value = false
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        _scanning.value = false
    }

    fun select(item: DeviceItem) {
        _selected.value = item.device.address
        remember(item.device)
    }

    fun connect() {
        stopScan()
        val device = devices.value.firstOrNull { it.device.address == _selected.value }?.device ?: return
        remember(device)
        wa.session.connect(device)
    }

    fun disconnect() = wa.session.disconnect()

    fun clearLog() = wa.exchangeLog.clear()

    /** Имя файла и текст журнала для экспорта. */
    fun exportReport(): Pair<String, String> {
        val s = session.value
        val header = buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — журнал соединения")
            appendLine("Устройство: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Адаптер: ${s.device?.name ?: "—"} ${s.device?.let { ExchangeLog.maskAddress(it.address) } ?: ""}, тип ${s.device?.kind ?: "—"}")
            appendLine("Состояние: ${s.phase}; сокет ${s.socket}; инициализация ${s.init}; ATI ${s.testCommand}; ЭБУ ${s.ecu}")
            appendLine("ID адаптера: ${s.adapterId ?: "—"}; напряжение: ${s.voltage ?: "—"}; протокол: ${s.protocol ?: "—"}")
            append("Последняя ошибка: ${s.lastError ?: "—"}")
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "ccwatchdog-connection-$stamp.txt" to ExchangeLog.format(log.value, header)
    }

    private fun remember(d: AdapterDevice) {
        remembered.value = d
        prefs.edit()
            .putString(KEY_ADDRESS, d.address)
            .putString(KEY_NAME, d.name)
            .putString(KEY_KIND, d.kind.name)
            .apply()
    }

    private fun loadRemembered(): AdapterDevice? {
        val address = prefs.getString(KEY_ADDRESS, null) ?: return null
        val kind = runCatching { TransportKind.valueOf(prefs.getString(KEY_KIND, null) ?: "") }.getOrDefault(TransportKind.UNKNOWN)
        return AdapterDevice(prefs.getString(KEY_NAME, null), address, kind)
    }

    override fun onCleared() {
        scanJob?.cancel()
    }

    private companion object {
        const val KEY_ADDRESS = "last_adapter_address"
        const val KEY_NAME = "last_adapter_name"
        const val KEY_KIND = "last_adapter_kind"
        const val SCAN_MS = 10_000L
    }
}
