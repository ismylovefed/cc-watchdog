package com.ccwatchdog.vehicle

import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.protocol.IsoTp

/** Что блоки сообщили о себе по OBD-II сервису 09: VIN, номера калибровок, имена блоков (по CAN ID ответа). */
data class ObdVehicleId(
    val vin: String?,
    val calibrations: Map<String, String>,
    val ecuNames: Map<String, String>,
)

/**
 * Идентификация автомобиля при подключении — стандартный OBD-II сервис 09 (SAE J1979), только чтение:
 * 09 02 (VIN), 09 04 (Calibration ID), 09 0A (имя блока). Разрешено владельцем 24.10.2026.
 */
class VehicleIdReader(private val proto: AdapterProtocol) {

    suspend fun read(): ObdVehicleId? {
        proto.send("ATH1", 2000, 1)
        val vinR = query("0902", 0x02) ?: return null
        val vin = vinR.values.firstNotNullOfOrNull(::parseVin)
        val cal = query("0904", 0x04).orEmpty().mapNotNull { (ecu, p) -> parseText(p)?.let { ecu to it } }.toMap()
        val names = query("090A", 0x0A).orEmpty().mapNotNull { (ecu, p) -> parseText(p)?.let { ecu to it } }.toMap()
        return ObdVehicleId(vin, cal, names)
    }

    /** CAN ID ответа → полезная нагрузка ответа `49 <pid> …`. null — связь потеряна. */
    private suspend fun query(cmd: String, pid: Int): Map<String, IntArray>? = when (val r = proto.send(cmd, 4000, 0)) {
        is AdapterResponse.Lines -> IsoTp.assemble(r.lines).mapNotNull { (ecu, payloads) ->
            payloads.firstOrNull { it.size >= 3 && it[0] == 0x49 && it[1] == pid }?.let { ecu to it }
        }.toMap()
        is AdapterResponse.Disconnected -> null
        else -> emptyMap()
    }

    companion object {
        /** `49 02 01` + 17 знаков VIN (иногда с ведущими нулями-заполнителями). */
        fun parseVin(p: IntArray): String? {
            val text = p.drop(3).filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim()
            return VinDecoder.find(text)
        }

        /** `49 04|0A <число записей>` + ASCII; нули-заполнители отбрасываются. */
        fun parseText(p: IntArray): String? =
            p.drop(3).map { if (it in 0x20..0x7E) it.toChar() else ' ' }.joinToString("").replace(Regex("\\s+"), " ").trim().ifEmpty { null }

        fun ecuTitle(ecu: String) = when (ecu) {
            "7E8" -> "двигатель"
            "7E9" -> "коробка"
            else -> "блок $ecu"
        }
    }
}
