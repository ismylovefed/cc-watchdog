package com.ccwatchdog

import android.app.Application
import android.content.Context
import com.ccwatchdog.can.CanBusMonitor
import com.ccwatchdog.data.DashboardStore
import com.ccwatchdog.data.EventRecorder
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.DtcList
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.DtcReader
import com.ccwatchdog.data.Recorder
import com.ccwatchdog.data.RecordingService
import com.ccwatchdog.data.WatchdogDatabase
import com.ccwatchdog.logging.CrashRecorder
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.PollProfile
import com.ccwatchdog.obd.transport.BleGattTransport
import com.ccwatchdog.obd.transport.BluetoothSppTransport
import com.ccwatchdog.obd.transport.TransportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
        com.ccwatchdog.vag.GroupLiveSource(appScope, liveData, exchangeLog).start()
        com.ccwatchdog.vag.ClusterLiveSource(appScope, liveData, exchangeLog).start()
        com.ccwatchdog.vag.MixedLiveSource(appScope, liveData, exchangeLog).start()
        alerts.start()
        dsgOilCollector.start()
        appScope.launch { liveData.state.collect { peaks.update(it.readings) } }
        appScope.launch { behavior.behavior.collect { com.ccwatchdog.vag.Tp20GroupReader.fastAckDefault = it.fastAck } }
        startBackgroundJobs()
        // Автозапись поездки: раз в секунду смотрим скорость и связь.
        appScope.launch {
            val logic = com.ccwatchdog.data.AutoTripLogic()
            while (true) {
                kotlinx.coroutines.delay(1000)
                val action = logic.step(session.state.value.phase, liveData.state.value.readings, recorder.state.value.active, behavior.behavior.value.autoRecord)
                when (action) {
                    com.ccwatchdog.data.AutoTripLogic.Action.START -> { exchangeLog.info("автозапись: поехали — старт"); recorder.start("Поездка (авто)") }
                    com.ccwatchdog.data.AutoTripLogic.Action.STOP -> { exchangeLog.info("автозапись: стоим 5 мин — стоп"); recorder.stop() }
                    com.ccwatchdog.data.AutoTripLogic.Action.NONE -> Unit
                }
            }
        }
    }

    val behavior by lazy { com.ccwatchdog.data.BehaviorStore(getSharedPreferences("behavior", Context.MODE_PRIVATE)) }
    val theme by lazy { com.ccwatchdog.presentation.theme.ThemeStore(getSharedPreferences("behavior", Context.MODE_PRIVATE)) }

    /** Автоподключение при открытии приложения: к последнему адаптеру, если связи ещё нет. */
    fun autoConnect() {
        if (!behavior.behavior.value.autoConnect) return
        val s = session.state.value
        if (s.phase != com.ccwatchdog.obd.Phase.IDLE && s.phase != com.ccwatchdog.obd.Phase.FAILED) return
        val prefs = getSharedPreferences("connection", Context.MODE_PRIVATE)
        val address = prefs.getString("last_adapter_address", null) ?: return
        val kind = runCatching { TransportKind.valueOf(prefs.getString("last_adapter_kind", null) ?: "") }.getOrDefault(TransportKind.UNKNOWN)
        exchangeLog.info("автоподключение к запомненному адаптеру")
        session.connect(com.ccwatchdog.obd.transport.AdapterDevice(prefs.getString("last_adapter_name", null), address, kind))
    }

    private fun startBackgroundJobs() {
        appScope.launch {
            runCatching { recorder.recoverInterrupted() }
        }
        // При каждом подключении — кто это: VIN и блоки по OBD 09 (только чтение; разрешено 24.10.2026).
        appScope.launch {
            session.state.map { it.phase }.distinctUntilChanged().collect { phase ->
                if (phase == com.ccwatchdog.obd.Phase.READY) {
                    peaks.reset()
                    vehicle.beginSession()
                    kotlinx.coroutines.delay(1500) // дать опросу приборов выйти на обнаружение блоков
                    // Сначала опознание машины (09 02 / 09 04 / 09 0A), затем температуры холодного пуска — строго под её carId.
                    runCatching {
                        liveData.exclusive { proto ->
                            val id = runCatching { com.ccwatchdog.vehicle.VehicleIdReader(proto).read() }
                                .onFailure { exchangeLog.error("идентификация (09 02): ${it.message}") }
                                .getOrNull()
                            val carId = vehicle.apply(id)
                            dsgOil.setActiveCar(carId)
                            runCatching { dsgOilCollector.readStart(proto, System.currentTimeMillis(), carId) }
                                .onFailure { exchangeLog.error("температуры при подключении: ${it.message}") }
                        }
                    }
                }
            }
        }
        appScope.launch {
            vehicle.activeCarId.collect { dsgOil.setActiveCar(it) }
        }
        appScope.launch {
            // Foreground-сервис живёт ровно столько, сколько идёт запись.
            recorder.state.map { it.active }.distinctUntilChanged().collect { active ->
                if (active) RecordingService.start(this@WatchdogApp) else RecordingService.stop(this@WatchdogApp)
            }
        }
    }

    val database by lazy { WatchdogDatabase.create(this) }

    val recorder by lazy { Recorder(appScope, database.telemetry(), liveData, session, carId = { vehicle.activeCarId.value }) }

    val events by lazy {
        EventRecorder(
            scope = appScope,
            dao = database.events(),
            engine = liveData,
            session = session,
            recordingSessionId = { recorder.state.value.sessionId },
            readDtcs = {
                val primary = liveData.state.value.discovery.primaryEcu ?: "7E8"
                liveData.exclusive { DtcReader(it).read(primary) }?.takeIf { !it.disconnected }?.let { r ->
                    r.ecus.joinToString("; ") { e ->
                        val codes = e.lists.entries.mapNotNull { (k, l) ->
                            (l as? DtcList.Codes)?.codes?.takeIf { it.isNotEmpty() }?.joinToString(", ") { "$it (${k.title.lowercase()})" }
                        }
                        "${e.ecu}: " + codes.joinToString(", ").ifEmpty { "кодов нет" }
                    }.ifEmpty { "блоки не ответили" }
                }
            },
        )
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
            // Автопереподключение после обрыва — по тому же переключателю, что и подключение при запуске.
            autoReconnect = { behavior.behavior.value.autoConnect },
        )
    }

    val liveData by lazy {
        val prefs = getSharedPreferences("live", Context.MODE_PRIVATE)
        val profile = runCatching { PollProfile.valueOf(prefs.getString("profile", "") ?: "") }.getOrDefault(PollProfile.GENTLE)
        LiveDataEngine(appScope, session, exchangeLog, profile) { p -> prefs.edit().putString("profile", p.name).apply() }
    }

    /** Пассивное чтение шины CAN через USB Robotell (только приём). */
    val canBus by lazy {
        CanBusMonitor(this, appScope, exchangeLog) { pid, value, at, raw ->
            liveData.external(ReadKey(CanPids.CAN_ECU, pid), value, at, raw)
        }
    }

    val dashboards by lazy { DashboardStore(getSharedPreferences("dashboards", Context.MODE_PRIVATE)) }

    /** Калибровка масла DSG по холодным пускам (владелец 18.11.2026), раздельно по машинам. */
    val dsgOil by lazy {
        com.ccwatchdog.data.DsgOilStore(
            getSharedPreferences("dsg_oil", Context.MODE_PRIVATE),
            exchangeLog,
            isLegacyCar = vehicle::isLegacyCar,
            initialCarId = vehicle.activeCarId.value,
        )
    }
    val dsgOilCollector by lazy { com.ccwatchdog.data.DsgOilCollector(appScope, liveData, dsgOil, exchangeLog) }

    val vehicle by lazy { com.ccwatchdog.data.VehicleStore(getSharedPreferences("vehicle", Context.MODE_PRIVATE)) }

    val coding by lazy { com.ccwatchdog.vag.CodingStore(getSharedPreferences("coding", Context.MODE_PRIVATE)) }

    val refuels by lazy { com.ccwatchdog.data.RefuelStore(getSharedPreferences("fuel", Context.MODE_PRIVATE)) }

    val alertStore by lazy { com.ccwatchdog.data.AlertStore(getSharedPreferences("alerts", Context.MODE_PRIVATE)) }

    /** Мин/макс приборов двигателя (наддув, откаты) — с момента сброса. */
    val peaks by lazy { com.ccwatchdog.data.PeakTracker() }
    val demo by lazy { com.ccwatchdog.data.DemoDrive(appScope, liveData, session) }

    val alerts by lazy {
        val readings = kotlinx.coroutines.flow.MutableStateFlow(liveData.state.value.readings)
        appScope.launch { liveData.state.collect { readings.value = it.readings } }
        com.ccwatchdog.data.AlertMonitor(appScope, readings, alertStore, beep = ::beep)
    }

    /** Сигнал предупреждения: системный тон, громкость потока уведомлений. */
    private fun beep() {
        runCatching {
            val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 100)
            tg.startTone(android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 900)
            appScope.launch { kotlinx.coroutines.delay(1200); tg.release() }
        }
    }
}
