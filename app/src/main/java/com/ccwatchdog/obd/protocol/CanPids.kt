package com.ccwatchdog.obd.protocol

/**
 * Псевдо-PID для сигналов шины Infotainment-CAN за магнитолой (Robotell).
 * Источник раскладки — K-матрица VW PQ35/46 ICAN V3.6.9F (2008), см. docs/research/can-vag-research-2026-10-23.md.
 * [PidDef.verified] = true — сверено на этой машине (OBD, показания Teyes, записи владельца 23.10.2026);
 * false — только по матрице, в интерфейсе помечается «не подтверждено».
 * Ключ ЭБУ для них — [CAN_ECU].
 */
object CanPids {
    const val CAN_ECU = "CAN"
    const val RPM = 0xC001
    const val SPEED = 0xC002
    const val SELECTOR = 0xC003
    const val BRAKE = 0xC004
    const val COOLANT = 0xC005
    const val VOLTAGE = 0xC006
    const val OUTSIDE = 0xC007
    const val OIL = 0xC008
    const val BOOST = 0xC009
    const val FUEL = 0xC00A
    const val ODOMETER = 0xC00B
    const val DOORS = 0xC00C
    const val LIGHTS = 0xC00D
    const val STEERING = 0xC00E

    /** 0x359 b7 биты 4–7 (GWB_Info_Waehlhebel). Сверено: P R N D S (запись P R N D S S D N R P). */
    fun selectorText(v: Double) = when (v.toInt()) {
        8 -> "P"
        7 -> "R"
        6 -> "N"
        5 -> "D"
        12 -> "S"
        13 -> "L"
        0, 9 -> "→" // промежуточное положение рычага
        in 1..4 -> "Pos${v.toInt()}"
        else -> "?"
    }

    /** 0x470 b1: двери (бит = открыта). */
    fun doorsText(v: Double): String {
        val m = v.toInt()
        val open = listOf(0 to "водитель", 1 to "пассажир", 2 to "задняя левая", 3 to "задняя правая", 4 to "капот", 5 to "багажник")
            .filter { (bit, _) -> m and (1 shl bit) != 0 }.map { it.second }
        return if (open.isEmpty()) "закрыты" else "открыто: " + open.joinToString(", ")
    }

    /** Маска света, собранная из 0x470: 1 габариты, 2 ближний, 4 ПТФ, 8 задний ПТФ, 16 дальний, 32 ДХО. */
    fun lightsText(v: Double): String {
        val m = v.toInt()
        val on = listOf(1 to "габариты", 2 to "ближний", 4 to "ПТФ", 8 to "задний ПТФ", 16 to "дальний", 32 to "ДХО")
            .filter { (bit, _) -> m and bit != 0 }.map { it.second }
        return if (on.isEmpty()) "выключен" else on.joinToString(", ")
    }

    private fun def(pid: Int, name: String, unit: String, decimals: Int, can: String, verified: Boolean, text: ((Double) -> String)? = null) =
        PidDef(pid, name, unit, 0, decimals, { it[0].toDouble() }, text, canId = can, verified = verified)

    val defs = listOf(
        def(RPM, "Обороты (шина)", "об/мин", 0, "35B", true),
        def(SPEED, "Скорость (шина)", "км/ч", 1, "351", true),
        def(SELECTOR, "Селектор DSG", "", 0, "359", true, ::selectorText),
        def(BRAKE, "Педаль тормоза", "", 0, "35B", true) { if (it > 0) "нажата" else "отпущена" },
        def(COOLANT, "Охлаждающая жидкость (шина)", "°C", 0, "35B", true),
        def(VOLTAGE, "Напряжение бортсети", "В", 2, "571", true),
        def(OUTSIDE, "Наружная температура", "°C", 1, "527", true),
        def(OIL, "Температура масла", "°C", 0, "555", false),
        def(BOOST, "Давление наддува (абс.)", "бар", 2, "555", false),
        def(FUEL, "Топливо в баке", "л", 0, "621", false),
        def(ODOMETER, "Пробег", "км", 0, "65D", false),
        def(DOORS, "Двери", "", 0, "470", false, ::doorsText),
        def(LIGHTS, "Свет", "", 0, "470", false, ::lightsText),
        def(STEERING, "Угол руля", "°", 1, "3C3", false),
    )

    val ALL = defs.map { it.pid }.toSet()

    val FORMULAS = mapOf(
        RPM to "CAN 35B: (б1 + б2·256) / 4",
        SPEED to "CAN 351: (б1 + б2·256) / 200",
        SELECTOR to "CAN 359: б7 >> 4 (8 P, 7 R, 6 N, 5 D, 12 S)",
        BRAKE to "CAN 35B: б4 биты 0–1",
        COOLANT to "CAN 35B: б3 · 0.75 − 48 (0/255 — нет данных)",
        VOLTAGE to "CAN 571: б0 · 0.05 + 5 (255 — ошибка)",
        OUTSIDE to "CAN 527: б5 · 0.5 − 50 (255 — ошибка)",
        OIL to "CAN 555: б7 − 60 (0/1/255 — нет данных)",
        BOOST to "CAN 555: б4 · 0.02, бар абс.",
        FUEL to "CAN 621: б3 & 0x7F, л (127 — ошибка)",
        ODOMETER to "CAN 65D: б1 + б2·256 + (б3 & 0x0F)·65536, км",
        DOORS to "CAN 470: б1 биты 0–5",
        LIGHTS to "CAN 470: б5.0 габариты, б5.3 ближний, б5.4 ПТФ, б7.5 задний ПТФ, б7.6 дальний, б7.7 ДХО",
        STEERING to "CAN 3C3: (б0 + (б1 & 0x7F)·256) · 0.04375, знак б1.7",
    )

    val RANGES = mapOf(
        RPM to 0.0..7000.0, SPEED to 0.0..260.0, COOLANT to -20.0..130.0, VOLTAGE to 10.0..16.0,
        OUTSIDE to -30.0..50.0, OIL to 0.0..150.0, BOOST to 0.0..2.5, FUEL to 0.0..70.0, STEERING to -540.0..540.0,
    )
}
