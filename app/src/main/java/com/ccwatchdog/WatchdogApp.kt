package com.ccwatchdog

import android.app.Application
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.transport.BluetoothSppTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Простой контейнер зависимостей: сеанс связи живёт дольше Activity. */
class WatchdogApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val exchangeLog = ExchangeLog()
    val session by lazy {
        AdapterSession(
            scope = appScope,
            transportFactory = { BluetoothSppTransport(this) { exchangeLog.info(it) } },
            log = exchangeLog,
        )
    }
}
