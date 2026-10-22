package com.ccwatchdog

import android.app.Application
import com.ccwatchdog.logging.CrashRecorder
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.transport.BleGattTransport
import com.ccwatchdog.obd.transport.BluetoothSppTransport
import com.ccwatchdog.obd.transport.TransportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Простой контейнер зависимостей: сеанс связи живёт дольше Activity. */
class WatchdogApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val exchangeLog = ExchangeLog()

    override fun onCreate() {
        super.onCreate()
        val crashes = CrashRecorder(File(filesDir, "last_crash.txt"))
        crashes.takeLast()?.let { exchangeLog.error("предыдущий сбой приложения:\n$it") }
        crashes.install()
    }
    val session by lazy {
        AdapterSession(
            scope = appScope,
            // BLE-only (как VIECAR) — GATT; Classic/Dual/неизвестный — SPP.
            transportFactory = { d ->
                if (d.kind == TransportKind.BLE) BleGattTransport(this) { exchangeLog.info(it) }
                else BluetoothSppTransport(this) { exchangeLog.info(it) }
            },
            log = exchangeLog,
        )
    }
}
