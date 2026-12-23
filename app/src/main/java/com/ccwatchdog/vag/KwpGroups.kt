package com.ccwatchdog.vag

import kotlin.math.abs

/**
 * Поле группы измерений KWP (ответ `61 <группа> (тип A B)×n`).
 * Формулы — по общедоступной таблице blafusel.de (не документация VW), на этой машине не сверены:
 * в интерфейсе и отчёте всегда показываются и исходные байты.
 */
data class GroupField(val type: Int, val a: Int, val b: Int, val text: String? = null) {
    val raw: String get() = if (text != null) "%02X %02X …".format(type, a) else "%02X %02X %02X".format(type, a, b)

    /** Значение и единица; null — тип неизвестен, показываются только байты. */
    fun decode(): Pair<String, String>? {
        val av = a.toDouble()
        val bv = b.toDouble()
        fun n(v: Double, d: Int) = if (d == 0) "%.0f".format(v) else "%.${d}f".format(v)
        return when (type) {
            0x01 -> n(0.2 * av * bv, 0) to "об/мин"
            0x02 -> n(av * 0.002 * bv, 1) to "%"
            0x03 -> n(0.002 * av * bv, 1) to "°"
            0x04 -> n(abs(bv - 127) * 0.01 * av, 1) to (if (b > 127) "° до ВМТ" else "° после ВМТ")
            0x05 -> n(av * (bv - 100) * 0.1, 1) to "°C"
            0x06 -> n(0.001 * av * bv, 2) to "В"
            0x07 -> n(0.01 * av * bv, 0) to "км/ч"
            0x08 -> n(0.1 * av * bv, 1) to ""
            0x09 -> n((bv - 127) * 0.02 * av, 1) to "°"
            0x0D -> n((bv - 127) * 0.001 * av, 3) to "мм"
            0x0E -> n(0.005 * av * bv, 2) to "бар"
            0x0F -> n(0.01 * av * bv, 2) to "мс"
            0x10 -> (0 until 8).joinToString("") { if (b and (0x80 shr it) != 0) "1" else "0" } to "биты"
            0x11 -> "${printable(a)}${printable(b)}" to ""
            0x12 -> n(0.04 * av * bv, 0) to "мбар"
            0x14 -> n(av * (bv - 128) / 128, 1) to "%"
            0x15 -> n(0.001 * av * bv, 3) to "В"
            0x16 -> n(0.001 * av * bv, 2) to "мс"
            0x17 -> n(bv / 256 * av, 1) to "%"
            0x19 -> n(bv * 1.421 + av / 182, 2) to "г/с"
            0x1A -> n(bv - av, 0) to "°C"
            0x1B -> n((bv - 128) * 0.01 * av, 1) to "°"
            0x21 -> n(if (a == 0) 100 * bv else 100 * bv / av, 1) to "%"
            // «°KW» в VCDS — градусы коленвала (откаты 020, фазы 091), не киловатты.
            0x22 -> n((bv - 128) * 0.01 * av, 1) to "° кв"
            // 25 00 00 — пустое поле (так блоки дополняют группу).
            0x25 -> if (a == 0 && b == 0) "—" to "" else null
            0x23 -> n(0.01 * av * bv, 2) to "л/ч"
            // Пробег (в таблице blafusel отмечен как подтверждённый). Двигатель 24.10.2026: 093.8 «24 49 34» = 187 400 км,
            // то же число, что счётчик 027.5 «36 49 34» × 10.
            0x24 -> n(av * 2560 + bv * 10, 0) to "км"
            0x36 -> n(av * 256 + bv, 0) to ""
            // Типы DQ200 (группы 95–97, 115–117), выведены сверкой с примерами Škoda SSP 94 по ответам этой машины
            // 24.10.2026: 96.4 «5E 15 F7» = 249,9 Нм ровно как в SSP; ход 95.1 = 8,9 мм (SSP 9,0), 97.2 = 25,8 (SSP 27,4).
            0x5E -> n(av * (bv - 128) * 0.1, 1) to "Нм"
            0x66 -> n(av * bv * 0.1, 1) to "мм"
            // 16 бит (b — старший) со смещением 0x8000, шаг 0,1; единица зависит от поля. Сверено для DSG 11.1 (G510, °C):
            // холодный замер 24.10.2026 «9F 5E 80» = 9,4 °C при +8 °C за бортом, после часа ХХ «9F 6C 81» = 36,4 °C.
            0x9F -> n((((b shl 8) or a) - 0x8000) / 10.0, 1) to ""
            else -> null
        }
    }

    /** Числовое значение (для расчётов вроде остатка сцепления); null — не число. */
    val number: Double? get() = decode()?.takeIf { it.second != "биты" }?.first?.replace(',', '.')?.toDoubleOrNull()

    val display: String get() = text ?: decode()?.let { (v, u) -> if (u.isEmpty()) v else "$v $u" } ?: "тип %02X".format(type)

    private fun printable(c: Int) = if (c in 0x20..0x7E) c.toChar().toString() else "·"
}

