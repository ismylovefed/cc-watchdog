package com.ccwatchdog.data

import android.content.SharedPreferences
import com.ccwatchdog.vehicle.CarModel
import com.ccwatchdog.vehicle.ObdVehicleId
import com.ccwatchdog.vehicle.VehicleIdReader
import com.ccwatchdog.vehicle.VinDecoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Что известно об автомобиле — только из ответов блоков, ничего не вписано вручную. */
data class VehicleInfo(
    val carId: String = VehicleStore.LEGACY,
    val vin: String? = null,
    val vinSource: String? = null,
    /** Коробка — по тексту блока 02 (например, «0AM» в группе 41). */
    val gearbox: String? = null,
    /** Блоки по OBD 09 0A / 09 04: «двигатель: ECM-EngineControl · 8P0907115B» и т. п. */
    val ecus: List<String> = emptyList(),
    val updatedAt: Long? = null,
    /** Силуэт, выбранный владельцем вручную (единственное, что вписывается руками — это картинка, не данные). */
    val chosenModel: CarModel? = null,
) {
    val decoded: VinDecoder.Info? get() = vin?.let(VinDecoder::decode)
    /** Силуэт: выбор владельца → по VIN → Passat CC (машина, для которой сделано приложение). */
    val model: CarModel
        get() = chosenModel ?: CarModel.fromVin(vin) ?: CarModel.PASSAT_CC

    val displayTitle: String
        get() = buildString {
            append(if (chosenModel != null || decoded != null) model.title else "Автомобиль не определён")
            vin?.let { append(" · $it") }
        }
}

/**
 * Профили автомобилей, разделённые по [carId] (VIN → подпись калибровок ЭБУ → «unidentified»).
 * Исключает смешение данных при подключении к разным машинам.
 */
class VehicleStore(private val prefs: SharedPreferences, private val clock: () -> Long = System::currentTimeMillis) {
    private val map = LinkedHashMap<String, VehicleInfo>()
    private var legacyCarId: String? = null

    private val _activeCarId = MutableStateFlow(LEGACY)
    val activeCarId: StateFlow<String> = _activeCarId

    private val _info = MutableStateFlow(VehicleInfo())
    val info: StateFlow<VehicleInfo> = _info

    private val _profiles = MutableStateFlow<List<VehicleInfo>>(emptyList())
    val profiles: StateFlow<List<VehicleInfo>> = _profiles

    init {
        loadAll()
    }

    /** Начало нового подключения: пока машина не опознана, сбрасываем временный неопознанный профиль. */
    fun beginSession() {
        if (_activeCarId.value == UNIDENTIFIED) {
            _info.value = VehicleInfo(carId = UNIDENTIFIED)
        }
    }

    fun setVin(vin: String, source: String) {
        if (!VinDecoder.isVin(vin)) return
        val cur = _info.value
        if (cur.vin == vin) return
        if (_activeCarId.value == UNIDENTIFIED || _activeCarId.value == LEGACY || _activeCarId.value.startsWith("ecu:")) {
            // Переносим текущий временный/бес-VIN профиль на реальный VIN.
            val prevId = _activeCarId.value
            val existing = map[vin]
            val merged = (existing ?: cur).copy(carId = vin, vin = vin, vinSource = source, updatedAt = clock())
            if (prevId == UNIDENTIFIED || prevId == LEGACY) map.remove(prevId)
            switchAndSave(merged)
        } else if (cur.carId != vin) {
            val next = (map[vin] ?: VehicleInfo(carId = vin)).copy(vin = vin, vinSource = source, updatedAt = clock())
            switchAndSave(next)
        } else {
            switchAndSave(cur.copy(vin = vin, vinSource = source, updatedAt = clock()))
        }
    }

    fun setGearbox(text: String) {
        val cur = _info.value
        if (cur.gearbox == text) return
        val next = cur.copy(gearbox = text, updatedAt = clock())
        if (cur.carId == UNIDENTIFIED) {
            _info.value = next
        } else {
            switchAndSave(next)
        }
    }

    fun chooseModel(m: CarModel?) {
        val cur = _info.value
        val next = cur.copy(chosenModel = m)
        if (cur.carId == UNIDENTIFIED) {
            _info.value = next
        } else {
            switchAndSave(next)
        }
    }

    /**
     * Результат OBD 09 при подключении. Возвращает [carId] подключённой машины.
     * Если другая машина — переключает профиль, не смешивая VIN, коробку и модель.
     */
    fun apply(id: ObdVehicleId?): String {
        if (id == null) {
            _activeCarId.value = UNIDENTIFIED
            _info.value = VehicleInfo(carId = UNIDENTIFIED)
            return UNIDENTIFIED
        }
        val ecus = (id.ecuNames.keys + id.calibrations.keys).distinct().sorted().map { ecu ->
            VehicleIdReader.ecuTitle(ecu) + ": " + listOfNotNull(id.ecuNames[ecu], id.calibrations[ecu]).joinToString(" · ")
        }
        val key = when {
            id.vin != null && VinDecoder.isVin(id.vin) -> id.vin
            ecus.isNotEmpty() -> "ecu:" + stableHash(ecus.joinToString("\n"))
            else -> {
                _activeCarId.value = UNIDENTIFIED
                _info.value = VehicleInfo(carId = UNIDENTIFIED)
                return UNIDENTIFIED
            }
        }
        val base = map[key] ?: VehicleInfo(carId = key)
        val next = base.copy(
            carId = key,
            vin = id.vin?.takeIf(VinDecoder::isVin) ?: base.vin,
            vinSource = if (id.vin != null && VinDecoder.isVin(id.vin)) "OBD 09 02" else base.vinSource,
            ecus = ecus.ifEmpty { base.ecus },
            updatedAt = clock(),
        )
        switchAndSave(next)
        return key
    }

