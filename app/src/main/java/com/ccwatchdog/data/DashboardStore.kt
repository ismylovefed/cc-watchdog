package com.ccwatchdog.data

import android.content.SharedPreferences
import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.PollPriority
import com.ccwatchdog.obd.protocol.PollPriority.Tier
import com.ccwatchdog.obd.protocol.PollTarget
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class GaugeStyle(val title: String) {
    NUMBER("Число"),
    BAR("Шкала"),
    DIAL("Циферблат"),
    TREND("График"),
}

data class GaugeConf(val ecu: String, val pid: Int, val style: GaugeStyle)

/** Тема экрана: что на нём показывать первым в выборе датчиков (владелец 07.11.2026 23:14). */
enum class ScreenTheme(val title: String) {
    ENGINE("Двигатель"),
    GEARBOX("Коробка"),
    OTHER("Остальное"),
}

object ScreenThemes {
    /** OBD двигателя, не относящиеся к нему по смыслу: скорость, время и пробег, топливо, давление и воздух снаружи, бортсеть. */
    private val OBD_OTHER = setOf(0x0D, 0x1F, 0x21, 0x2F, 0x31, 0x33, 0x42, 0x46)

    fun of(key: ReadKey): ScreenTheme = when (key.ecu) {
        TpPids.ENGINE, ClusterPids.ECU -> ScreenTheme.ENGINE
        TpPids.GEARBOX -> ScreenTheme.GEARBOX
        "7E8" -> if (key.pid in OBD_OTHER) ScreenTheme.OTHER else ScreenTheme.ENGINE
        else -> ScreenTheme.OTHER
    }
}

/**
 * Экран приборов. Источник опроса выводится из приборов ([target]): один блок — напрямую (быстрее), несколько —
 * смешанный опрос. [ecu] != null — источник задан явно; [theme] == null — экран без темы (добавлен кнопкой «+»).
 */
data class DashPage(val id: String, val title: String, val ecu: String?, val gauges: List<GaugeConf>, val theme: ScreenTheme? = null) {
    fun target(): PollTarget {
        val polled = gauges.map { it.ecu }.distinct()
        val source = ecu ?: polled.singleOrNull()
        return PollTarget(source, gauges.map { ReadKey(it.ecu, it.pid) }.toSet())
    }

    /**
     * Примерно, раз во сколько секунд обновляется быстрый прибор на экране с группами TP2.0; без групп — null.
     * С учётом приоритетов ([com.ccwatchdog.obd.protocol.PollPriority]): быстрые группы (откаты 20, наддув 115, передача 22)
     * идут на каждом шаге (~0,33 с), средние (N75 114) — через шаг, медленные (пропуски 14, масло/сцепления 11/26,
     * температуры OBD/щитка) — раз в 6 шагов (~4 с). Если на экране только медленные датчики — без пропуска.
     */
    fun cycleSeconds(): Double? {
        val tp = gauges.filter { it.ecu in TpPids.ECUS }
        if (tp.isEmpty()) return null
        val blocks = tp.map { it.ecu }.distinct().size
        if (blocks > 1) {
            val groups = tp.mapNotNull { TpPids.group(it.pid) }.distinct().size
            val obd = gauges.count { it.ecu !in TpPids.ECUS && it.ecu != ClusterPids.ECU }
            val dids = gauges.count { it.ecu == ClusterPids.ECU }
            return groups * 0.33 + (if (obd > 0) 0.4 + obd * 0.1 else 0.0) + (if (dids > 0) 0.4 + dids * 0.1 else 0.0) + blocks * 2.0
        }
        val ecu = tp.first().ecu
        val groups = tp.mapNotNull { TpPids.group(it.pid) }.distinct()
        val obdKeys = gauges.filter { it.ecu !in TpPids.ECUS && it.ecu != ClusterPids.ECU }
            .map { ReadKey(it.ecu, it.pid) }
        val didCount = gauges.count { it.ecu == ClusterPids.ECU }
        val allTiers = groups.map { PollPriority.tierOfGroup(ecu, it) } + obdKeys.map(PollPriority::tierOfKey) + List(didCount) { Tier.SLOW }
        val hasFaster = allTiers.any { it != Tier.SLOW }
        val slowWeight = if (hasFaster) 1.0 / PollPriority.MAX_SLOW_SKIP_TICKS else 1.0
        val medWeight = if (allTiers.any { it == Tier.FAST }) 0.5 else 1.0
        val groupSec = groups.sumOf { g ->
            0.33 * when (PollPriority.tierOfGroup(ecu, g)) {
                Tier.FAST -> 1.0
                Tier.MEDIUM -> medWeight
                Tier.SLOW -> slowWeight
            }
        }
        val fastObd = obdKeys.count { PollPriority.tierOfKey(it) != Tier.SLOW }
        val slowObd = obdKeys.size - fastObd
        val obdSec = (if (fastObd > 0) 0.4 + fastObd * 0.1 else 0.0) +
            (if (slowObd > 0) (if (fastObd > 0) slowObd * 0.1 else 0.4 + slowObd * 0.1) * slowWeight else 0.0)
        val didSec = if (didCount > 0) (0.4 + didCount * 0.1) * slowWeight else 0.0
        return groupSec + obdSec + didSec
    }
}