/** Результат чтения одной группы. */
sealed interface GroupRead {
    val group: Int

    data class Ok(override val group: Int, val fields: List<GroupField>) : GroupRead
    /** Отрицательный ответ KWP `7F 21 <код>`: группы нет или блок не в той сессии. */
    data class Negative(override val group: Int, val code: Int) : GroupRead
    data class Failed(override val group: Int, val reason: String) : GroupRead
}

object KwpGroups {
    /** Подписи полей, сверенные на этой машине или по SSP 94 / Ross-Tech: (блок, группа, поле с 1) → (название, единица). */
    val LABELS: Map<Triple<Int, Int, Int>, Pair<String, String>> = buildMap {
        put(Triple(0x02, 11, 1), "Температура масла коробки (G510)" to "°C")
        put(Triple(0x02, 22, 1), "Селектор" to "")
        put(Triple(0x02, 22, 2), "Включённая передача" to "")
        put(Triple(0x02, 95, 1), "K1: положение 0" to "")
        put(Triple(0x02, 96, 3), "K1: положение 3" to "")
        put(Triple(0x02, 97, 1), "K1: открыто" to "")
        put(Triple(0x02, 97, 2), "K1: закрыто" to "")
        put(Triple(0x02, 115, 1), "K2: положение 0" to "")
        put(Triple(0x02, 116, 3), "K2: положение 3" to "")
        put(Triple(0x02, 117, 1), "K2: открыто" to "")
        put(Triple(0x02, 117, 2), "K2: закрыто" to "")
        // MED17.5 (CDAB): группы 142–143 (заслонки впуска) лежат в полях 5–8 KWP-групп 15 и 16 (+127). Не сверено.
        put(Triple(0x01, 15, 5), "Заслонки впуска: факт (142.1)" to "")
        put(Triple(0x01, 15, 6), "Заслонки впуска: задано (142.2)" to "")
        put(Triple(0x01, 15, 7), "Заслонки впуска: датчик G336 (142.3)" to "")
        put(Triple(0x01, 15, 8), "Заслонки впуска: статус (142.4)" to "")
        put(Triple(0x01, 16, 7), "Заслонки впуска: положение/клапан (143.3)" to "")
        put(Triple(0x01, 16, 8), "Заслонки впуска: статус (143.4)" to "")
        // Условия двух последних ошибок DQ200 по Škoda SSP 94 (235–242 — последняя, 245–252 — предпоследняя).
        for (base in listOf(235, 245)) {
            put(Triple(0x02, base, 1), "ID ошибки (SSP 94)" to "")
            put(Triple(0x02, base, 2), "Пробег при ошибке" to "")
            put(Triple(0x02, base, 3), "Счётчик" to "")
            put(Triple(0x02, base, 4), "Давление питания (факт)" to "")
            put(Triple(0x02, base + 1, 1), "Положение селектора" to "")
            put(Triple(0x02, base + 1, 2), "Состояние сцеплений" to "")
            put(Triple(0x02, base + 1, 3), "Заданная передача" to "")
            put(Triple(0x02, base + 1, 4), "Предвыбранная передача" to "")
            put(Triple(0x02, base + 2, 1), "Обороты входа" to "")
            put(Triple(0x02, base + 2, 2), "Обороты выхода" to "")
            put(Triple(0x02, base + 2, 3), "Обороты вала 1" to "")
            put(Triple(0x02, base + 2, 4), "Обороты вала 2" to "")
            put(Triple(0x02, base + 3, 1), "Вилка 1–3: положение" to "")
            put(Triple(0x02, base + 3, 2), "Вилка 2–4: положение" to "")
            put(Triple(0x02, base + 3, 3), "Вилка 5–7: положение" to "")
            put(Triple(0x02, base + 3, 4), "Вилка 6–R: положение" to "")
            put(Triple(0x02, base + 4, 1), "Клапан 1–3: ток" to "")
            put(Triple(0x02, base + 4, 2), "Клапан 2–4: ток" to "")
            put(Triple(0x02, base + 4, 3), "Клапан 5–7: ток" to "")
            put(Triple(0x02, base + 4, 4), "Клапан 6–R: ток" to "")
            put(Triple(0x02, base + 5, 1), "Сцепление K1: положение" to "")
            put(Triple(0x02, base + 5, 2), "Сцепление K2: положение" to "")
            put(Triple(0x02, base + 5, 3), "Клапан K1: ток" to "")
            put(Triple(0x02, base + 5, 4), "Клапан K2: ток" to "")
            put(Triple(0x02, base + 6, 1), "Педаль газа" to "")
            put(Triple(0x02, base + 6, 2), "Крутящий момент двигателя" to "")
            put(Triple(0x02, base + 6, 3), "Давление, часть КПП 1: ток" to "")
            put(Triple(0x02, base + 6, 4), "Давление, часть КПП 2: ток" to "")
            put(Triple(0x02, base + 7, 1), "Напряжение клеммы 15" to "")
            put(Triple(0x02, base + 7, 2), "Напряжение клеммы 30 (мотор)" to "")
            put(Triple(0x02, base + 7, 3), "Температура мехатроника" to "")
            put(Triple(0x02, base + 7, 4), "Макс. температура сцеплений" to "")
        }
    }

