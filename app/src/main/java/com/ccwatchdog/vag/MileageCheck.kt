package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Запись пробега в группе измерений блока: поле типа 24, шаг 10 км. Что означает само поле, не сверено. */
data class MileageMark(val address: Int, val group: Int, val field: Int, val km: Int) {
    val source: String get() = "%03d.%d".format(group, this.field)
}

/** Одинаковые значения одного блока — одной строкой. */
data class MileageRow(val km: Int, val sources: String)

/** С чем сравниваем записи блоков. */
data class MileageRef(val km: Int, val source: String)

data class MileageReport(
    val at: Long,
    /** Щиток, DID 2203 × 10 км — сверен со щитком 3C8920880M на Passat CC. */
    val clusterKm: Int?,
    val clusterPart: String?,
    /** Одометр с шины CAN (65D), если она слушалась во время проверки. */
    val canKm: Int?,
    val marks: List<MileageMark>,
    val notes: List<String>,
) {
    /** DID 2203 сверен на щитке 3C8920880M этой машины; у другого щитка там может лежать что угодно — с ним не сравниваем. */
    val clusterKnown: Boolean get() = clusterPart == MileageCheck.CLUSTER_PART

    val clusterSource: String
        get() = "DID 2203, " + when {
            clusterKnown -> "сверен на ${MileageCheck.CLUSTER_PART}"
            clusterPart != null -> "другой щиток ($clusterPart) — может быть не пробег"
            else -> "щиток не опознан — может быть не пробег"
        }

    /** Вписанное с щитка → шина CAN → DID знакомого щитка. null — сравнивать не с чем. */
    fun reference(manual: Int?): MileageRef? = when {
        manual != null -> MileageRef(manual, "вписан вручную")
        canKm != null -> MileageRef(canKm, "шина CAN")
        clusterKm != null && clusterKnown -> MileageRef(clusterKm, "ответ щитка ${MileageCheck.CLUSTER_PART}")
        else -> null
    }

    val max: MileageMark? get() = marks.maxByOrNull { it.km }

    fun maxOf(address: Int): Int? = marks.filter { it.address == address }.maxOfOrNull { it.km }

    /** Записи блока: большие сверху. */
    fun rows(address: Int): List<MileageRow> = marks.filter { it.address == address }.groupBy { it.km }.toSortedMap(reverseOrder())
        .map { (km, list) -> MileageRow(km, list.joinToString(", ") { it.source }) }
}

/**
 * Проверка пробега: записи в двигателе и коробке против щитка. Только чтение (21 xx у 01/02, 22 у щитка 17).
 * Оценки «скручен / не скручен» нет: порога в документах нет, а смысл полей не сверен. На этой машине 24.10.2026
 * поле 109.1 коробки было на 450 км больше одометра.
 */
object MileageCheck {
    const val ENGINE = 0x01
    const val GEARBOX = 0x02
    val BLOCKS = listOf(ENGINE to "Двигатель", GEARBOX to "Коробка")

    /** Группы, где у этой машины нашлись поля пробега (полные выгрузки 24.10.2026, CDAB и DQ200). */
    val GROUPS = mapOf(
        ENGINE to listOf(85, 93),
        GEARBOX to listOf(28, 43, 52, 53, 55, 58, 63, 73, 78, 108, 109),
    )

    /** У другого блока номера могут отличаться — тогда перебор всех групп. */
    val ALL_GROUPS = 1..127

    /** 07.11.2026 щиток 3C8920880M: 2203 = «49 86» → 188 220 км. С одометром не сверено. */
    const val CLUSTER_DID = 0x2203
    const val CLUSTER_PART = "3C8920880M"

    const val HINT = "Запись на тысячи километров больше щитка — повод разбираться. Небольшая разница ничего не доказывает: " +
        "что значат отдельные поля, не сверено. Совпадение — тоже не гарантия: текущий пробег блоки, скорее всего, получают от щитка, " +
        "а сам блок могли заменить."

    /** 24 FF FF и 24 00 00 — пустое поле, не пробег. */
    fun km(f: GroupField): Int? {
        val w = f.a * 256 + f.b
        return if (f.type != 0x24 || w == 0 || w == 0xFFFF) null else w * 10
    }

    fun marks(address: Int, reads: Collection<GroupRead>): List<MileageMark> =
        reads.filterIsInstance<GroupRead.Ok>().flatMap { r ->
            r.fields.mapIndexedNotNull { i, f -> km(f)?.let { MileageMark(address, r.group, i + 1, it) } }
        }

    /** Данные DID 2203 (после 62 22 03): два байта × 10 км; другая длина — не тот формат. */
    fun clusterKm(data: List<Int>): Int? = if (data.size != 2) null else (data[0] * 256 + data[1]).takeIf { it != 0 && it != 0xFFFF }?.times(10)

    /** «187 410» */
    fun format(km: Int): String = km.toString().reversed().chunked(3).joinToString(" ").reversed()

    /** Разница со щитком: «+450 км», «−20 км», «как на щитке». */
    fun delta(km: Int, ref: MileageRef): String = (km - ref.km).let { d ->
        if (d == 0) "как на щитке" else (if (d > 0) "+" else "−") + format(kotlin.math.abs(d)) + " км"
    }

