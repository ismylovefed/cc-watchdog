package com.ccwatchdog.obd.protocol

/**
 * Описания кодов ошибок из двух баз в ресурсах (dtc/, собраны 27.10.2026):
 * - vag_ru.tsv — коды VAG по вики Ross-Tech (VCDS) и коды DQ200 от ремонтников мехатроника; номера записи через «|»:
 *   VAG-COM (5 цифр), P-код, 6 цифр (P-код в шестнадцатеричном виде, как у MED17/DQ200);
 * - sae_ru.tsv — общие коды SAE J2012 (P0/P2/P3/U0).
 * Сначала ищется в базе VAG (там названия деталей VW: G28, N75…), затем в общей. Трактовка у конкретного блока может отличаться.
 */
object DtcDescriptions {
    const val SOURCE = "SAE J2012 (общий код)"

    data class Entry(val text: String, val source: String)

    fun describe(code: String): String? = lookup(code)?.text

    /** По коду вида P0300 / B10A9 / U0101. */
    fun lookup(code: String): Entry? = code.trim().uppercase().let { c -> tables.byCode[c] ?: tables.sae[c]?.let { Entry(it, SOURCE) } }

    /** По номеру VAG-COM (00513, 17978, 005488) — для блоков, у которых нет P-кода. */
    fun lookupVag(number: Int): Entry? = tables.byNumber[number]

    private class Tables(val byCode: Map<String, Entry>, val byNumber: Map<Int, Entry>, val sae: Map<String, String>)

    private val tables: Tables by lazy {
        val byCode = HashMap<String, Entry>()
        val byNumber = HashMap<Int, Entry>()
        lines("dtc/vag_ru.tsv").forEach { cols ->
            val e = Entry(cols[1], cols.getOrElse(2) { "VAG" })
            val ids = cols[0].split('|')
            val hasCode = ids.any { !it.first().isDigit() }
            ids.forEach { id ->
                when {
                    !id.first().isDigit() -> byCode.putIfAbsent(id, e)
                    // 6 цифр — тот же P-код в другом виде; по номеру ищем только старые 5-значные (и 6-значные без P-кода)
                    id.length == 5 || !hasCode -> byNumber.putIfAbsent(id.toInt(), e)
                }
            }
        }
        val sae = lines("dtc/sae_ru.tsv").associate { it[0] to it[1] }
        Tables(byCode, byNumber, sae)
    }

    private fun lines(resource: String): List<List<String>> {
        val stream = DtcDescriptions::class.java.classLoader?.getResourceAsStream(resource) ?: return emptyList()
        return stream.bufferedReader(Charsets.UTF_8).useLines { seq ->
            seq.filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }.filter { it.size >= 2 }.toList()
        }
    }
}