    fun field(reads: Map<Int, GroupRead>, group: Int, index: Int): GroupField? =
        (reads[group] as? GroupRead.Ok)?.fields?.getOrNull(index - 1)

    /** KWP-сообщение (без длины TP2.0) → результат. */
    fun parse(group: Int, msg: IntArray?): GroupRead = when {
        msg == null || msg.isEmpty() -> GroupRead.Failed(group, "нет ответа")
        msg[0] == 0x7F && msg.size >= 3 -> GroupRead.Negative(group, msg[2])
        // DSG 0AM на группы 129–255 отвечает «61 21 12» / «61 21 31» — коды отказа в положительном ответе (24.10.2026).
        msg[0] == 0x61 && msg.size == 3 && msg[1] == 0x21 && group != 0x21 -> GroupRead.Negative(group, msg[2])
        msg[0] == 0x61 && msg.size >= 2 && msg[1] == group -> GroupRead.Ok(group, fields(msg))
        else -> GroupRead.Failed(group, "неожиданный ответ: " + msg.joinToString(" ") { "%02X".format(it) })
    }

    /** Поля по 3 байта; тип 5F — текст: `5F <длина> <ASCII…>` (VIN, номера ПО — двигатель 81, DSG 41/42/50/80–84). */
    private fun fields(msg: IntArray): List<GroupField> {
        val out = mutableListOf<GroupField>()
        var i = 2
        while (i + 2 < msg.size) {
            if (msg[i] == 0x5F) {
                val n = msg[i + 1]
                val end = minOf(msg.size, i + 2 + n)
                val text = (i + 2 until end).map { msg[it] }.map { if (it in 0x20..0x7E) it.toChar() else ' ' }
                    .joinToString("").replace(Regex("\\s+"), " ").trim()
                out += GroupField(0x5F, n, msg.getOrElse(i + 2) { 0 }, text.ifEmpty { "—" })
                i = end
                continue
            }
            out += GroupField(msg[i], msg[i + 1], msg[i + 2])
            i += 3
        }
        return out
    }

    /** «1, 3, 20-23» → [1, 3, 20, 21, 22, 23]; только 1–255. */
    fun parseList(s: String): List<Int> = s.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }.flatMap { part ->
        val r = part.split('-').mapNotNull { it.trim().toIntOrNull() }
        when (r.size) {
            1 -> listOf(r[0])
            2 -> (minOf(r[0], r[1])..maxOf(r[0], r[1])).toList()
            else -> emptyList()
        }
    }.filter { it in 1..255 }.distinct()

    /**
     * Остаток хода сцеплений DQ200 по Škoda SSP 94: K1 = 97.2 − 96.3, K2 = 117.2 − 116.3 (норма > 1 мм).
     * На этой машине не сверено. null — нужных групп/полей нет.
     */
    fun clutchReserve(reads: Map<Int, GroupRead>): Pair<Double?, Double?> =
        diff(reads, 97, 2, 96, 3) to diff(reads, 117, 2, 116, 3)

    /** Температура масла коробки (группа 11.1) с учётом калибровки холодных пусков ([DsgOilCalibration]). */
    fun dsgOil(reads: Map<Int, GroupRead>): Double? =
        field(reads, 11, 1)?.let { DsgOilCalibration.value(it) ?: it.number }

    /** Вывод поля в таблице групп и отчёте: для 02 · 011.1 применяет [DsgOilCalibration] (сырые байты остаются рядом). */
    fun fieldDisplay(address: Int, group: Int, index: Int, f: GroupField): String =
        if (address == 0x02 && group == 11 && index == 1) {
            DsgOilCalibration.value(f)?.let { "%.1f".format(it) } ?: f.display
        } else {
            f.display
        }

    /** Зазор по SSP 94: K1 = 95.1 − 97.1, K2 = 115.1 − 117.1 (норма > 2 мм). */
    fun clutchGap(reads: Map<Int, GroupRead>): Pair<Double?, Double?> =
        diff(reads, 95, 1, 97, 1) to diff(reads, 115, 1, 117, 1)

    private fun diff(reads: Map<Int, GroupRead>, g1: Int, i1: Int, g2: Int, i2: Int): Double? {
        fun f(g: Int, i: Int) = ((reads[g] as? GroupRead.Ok)?.fields?.getOrNull(i - 1))?.number
        val a = f(g1, i1)
        val b = f(g2, i2)
        return if (a != null && b != null) a - b else null
    }

    fun negativeText(code: Int) = when (code) {
        0x11 -> "сервис не поддерживается"
        0x12 -> "группы нет"
        0x22 -> "условия не выполнены"
        0x31 -> "группы нет"
        0x80 -> "не в той диагностической сессии"
        else -> "отказ %02X".format(code)
    }
}
