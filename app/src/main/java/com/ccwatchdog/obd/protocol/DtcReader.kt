package com.ccwatchdog.obd.protocol

import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse

/** Коды одного ЭБУ по видам. Значение null — ЭБУ не ответил на этот сервис (это НЕ «ошибок нет»). */
data class EcuDtcs(val ecu: String, val lists: Map<DtcKind, DtcList?>)

data class FreezeFrame(val ecu: String, val dtc: String, val values: List<Pair<Int, Double>>)

data class DtcReadResult(
    val atMillis: Long,
    val ecus: List<EcuDtcs>,
    val monitor: MonitorStatus?,
    val monitorEcu: String?,
    val freezeFrame: FreezeFrame?,
    /** Сервисы, на которые не пришло ни одного ответа (NO DATA, тайм-аут, ошибка). */
    val notes: List<String>,
    val disconnected: Boolean = false,
)

sealed interface ClearResult {
    /** ЭБУ, подтвердившие очистку (ответ 44), и отказавшие (7F 04 NRC). */
    data class Answered(val acked: List<String>, val rejected: Map<String, Int>) : ClearResult
    data class NoAnswer(val reason: String) : ClearResult
}

/**
 * Чтение кодов по стандарту OBD-II: 0101 (MIL, готовность), 03 (сохранённые), 07 (ожидающие),
 * 0A (постоянные), 02 (стоп-кадр). Все запросы — только чтение.
 * Очистка (04) — отдельный метод, вызывается только после явного подтверждения пользователя, без повторов.
 */
class DtcReader(private val proto: AdapterProtocol, private val clock: () -> Long = System::currentTimeMillis) {

    suspend fun read(primaryEcu: String?): DtcReadResult {
        val notes = mutableListOf<String>()
        proto.send("ATH1", 2000, 1)

        var monitor: MonitorStatus? = null
        var monitorEcu: String? = null
        when (val r = proto.send("0101", 3000, 1)) {
            is AdapterResponse.Lines -> {
                val frames = Mode01Parser.parse(r.lines, 0x01)
                val f = frames.firstOrNull { it.ecu == primaryEcu } ?: frames.firstOrNull()
                monitor = f?.let { MonitorStatus.decode(it.data) }
                monitorEcu = f?.ecu
            }
            is AdapterResponse.Disconnected -> return disconnected(notes)
            else -> notes += "0101 (MIL/готовность): ${describe(r)}"
        }

        val byEcu = LinkedHashMap<String, MutableMap<DtcKind, DtcList?>>()
        for (kind in DtcKind.entries) {
            val cmd = "%02X".format(kind.service)
            when (val r = proto.send(cmd, 4000, 0)) {
                is AdapterResponse.Lines -> IsoTp.assemble(r.lines).forEach { (ecu, payloads) ->
                    val parsed = payloads.firstNotNullOfOrNull { DtcParser.parse(kind, it) }
                    byEcu.getOrPut(ecu) { mutableMapOf() }[kind] = parsed
                }
                is AdapterResponse.Disconnected -> return disconnected(notes)
                else -> notes += "$cmd (${kind.title.lowercase()}): ${describe(r)}"
            }
        }
        val ecus = byEcu.map { (ecu, m) -> EcuDtcs(ecu, DtcKind.entries.associateWith { m[it] }) }
            .sortedBy { if (it.ecu == primaryEcu) "" else it.ecu }

        val ff = readFreezeFrame(primaryEcu ?: monitorEcu, notes)
        return DtcReadResult(clock(), ecus, monitor, monitorEcu, ff, notes)
    }

    private suspend fun readFreezeFrame(ecu: String?, notes: MutableList<String>): FreezeFrame? {
        if (ecu == null) return null
        fun payload(r: AdapterResponse): IntArray? =
            (r as? AdapterResponse.Lines)?.let { IsoTp.assemble(it.lines)[ecu]?.firstOrNull() }?.takeIf { it.isNotEmpty() && it[0] == 0x42 }

        // 02 02 00 — код, вызвавший стоп-кадр №0. 0000 — стоп-кадра нет.
        val dtcP = payload(proto.send("020200", 3000, 0)) ?: return null
        if (dtcP.size < 5 || (dtcP[3] == 0 && dtcP[4] == 0)) return null
        val dtc = DtcParser.code(dtcP[3], dtcP[4])

        val mask = payload(proto.send("020000", 3000, 0))
        if (mask == null || mask.size < 7) {
            notes += "стоп-кадр: список параметров не получен"
            return FreezeFrame(ecu, dtc, emptyList())
        }
        val supported = Mode01Parser.supported(0x00, mask.copyOfRange(3, 7))
        val values = mutableListOf<Pair<Int, Double>>()
        for (pid in supported.filter { it in Pids.all && it != 0x01 && it != 0x02 }.sorted().take(16)) {
            val p = payload(proto.send("02%02X00".format(pid), 2000, 0)) ?: continue
            if (p.size < 4 || p[1] != pid) continue
            Pids.decode(Pids.all.getValue(pid), p.copyOfRange(3, p.size))?.let { values += pid to it }
        }
        return FreezeFrame(ecu, dtc, values)
    }

    /** Сервис 04. Вызывать только после явного подтверждения. Без повторов (ТЗ §15). */
    suspend fun clear(): ClearResult = when (val r = proto.send("04", 6000, 0)) {
        is AdapterResponse.Lines -> {
            val acked = mutableListOf<String>()
            val rejected = mutableMapOf<String, Int>()
            IsoTp.assemble(r.lines).forEach { (ecu, payloads) ->
                payloads.forEach { p ->
                    when {
                        p.isNotEmpty() && p[0] == 0x44 -> acked += ecu
                        p.size >= 3 && p[0] == 0x7F && p[1] == 0x04 -> rejected[ecu] = p[2]
                    }
                }
            }
            if (acked.isEmpty() && rejected.isEmpty()) ClearResult.NoAnswer("ответ не разобран: ${r.raw.trim()}") else ClearResult.Answered(acked, rejected)
        }
        else -> ClearResult.NoAnswer(describe(r))
    }

    private fun disconnected(notes: List<String>) = DtcReadResult(clock(), emptyList(), null, null, null, notes + "связь потеряна", disconnected = true)

    private fun describe(r: AdapterResponse) = when (r) {
        AdapterResponse.NoData -> "нет ответа (NO DATA)"
        is AdapterResponse.Timeout -> "тайм-аут"
        is AdapterResponse.Error -> r.message
        is AdapterResponse.Disconnected -> "связь потеряна"
        is AdapterResponse.Lines -> "ответ получен"
    }

    companion object {
        /** Частые отрицательные ответы на 04 (ISO 14229 NRC). */
        fun nrcText(nrc: Int) = when (nrc) {
            0x11 -> "сервис не поддерживается"
            0x12 -> "подфункция не поддерживается"
            0x22 -> "условия не выполнены (например, двигатель работает)"
            0x31 -> "запрос вне диапазона"
            0x33 -> "доступ запрещён"
            else -> "код отказа 0x%02X".format(nrc)
        }
    }
}
