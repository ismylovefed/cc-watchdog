package com.ccwatchdog.vag

import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.protocol.DtcParser
import com.ccwatchdog.obd.protocol.IsoTp

/** Результат запроса UDS. */
sealed interface UdsResult {
    data class Ok(val payload: IntArray) : UdsResult
    /** Отрицательный ответ 7F: сервис/идентификатор не поддерживается или условия не выполнены. */
    data class Negative(val nrc: Int) : UdsResult
    data class NoAnswer(val reason: String) : UdsResult
    data object Disconnected : UdsResult
}

data class UdsDtc(val code: String, val ftb: Int, val status: Int) {
    /** Код в привычном виде: SAE-код + байт типа неисправности. */
    val display: String get() = "%s %02X".format(code, ftb)

    val statusText: String
        get() = buildList {
            if (status and 0x01 != 0) add("активна сейчас")
            if (status and 0x04 != 0) add("ожидающая")
            if (status and 0x08 != 0) add("подтверждённая")
            if (status and 0x80 != 0) add("запрос MIL")
            if (isEmpty()) add("в памяти")
        }.joinToString(", ")
}

/** Стандартные идентификационные DID ISO 14229-1. Только чтение. */
object UdsDid {
    const val SPARE_PART = 0xF187
    const val SW_VERSION = 0xF189
    const val SYSTEM_NAME = 0xF197
}

/**
 * UDS (ISO 14229) поверх ISO-TP через ELM327: физический запрос на [VagModule.udsRequest],
 * приём только с [VagModule.udsResponse] (ATCRA), управление потоком на тот же ID (ATFCSH/ATFCSD/ATFCSM1).
 * Сервисы 22 (чтение DID), 19 (чтение DTC) и 14 (стирание DTC — только через [DtcClearer]).
 * Сессия не меняется, доступ не запрашивается.
 */
class UdsClient(private val proto: AdapterProtocol) {

    /** Настройка адаптера на блок. false — адаптер не принял команду (лог в журнале обмена). */
    suspend fun open(m: VagModule): Boolean {
        val req = "%03X".format(m.udsRequest)
        // ATAT0 + ATSTFF — ждать ответ до ~1 с, не полагаясь на адаптивный тайм-аут после быстрых OBD-ответов.
        for (cmd in listOf("ATCAF1", "ATH1", "ATAT0", "ATSTFF", "ATSH$req", "ATCRA%03X".format(m.udsResponse), "ATFCSH$req", "ATFCSD300000", "ATFCSM1")) {
            if (proto.send(cmd, 2000, 1) !is AdapterResponse.Lines) return false
        }
        return true
    }

    /** Возврат адаптера к обычному режиму: автоприём, стандартное управление потоком. */
    suspend fun close() {
        proto.send("ATFCSM0", 2000, 1)
        proto.send("ATAT1", 2000, 1)
        proto.send("ATST32", 2000, 1)
        proto.send("ATAR", 2000, 1)
    }

    suspend fun readDid(did: Int): UdsResult = request("22%04X".format(did), 0x62)

    suspend fun readDtcs(): Pair<UdsResult, List<UdsDtc>> {
        var r = request("1902FF", 0x59)
        // Часть блоков не принимает маску FF — повтор с «подтверждённые».
        if (r is UdsResult.Negative && r.nrc == 0x31) r = request("190208", 0x59)
        return r to ((r as? UdsResult.Ok)?.let { parseDtcs(it.payload) }.orEmpty())
    }

    /**
     * Стирание всех ошибок 14 FF FF FF (ISO 14229-1, группа «все»). Только из [DtcClearer]: подтверждение
     * пользователя, ошибки «до» прочитаны, двигатель заглушен (согласие владельца 29.10.2026). Без повторов.
     */
    suspend fun clearDtcs(): UdsResult = request("14FFFFFF", 0x54)

    private suspend fun request(cmd: String, positive: Int): UdsResult {
        // Больше ожидания адаптера (ATSTFF ≈ 1 с), иначе поздний ответ съедет на следующую команду.
        val r = proto.send(cmd, 3000, 0)
        return when (r) {
            is AdapterResponse.Lines -> interpret(r.lines, positive) ?: UdsResult.NoAnswer("ответ не разобран")
            AdapterResponse.NoData -> UdsResult.NoAnswer("нет ответа")
            is AdapterResponse.Timeout -> UdsResult.NoAnswer("тайм-аут")
            is AdapterResponse.Error -> UdsResult.NoAnswer(r.message)
            is AdapterResponse.Disconnected -> UdsResult.Disconnected
        }
    }

    companion object {
        /** Из всех кадров берётся положительный ответ; 7F xx 78 («ждите») пропускается. */
        fun interpret(lines: List<String>, positive: Int): UdsResult? {
            val payloads = IsoTp.assemble(lines).values.flatten()
            payloads.firstOrNull { it.isNotEmpty() && it[0] == positive }?.let { return UdsResult.Ok(it) }
            payloads.firstOrNull { it.size >= 3 && it[0] == 0x7F && it[2] != 0x78 }?.let { return UdsResult.Negative(it[2]) }
            return null
        }

        /** 62 F1 87 <ASCII> → строка без управляющих символов и хвостовых пробелов. */
        fun didText(payload: IntArray): String? =
            if (payload.size <= 3) null
            else payload.drop(3).filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim().ifEmpty { null }

        /** 59 02 <маска> (DTC_hi DTC_mid FTB статус)* */
        fun parseDtcs(p: IntArray): List<UdsDtc> =
            if (p.size < 3) emptyList()
            else p.drop(3).chunked(4).filter { it.size == 4 && !(it[0] == 0 && it[1] == 0 && it[2] == 0) }
                .map { UdsDtc(DtcParser.code(it[0], it[1]), it[2], it[3]) }

        fun nrcText(nrc: Int) = when (nrc) {
            0x11 -> "сервис не поддерживается"
            0x12 -> "подфункция не поддерживается"
            0x13 -> "неверная длина"
            0x22 -> "условия не выполнены"
            0x31 -> "идентификатор не поддерживается"
            0x33 -> "доступ запрещён"
            0x7F -> "сервис не поддерживается в текущей сессии"
            else -> "отказ 0x%02X".format(nrc)
        }
    }
}
