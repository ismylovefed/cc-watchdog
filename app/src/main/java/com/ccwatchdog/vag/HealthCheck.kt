package com.ccwatchdog.vag

import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import org.json.JSONArray
import org.json.JSONObject

/** Оценка — только там, где норма есть в документе (SSP 94 для сцеплений DQ200). Остальное — без оценки, по тренду. */
enum class Verdict { OK, ATTENTION }

/**
 * Пункт проверки здоровья.
 * [value] — по повторным чтениям (среднее или последнее); null — тип поля не в открытых таблицах или поле не пришло,
 * тогда только [raw] (тип A B). [status]: SUPPORTED — формула и смысл сверены на этой машине, UNVERIFIED — формула
 * из таблицы blafusel, подпись — по VCDS/SSP, на CDAB/0AM не сверена.
 */
data class HealthItem(
    val key: String,
    val system: String,
    val title: String,
    val value: Double?,
    val unit: String,
    val decimals: Int,
    val raw: String?,
    val source: String,
    val status: SupportStatus,
    val verdict: Verdict? = null,
    val note: String? = null,
) {
    val display: String get() = value?.let { "%.${decimals}f".format(it) + (if (unit.isEmpty()) "" else " $unit") } ?: "—"
}

data class HealthReport(
    val at: Long,
    val rpm: Double?,
    val coolant: Double?,
    /** Число кодов в памяти блока (любой статус); null — не прочитались. */
    val engineDtcs: Int?,
    val gearboxDtcs: Int?,
    val items: List<HealthItem>,
    val notes: List<String>,
    /** Впуск (004.4, сверено с OBD 0F) — для точки калибровки масла DSG на холодной. */
    val intake: Double? = null,
    val carId: String? = null,
    val carTitle: String? = null,
) {
    /** Мотор заведён и прогрет — только такие проверки честно сравнивать между собой. */
    val comparable: Boolean get() = (rpm ?: 0.0) >= HealthCheck.MIN_RPM && (coolant ?: 0.0) >= HealthCheck.MIN_COOLANT

    fun item(key: String) = items.firstOrNull { it.key == key }
}

/** Отличие от прошлой проверки: [diff] — для чисел, [rawChanged] — для пунктов только с байтами. */
data class HealthDelta(val previous: HealthItem, val diff: Double?, val rawChanged: Boolean)

/**
 * Проверка здоровья: группы двигателя (01) и коробки (02) по TP2.0 — только `21 xx` и чтение ошибок,
 * всё разрешено владельцем 24.10–27.10.2026. Ничего не пишет.
 * Группы двигателя — по полной выгрузке этой машины 24.10.2026 (8 полей на группу).
 */
object HealthCheck {
    const val MIN_RPM = 400.0
    const val MIN_COOLANT = 80.0
    const val ENGINE_REPEATS = 3
    val ENGINE_GROUPS = listOf(1, 4, 14, 15, 16, 32, 91, 93)
    val GEARBOX_GROUPS = listOf(11, 95, 96, 97, 115, 116, 117)

    const val ENGINE = "Двигатель"
    const val GEARBOX = "Коробка"

    private enum class Agg { MEAN, LAST }

    private data class Spec(
        val key: String,
        val system: String,
        val group: Int,
        val field: Int,
        val title: String,
        val status: SupportStatus,
        val decimals: Int,
        /** Ожидаемые типы поля; другой тип — поле не то, значение не берём (только байты). null — любой. */
        val types: Set<Int>?,
        val agg: Agg = Agg.MEAN,
        val note: String? = null,
        /** Единица, когда тип поля её не задаёт (9F — шаг 0,1 без единицы). */
        val unit: String? = null,
    )

    private val U = SupportStatus.UNVERIFIED
    private val S = SupportStatus.SUPPORTED

