package com.ccwatchdog.presentation.screens

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.SessionState
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.BondedDevices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class ConnectionViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val prefs = app.getSharedPreferences("connection", Context.MODE_PRIVATE)

    val session: StateFlow<SessionState> = wa.session.state
    val log = wa.exchangeLog.entries

    private val _devices = MutableStateFlow<List<AdapterDevice>>(emptyList())
    val devices: StateFlow<List<AdapterDevice>> = _devices

    private val _selected = MutableStateFlow(prefs.getString(KEY_ADDRESS, null))
    val selected: StateFlow<String?> = _selected

    fun refreshDevices() {
        _devices.value = BondedDevices.list(getApplication())
    }

    fun select(address: String) {
        _selected.value = address
        prefs.edit().putString(KEY_ADDRESS, address).apply()
    }

    fun connect() {
        val device = _devices.value.firstOrNull { it.address == _selected.value } ?: return
        wa.session.connect(device)
    }

    fun disconnect() = wa.session.disconnect()

    fun clearLog() = wa.exchangeLog.clear()

    fun exportTo(uri: Uri): Boolean = runCatching {
        val s = session.value
        val header = buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — журнал соединения")
            appendLine("Устройство: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Адаптер: ${s.device?.name ?: "—"} ${s.device?.let { ExchangeLog.maskAddress(it.address) } ?: ""}, тип ${s.device?.kind ?: "—"}")
            appendLine("Состояние: ${s.phase}; сокет ${s.socket}; инициализация ${s.init}; ATI ${s.testCommand}; ЭБУ ${s.ecu}")
            appendLine("ID адаптера: ${s.adapterId ?: "—"}; напряжение: ${s.voltage ?: "—"}; протокол: ${s.protocol ?: "—"}")
            append("Последняя ошибка: ${s.lastError ?: "—"}")
        }
        getApplication<Application>().contentResolver.openOutputStream(uri)?.use {
            it.write(ExchangeLog.format(log.value, header).toByteArray(Charsets.UTF_8))
        } ?: error("нет потока")
    }.isSuccess

    private companion object {
        const val KEY_ADDRESS = "last_adapter_address"
    }
}
