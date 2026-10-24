package com.ccwatchdog.obd.protocol

import com.ccwatchdog.vag.GroupField

/**
 * Псевдо-PID для приборов из групп измерений TP2.0 (блоки 01 и 02, только чтение 21 xx).
 * PID = 0xE000 + группа·16 + поле. Ключ ЭБУ — [ENGINE] / [GEARBOX].
 * Сверено на этой машине (24.10.2026): DSG 22.1/22.2 (P/R/N/D/S), 11.1 (холодный замер); двигатель 115.3/115.4,
 * 20.x — по записям разгона. MAF 3.2 (тип 19) не сверен — помечен.
 */
object TpPids {
    const val ENGINE = "KWP01"
    const val GEARBOX = "KWP02"
    val ECUS = setOf(ENGINE, GEARBOX)

    fun pid(group: Int, field: Int) = 0xE000 + group * 16 + field
    fun group(pid: Int): Int? = if (pid in 0xE010..0xEFFF) (pid - 0xE000) / 16 else null
    fun field(pid: Int): Int = (pid - 0xE000) % 16
    fun address(ecu: String) = if (ecu == GEARBOX) 0x02 else 0x01

    /** Текстовое поле (тип 11: два ASCII-знака) → число: код знака, 0 — пусто. */
    fun charValue(f: GroupField): Double = (f.display.trim().firstOrNull()?.code ?: 0).toDouble()

    private fun charText(v: Double) = if (v.toInt() == 0) "нет" else v.toInt().toChar().toString()

    private fun def(ecu: String, group: Int, field: Int, name: String, unit: String, decimals: Int, verified: Boolean = true, text: ((Double) -> String)? = null) =
        ecu to PidDef(pid(group, field), name, unit, 0, decimals, { it[0].toDouble() }, text, canId = null, verified = verified)

    private val all = listOf(
        def(GEARBOX, 22, 2, "Передача", "", 0, text = ::charText),
        def(GEARBOX, 22, 1, "Селектор", "", 0, text = ::charText),
        def(GEARBOX, 11, 1, "Масло коробки", "°C", 0),
        def(ENGINE, 115, 3, "Наддув заданный", "мбар", 0),
        def(ENGINE, 115, 4, "Наддув фактический", "мбар", 0),
        def(ENGINE, 115, 1, "Обороты", "об/мин", 0),
        def(ENGINE, 20, 1, "Откат зажигания, цил. 1", "°", 1),
        def(ENGINE, 20, 2, "Откат зажигания, цил. 2", "°", 1),
        def(ENGINE, 20, 3, "Откат зажигания, цил. 3", "°", 1),
        def(ENGINE, 20, 4, "Откат зажигания, цил. 4", "°", 1),
        def(ENGINE, 3, 4, "Угол зажигания", "°", 1),
        def(ENGINE, 3, 2, "Расход воздуха", "г/с", 1, verified = false),
    )

    val defs: List<PidDef> = all.map { it.second }

    /** Параметры, которые можно поставить на экран этого блока. */
    fun forEcu(ecu: String): List<Int> = all.filter { it.first == ecu }.map { it.second.pid }

    fun ecuOf(pid: Int): String? = all.firstOrNull { it.second.pid == pid }?.first

    /** Текстовые поля (передача, селектор) — код знака, остальные — число по формуле типа. */
    fun value(pid: Int, f: GroupField): Double? = if (f.type == 0x11) charValue(f) else f.number

    /** Для CSV: откуда значение. */
    val FORMULAS: Map<Int, String> = all.associate { (ecu, d) ->
        d.pid to "TP2.0 блок %02X, группа %d.%d (KWP 21)".format(address(ecu), group(d.pid), field(d.pid))
    }

    val RANGES = mapOf(
        pid(11, 1) to -20.0..140.0,
        pid(115, 3) to 0.0..2500.0, pid(115, 4) to 0.0..2500.0, pid(115, 1) to 0.0..7000.0,
        pid(3, 2) to 0.0..200.0,
    )
}
