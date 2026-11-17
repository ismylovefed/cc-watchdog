package com.ccwatchdog.data

import android.content.SharedPreferences
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.Mode01Parser
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import com.ccwatchdog.vag.DsgOilCalibration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Точки калибровки масла DSG (холодные пуски) — хранит и ставит [DsgOilCalibration.current]. Первая точка — [DsgOilCalibration.SEED]. */
class DsgOilStore(private val prefs: SharedPreferences, private val log: ExchangeLog) {
    private val _points = MutableStateFlow(DsgOilCalibration.fromJson(prefs.getString(KEY, null)) ?: listOf(DsgOilCalibration.SEED))
    val points: StateFlow<List<DsgOilCalibration.Point>> = _points

    init { DsgOilCalibration.current = DsgOilCalibration.fit(_points.value) }

    /** false — эта стоянка уже учтена. */
    fun add(p: DsgOilCalibration.Point): Boolean {
        if (!DsgOilCalibration.accepts(_points.value, p)) return false
        val list = (_points.value + p).sortedBy { it.at }.takeLast(MAX)
        _points.value = list
        prefs.edit().putString(KEY, DsgOilCalibration.toJson(list)).apply()
        DsgOilCalibration.current = DsgOilCalibration.fit(list).also {
            log.info("масло DSG: точка холодного пуска R=${p.raw} ↔ %.1f °C (${p.source}); ${it.text}".format(p.refC))
        }
        return true
    }

    private companion object {
        const val KEY = "points"
        const val MAX = 60
    }
}

/**
 * Живой сбор точек: при каждом подключении — ОЖ и впуск по OBD (01 05, 01 0F; только чтение), затем первое
 * показание масла DSG 11.1 в течение [WINDOW_MS] — если машина простояла ([DsgOilCalibration.coldPoint]) — точка.
 */
class DsgOilCollector(private val scope: CoroutineScope, private val engine: LiveDataEngine, private val store: DsgOilStore) {
    private data class Start(val at: Long, val coolant: Double?, val intake: Double?)

    @Volatile private var start: Start? = null
    private val oilKey = ReadKey(TpPids.GEARBOX, TpPids.pid(11, 1))

    /** Вызывать сразу после подключения (внутри [LiveDataEngine.exclusive]). */
    suspend fun readStart(proto: AdapterProtocol, now: Long) {
        proto.send("ATH1", 2000, 1)
        start = Start(now, obd(proto, 0x05), obd(proto, 0x0F))
    }

    fun start() {
        scope.launch {
            var lastAt = 0L
            engine.state.collect { st ->
                val s = start ?: return@collect
                val r = st.readings[oilKey] ?: return@collect
                val at = r.valueAtMillis ?: return@collect
                if (at == lastAt) return@collect
                lastAt = at
                if (at - s.at !in 0..WINDOW_MS) return@collect
                start = null // одна попытка на подключение
                val outside = st.readings[ReadKey(CanPids.CAN_ECU, CanPids.OUTSIDE)]?.takeIf { it.isFresh(at) }?.value
                DsgOilCalibration.coldPoint(DsgOilCalibration.rawFromText(r.raw), s.coolant, s.intake, outside, at, "холодный пуск, приборы")
                    ?.let(store::add)
            }
        }
    }

    private suspend fun obd(proto: AdapterProtocol, pid: Int): Double? {
        val r = proto.send("01%02X".format(pid), 2000, 0) as? AdapterResponse.Lines ?: return null
        val f = Mode01Parser.parse(r.lines, pid).let { fs -> fs.firstOrNull { it.ecu == "7E8" } ?: fs.firstOrNull() } ?: return null
        return Pids.decode(Pids.all.getValue(pid), f.data)
    }

    companion object {
        const val WINDOW_MS = 5 * 60_000L
    }
}