    private val ENGINE_SPECS = listOf(
        Spec("voltage", ENGINE, 4, 2, "Напряжение бортсети", S, 2, setOf(0x15), note = "сверено с OBD 24.10"),
        Spec("misfire_sum", ENGINE, 14, 3, "Пропуски зажигания: всего", U, 0, setOf(0x36), Agg.LAST, "подпись по VCDS (014), не сверена"),
        Spec("misfire_1", ENGINE, 15, 1, "Пропуски: цилиндр 1", U, 0, setOf(0x36), Agg.LAST, "подпись по VCDS (015), не сверена"),
        Spec("misfire_2", ENGINE, 15, 2, "Пропуски: цилиндр 2", U, 0, setOf(0x36), Agg.LAST, "подпись по VCDS (015), не сверена"),
        Spec("misfire_3", ENGINE, 15, 3, "Пропуски: цилиндр 3", U, 0, setOf(0x36), Agg.LAST, "подпись по VCDS (015), не сверена"),
        Spec("misfire_4", ENGINE, 16, 1, "Пропуски: цилиндр 4", U, 0, setOf(0x36), Agg.LAST, "подпись по VCDS (016), не сверена"),
        Spec("trim_idle", ENGINE, 32, 1, "Коррекция смеси на ХХ", U, 1, setOf(0x14), note = "подпись по VCDS (032), не сверена"),
        Spec("trim_part", ENGINE, 32, 2, "Коррекция смеси под нагрузкой", U, 1, setOf(0x14), note = "подпись по VCDS (032), не сверена"),
        Spec("cam_target", ENGINE, 91, 3, "Фазы впуска: заданный угол", U, 1, setOf(0x22), note = "подпись по VCDS (091), не сверена"),
        Spec("cam_actual", ENGINE, 91, 4, "Фазы впуска: фактический угол", U, 1, setOf(0x22), note = "подпись по VCDS (091), не сверена"),
        Spec(
            "chain", ENGINE, 93, 3, "Цепь ГРМ: положение фаз (093)", U, 1, null, Agg.LAST,
            "по VCDS для EA888 здесь отклонение фазы распредвала; тип 51 в открытых таблицах нет — только байты, сверим с ВАСЯ (093, поле 3)",
        ),
    )

    private val GEARBOX_SPECS = listOf(
        // Выше нуля формула 9F сходится (24.10), ниже — нет: после ночи при −0,5…+0,5 °C за бортом показывает −21…−24
        // (08.11, 17.11.2026). До сверки с ВАСЕЙ — «не сверено».
        Spec("dsg_oil", GEARBOX, 11, 1, "Масло коробки (G510)", U, 1, setOf(0x9F), Agg.LAST, null, unit = "°C"),
    )

    /** Пункты по прочитанным группам. [engine]/[gearbox] — все чтения каждой группы по порядку. */
    fun build(
        at: Long,
        engine: Map<Int, List<GroupRead>>,
        gearbox: Map<Int, List<GroupRead>>,
        engineDtcs: KwpDtcRead?,
        gearboxDtcs: KwpDtcRead?,
        notes: List<String>,
        oil: DsgOilCalibration.Formula = DsgOilCalibration.current,
    ): HealthReport {
        val out = mutableListOf<HealthItem>()
        val allNotes = notes.toMutableList()
        fun failures(block: String, reads: Map<Int, List<GroupRead>>) = reads.forEach { (g, list) ->
            if (list.none { it is GroupRead.Ok }) {
                allNotes += "$block, группа %03d: ".format(g) + when (val r = list.lastOrNull()) {
                    is GroupRead.Negative -> KwpGroups.negativeText(r.code)
                    is GroupRead.Failed -> r.reason
                    else -> "нет ответа"
                }
            }
        }
        failures(ENGINE, engine)
        failures(GEARBOX, gearbox)

        ENGINE_SPECS.forEach { out += item(it, engine) }
        val target = out.firstOrNull { it.key == "cam_target" }?.value
        val actual = out.firstOrNull { it.key == "cam_actual" }?.value
        val camIdx = out.indexOfFirst { it.key == "cam_actual" }
        if (camIdx >= 0) {
            out.add(
                camIdx + 1,
                HealthItem(
                    "cam_dev", ENGINE, "Фазы впуска: фактический − заданный", if (target != null && actual != null) actual - target else null,
                    "° кв", 1, null, "01 · 091.4 − 091.3", U, note = "расчёт; на ХХ должно быть близко к нулю",
                ),
            )
        }
        out += dtcItem("engine_dtc", ENGINE, "Ошибки двигателя", "01 · KWP 18", engineDtcs)

        GEARBOX_SPECS.forEach { out += item(it, gearbox, oil) }
        val last = gearbox.mapValues { (_, l) -> l.lastOrNull { it is GroupRead.Ok } ?: l.last() }
        val (r1, r2) = KwpGroups.clutchReserve(last)
        val (g1, g2) = KwpGroups.clutchGap(last)
        out += clutch("k1_reserve", "K1: запас хода", r1, "02 · 097.2 − 096.3", 1.0)
        out += clutch("k2_reserve", "K2: запас хода", r2, "02 · 117.2 − 116.3", 1.0)
        out += clutch("k1_gap", "K1: зазор", g1, "02 · 095.1 − 097.1", 2.0)
        out += clutch("k2_gap", "K2: зазор", g2, "02 · 115.1 − 117.1", 2.0)
        out += dtcItem("gearbox_dtc", GEARBOX, "Ошибки коробки", "02 · KWP 18", gearboxDtcs)

        val rpm = mean(engine[1], 1, setOf(0x01))
        val coolant = mean(engine[1], 2, setOf(0x05))
        if (engine.isNotEmpty()) {
            when {
                rpm == null || rpm < MIN_RPM -> allNotes += "мотор не заведён — коррекции, фазы и пропуски не показательны; с другими проверками не сравниваем"
                coolant == null || coolant < MIN_COOLANT -> allNotes += "мотор не прогрет (ОЖ ниже ${MIN_COOLANT.toInt()} °C) — с другими проверками не сравниваем"
            }
        }
        return HealthReport(at, rpm, coolant, count(engineDtcs), count(gearboxDtcs), out, allNotes, intake = mean(engine[4], 4, setOf(0x05)))
    }

