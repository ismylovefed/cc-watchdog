package com.ccwatchdog.obd.protocol

/** Вид кода по сервису OBD-II. */
enum class DtcKind(val service: Int, val title: String) {
    STORED(0x03, "Сохранённая"),
    PENDING(0x07, "Ожидающая"),
    PERMANENT(0x0A, "Постоянная"),
}

/** Результат чтения одного вида кодов у одного ЭБУ. */
sealed interface DtcList {
    data class Codes(val codes: List<String>) : DtcList
    /** Отрицательный ответ 7F — сервис не поддерживается этим ЭБУ. */
    data class Unsupported(val nrc: Int) : DtcList
}

object DtcParser {
    /** Два байта → код вида P0133 (SAE J2012). */
    fun code(a: Int, b: Int): String {
        val letter = "PCBU"[(a shr 6) and 0x03]
        return "%c%d%X%02X".format(letter, (a shr 4) and 0x03, a and 0x0F, b)
    }

    /**
     * Ответ сервиса 03/07/0A. На CAN первый байт после 43 — число кодов; затем пары байт.
     * Если длина не совпадает с числом (не-CAN протоколы), читаются пары без счётчика, 0000 пропускается.
     */
    fun parse(kind: DtcKind, payload: IntArray): DtcList? {
        if (payload.isEmpty()) return null
        if (payload[0] == 0x7F) return DtcList.Unsupported(payload.getOrElse(2) { 0 })
        if (payload[0] != kind.service + 0x40) return null
        val body = payload.drop(1)
        val pairs = if (body.isNotEmpty() && body.size >= 1 + body[0] * 2 && (body.size - 1) % 2 == 0) {
            body.drop(1).take(body[0] * 2)
        } else {
            body
        }
        val codes = pairs.chunked(2).filter { it.size == 2 && !(it[0] == 0 && it[1] == 0) }.map { code(it[0], it[1]) }
        return DtcList.Codes(codes)
    }
}

data class Monitor(val name: String, val available: Boolean, val complete: Boolean)

/** PID 01 сервиса 01: лампа MIL, число кодов, готовность мониторов (SAE J1979). */
data class MonitorStatus(val mil: Boolean, val dtcCount: Int, val compressionIgnition: Boolean, val monitors: List<Monitor>) {
    companion object {
        private val CONTINUOUS = listOf("Пропуски зажигания", "Топливная система", "Компоненты")
        private val SPARK = listOf(
            "Катализатор", "Подогрев катализатора", "Система EVAP", "Вторичный воздух",
            "Кондиционер (хладагент)", "Лямбда-зонды", "Подогрев лямбда-зондов", "Система EGR",
        )

        fun decode(d: IntArray): MonitorStatus? {
            if (d.size < 4) return null
            val (a, b, c, e) = d
            val compression = b and 0x08 != 0
            val list = CONTINUOUS.mapIndexed { i, n -> Monitor(n, b and (1 shl i) != 0, b and (1 shl (i + 4)) == 0) }.toMutableList()
            // Для дизеля (компрессионное зажигание) биты C/D значат другое — не интерпретируем.
            if (!compression) list += SPARK.mapIndexed { i, n -> Monitor(n, c and (1 shl i) != 0, e and (1 shl i) == 0) }
            return MonitorStatus(a and 0x80 != 0, a and 0x7F, compression, list)
        }
    }
}
