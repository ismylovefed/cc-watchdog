package com.ccwatchdog.data

import android.content.SharedPreferences
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.Discovery
import com.ccwatchdog.obd.protocol.Pids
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

/**
 * Экран приборов. [ecu] != null — все приборы одного блока, опрос напрямую (быстрее);
 * null — смешанный экран, опрос всех блоков сразу (медленнее).
 */
data class DashPage(val id: String, val title: String, val ecu: String?, val gauges: List<GaugeConf>) {
    fun target() = PollTarget(ecu, gauges.map { ReadKey(it.ecu, it.pid) }.toSet())
}

/** Экраны приборов пользователя, хранятся в SharedPreferences (JSON). */
class DashboardStore(private val prefs: SharedPreferences) {
    private val _pages = MutableStateFlow(load() ?: listOf(defaultEnginePage()))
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

    /** После обнаружения: для каждого нового блока — свой экран (один раз; удалённый не возвращается). */
    fun ensureForDiscovery(d: Discovery) {
        if (!d.done) return
        val known = prefs.getStringSet(KEY_KNOWN, emptySet()).orEmpty().toMutableSet()
        var pages = _pages.value
        for ((ecu, _) in d.ecus) {
            if (ecu in known || ecu == "?") continue
            known += ecu
            if (pages.any { it.ecu == ecu }) continue
            val supported = d.supported(ecu)
            pages = pages + DashPage(UUID.randomUUID().toString(), titleFor(ecu, supported), ecu, defaultGauges(ecu, supported))
        }
        prefs.edit().putStringSet(KEY_KNOWN, known).apply()
        if (pages != _pages.value) save(pages)
    }

    /** Экран «Щиток» (блок 17 по UDS, DID найдены 07.11.2026) — один раз; удалённый не возвращается. */
    fun ensureClusterPage() {
        if (prefs.getBoolean(KEY_CLUSTER_PAGE, false)) return
        prefs.edit().putBoolean(KEY_CLUSTER_PAGE, true).apply()
        if (_pages.value.none { it.ecu == com.ccwatchdog.obd.protocol.ClusterPids.ECU }) {
            val g = listOf(
                com.ccwatchdog.obd.protocol.ClusterPids.OIL to GaugeStyle.BAR, com.ccwatchdog.obd.protocol.ClusterPids.COOLANT to GaugeStyle.BAR,
                com.ccwatchdog.obd.protocol.ClusterPids.T2270 to GaugeStyle.NUMBER, com.ccwatchdog.obd.protocol.ClusterPids.OUTSIDE to GaugeStyle.NUMBER,
            ).map { (pid, st) -> GaugeConf(com.ccwatchdog.obd.protocol.ClusterPids.ECU, pid, st) }
            save(_pages.value + DashPage(UUID.randomUUID().toString(), "Щиток", com.ccwatchdog.obd.protocol.ClusterPids.ECU, g))
        }
    }

    /** Экран «Шина CAN» с подтверждёнными сигналами — один раз (удалённый не возвращается). */
    fun ensureCanPage() {
        if (!prefs.getBoolean(KEY_CAN_PAGE, false)) {
            prefs.edit().putBoolean(KEY_CAN_PAGE, true).apply()
            if (_pages.value.none { it.ecu == CanPids.CAN_ECU }) {
                save(_pages.value + DashPage(UUID.randomUUID().toString(), "Шина CAN", CanPids.CAN_ECU, emptyList()))
            }
        }
        // v2: сигналы из K-матрицы ICAN — дописываются в уже созданный экран один раз.
        if (!prefs.getBoolean(KEY_CAN_PAGE_V2, false)) {
            prefs.edit().putBoolean(KEY_CAN_PAGE_V2, true).apply()
            val page = _pages.value.firstOrNull { it.ecu == CanPids.CAN_ECU } ?: return
            val have = page.gauges.map { it.pid }.toSet()
            update(page.copy(gauges = page.gauges + CAN_DEFAULT.filter { it.pid !in have }))
        }
    }

