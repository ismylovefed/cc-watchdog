package com.ccwatchdog.obd.protocol

/**
 * Стандартные PID OBD-II, сервис 01 (SAE J1979 / ISO 15031-5). A, B, … — байты данных ответа.
 * Поддержка каждого PID конкретным ЭБУ определяется только опросом битовых масок (0100, 0120, …).
 */
data class PidDef(
    val pid: Int,
    val name: String,
    val unit: String,
    val bytes: Int,
    val decimals: Int,
    val decode: (IntArray) -> Double,
    val text: ((Double) -> String)? = null,
    /** Сигнал шины CAN (не OBD-запрос): CAN ID источника. */
    val canId: String? = null,
    /** false — расшифровка только по документации, на этой машине не сверена (показывается «не подтверждено»). */
    val verified: Boolean = true,
    /** Значение щитка по UDS 22 (блок 17): номер DID. */
    val did: Int? = null,
) {
    val hex: String get() = "%02X".format(pid)

    /** Подпись источника для интерфейса. */
    val source: String get() = canId?.let { "CAN $it" } ?: did?.let { "DID %04X".format(it) } ?: "PID $hex"

    fun format(v: Double): String = text?.invoke(v) ?: if (decimals == 0) "%.0f".format(v) else "%.${decimals}f".format(v)
}

object Pids {
    private fun a(d: IntArray) = d[0].toDouble()
    private fun ab(d: IntArray) = (d[0] * 256 + d[1]).toDouble()
    private fun pct(d: IntArray) = d[0] * 100.0 / 255.0
    private fun temp(d: IntArray) = d[0] - 40.0
    private fun trim(d: IntArray) = (d[0] - 128) * 100.0 / 128.0
    private fun lambda(d: IntArray) = ab(d) * 2.0 / 65536.0

    /** Статус топливной системы (PID 03), байт A — одно из значений по SAE J1979. */
    private fun fuelStatus(v: Double): String = when (v.toInt()) {
        0 -> "—"
        1 -> "разомкн. (прогрев)"
        2 -> "замкнутый контур"
        4 -> "разомкн. (нагрузка)"
        8 -> "разомкн. (неисправность)"
        16 -> "замкн. (неиспр. датчика)"
        else -> "код ${v.toInt()}"
    }

    val all: Map<Int, PidDef> = listOf(
        PidDef(0x03, "Топливная система", "", 1, 0, ::a, ::fuelStatus),
        PidDef(0x04, "Расчётная нагрузка", "%", 1, 0, ::pct),
        PidDef(0x05, "Охлаждающая жидкость", "°C", 1, 0, ::temp),
        PidDef(0x06, "Топл. коррекция кратк., банк 1", "%", 1, 1, ::trim),
        PidDef(0x07, "Топл. коррекция долг., банк 1", "%", 1, 1, ::trim),
        PidDef(0x0B, "Давление во впуске (абс.)", "кПа", 1, 0, ::a),
        PidDef(0x0C, "Обороты", "об/мин", 2, 0, { ab(it) / 4.0 }),
        PidDef(0x0D, "Скорость", "км/ч", 1, 0, ::a),
        PidDef(0x0E, "Угол опережения", "°", 1, 1, { it[0] / 2.0 - 64.0 }),
        PidDef(0x0F, "Впускной воздух", "°C", 1, 0, ::temp),
        PidDef(0x10, "Расход воздуха (MAF)", "г/с", 2, 1, { ab(it) / 100.0 }),
        PidDef(0x11, "Дроссель", "%", 1, 0, ::pct),
        PidDef(0x14, "Лямбда-зонд B1S1, напряжение", "В", 2, 3, { it[0] / 200.0 }),
        PidDef(0x15, "Лямбда-зонд B1S2, напряжение", "В", 2, 3, { it[0] / 200.0 }),
        PidDef(0x1F, "Время с пуска", "с", 2, 0, ::ab),
        PidDef(0x21, "Пробег с горящим MIL", "км", 2, 0, ::ab),
        PidDef(0x24, "Лямбда B1S1 (широкополосный)", "λ", 4, 3, ::lambda),
        PidDef(0x2F, "Уровень топлива", "%", 1, 0, ::pct),
        PidDef(0x31, "Пробег после сброса ошибок", "км", 2, 0, ::ab),
        PidDef(0x33, "Атмосферное давление", "кПа", 1, 0, ::a),
        PidDef(0x34, "Лямбда B1S1 (широкополосный, ток)", "λ", 4, 3, ::lambda),
        PidDef(0x3C, "Катализатор B1S1, температура", "°C", 2, 0, { ab(it) / 10.0 - 40.0 }),
        PidDef(0x42, "Напряжение ЭБУ", "В", 2, 2, { ab(it) / 1000.0 }),
        PidDef(0x43, "Абсолютная нагрузка", "%", 2, 0, { ab(it) * 100.0 / 255.0 }),
        PidDef(0x44, "Заданная лямбда", "λ", 2, 3, ::lambda),
        PidDef(0x45, "Относительный дроссель", "%", 1, 0, ::pct),
        PidDef(0x46, "Наружный воздух", "°C", 1, 0, ::temp),
        PidDef(0x47, "Дроссель, датчик B", "%", 1, 0, ::pct),
        PidDef(0x49, "Педаль газа D", "%", 1, 0, ::pct),
        PidDef(0x4A, "Педаль газа E", "%", 1, 0, ::pct),
        PidDef(0x4C, "Заданное открытие дросселя", "%", 1, 0, ::pct),
        PidDef(0x5C, "Температура масла", "°C", 1, 0, ::temp),
    ) .plus(CanPids.defs).plus(TpPids.defs).plus(ClusterPids.defs).associateBy { it.pid }