    /** Сравнение с прошлой проверкой по ключам пунктов. */
    fun compare(current: HealthReport, previous: HealthReport?): Map<String, HealthDelta> {
        previous ?: return emptyMap()
        return current.items.mapNotNull { c ->
            val p = previous.item(c.key) ?: return@mapNotNull null
            val diff = if (c.value != null && p.value != null) c.value - p.value else null
            c.key to HealthDelta(p, diff, c.value == null && c.raw != null && p.raw != null && c.raw != p.raw)
        }.toMap()
    }

    /** Прошлая проверка для сравнения: самая свежая из более ранних, и только в тех же условиях (прогретый мотор) и на той же машине. */
    fun previousFor(current: HealthReport, history: List<HealthReport>): HealthReport? =
        if (!current.comparable) null
        else history.filter {
            it.at < current.at && it.comparable && (current.carId == null || it.carId == null || it.carId == current.carId)
        }.maxByOrNull { it.at }

    /** Точка калибровки масла DSG, если проверка была на холодной после стоянки ([DsgOilCalibration.coldPoint]). */
    fun oilPoint(r: HealthReport): DsgOilCalibration.Point? = DsgOilCalibration.coldPoint(
        DsgOilCalibration.rawFromText(r.item("dsg_oil")?.raw), r.coolant, r.intake, null, r.at, "холодный пуск, проверка здоровья",
    )

    private fun item(s: Spec, reads: Map<Int, List<GroupRead>>, oil: DsgOilCalibration.Formula = DsgOilCalibration.TABLE): HealthItem {
        val fields = reads[s.group].orEmpty().mapNotNull { (it as? GroupRead.Ok)?.fields?.getOrNull(s.field - 1) }
        val good = fields.filter { s.types == null || it.type in s.types }
        val isOil = s.key == "dsg_oil"
        val nums = if (isOil) good.mapNotNull { DsgOilCalibration.value(it, oil) } else good.mapNotNull { it.number }
        val value = when {
            nums.isEmpty() -> null
            s.agg == Agg.LAST -> nums.last()
            else -> nums.average()
        }
        val unit = s.unit ?: good.lastOrNull()?.decode()?.second?.takeIf { it != "биты" } ?: ""
        val wrongType = fields.isNotEmpty() && good.isEmpty()
        val typeNote = if (wrongType) "тип поля %02X не тот, что ожидали".format(fields.last().type) else null
        val note = listOfNotNull(s.note, oil.text.takeIf { isOil }, typeNote).joinToString("; ").ifEmpty { null }
        val block = if (s.system == ENGINE) "01" else "02"
        return HealthItem(s.key, s.system, s.title, value, unit, s.decimals, fields.lastOrNull()?.raw, "$block · %03d.%d".format(s.group, s.field), s.status, note = note)
    }

