package com.ccwatchdog

import android.app.Application
import android.content.Context
import com.ccwatchdog.logging.CrashRecorder
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.PollProfile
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
        liveData.start()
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

    val liveData by lazy {
        val prefs = getSharedPreferences("live", Context.MODE_PRIVATE)
        val selection = prefs.getStringSet("pids", null)?.mapNotNull { it.toIntOrNull(16) }?.toSet() ?: Pids.DEFAULT_SELECTION
        val profile = runCatching { PollProfile.valueOf(prefs.getString("profile", "") ?: "") }.getOrDefault(PollProfile.GENTLE)
        LiveDataEngine(appScope, session, exchangeLog, selection, profile) { pids, p ->
            prefs.edit()
                .putStringSet("pids", pids.map { "%02X".format(it) }.toSet())
                .putString("profile", p.name)
                .apply()
        }
    }
}
