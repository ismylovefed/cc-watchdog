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
import org.json.JSONObject

/**
 * Точки калибровки масла DSG (холодные пуски) раздельно по автомобилям ([carId]).
 * Наследие [DsgOilCalibration.SEED] остаётся только за исходной машиной (Passat CC); любая новая машина
 * начинается с табличной формулы [DsgOilCalibration.TABLE] и калибруется по своим пускам.
 */
class DsgOilStore(
    private val prefs: SharedPreferences,
    private val log: ExchangeLog,
    private val isLegacyCar: (String) -> Boolean = { it == VehicleStore.LEGACY },
    initialCarId: String = VehicleStore.LEGACY,
) {
    private val byCar = LinkedHashMap<String, List<DsgOilCalibration.Point>>()
    private var activeCarId: String = initialCarId

    private val _points = MutableStateFlow<List<DsgOilCalibration.Point>>(emptyList())
    val points: StateFlow<List<DsgOilCalibration.Point>> = _points

    init {
        loadAll()
        refreshActive()
    }

    fun setActiveCar(carId: String) {
        if (activeCarId == carId) return
        activeCarId = carId
        refreshActive()
    }

    /** false — эта стоянка уже учтена или машина не опознана. */
    fun add(p: DsgOilCalibration.Point, carId: String = activeCarId): Boolean {
        if (carId == VehicleStore.UNIDENTIFIED) return false
        val current = pointsFor(carId)
        if (!DsgOilCalibration.accepts(current, p)) return false
        val list = (current + p).sortedBy { it.at }.takeLast(MAX)
        byCar[carId] = list
        persist()
        if (carId == activeCarId) {
            _points.value = list
            DsgOilCalibration.current = DsgOilCalibration.fit(list).also {
                log.info("масло DSG [$carId]: точка холодного пуска R=${p.raw} ↔ %.1f °C (${p.source}); ${it.text}".format(p.refC))
            }
        } else {
            log.info("масло DSG [$carId]: точка холодного пуска R=${p.raw} ↔ %.1f °C (${p.source})".format(p.refC))
        }
        return true
    }

    private fun pointsFor(carId: String): List<DsgOilCalibration.Point> =
        byCar[carId] ?: if (isLegacyCar(carId)) listOf(DsgOilCalibration.SEED) else emptyList()

    private fun refreshActive() {
        val pts = if (activeCarId == VehicleStore.UNIDENTIFIED) emptyList() else pointsFor(activeCarId)
        _points.value = pts
        DsgOilCalibration.current = DsgOilCalibration.fit(pts)
    }

    private fun persist() {
        val root = JSONObject()
        byCar.forEach { (id, list) -> root.put(id, DsgOilCalibration.toJson(list)) }
        prefs.edit().putString(KEY_BY_CAR, root.toString()).apply()
    }

    private fun loadAll() {
        val json = prefs.getString(KEY_BY_CAR, null)
        if (json != null) {
            runCatching {
                val root = JSONObject(json)
                root.keys().forEach { id ->
                    DsgOilCalibration.fromJson(root.optString(id))?.let { byCar[id] = it }
                }
            }
            return
        }
        // Миграция: старые точки относятся к исходному профилю (Passat CC).
        val legacy = DsgOilCalibration.fromJson(prefs.getString(KEY, null)) ?: listOf(DsgOilCalibration.SEED)
        byCar[activeCarId] = legacy
        persist()
    }

    private companion object {
        const val KEY = "points"
        const val KEY_BY_CAR = "points_by_car"
        const val MAX = 60
    }
}

/**
 * Живой сбор точек: при каждом подключении — ОЖ и впуск по OBD (01 05, 01 0F; только чтение), затем первое
 * показание масла DSG 11.1 в течение [WINDOW_MS] — если машина простояла ([DsgOilCalibration.coldPoint]) — точка.
 */
class DsgOilCollector(private val scope: CoroutineScope, private val engine: LiveDataEngine, private val store: DsgOilStore) {
    private data class Start(val at: Long, val carId: String, val coolant: Double?, val intake: Double?)

    @Volatile private var start: Start? = null
    private val oilKey = ReadKey(TpPids.GEARBOX, TpPids.pid(11, 1))

    /** Вызывать сразу после опознания машины при подключении (внутри [LiveDataEngine.exclusive]). */
    suspend fun readStart(proto: AdapterProtocol, now: Long, carId: String = VehicleStore.LEGACY) {
        if (carId == VehicleStore.UNIDENTIFIED) {
            start = null
            return
        }
        proto.send("ATH1", 2000, 1)
        start = Start(now, carId, obd(proto, 0x05), obd(proto, 0x0F))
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
                    ?.let { store.add(it, s.carId) }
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