    private fun clutch(key: String, title: String, v: Double?, source: String, norm: Double) = HealthItem(
        key, GEARBOX, title, v, "мм", 1, null, source, SupportStatus.UNVERIFIED,
        verdict = v?.let { if (it > norm) Verdict.OK else Verdict.ATTENTION },
        note = "норма > ${"%.0f".format(norm)} мм по Škoda SSP 94; на этой машине не сверено",
    )

    private fun dtcItem(key: String, system: String, title: String, source: String, r: KwpDtcRead?) = HealthItem(
        key, system, title, count(r)?.toDouble(), "", 0, null, source,
        if (r is KwpDtcRead.Ok) SupportStatus.SUPPORTED else SupportStatus.ERROR,
        note = when (r) {
            is KwpDtcRead.Ok -> r.codes.joinToString(", ") { c -> c.pCode ?: c.number }.ifEmpty { null }
            is KwpDtcRead.Negative -> "блок отказал: %02X".format(r.code)
            is KwpDtcRead.Failed -> r.reason
            null -> "не читались"
        },
    )

    private fun count(r: KwpDtcRead?) = (r as? KwpDtcRead.Ok)?.codes?.size

    private fun mean(reads: List<GroupRead>?, field: Int, types: Set<Int>): Double? =
        reads.orEmpty().mapNotNull { (it as? GroupRead.Ok)?.fields?.getOrNull(field - 1) }
            .filter { it.type in types }.mapNotNull { it.number }.takeIf { it.isNotEmpty() }?.average()

    /** Текст для отправки диагносту/в чат: значения, байты, источник, отличие от прошлой проверки. */
    fun text(r: HealthReport, previous: HealthReport?, version: String, date: (Long) -> String): String = buildString {
        val deltas = compare(r, previous)
        appendLine("CC Watchdog $version — проверка здоровья")
        appendLine("Время: ${date(r.at)}")
        appendLine(
            "Условия: обороты ${r.rpm?.let { "%.0f".format(it) } ?: "—"}, ОЖ ${r.coolant?.let { "%.0f °C".format(it) } ?: "—"}" +
                if (r.comparable) "" else " — НЕ для сравнения",
        )
        appendLine(previous?.let { "Сравнение с проверкой ${date(it.at)}" } ?: "Прошлой проверки для сравнения нет")
        appendLine("Только чтение (KWP 21 xx, 18). Формулы — таблица blafusel; «не сверено» — подпись поля по VCDS/SSP.")
        for (sys in listOf(ENGINE, GEARBOX)) {
            appendLine()
            appendLine(sys.uppercase())
            r.items.filter { it.system == sys }.forEach { i ->
                val d = deltas[i.key]
                val delta = when {
                    d?.diff != null && d.diff != 0.0 -> " (было ${d.previous.display}, %+.${i.decimals}f)".format(d.diff)
                    d?.rawChanged == true -> " (было [${d.previous.raw}])"
                    else -> ""
                }
                val verdict = when (i.verdict) { Verdict.OK -> " — норма"; Verdict.ATTENTION -> " — ВНИМАНИЕ"; null -> "" }
                val trust = if (i.status == SupportStatus.UNVERIFIED) " · не сверено" else ""
                appendLine("- ${i.title}: ${i.display}${i.raw?.let { " [$it]" } ?: ""}$delta$verdict · ${i.source}$trust")
                i.note?.let { appendLine("    $it") }
            }
        }
        if (r.notes.isNotEmpty()) {
            appendLine()
            appendLine("Замечания:")
            r.notes.forEach { appendLine("- $it") }
        }
    }

    // ---------- хранение ----------

    fun toJson(list: List<HealthReport>): String = JSONArray().apply { list.forEach { put(reportJson(it)) } }.toString()

    fun fromJson(s: String?): List<HealthReport> = runCatching {
        val a = JSONArray(s ?: return emptyList())
        (0 until a.length()).mapNotNull { i -> runCatching { report(a.getJSONObject(i)) }.getOrNull() }
    }.getOrDefault(emptyList())

