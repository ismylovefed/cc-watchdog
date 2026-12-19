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
import com.ccwatchdog.vag.GroupField
import com.ccwatchdog.vag.GroupRead
import com.ccwatchdog.vag.Tp20GroupReader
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

    /** Можно ли взять новую точку стоянки в момент [at] для [carId] (с прошлой прошло ≥ [DsgOilCalibration.DEDUPE_MS]). */
    fun canAccept(at: Long, carId: String = activeCarId): Boolean =
        carId != VehicleStore.UNIDENTIFIED && DsgOilCalibration.accepts(pointsFor(carId), DsgOilCalibration.Point(at, 0, 0.0, ""))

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
 * Автоматический сбор точек калибровки масла DSG:
 *  1) при каждом подключении читает ОЖ и впуск по OBD (01 05, 01 0F; только чтение);
 *  2) если машина холодная после стоянки ([DsgOilCalibration.isColdStart]) и стоянка ещё не учтена — сразу сам читает
 *     группу 11 блока 02 (TP2.0, `21 0B`, только чтение) и сохраняет точку без ручных действий владельца;
 *  3) если коробка в момент пуска ещё не ответила — добирает первое показание 11.1 с приборов или «Проверить коробку»
 *     в течение [WINDOW_MS].
 */
class DsgOilCollector(
    private val scope: CoroutineScope,
    private val engine: LiveDataEngine,
    private val store: DsgOilStore,
    private val log: ExchangeLog? = null,
) {
    private data class Start(val at: Long, val carId: String, val coolant: Double?, val intake: Double?)

    @Volatile private var start: Start? = null
    private val oilKey = ReadKey(TpPids.GEARBOX, TpPids.pid(11, 1))

    /** Вызывать сразу после опознания машины при подключении (внутри [LiveDataEngine.exclusive]). */
    suspend fun readStart(proto: AdapterProtocol, now: Long, carId: String = VehicleStore.LEGACY) {
        if (carId == VehicleStore.UNIDENTIFIED || !store.canAccept(now, carId)) {
            start = null
            return
        }
        proto.send("ATH1", 2000, 1)
        val coolant = obd(proto, 0x05)
        val intake = obd(proto, 0x0F)
        val outside = engine.state.value.readings[ReadKey(CanPids.CAN_ECU, CanPids.OUTSIDE)]?.takeIf { it.isFresh(now) }?.value
        if (!DsgOilCalibration.isColdStart(coolant, intake, outside)) {
            start = null
            return
        }
        // Машина холодная после стоянки — сразу сами снимаем 11.1 у DSG (только чтение 21 0B).
        val exLog = log
        if (exLog != null) {
            val g11 = Tp20GroupReader(proto, exLog).session(0x02) { it.read(11) }.getOrNull()
            val raw = (g11 as? GroupRead.Ok)?.fields?.firstOrNull()?.let(DsgOilCalibration::raw)
            val point = DsgOilCalibration.coldPoint(raw, coolant, intake, outside, now, "холодный пуск (авто)")
            if (point != null) {
                store.add(point, carId)
                start = null
                return
            }
        }
        start = Start(now, carId, coolant, intake)
    }

    /** Добор точки холодного пуска, если в первые [WINDOW_MS] прочитана группа 11 в «DSG» / «Группах измерений». */
    fun onGroup11(field: GroupField?, at: Long = System.currentTimeMillis()) {
        val s = start ?: return
        if (at - s.at !in 0..WINDOW_MS) {
            start = null
            return
        }
        val raw = field?.let(DsgOilCalibration::raw) ?: return
        start = null
        val outside = engine.state.value.readings[ReadKey(CanPids.CAN_ECU, CanPids.OUTSIDE)]?.takeIf { it.isFresh(at) }?.value
        DsgOilCalibration.coldPoint(raw, s.coolant, s.intake, outside, at, "холодный пуск, группы DSG")
            ?.let { store.add(it, s.carId) }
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