    fun text(r: MileageReport, manual: Int?, version: String, date: (Long) -> String): String = buildString {
        val ref = r.reference(manual)
        appendLine("CC Watchdog $version — проверка пробега")
        appendLine("Время: ${date(r.at)}")
        appendLine("Только чтение (KWP 21 xx, UDS 22).")
        appendLine()
        appendLine("ЩИТОК")
        manual?.let { appendLine("- вписан вручную: ${format(it)} км") }
        r.canKm?.let { appendLine("- шина CAN: ${format(it)} км") }
        appendLine("- ответ щитка: " + (r.clusterKm?.let { "${format(it)} км (${r.clusterSource})" } ?: "нет"))
        appendLine(ref?.let { "Сравниваем с: ${format(it.km)} км (${it.source})" } ?: "Сравнивать не с чем: впишите пробег со щитка")
        r.max?.let { m -> appendLine("Самая большая запись: ${format(m.km)} км (%02X · ${m.source})".format(m.address) + (ref?.let { ", ${delta(m.km, it)}" } ?: "")) }
        for ((address, title) in BLOCKS) {
            appendLine()
            appendLine("${title.uppercase()} (%02X)".format(address))
            val rows = r.rows(address)
            if (rows.isEmpty()) appendLine("- записей пробега нет")
            rows.forEach { appendLine("- ${format(it.km)} км" + (ref?.let { x -> " (${delta(it.km, x)})" } ?: "") + " · ${it.sources}") }
        }
        if (r.notes.isNotEmpty()) {
            appendLine()
            appendLine("Замечания:")
            r.notes.forEach { appendLine("- $it") }
        }
        appendLine()
        appendLine(HINT)
    }
}

/** Прогон внутри [com.ccwatchdog.obd.protocol.LiveDataEngine.exclusive]: щиток (UDS), двигатель и коробка (TP2.0). */
class MileageCheckRunner(private val proto: AdapterProtocol, private val log: ExchangeLog, private val clock: () -> Long = System::currentTimeMillis) {
    private val notes = mutableListOf<String>()

    /** Что было при открытии каналов — для отчёта. */
    val trace = mutableListOf<String>()

    suspend fun run(canKm: Int?, progress: (String) -> Unit): MileageReport {
        progress("щиток…")
        val (km, part) = readCluster()
        val marks = MileageCheck.BLOCKS.flatMap { (address, title) -> readBlock(address, title, progress) }
        return MileageReport(clock(), km, part, canKm, marks, notes.toList())
    }

    private suspend fun readCluster(): Pair<Int?, String?> {
        val uds = UdsClient(proto)
        try {
            if (!uds.open(VagModules.ALL.first { it.address == 0x17 })) {
                notes += "Щиток: адаптер не принял настройки"
                return null to null
            }
            val part = (uds.readDid(UdsDid.SPARE_PART) as? UdsResult.Ok)?.let { UdsClient.didText(it.payload) }
            val km = when (val r = uds.readDid(MileageCheck.CLUSTER_DID)) {
                is UdsResult.Ok -> r.payload.drop(3).let { d ->
                    MileageCheck.clusterKm(d) ?: null.also { notes += "Щиток: непонятный ответ " + d.joinToString(" ") { "%02X".format(it) } }
                }
                is UdsResult.Negative -> null.also { notes += "Щиток: ${UdsClient.nrcText(r.nrc)}" }
                is UdsResult.NoAnswer -> null.also { notes += "Щиток: ${r.reason}" }
                UdsResult.Disconnected -> null.also { notes += "Щиток: связь потеряна" }
            }
            return km to part
        } finally {
            withContext(NonCancellable) { runCatching { uds.close() } }
        }
    }

    private suspend fun readBlock(address: Int, title: String, progress: (String) -> Unit): List<MileageMark> {
        val reads = linkedMapOf<Int, GroupRead>()
        val known = MileageCheck.GROUPS.getValue(address)
        val reader = Tp20GroupReader(proto, log)
        progress("$title: открытие канала…")
        reader.session(address) { s ->
            for (g in known) {
                progress("$title: группа %03d".format(g))
                reads[g] = s.read(g)
            }
            // Блок отвечает, но пробега в известных группах нет (другой мотор или коробка) — ищем во всех.
            if (MileageCheck.marks(address, reads.values).isEmpty() && reads.values.any { it !is GroupRead.Failed }) {
                notes += "$title: в известных группах пробега нет, просмотрены все"
                var silent = 0
                for (g in MileageCheck.ALL_GROUPS - known.toSet()) {
                    progress("$title: поиск, группа %03d из ${MileageCheck.ALL_GROUPS.last}".format(g))
                    val r = s.read(g)
                    reads[g] = r
                    silent = if (r is GroupRead.Failed) silent + 1 else 0
                    if (silent >= MAX_SILENT) {
                        notes += "$title: блок замолчал на группе %03d, поиск остановлен".format(g)
                        break
                    }
                }
            }
        }.onFailure { notes += "$title: ${it.message}" }
        reads.values.filterIsInstance<GroupRead.Failed>().takeIf { it.isNotEmpty() }?.let { f ->
            notes += "$title: не прочитались группы " + f.joinToString(", ") { "%03d".format(it.group) }
        }
        trace += reader.trace.map { "%02X: $it".format(address) }
        return MileageCheck.marks(address, reads.values)
    }

    private companion object {
        const val MAX_SILENT = 5
    }
}
