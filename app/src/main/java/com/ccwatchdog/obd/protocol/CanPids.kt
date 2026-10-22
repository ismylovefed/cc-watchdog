package com.ccwatchdog.obd.protocol

/**
 * Псевдо-PID для сигналов шины CAN за магнитолой (Robotell), подтверждённых сверкой с OBD
 * и записями пользователя 2026-10-23. Значения приходят пассивно, без запросов.
 * Ключ ЭБУ для них — [CAN_ECU].
 */
object CanPids {
    const val CAN_ECU = "CAN"
    const val RPM = 0xC001
    const val SPEED = 0xC002
    const val SELECTOR = 0xC003
    const val BRAKE = 0xC004

    /** Положение селектора DSG: 0 P, 1 R, 2 N, 3 D (S/Tiptronic от D не отличаются — не проверялось). */
    fun selectorText(v: Double) = when (v.toInt()) {
        0 -> "P"
        1 -> "R"
        2 -> "N"
        3 -> "D/S"
        else -> "?"
    }

    val defs = listOf(
        PidDef(RPM, "Обороты (шина CAN)", "об/мин", 0, 0, { it[0].toDouble() }, canId = "35B"),
        PidDef(SPEED, "Скорость (шина CAN)", "км/ч", 0, 1, { it[0].toDouble() }, canId = "351"),
        PidDef(SELECTOR, "Селектор DSG", "", 0, 0, { it[0].toDouble() }, ::selectorText, canId = "2C1/351/35B"),
        PidDef(BRAKE, "Педаль тормоза", "", 0, 0, { it[0].toDouble() }, { if (it > 0) "нажата" else "отпущена" }, canId = "35B"),
    )

    val ALL = defs.map { it.pid }.toSet()
}
