package com.ccwatchdog.data

import android.content.SharedPreferences
import com.ccwatchdog.vehicle.VinDecoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Что известно об автомобиле — только из ответов блоков, ничего не вписано вручную. */
data class VehicleInfo(
    val vin: String? = null,
    val vinSource: String? = null,
    /** Коробка — по тексту блока 02 (например, «0AM» в группе 41). */
    val gearbox: String? = null,
    /** Блоки по OBD 09 0A / 09 04: «двигатель: ECM-EngineControl · 8P0907115B» и т. п. */
    val ecus: List<String> = emptyList(),
    val updatedAt: Long? = null,
    /** Силуэт, выбранный владельцем вручную (единственное, что вписывается руками — это картинка, не данные). */
    val chosenModel: com.ccwatchdog.vehicle.CarModel? = null,
) {
    val decoded: VinDecoder.Info? get() = vin?.let(VinDecoder::decode)
    /** Силуэт: выбор владельца → по VIN → Passat CC (машина, для которой сделано приложение). */
    val model: com.ccwatchdog.vehicle.CarModel
        get() = chosenModel ?: com.ccwatchdog.vehicle.CarModel.fromVin(vin) ?: com.ccwatchdog.vehicle.CarModel.PASSAT_CC
}

class VehicleStore(private val prefs: SharedPreferences, private val clock: () -> Long = System::currentTimeMillis) {
    private val _info = MutableStateFlow(load())
    val info: StateFlow<VehicleInfo> = _info

    fun setVin(vin: String, source: String) {
        if (!VinDecoder.isVin(vin) || _info.value.vin == vin) return
        save(_info.value.copy(vin = vin, vinSource = source, updatedAt = clock()))
    }

    fun setGearbox(text: String) {
        if (_info.value.gearbox == text) return
        save(_info.value.copy(gearbox = text, updatedAt = clock()))
    }

    fun chooseModel(m: com.ccwatchdog.vehicle.CarModel?) = save(_info.value.copy(chosenModel = m))

    /** Результат OBD 09 при подключении. */
    fun apply(id: com.ccwatchdog.vehicle.ObdVehicleId) {
        id.vin?.let { setVin(it, "OBD 09 02") }
        val ecus = (id.ecuNames.keys + id.calibrations.keys).distinct().sorted().map { ecu ->
            com.ccwatchdog.vehicle.VehicleIdReader.ecuTitle(ecu) + ": " + listOfNotNull(id.ecuNames[ecu], id.calibrations[ecu]).joinToString(" · ")
        }
        if (ecus.isNotEmpty() && ecus != _info.value.ecus) save(_info.value.copy(ecus = ecus, updatedAt = clock()))
    }

    private fun save(v: VehicleInfo) {
        _info.value = v
        prefs.edit()
            .putString("vin", v.vin).putString("vin_source", v.vinSource)
            .putString("gearbox", v.gearbox).putString("ecus", v.ecus.joinToString("\n"))
            .putLong("updated", v.updatedAt ?: 0L)
            .putString("body_model", v.chosenModel?.name)
            .apply()
    }

    private fun load() = VehicleInfo(
        vin = prefs.getString("vin", null),
        vinSource = prefs.getString("vin_source", null),
        gearbox = prefs.getString("gearbox", null),
        ecus = prefs.getString("ecus", null)?.split("\n")?.filter { it.isNotBlank() }.orEmpty(),
        updatedAt = prefs.getLong("updated", 0L).takeIf { it > 0 },
        chosenModel = prefs.getString("body_model", null)?.let { n -> com.ccwatchdog.vehicle.CarModel.entries.firstOrNull { it.name == n } },
    )

    companion object {
        /** Текст блока 02 → коробка. Подтверждено: DSG группа 41 «…0AM__getriebe_DSG…» (24.10.2026). */
        fun gearboxFromText(text: String): String? = when {
            text.contains("0AM") -> "DSG DQ200 (0AM), 7 ступеней, сухие сцепления"
            text.contains("02E") -> "DSG DQ250 (02E), 6 ступеней, мокрые сцепления"
            text.contains("0CW") -> "DSG DQ200 (0CW), 7 ступеней"
            else -> null
        }
    }
}