    /** Ручное переключение сохранённого профиля (например, при просмотре истории без машины). */
    fun selectCar(carId: String) {
        val target = map[carId] ?: return
        _activeCarId.value = carId
        _info.value = target
        prefs.edit().putString(KEY_ACTIVE, carId).apply()
    }

    /** Принадлежит ли старая (carId == null) или помеченная запись текущему автомобилю. */
    fun belongsToActive(recordCarId: String?): Boolean {
        val active = _activeCarId.value
        if (recordCarId != null) return recordCarId == active
        return active == (legacyCarId ?: LEGACY)
    }

    fun isLegacyCar(carId: String): Boolean = carId == (legacyCarId ?: LEGACY)

    private fun switchAndSave(v: VehicleInfo) {
        map[v.carId] = v
        _activeCarId.value = v.carId
        _info.value = v
        persist()
    }

    private fun persist() {
        _profiles.value = map.values.sortedByDescending { it.updatedAt ?: 0L }
        val arr = JSONArray()
        map.values.forEach { v ->
            arr.put(
                JSONObject().apply {
                    put("id", v.carId)
                    put("vin", v.vin ?: JSONObject.NULL)
                    put("vin_source", v.vinSource ?: JSONObject.NULL)
                    put("gearbox", v.gearbox ?: JSONObject.NULL)
                    put("ecus", JSONArray(v.ecus))
                    put("updated", v.updatedAt ?: 0L)
                    put("model", v.chosenModel?.name ?: JSONObject.NULL)
                },
            )
        }
        prefs.edit()
            .putString(KEY_PROFILES, arr.toString())
            .putString(KEY_ACTIVE, _activeCarId.value)
            .putString(KEY_LEGACY_ID, legacyCarId)
            .apply()
    }

    private fun loadAll() {
        val json = prefs.getString(KEY_PROFILES, null)
        legacyCarId = prefs.getString(KEY_LEGACY_ID, null)
        if (json != null) {
            runCatching {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.getString("id")
                    val ecusArr = o.optJSONArray("ecus")
                    val ecus = if (ecusArr != null) (0 until ecusArr.length()).map { ecusArr.getString(it) } else emptyList()
                    map[id] = VehicleInfo(
                        carId = id,
                        vin = o.optString("vin").takeIf { !o.isNull("vin") && it.isNotBlank() },
                        vinSource = o.optString("vin_source").takeIf { !o.isNull("vin_source") && it.isNotBlank() },
                        gearbox = o.optString("gearbox").takeIf { !o.isNull("gearbox") && it.isNotBlank() },
                        ecus = ecus,
                        updatedAt = o.optLong("updated", 0L).takeIf { it > 0 },
                        chosenModel = o.optString("model").takeIf { !o.isNull("model") && it.isNotBlank() }
                            ?.let { n -> CarModel.entries.firstOrNull { it.name == n } },
                    )
                }
            }
            val savedActive = prefs.getString(KEY_ACTIVE, null)?.takeIf { it in map } ?: map.keys.firstOrNull() ?: LEGACY
            _activeCarId.value = savedActive
            _info.value = map[savedActive] ?: VehicleInfo(carId = savedActive)
            _profiles.value = map.values.sortedByDescending { it.updatedAt ?: 0L }
            return
        }
        // Миграция со старой плоской схемы SharedPreferences («vehicle»).
        val vin = prefs.getString("vin", null)?.takeIf { it.isNotBlank() }
        val vinSource = prefs.getString("vin_source", null)
        val gearbox = prefs.getString("gearbox", null)
        val ecus = prefs.getString("ecus", null)?.split("\n")?.filter { it.isNotBlank() }.orEmpty()
        val updated = prefs.getLong("updated", 0L).takeIf { it > 0 }
        val chosen = prefs.getString("body_model", null)?.let { n -> CarModel.entries.firstOrNull { it.name == n } }
        val id = vin ?: LEGACY
        legacyCarId = id
        if (vin != null || gearbox != null || ecus.isNotEmpty() || chosen != null) {
            val v = VehicleInfo(id, vin, vinSource, gearbox, ecus, updated, chosen)
            map[id] = v
            _info.value = v
        } else {
            _info.value = VehicleInfo(carId = id)
        }
        _activeCarId.value = id
        persist()
    }

    companion object {
        const val LEGACY = "legacy"
        const val UNIDENTIFIED = "unidentified"

        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE = "active_car_id"
        private const val KEY_LEGACY_ID = "legacy_car_id"

        fun stableHash(s: String): String {
            var h = 0x811c9dc5.toInt()
            for (ch in s) {
                h = h xor ch.code
                h *= 0x01000193
            }
            return "%08x".format(h)
        }

        /** Текст блока 02 → коробка. Подтверждено: DSG группа 41 «…0AM__getriebe_DSG…» (24.10.2026). */
        fun gearboxFromText(text: String): String? = when {
            text.contains("0AM") -> "DSG DQ200 (0AM), 7 ступеней, сухие сцепления"
            text.contains("02E") -> "DSG DQ250 (02E), 6 ступеней, мокрые сцепления"
            text.contains("0CW") -> "DSG DQ200 (0CW), 7 ступеней"
            else -> null
        }
    }
}