    /** Формулы декодирования (SAE J1979) — сохраняются в CSV рядом с исходными байтами. */
    val FORMULAS: Map<Int, String> = mapOf(
        0x03 to "A (код статуса)", 0x04 to "A*100/255", 0x05 to "A-40", 0x06 to "(A-128)*100/128", 0x07 to "(A-128)*100/128",
        0x0B to "A", 0x0C to "(256A+B)/4", 0x0D to "A", 0x0E to "A/2-64", 0x0F to "A-40", 0x10 to "(256A+B)/100",
        0x11 to "A*100/255", 0x14 to "A/200", 0x15 to "A/200", 0x1F to "256A+B", 0x21 to "256A+B",
        0x24 to "(256A+B)*2/65536", 0x2F to "A*100/255", 0x31 to "256A+B", 0x33 to "A", 0x34 to "(256A+B)*2/65536",
        0x3C to "(256A+B)/10-40", 0x42 to "(256A+B)/1000", 0x43 to "(256A+B)*100/255", 0x44 to "(256A+B)*2/65536",
        0x45 to "A*100/255", 0x46 to "A-40", 0x47 to "A*100/255", 0x49 to "A*100/255", 0x4A to "A*100/255",
        0x4C to "A*100/255", 0x5C to "A-40",
    ) + CanPids.FORMULAS + TpPids.FORMULAS + ClusterPids.FORMULAS

    /**
     * Диапазоны шкал для циферблата/полосы — только для отображения, НЕ пределы безопасности.
     * Значение вне диапазона показывается числом как есть, стрелка упирается в край.
     */
    val RANGES: Map<Int, ClosedFloatingPointRange<Double>> = mapOf(
        0x04 to 0.0..100.0, 0x05 to -20.0..130.0, 0x06 to -25.0..25.0, 0x07 to -25.0..25.0, 0x0B to 0.0..255.0,
        0x0C to 0.0..7000.0, 0x0D to 0.0..260.0, 0x0E to -20.0..50.0, 0x0F to -30.0..80.0, 0x10 to 0.0..250.0,
        0x11 to 0.0..100.0, 0x14 to 0.0..1.1, 0x15 to 0.0..1.1, 0x24 to 0.5..1.5, 0x2F to 0.0..100.0,
        0x33 to 60.0..110.0, 0x34 to 0.5..1.5, 0x3C to 0.0..1000.0, 0x42 to 10.0..16.0, 0x43 to 0.0..100.0,
        0x44 to 0.5..1.5, 0x45 to 0.0..100.0, 0x46 to -30.0..50.0, 0x47 to 0.0..100.0, 0x49 to 0.0..100.0,
        0x4A to 0.0..100.0, 0x4C to 0.0..100.0, 0x5C to 0.0..150.0,
    ) + CanPids.RANGES + TpPids.RANGES + ClusterPids.RANGES

    /** Параметры, показываемые по умолчанию (если ЭБУ их поддерживает). */
    val DEFAULT_SELECTION = setOf(0x0C, 0x0D, 0x05, 0x0F, 0x04, 0x11, 0x0B, 0x5C)

    /** 0x00, 0x20, 0x40… — служебные PID «поддерживаемые PID», не измерения. */
    fun isSupportMask(pid: Int) = pid % 0x20 == 0

    fun decode(def: PidDef, data: IntArray): Double? = if (data.size < def.bytes) null else def.decode(data)
}
