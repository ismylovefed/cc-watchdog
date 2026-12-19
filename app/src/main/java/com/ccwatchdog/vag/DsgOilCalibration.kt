package com.ccwatchdog.vag

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Масло DSG 11.1 (тип 9F) — калибровка по холодным пускам (владелец 18.11.2026: «делай»).
 * R = (b<<8 | a) − 0x8000. Таблица (24.10.2026): T = 0,1·R — выше нуля сходилась, ниже нуля нет:
 * 08.11 после 10 ч стоянки при −0,5 °C — 9F 14 7F = −23,6; 17.11 сразу после пуска при +0,5 °C — около −21.
 * Точка: машина простояла — ОЖ, впуск (и улица, если есть) сошлись в пределах [MAX_SPREAD], ОЖ ниже [MAX_COLD];
 * тогда масло коробки = их средней. Одна точка или узкий разброс улицы — только сдвиг при наклоне 0,1 («оценка»);
 * от 3 точек с разбросом от [MIN_RANGE_FOR_FIT] — наклон и сдвиг по МНК. Это не сверка с ВАСЕЙ: всегда «не подтв.».
 */
object DsgOilCalibration {
    data class Point(val at: Long, val raw: Int, val refC: Double, val source: String)

    enum class Kind { TABLE, OFFSET, FIT }

    data class Formula(val slope: Double, val offset: Double, val kind: Kind, val points: Int) {
        fun of(raw: Int): Double = (slope * raw + offset).let { (it * 10).roundToLong() / 10.0 }

        val text: String
            get() = when (kind) {
                Kind.TABLE -> "формула таблицы 0,1·R, без поправки"
                Kind.OFFSET -> "оценка: 0,1·R %+.1f °C — сдвиг по холодным пускам (%d)".format(offset, points)
                Kind.FIT -> "калибровка по холодным пускам (%d): %.4f·R %+.1f °C".format(points, slope, offset)
            }
    }

    val TABLE = Formula(SLOPE_TABLE, 0.0, Kind.TABLE, 0)

    const val SLOPE_TABLE = 0.1
    /** За 30–40 с загрузки Teyes на морозе ОЖ в ГБЦ успевает подрасти на 3–4 °C относительно впуска/улицы. */
    const val MAX_SPREAD = 4.5
    const val MAX_COLD = 35.0
    const val MIN_RANGE_FOR_FIT = 8.0
    /** Одна точка на стоянку: повторная в пределах этого времени (переподключение) не берётся. */
    const val DEDUPE_MS = 2 * 3_600_000L

    /** 08.11.2026 11:00 (+04), со слов владельца: после 10 ч на улице, за бортом −0,5 °C; 11.1 = 9F 14 7F (R = −236). */
    val SEED = Point(1_794_121_200_000L, -236, -0.5, "08.11 после 10 ч стоянки, за бортом −0,5 °C (владелец)")

    /** Текущая формула — ставит [com.ccwatchdog.data.DsgOilStore]. */
    @Volatile var current: Formula = fit(listOf(SEED))

    fun raw(f: GroupField): Int? = if (f.type == 0x9F) ((f.b shl 8) or f.a) - 0x8000 else null

    /** «9F 14 7F» (сырые байты показания) → R. */
    fun rawFromText(s: String?): Int? {
        val t = s?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toIntOrNull(16) } ?: return null
        return if (t.size == 3 && t[0] == 0x9F) ((t[2] shl 8) or t[1]) - 0x8000 else null
    }

    fun value(f: GroupField, formula: Formula = current): Double? = raw(f)?.let { formula.of(it) }

    fun fit(points: List<Point>): Formula {
        if (points.isEmpty()) return TABLE
        val refs = points.map { it.refC }
        if (points.size >= 3 && refs.max() - refs.min() >= MIN_RANGE_FOR_FIT) {
            val mx = points.map { it.raw.toDouble() }.average()
            val my = refs.average()
            val sxx = points.sumOf { (it.raw - mx) * (it.raw - mx) }
            val sxy = points.sumOf { (it.raw - mx) * (it.refC - my) }
            if (sxx > 0) {
                val slope = sxy / sxx
                if (slope in 0.01..0.5) return Formula(slope, my - slope * mx, Kind.FIT, points.size)
            }
        }
        val offsets = points.map { it.refC - SLOPE_TABLE * it.raw }.sorted()
        val median = if (offsets.size % 2 == 1) offsets[offsets.size / 2] else (offsets[offsets.size / 2 - 1] + offsets[offsets.size / 2]) / 2
        return Formula(SLOPE_TABLE, median, Kind.OFFSET, points.size)
    }

    /** Машина холодная после стоянки: ОЖ ниже [MAX_COLD] и сошлась со впуском/улицей в пределах [MAX_SPREAD]. */
    fun isColdStart(coolant: Double?, intake: Double?, outside: Double?): Boolean {
        coolant ?: return false
        val temps = listOfNotNull(coolant, intake, outside)
        return temps.size >= 2 && coolant < MAX_COLD && temps.max() - temps.min() <= MAX_SPREAD
    }

    /** Точка холодного пуска; null — машина не простояла (температуры разошлись, ОЖ тёплая) или данных мало. */
    fun coldPoint(raw: Int?, coolant: Double?, intake: Double?, outside: Double?, at: Long, source: String): Point? {
        raw ?: return null
        if (!isColdStart(coolant, intake, outside)) return null
        val temps = listOfNotNull(coolant, intake, outside)
        return Point(at, raw, (temps.average() * 10).roundToLong() / 10.0, source)
    }

    /** Новая точка не дублирует стоянку, уже взятую в калибровку. */
    fun accepts(points: List<Point>, p: Point): Boolean = points.none { abs(it.at - p.at) < DEDUPE_MS }

    fun toJson(points: List<Point>): String = JSONArray().apply {
        points.forEach { p -> put(JSONObject().put("at", p.at).put("raw", p.raw).put("ref", p.refC).put("src", p.source)) }
    }.toString()

    fun fromJson(s: String?): List<Point>? = runCatching {
        val a = JSONArray(s ?: return null)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Point(o.getLong("at"), o.getInt("raw"), o.getDouble("ref"), o.optString("src"))
        }
    }.getOrNull()
}
