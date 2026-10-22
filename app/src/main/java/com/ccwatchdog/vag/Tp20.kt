package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse

/** Итог исследования TP2.0 для одного блока. */
sealed interface Tp20Result {
    /** Канал открыт; [identification] — ответ KWP 1A 9B (ASCII) или null, если данные не получены. */
    data class Opened(val txId: Int, val rxId: Int, val identification: String?, val note: String?) : Tp20Result
    data class Failed(val stage: String, val reason: String) : Tp20Result
    data object Disconnected : Tp20Result
}

/**
 * Исследовательский клиент VW TP2.0 (KWP2000 поверх CAN) через ELM327 в «сыром» режиме (ATCAF0).
 * Формат кадров — по общедоступному описанию протокола (не документация VW):
 *  - открытие канала: на 0x200 `[адрес, C0, 00, 10, 00, 03, 01]`, ответ на 0x200+адрес `[00, D0, rxLo, rxHi, txLo, txHi, 01]`;
 *  - параметры канала: `A0 0F 8A FF 32 FF` → `A1 …`;
 *  - данные: `1s LL LL KWP…` (1 = последний пакет, ждёт подтверждения), подтверждение `Bs`;
 *  - закрытие: `A8`.
 * Отправляется только KWP 1A 9B (чтение идентификации). Канал всегда закрывается, адаптер возвращается в обычный режим.
 * Тайминги TP2.0 жёсткие (~100 мс), через BLE-адаптер возможны срывы — это и проверяется.
 */
class Tp20Client(private val proto: AdapterProtocol, private val log: ExchangeLog) {

    suspend fun identify(m: VagModule): Tp20Result {
        try {
            if (!setup(listOf("ATH1", "ATCAF0", "ATSH200", "ATCRA%03X".format(0x200 + m.address)))) return Tp20Result.Failed("настройка адаптера", "адаптер не принял команды сырого режима")
            val resp = proto.send("%02XC00010000301".format(m.address), 1000, 0)
            if (resp is AdapterResponse.Disconnected) return Tp20Result.Disconnected
            val frame = frames(resp).firstOrNull() ?: return Tp20Result.Failed("открытие канала", describe(resp))
            val ids = parseSetup(frame) ?: return Tp20Result.Failed("открытие канала", "отказ: ${frame.joinToString(" ") { "%02X".format(it) }}")
            val (tx, rx) = ids
            log.info("TP2.0 %02X: канал tx=%03X rx=%03X".format(m.address, tx, rx))

            if (!setup(listOf("ATSH%03X".format(tx), "ATCRA%03X".format(rx)))) return Tp20Result.Failed("переключение ID", "адаптер не принял ATSH/ATCRA")
            val params = proto.send("A00F8AFF32FF", 1000, 0)
            if (params is AdapterResponse.Disconnected) return Tp20Result.Disconnected
            if (frames(params).none { it.firstOrNull() == 0xA1 }) {
                closeChannel()
                return Tp20Result.Opened(tx, rx, null, "параметры канала не подтверждены (${describe(params)})")
            }

            val ident = readKwp(listOf(0x1A, 0x9B))
            closeChannel()
            return Tp20Result.Opened(tx, rx, ident?.let { kwpText(it) }, if (ident == null) "ответ KWP 1A 9B не получен" else null)
        } finally {
            setup(listOf("ATCAF1", "ATAR"))
        }
    }

    /** Отправка одного KWP-запроса и сборка ответа с подтверждениями. */
    private suspend fun readKwp(kwp: List<Int>): IntArray? {
        val payload = listOf(0x00, kwp.size) + kwp
        var resp = proto.send("10" + payload.joinToString("") { "%02X".format(it) }, 1500, 0)
        val data = mutableListOf<Int>()
        var seen = 0
        repeat(12) {
            val fs = frames(resp)
            var needAck: Int? = null
            var last = false
            for (f in fs) {
                if (f.isEmpty()) continue
                val op = f[0] shr 4
                val seq = f[0] and 0x0F
                when (op) {
                    0x0, 0x1, 0x2, 0x3 -> {
                        data += f.drop(1)
                        seen++
                        if (op == 0x0 || op == 0x1) needAck = (seq + 1) and 0x0F
                        if (op == 0x1 || op == 0x3) last = true
                    }
                    0xB, 0x9 -> Unit // подтверждение / «не готов» от блока
                }
            }
            when {
                last -> {
                    needAck?.let { proto.send("B%X".format(it), 300, 0) }
                    return assemble(data)
                }
                needAck != null -> resp = proto.send("B%X".format(needAck), 1500, 0)
                // Пока только подтверждение или промежуточные кадры: проверка связи A3 даёт адаптеру «послушать» дальше.
                else -> {
                    if (fs.isEmpty() && seen == 0) return null
                    resp = proto.send("A3", 1000, 0)
                }
            }
        }
        return assemble(data)
    }

    private suspend fun closeChannel() {
        proto.send("A8", 500, 0)
    }

    private suspend fun setup(cmds: List<String>): Boolean {
        for (c in cmds) if (proto.send(c, 2000, 1) !is AdapterResponse.Lines) return false
        return true
    }

    private fun describe(r: AdapterResponse) = when (r) {
        AdapterResponse.NoData -> "нет ответа"
        is AdapterResponse.Timeout -> "тайм-аут"
        is AdapterResponse.Error -> r.message
        is AdapterResponse.Disconnected -> "связь потеряна"
        is AdapterResponse.Lines -> "неожиданный ответ"
    }

    companion object {
        /** Строки сырого режима «ID b0 b1 …» → байты данных каждого кадра. */
        fun frames(r: AdapterResponse): List<IntArray> = (r as? AdapterResponse.Lines)?.lines.orEmpty().mapNotNull { line ->
            val t = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (t.size < 2 || t[0].length != 3) return@mapNotNull null
            t.drop(1).map { it.toIntOrNull(16) ?: return@mapNotNull null }.toIntArray()
        }

        /** Ответ на открытие канала: `00 D0 rxLo rxHi txLo txHi 01` → (tx, rx) для тестера. null — отказ. */
        fun parseSetup(f: IntArray): Pair<Int, Int>? {
            if (f.size < 6 || f[1] != 0xD0) return null
            val rx = ((f[3] and 0x07) shl 8) or f[2]
            val tx = ((f[5] and 0x07) shl 8) or f[4]
            return tx to rx
        }

        /** Склеенные данные: 2 байта длины + сообщение KWP. */
        fun assemble(data: List<Int>): IntArray? {
            if (data.size < 2) return null
            val len = (data[0] shl 8) or data[1]
            val body = data.drop(2)
            return if (len == 0 || body.size < len) body.toIntArray().takeIf { it.isNotEmpty() } else body.take(len).toIntArray()
        }

        /** 5A 9B <ASCII…> → текст идентификации. */
        fun kwpText(p: IntArray): String? =
            if (p.size < 3 || p[0] != 0x5A) null
            else p.drop(2).map { if (it in 0x20..0x7E) it.toChar() else ' ' }.joinToString("").replace(Regex("\\s+"), " ").trim().ifEmpty { null }
    }
}