    /** Экраны из групп TP2.0 («как VAG-COM») — один раз (удалённый не возвращается). */
    fun ensureTpPages() {
        // v2: расчётный наддув и температуры группы 26 — дописываются в уже созданные экраны один раз.
        if (prefs.getBoolean(KEY_TP_PAGES, false)) {
            if (!prefs.getBoolean(KEY_TP_PAGES_V2, false)) {
                prefs.edit().putBoolean(KEY_TP_PAGES_V2, true).apply()
                var pages = _pages.value
                pages = pages.map { p ->
                    when (p.ecu) {
                        TpPids.ENGINE -> p.copy(gauges = p.gauges + TP_V2_ENGINE.filter { g -> p.gauges.none { it.pid == g.pid } })
                        TpPids.GEARBOX -> p.copy(gauges = p.gauges + TP_V2_GEARBOX.filter { g -> p.gauges.none { it.pid == g.pid } })
                        else -> p
                    }
                }
                save(pages)
            }
            splitTpPagesOnce()
            return
        }
        prefs.edit().putBoolean(KEY_TP_PAGES_V2, true).apply()
        prefs.edit().putBoolean(KEY_TP_PAGES, true).apply()
        fun g(ecu: String, group: Int, field: Int, st: GaugeStyle) = GaugeConf(ecu, TpPids.pid(group, field), st)
        val gearbox = DashPage(
            UUID.randomUUID().toString(), "Коробка", TpPids.GEARBOX,
            listOf(g(TpPids.GEARBOX, 22, 2, GaugeStyle.NUMBER), g(TpPids.GEARBOX, 22, 1, GaugeStyle.NUMBER), g(TpPids.GEARBOX, 11, 1, GaugeStyle.BAR)) + TP_V2_GEARBOX,
        )
        val boost = DashPage(
            UUID.randomUUID().toString(), "Наддув и откаты", TpPids.ENGINE,
            listOf(
                g(TpPids.ENGINE, 115, 4, GaugeStyle.DIAL), g(TpPids.ENGINE, 115, 3, GaugeStyle.NUMBER), g(TpPids.ENGINE, 115, 1, GaugeStyle.NUMBER),
                g(TpPids.ENGINE, 20, 1, GaugeStyle.NUMBER), g(TpPids.ENGINE, 20, 2, GaugeStyle.NUMBER),
                g(TpPids.ENGINE, 20, 3, GaugeStyle.NUMBER), g(TpPids.ENGINE, 20, 4, GaugeStyle.NUMBER),
            ) + TP_V2_ENGINE,
        )
        save(_pages.value + gearbox + boost)
        splitTpPagesOnce()
    }

    /**
     * v3: каждая группа TP2.0 читается ~0,33 с, поэтому на экране — по возможности одна группа (запись 26.10.2026:
     * 3 группы на экране → значение обновлялось ~раз в секунду). Двигатель: 115 «Наддув», 20 «Откаты»,
     * остальное — «Воздух и угол»/«Группа N»; коробка: 26 — отдельный экран. Один раз; вид приборов сохраняется.
     */
    private fun splitTpPagesOnce() {
        if (prefs.getBoolean(KEY_TP_PAGES_V3, false)) return
        prefs.edit().putBoolean(KEY_TP_PAGES_V3, true).apply()
        save(TpPageSplit.splitTpPages(_pages.value))
    }

    object TpPageSplit {
        fun splitTpPages(pages: List<DashPage>): List<DashPage> = pages.flatMap { p ->
            when (p.ecu) {
                TpPids.ENGINE -> {
                    val byGroup = p.gauges.groupBy { TpPids.group(it.pid) }
                    if (byGroup.size <= 1) return@flatMap listOf(p)
                    val mainGroup = if (115 in byGroup) 115 else byGroup.keys.first()
                    listOf(p.copy(title = if (mainGroup == 115) "Наддув" else p.title, gauges = byGroup.getValue(mainGroup))) +
                        byGroup.filterKeys { it != mainGroup }.map { (g, list) ->
                            DashPage(UUID.randomUUID().toString(), titleForGroup(g), TpPids.ENGINE, list)
                        }
                }
                TpPids.GEARBOX -> {
                    val temps = p.gauges.filter { TpPids.group(it.pid) == 26 }
                    if (temps.isEmpty() || temps.size == p.gauges.size) listOf(p)
                    else listOf(p.copy(gauges = p.gauges - temps.toSet()), DashPage(UUID.randomUUID().toString(), "Температуры сцеплений", TpPids.GEARBOX, temps))
                }
                else -> listOf(p)
            }
        }