/** Экраны приборов пользователя, хранятся в SharedPreferences (JSON). */
class DashboardStore(private val prefs: SharedPreferences) {
    private val _pages = MutableStateFlow(loadOrCreate())
    val pages: StateFlow<List<DashPage>> = _pages

    fun update(page: DashPage) = save(_pages.value.map { if (it.id == page.id) page else it })

    fun add(title: String, ecu: String?, gauges: List<GaugeConf>): DashPage {
        val p = DashPage(UUID.randomUUID().toString(), title, ecu, gauges)
        save(_pages.value + p)
        return p
    }

    fun remove(id: String) {
        if (_pages.value.size > 1) save(_pages.value.filterNot { it.id == id })
    }

    private fun save(pages: List<DashPage>) {
        _pages.value = pages
        prefs.edit().putString(KEY_PAGES, toJson(pages)).apply()
    }

    private fun load(): List<DashPage>? = prefs.getString(KEY_PAGES, null)?.let { runCatching { fromJson(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }

    /**
     * Прежние вкладки заменяются тремя экранами один раз (решение владельца 08.11.2026);
     * прежняя раскладка остаётся в prefs, чтобы её можно было вернуть следующей сборкой.
     */
    private fun loadOrCreate(): List<DashPage> {
        if (prefs.getBoolean(KEY_THREE_SCREENS, false)) {
            load()?.let { loaded ->
                val migrated = withMisfires(loaded)
                val cleaned = withoutCan(migrated)
                if (cleaned != migrated) prefs.edit().putString(KEY_PAGES, toJson(cleaned)).apply()
                return cleaned
            }
        }
        val pages = threeScreens()
        prefs.edit()
            .putString(KEY_PAGES_BEFORE, prefs.getString(KEY_PAGES, null))
            .putString(KEY_PAGES, toJson(pages))
            .putBoolean(KEY_THREE_SCREENS, true)
            .putBoolean(KEY_MISFIRES, true)
            .apply()
        return pages
    }

    /**
     * Один раз добавляет «Пропуски зажигания: всего» на экран «Двигатель» (запрос владельца 18.11.2026).
     * По цилиндрам — в «Других датчиках», чтобы экран не стал медленнее на две группы.
     */
    private fun withMisfires(pages: List<DashPage>): List<DashPage> {
        if (prefs.getBoolean(KEY_MISFIRES, false)) return pages
        val out = addMisfires(pages)
        prefs.edit().putString(KEY_PAGES, toJson(out)).putBoolean(KEY_MISFIRES, true).apply()
        return out
    }

    companion object {
        private const val KEY_MISFIRES = "misfires_added"
        const val LEGACY_CAN_ECU = "CAN"

        fun addMisfires(pages: List<DashPage>): List<DashPage> = pages.map { p ->
            val g = GaugeConf(TpPids.ENGINE, TpPids.pid(14, 3), GaugeStyle.NUMBER)
            if (p.id == "engine" && p.gauges.none { it.ecu == g.ecu && it.pid == g.pid }) p.copy(gauges = p.gauges + g) else p
        }

        /** Удаляет приборы удалённой шины CAN (Robotell) из сохранённых экранов; пустой «Остальное» заполняет OBD-датчиками. */
        fun withoutCan(pages: List<DashPage>): List<DashPage> = pages.map { p ->
            val hadCan = p.gauges.any { it.ecu == LEGACY_CAN_ECU }
            val filtered = p.gauges.filter { it.ecu != LEGACY_CAN_ECU && it.pid in Pids.all }
            val nextEcu = p.ecu.takeUnless { it == LEGACY_CAN_ECU }
            val nextGauges = if (p.id == "other" && hadCan && filtered.isEmpty()) defaultOtherGauges() else filtered
            p.copy(ecu = nextEcu, gauges = nextGauges)
        }

        fun defaultOtherGauges(): List<GaugeConf> = listOf(
            0x0D to GaugeStyle.NUMBER,
            0x42 to GaugeStyle.NUMBER,
            0x46 to GaugeStyle.NUMBER,
            0x33 to GaugeStyle.NUMBER,
            0x2F to GaugeStyle.BAR,
            0x1F to GaugeStyle.NUMBER,
        ).map { (pid, style) -> GaugeConf("7E8", pid, style) }

        private const val KEY_PAGES = "pages"
        private const val KEY_THREE_SCREENS = "three_screens"
        private const val KEY_PAGES_BEFORE = "pages_before_three_screens"

        private val DEFAULT_STYLES = mapOf(
            0x0C to GaugeStyle.DIAL, 0x0D to GaugeStyle.DIAL, 0x05 to GaugeStyle.BAR,
            0x04 to GaugeStyle.BAR, 0x11 to GaugeStyle.BAR, 0x5C to GaugeStyle.BAR,
        )

        fun styleFor(pid: Int) = if (pid in Pids.RANGES) DEFAULT_STYLES[pid] ?: GaugeStyle.NUMBER else GaugeStyle.NUMBER

        fun threeScreens(): List<DashPage> {
            fun tp(ecu: String, group: Int, field: Int, style: GaugeStyle) = GaugeConf(ecu, TpPids.pid(group, field), style)
            val e = TpPids.ENGINE
            val g = TpPids.GEARBOX
            val engine = listOf(tp(e, 115, 1, GaugeStyle.NUMBER), tp(e, 115, 3, GaugeStyle.NUMBER), tp(e, 115, 4, GaugeStyle.DIAL)) +
                (1..4).map { tp(e, 20, it, GaugeStyle.NUMBER) } +
                listOf(tp(e, 114, 4, GaugeStyle.BAR), GaugeConf("7E8", 0x05, GaugeStyle.BAR), GaugeConf(ClusterPids.ECU, ClusterPids.OIL, GaugeStyle.BAR)) +
                listOf(tp(e, 14, 3, GaugeStyle.NUMBER))
            val gearbox = listOf(tp(g, 22, 2, GaugeStyle.NUMBER), tp(g, 22, 1, GaugeStyle.NUMBER), tp(g, 11, 1, GaugeStyle.BAR)) +
                (1..4).map { tp(g, 26, it, GaugeStyle.NUMBER) }
            val other = defaultOtherGauges()
            return listOf(
                DashPage("engine", ScreenTheme.ENGINE.title, null, engine, ScreenTheme.ENGINE),
                DashPage("gearbox", ScreenTheme.GEARBOX.title, null, gearbox, ScreenTheme.GEARBOX),
                DashPage("other", ScreenTheme.OTHER.title, null, other, ScreenTheme.OTHER),
            )
        }

        fun toJson(pages: List<DashPage>): String = JSONArray().apply {
            pages.forEach { p ->
                put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("title", p.title)
                        put("ecu", p.ecu ?: JSONObject.NULL)
                        put("theme", p.theme?.name ?: JSONObject.NULL)
                        put("gauges", JSONArray().apply {
                            p.gauges.forEach { g -> put(JSONObject().put("ecu", g.ecu).put("pid", g.pid).put("style", g.style.name)) }
                        })
                    },
                )
            }
        }.toString()

        fun fromJson(s: String): List<DashPage> {
            val a = JSONArray(s)
            return (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val g = o.getJSONArray("gauges")
                DashPage(
                    o.getString("id"),
                    o.getString("title"),
                    if (o.isNull("ecu")) null else o.getString("ecu"),
                    (0 until g.length()).map { j ->
                        val x = g.getJSONObject(j)
                        GaugeConf(x.getString("ecu"), x.getInt("pid"), runCatching { GaugeStyle.valueOf(x.getString("style")) }.getOrDefault(GaugeStyle.NUMBER))
                    },
                    if (o.isNull("theme")) null else runCatching { ScreenTheme.valueOf(o.getString("theme")) }.getOrNull(),
                )
            }
        }
    }
}