    private fun reportJson(r: HealthReport) = JSONObject()
        .put("at", r.at).put("rpm", r.rpm ?: JSONObject.NULL).put("coolant", r.coolant ?: JSONObject.NULL)
        .put("edtc", r.engineDtcs ?: JSONObject.NULL).put("gdtc", r.gearboxDtcs ?: JSONObject.NULL).put("intake", r.intake ?: JSONObject.NULL)
        .put("carId", r.carId ?: JSONObject.NULL).put("carTitle", r.carTitle ?: JSONObject.NULL)
        .put("notes", JSONArray(r.notes))
        .put(
            "items",
            JSONArray().apply {
                r.items.forEach { i ->
                    put(
                        JSONObject().put("key", i.key).put("system", i.system).put("title", i.title)
                            .put("value", i.value ?: JSONObject.NULL).put("unit", i.unit).put("dec", i.decimals)
                            .put("raw", i.raw ?: JSONObject.NULL).put("source", i.source).put("status", i.status.name)
                            .put("verdict", i.verdict?.name ?: JSONObject.NULL).put("note", i.note ?: JSONObject.NULL),
                    )
                }
            },
        )

    private fun JSONObject.dbl(k: String) = if (!has(k) || isNull(k)) null else getDouble(k)
    private fun JSONObject.str(k: String) = if (!has(k) || isNull(k)) null else getString(k)

    private fun report(o: JSONObject): HealthReport {
        val items = o.getJSONArray("items")
        val notes = o.optJSONArray("notes")
        return HealthReport(
            at = o.getLong("at"), rpm = o.dbl("rpm"), coolant = o.dbl("coolant"),
            engineDtcs = o.dbl("edtc")?.toInt(), gearboxDtcs = o.dbl("gdtc")?.toInt(),
            items = (0 until items.length()).map { i ->
                val j = items.getJSONObject(i)
                HealthItem(
                    j.getString("key"), j.getString("system"), j.getString("title"), j.dbl("value"), j.getString("unit"), j.getInt("dec"),
                    j.str("raw"), j.getString("source"),
                    runCatching { SupportStatus.valueOf(j.getString("status")) }.getOrDefault(SupportStatus.UNVERIFIED),
                    j.str("verdict")?.let { v -> runCatching { Verdict.valueOf(v) }.getOrNull() }, j.str("note"),
                )
            },
            notes = notes?.let { n -> (0 until n.length()).map { n.getString(it) } }.orEmpty(),
            intake = o.dbl("intake"),
            carId = o.str("carId"),
            carTitle = o.str("carTitle"),
        )
    }
}

/** Прогон проверки внутри [com.ccwatchdog.obd.protocol.LiveDataEngine.exclusive]: сначала двигатель, потом коробка. */
class HealthCheckRunner(private val proto: AdapterProtocol, private val log: ExchangeLog, private val clock: () -> Long = System::currentTimeMillis) {
    /** Что было при открытии каналов — для отчёта. */
    val trace = mutableListOf<String>()

    suspend fun run(progress: (String) -> Unit): HealthReport {
        val notes = mutableListOf<String>()
        val engine = linkedMapOf<Int, MutableList<GroupRead>>()
        val gearbox = linkedMapOf<Int, MutableList<GroupRead>>()
        var engineDtcs: KwpDtcRead? = null
        var gearboxDtcs: KwpDtcRead? = null

        progress("двигатель: открытие канала…")
        val er = Tp20GroupReader(proto, log)
        er.session(0x01) { s ->
            for (round in 1..HealthCheck.ENGINE_REPEATS) {
                HealthCheck.ENGINE_GROUPS.forEach { g ->
                    progress("двигатель: группа %03d, проход $round из ${HealthCheck.ENGINE_REPEATS}".format(g))
                    engine.getOrPut(g) { mutableListOf() } += s.read(g)
                }
            }
            progress("двигатель: ошибки…")
            engineDtcs = s.readDtcs()
        }.onFailure { notes += "${HealthCheck.ENGINE}: ${it.message}" }
        trace += er.trace.map { "01: $it" }

        progress("коробка: открытие канала…")
        val gr = Tp20GroupReader(proto, log)
        gr.session(0x02) { s ->
            HealthCheck.GEARBOX_GROUPS.forEach { g ->
                progress("коробка: группа %03d".format(g))
                gearbox.getOrPut(g) { mutableListOf() } += s.read(g)
            }
            progress("коробка: ошибки…")
            gearboxDtcs = s.readDtcs()
        }.onFailure { notes += "${HealthCheck.GEARBOX}: ${it.message}" }
        trace += gr.trace.map { "02: $it" }

        return HealthCheck.build(clock(), engine, gearbox, engineDtcs, gearboxDtcs, notes)
    }
}