        private fun titleForGroup(g: Int?) = when (g) {
            20 -> "Откаты"
            3 -> "Воздух и угол"
            else -> "Группа $g"
        }
    }

    private fun save(pages: List<DashPage>) {
        _pages.value = pages
        prefs.edit().putString(KEY_PAGES, toJson(pages)).apply()
    }

    private fun load(): List<DashPage>? = prefs.getString(KEY_PAGES, null)?.let { runCatching { fromJson(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }

    companion object {
        private const val KEY_PAGES = "pages"
        private const val KEY_KNOWN = "known_ecus"
        private const val KEY_CAN_PAGE = "can_page_added"
        private const val KEY_CAN_PAGE_V2 = "can_page_v2"
        private const val KEY_CLUSTER_PAGE = "cluster_page"
        private const val KEY_TP_PAGES = "tp_pages"
        private const val KEY_TP_PAGES_V2 = "tp_pages_v2"
        private const val KEY_TP_PAGES_V3 = "tp_pages_v3"

        private val TP_V2_ENGINE = listOf(
            GaugeConf(TpPids.ENGINE, TpPids.pid(115, TpPids.BOOST_GAUGE), GaugeStyle.BAR),
            GaugeConf(TpPids.ENGINE, TpPids.pid(115, TpPids.BOOST_DEFICIT), GaugeStyle.NUMBER),
        )
        private val TP_V2_GEARBOX = (1..4).map { GaugeConf(TpPids.GEARBOX, TpPids.pid(26, it), GaugeStyle.NUMBER) }

        private val CAN_DEFAULT = listOf(
            CanPids.RPM to GaugeStyle.DIAL, CanPids.SPEED to GaugeStyle.DIAL,
            CanPids.SELECTOR to GaugeStyle.NUMBER, CanPids.BRAKE to GaugeStyle.NUMBER,
            CanPids.COOLANT to GaugeStyle.BAR, CanPids.OIL to GaugeStyle.BAR,
            CanPids.BOOST to GaugeStyle.TREND, CanPids.VOLTAGE to GaugeStyle.NUMBER,
            CanPids.OUTSIDE to GaugeStyle.NUMBER, CanPids.FUEL to GaugeStyle.BAR,
            CanPids.ODOMETER to GaugeStyle.NUMBER, CanPids.DOORS to GaugeStyle.NUMBER,
            CanPids.STEERING to GaugeStyle.NUMBER,
        ).map { (pid, st) -> GaugeConf(CanPids.CAN_ECU, pid, st) }

        private val DEFAULT_STYLES = mapOf(
            0x0C to GaugeStyle.DIAL, 0x0D to GaugeStyle.DIAL, 0x05 to GaugeStyle.BAR,
            0x04 to GaugeStyle.BAR, 0x11 to GaugeStyle.BAR, 0x5C to GaugeStyle.BAR,
        )

        fun styleFor(pid: Int) = if (pid in Pids.RANGES) DEFAULT_STYLES[pid] ?: GaugeStyle.NUMBER else GaugeStyle.NUMBER

        fun defaultEnginePage() = DashPage("engine", "Двигатель", "7E8", Pids.DEFAULT_SELECTION.sortedBy { Pids.DEFAULT_SELECTION.indexOf(it) }.map { GaugeConf("7E8", it, styleFor(it)) })

        fun defaultGauges(ecu: String, supported: Set<Int>) =
            Pids.DEFAULT_SELECTION.filter { it in supported }.map { GaugeConf(ecu, it, styleFor(it)) }

        /** «Двигатель» — только по признакам (топливные коррекции/угол опережения), иначе честно «Блок ID». */
        fun titleFor(ecu: String, supported: Set<Int>) =
            if (0x06 in supported || 0x0E in supported) "Двигатель" else "Блок $ecu"

        fun toJson(pages: List<DashPage>): String = JSONArray().apply {
            pages.forEach { p ->
                put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("title", p.title)
                        put("ecu", p.ecu ?: JSONObject.NULL)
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
                )
            }
        }
    }
}
