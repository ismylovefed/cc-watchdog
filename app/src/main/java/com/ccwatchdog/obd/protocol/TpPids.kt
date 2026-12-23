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
        ecu to PidDef(pid(group, field), name, unit, 0, decimals, { it[0].toDouble() }, text, verified = verified)

    private val all = listOf(
        def(GEARBOX, 22, 2, "Передача", "", 0, text = ::charText),
        def(GEARBOX, 22, 1, "Селектор", "", 0, text = ::charText),
        // 11.1: по таблице ниже нуля врёт (08.11.2026: −23,6 при −0,5 °C после 10 ч стоянки) — значение по калибровке
        // холодных пусков ([com.ccwatchdog.vag.DsgOilCalibration]), не сверено.
        def(GEARBOX, 11, 1, "Масло коробки", "°C", 0, verified = false),
        // Пропуски зажигания (запрос владельца 18.11.2026): счётчики (тип 36), подписи по VCDS 014–016, на CDAB не сверены.
        // 24.10.2026 на ХХ: 14.3 = 1, 16.1 = 0; группа 15 тогда пришла не целиком.
        def(ENGINE, 14, 3, "Пропуски зажигания: всего", "", 0, verified = false),
        def(ENGINE, 15, 1, "Пропуски: цилиндр 1", "", 0, verified = false),
        def(ENGINE, 15, 2, "Пропуски: цилиндр 2", "", 0, verified = false),
        def(ENGINE, 15, 3, "Пропуски: цилиндр 3", "", 0, verified = false),
        def(ENGINE, 16, 1, "Пропуски: цилиндр 4", "", 0, verified = false),
        // Заслонки впускного коллектора (VCDS 142): на MED17.5 (CDAB) группа 142 отдаётся в полях 5–8 KWP-группы 15 (15 + 127 = 142).
        // В дампе 24.10.2026 ответ на группу 15 пришёл не целиком — не сверено на машине.
        def(ENGINE, 15, 5, "Заслонки впуска: факт (142.1)", "%", 1, verified = false),
        def(ENGINE, 15, 6, "Заслонки впуска: задано (142.2)", "%", 1, verified = false),
        def(ENGINE, 15, 7, "Заслонки впуска: датчик G336 (142.3)", "", 2, verified = false),
        // Группа 114.4 — скважность N75 (Ross-Tech 110–119, docs/research); на машине 24.10.2026 на ХХ: 2,0 % [21 FF 05]. Не сверено.
        def(ENGINE, 114, 4, "Скважность N75", "%", 1, verified = false),
        def(ENGINE, 115, 3, "Наддув заданный", "мбар", 0),
        def(ENGINE, 115, 4, "Наддув фактический", "мбар", 0),
        def(ENGINE, 115, 1, "Обороты", "об/мин", 0),
        def(ENGINE, 20, 1, "Откат, цил.\u00A01", "°", 1),
        def(ENGINE, 20, 2, "Откат, цил.\u00A02", "°", 1),
        def(ENGINE, 20, 3, "Откат, цил.\u00A03", "°", 1),
        def(ENGINE, 20, 4, "Откат, цил.\u00A04", "°", 1),
        def(ENGINE, 3, 4, "Угол зажигания", "°", 1),
        def(ENGINE, 3, 2, "Расход воздуха", "г/с", 1),
        // Расчётные (поля 9–10 в группах не бывает): избыточный = 115.4 − атмосферное (OBD 0133 перед каналом),
        // недобор = 115.3 − 115.4. Помечены как расчёт.
        def(ENGINE, 115, BOOST_GAUGE, "Наддув избыточный (расчёт)", "бар", 2),
        def(ENGINE, 115, BOOST_DEFICIT, "Недобор наддува (расчёт)", "мбар", 0),
        // Группа 26 DSG: 4 температуры (тип 9F), на холодной машине ≈ +17 °C, после ХХ 55–76 °C. Что из них K1/K2 — не установлено.
        def(GEARBOX, 26, 1, "Сцепления: температура 26.1", "°C", 0, verified = false),
        def(GEARBOX, 26, 2, "Сцепления: температура 26.2", "°C", 0, verified = false),
        def(GEARBOX, 26, 3, "Сцепления: температура 26.3", "°C", 0, verified = false),
        def(GEARBOX, 26, 4, "Сцепления: температура 26.4", "°C", 0, verified = false),
    )

    /** Номера «полей» расчётных приборов группы 115. */
    const val BOOST_GAUGE = 9
    const val BOOST_DEFICIT = 10

    /** Расчётные приборы: из каких полей группы они считаются (атмосферное — снаружи). */
    fun derived(pid: Int, fields: List<GroupField>, ambientMbar: Double?): Double? {
        if (group(pid) != 115) return null
        val spec = fields.getOrNull(2)?.number
        val act = fields.getOrNull(3)?.number
        return when (field(pid)) {
            BOOST_GAUGE -> if (act != null && ambientMbar != null) (act - ambientMbar) / 1000.0 else null
            BOOST_DEFICIT -> if (act != null && spec != null) spec - act else null
            else -> null
        }
    }

    fun isDerived(pid: Int) = group(pid) == 115 && field(pid) >= BOOST_GAUGE

    val defs: List<PidDef> = all.map { it.second }

    /** Параметры, которые можно поставить на экран этого блока. */
    fun forEcu(ecu: String): List<Int> = all.filter { it.first == ecu }.map { it.second.pid }

    fun ecuOf(pid: Int): String? = all.firstOrNull { it.second.pid == pid }?.first

    /** Текстовые поля (передача, селектор) — код знака; масло DSG 11.1 — по калибровке холодных пусков; остальные — по формуле типа. */
    fun value(pid: Int, f: GroupField): Double? = when {
        f.type == 0x11 -> charValue(f)
        pid == pid(11, 1) -> com.ccwatchdog.vag.DsgOilCalibration.value(f) ?: f.number
        else -> f.number
    }

    /** Для CSV: откуда значение. */
    val FORMULAS: Map<Int, String> = all.associate { (ecu, d) ->
        d.pid to when {
            d.pid == pid(115, BOOST_GAUGE) -> "расчёт: группа 115.4 − атмосферное (OBD 01 33), бар"
            d.pid == pid(115, BOOST_DEFICIT) -> "расчёт: группа 115.3 − 115.4, мбар"
            ecu == ENGINE && group(d.pid) == 15 && field(d.pid) >= 5 -> "TP2.0 блок 01, группа 15.%d (VCDS 142.%d, KWP 21)".format(field(d.pid), field(d.pid) - 4)
            else -> "TP2.0 блок %02X, группа %d.%d (KWP 21)".format(address(ecu), group(d.pid), field(d.pid))
        }
    }

    val RANGES = mapOf(
        pid(11, 1) to -20.0..140.0, pid(114, 4) to 0.0..100.0,
        pid(115, 3) to 0.0..2500.0, pid(115, 4) to 0.0..2500.0, pid(115, 1) to 0.0..7000.0,
        pid(3, 2) to 0.0..200.0,
        pid(115, BOOST_GAUGE) to -1.0..1.5, pid(115, BOOST_DEFICIT) to 0.0..800.0,
        pid(15, 5) to 0.0..100.0, pid(15, 6) to 0.0..100.0,
        pid(26, 1) to 0.0..250.0, pid(26, 2) to 0.0..250.0, pid(26, 3) to 0.0..250.0, pid(26, 4) to 0.0..250.0,
    )
}
