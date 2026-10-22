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
            // Широкий фильтр приёма 0x200–0x2FF: ответ на открытие канала ожидается на 0x200+адрес, но так видно любой.
            // Адаптивный тайм-аут после быстрых OBD-ответов может быть ~десятки мс — шлюз может отвечать дольше.
            // ATAT0 + ATSTFF: ждать до ~1 с.
            if (!setup(listOf("ATH1", "ATCAF0", "ATAT0", "ATSTFF", "ATSH200", "ATCF200", "ATCM700"))) return Tp20Result.Failed("настройка адаптера", "адаптер не принял команды сырого режима")
            // Тайм-ауты приложения больше ожидания адаптера (ATSTFF ≈ 1 с), иначе ответы съезжают.
            val resp = proto.send("%02XC00010000301".format(m.address), 3000, 0)
            if (resp is AdapterResponse.Disconnected) return Tp20Result.Disconnected
            val all = frames(resp)
            val frame = all.firstOrNull { it.size >= 2 && (it[1] == 0xD0 || it[1] in 0xD6..0xD8) }
                ?: return Tp20Result.Failed("открытие канала", if (all.isEmpty()) describe(resp) else "чужие кадры: " + rawText(resp))
            val ids = parseSetup(frame) ?: return Tp20Result.Failed("открытие канала", "отказ: ${frame.joinToString(" ") { "%02X".format(it) }}")
            val (tx, rx) = ids
            log.info("TP2.0 %02X: канал tx=%03X rx=%03X".format(m.address, tx, rx))

            if (!setup(listOf("ATSH%03X".format(tx), "ATCRA%03X".format(rx)))) return Tp20Result.Failed("переключение ID", "адаптер не принял ATSH/ATCRA")
            val params = proto.send("A00F8AFF32FF", 3000, 0)
            if (params is AdapterResponse.Disconnected) return Tp20Result.Disconnected
            if (frames(params).none { it.firstOrNull() == 0xA1 }) {
                closeChannel()
                return Tp20Result.Opened(tx, rx, null, "параметры канала не подтверждены (${describe(params)})")
            }

            val ident = readKwp(listOf(0x1A, 0x9B))
            closeChannel()
            return Tp20Result.Opened(tx, rx, ident?.let { kwpText(it) }, if (ident == null) "ответ KWP 1A 9B не получен" else null)
        } finally {
            // Фильтр «принимать всё» и автоматический приём — адаптер возвращается в обычный режим.
            setup(listOf("ATCAF1", "ATAT1", "ATST32", "ATCF000", "ATCM000", "ATAR"))
        }
    }

    /** Отправка одного KWP-запроса и сборка ответа с подтверждениями. */
    private suspend fun readKwp(kwp: List<Int>): IntArray? {
        val payload = listOf(0x00, kwp.size) + kwp
        var resp = proto.send("10" + payload.joinToString("") { "%02X".format(it) }, 3000, 0)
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
                    needAck?.let { proto.send("B%X".format(it), 3000, 0) }
                    return assemble(data)
                }
                needAck != null -> resp = proto.send("B%X".format(needAck), 3000, 0)
                // Пока только подтверждение или промежуточные кадры: проверка связи A3 даёт адаптеру «послушать» дальше.
                else -> {
                    if (fs.isEmpty() && seen == 0) return null
                    resp = proto.send("A3", 3000, 0)
                }
            }
        }
        return assemble(data)
    }

    private suspend fun closeChannel() {
        proto.send("A8", 3000, 0)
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

    /**
     * Самопроверка сырого режима: стандартный OBD-запрос 01 00 вручную с байтом длины (02 01 00) на 7DF.
     * Если двигатель отвечает — адаптер умеет отправлять «сырые» кадры, и дело не в нём.
     */
    suspend fun rawSelfTest(): Pair<Boolean, String> {
        try {
            if (!setup(listOf("ATH1", "ATCAF0", "ATSH7DF", "ATCF7E8", "ATCM7F8"))) return false to "адаптер не принял команды сырого режима"
            val r = proto.send("020100", 1500, 0)
            val ok = frames(r).any { it.size >= 3 && it[1] == 0x41 && it[2] == 0x00 }
            return ok to (if (ok) "сырой кадр отправлен, ответ получен: " else "ответа нет: ") + rawText(r)
        } finally {
            setup(listOf("ATCAF1", "ATCF000", "ATCM000", "ATAR"))
        }
    }

    /**
     * Пассивная проверка: 2 с прослушивания шины без запроса (фон), затем запрос открытия канала TP2.0
     * к блоку [address] и ещё 2 с прослушивания. ATMA — только приём; остановка — любой командой (ATI).
     * Итог — какие CAN ID вообще видны и пришёл ли ответ 0x200+адрес.
     */
    suspend fun monitorProbe(address: Int = 0x01): String {
        try {
            if (!setup(listOf("ATH1", "ATCAF0", "ATSH200", "ATCF000", "ATCM000"))) return "адаптер не принял команды сырого режима"
            val before = listen()
            val setupResp = proto.send("%02XC00010000301".format(address), 3000, 0)
            val after = listen()
            val target = "%03X".format(0x200 + address)
            return buildString {
                append("фон: ").append(summary(before))
                append("; ответ на открытие: ").append(rawText(setupResp))
                append("; после запроса: ").append(summary(after))
                append(if ((after + before).any { it.startsWith(target) }) "; ЕСТЬ кадры $target" else "; кадров $target нет")
            }
        } finally {
            setup(listOf("ATCAF1", "ATAT1", "ATST32", "ATCF000", "ATCM000", "ATAR"))
        }
    }

    /** ATMA на 2 с: возвращает строки кадров. Монитор останавливается следующей командой. */
    private suspend fun listen(): List<String> {
        val r = proto.send("ATMA", 2000, 0)
        val text = when (r) {
            is AdapterResponse.Timeout -> r.partial
            is AdapterResponse.Lines -> r.raw
            else -> ""
        }
        proto.send("ATI", 2000, 0) // остановка монитора (символ прерывает ATMA)
        return text.split('\r', '\n').map { it.trim() }.filter { it.matches(Regex("^[0-9A-F]{3}( [0-9A-F]{2})+$")) }
    }

    companion object {
        /** Сводка по кадрам монитора: число и встреченные ID. */
        fun summary(lines: List<String>): String =
            if (lines.isEmpty()) "кадров нет"
            else "${lines.size} кадров, ID: " + lines.groupingBy { it.take(3) }.eachCount().entries.joinToString(" ") { "${it.key}×${it.value}" }

        fun rawText(r: AdapterResponse) = when (r) {
            is AdapterResponse.Lines -> r.lines.joinToString(" | ")
            AdapterResponse.NoData -> "NO DATA"
            is AdapterResponse.Timeout -> "тайм-аут"
            is AdapterResponse.Error -> r.message
            is AdapterResponse.Disconnected -> "связь потеряна"
        }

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
