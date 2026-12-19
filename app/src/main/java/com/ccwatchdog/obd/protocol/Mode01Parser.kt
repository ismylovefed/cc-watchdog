package com.ccwatchdog.obd.protocol

/** Ответ одного ЭБУ на запрос сервиса 01. [ecu] — CAN-идентификатор ответа (при ATH1), иначе null. */
class EcuFrame(val ecu: String?, val pid: Int, val data: IntArray)

object Mode01Parser {
    private val ws = Regex("\\s+")

    /**
     * Строки ответа ELM (с заголовками или без) → кадры «41 PID данные».
     * С заголовками CAN 11 бит: `7E8 06 41 00 BE 1F A8 13` — после ID идёт длина (PCI),
     * по ней отрезается заполнение кадра.
     */
    fun parse(lines: List<String>, pid: Int): List<EcuFrame> = lines.mapNotNull { line ->
        val t = line.trim().split(ws).filter { it.isNotEmpty() }
        val i = (0 until t.size - 1).firstOrNull { t[it].equals("41", true) && t[it + 1].toIntOrNull(16) == pid }
            ?: return@mapNotNull null
        val header = t.subList(0, i)
        var end = t.size
        var ecu: String? = null
        if (header.isNotEmpty()) {
            val len = header.last().toIntOrNull(16)
            if (header.size >= 2 && len != null && len in 2..7) {
                end = minOf(t.size, i + len)
                ecu = header.dropLast(1).joinToString("").uppercase()
            } else {
                ecu = header.joinToString("").uppercase()
            }
        }
        val bytes = t.subList(i + 2, end).map { it.toIntOrNull(16) ?: return@mapNotNull null }
        if (bytes.any { it !in 0..255 }) return@mapNotNull null
        EcuFrame(ecu, pid, bytes.toIntArray())
    }

    /**
     * Разбор пакетного ответа SAE J1979 на запрос до 6 PID (`01 0C 0D 05 …`):
     * собирает одиночные и многокадровые сообщения ISO-TP по каждому ЭБУ и режет поток `(PID + N байт)…`
     * по известным длинам [pidBytes].
     */
    fun parseMulti(
        lines: List<String>,
        requestedPids: Set<Int>,
        pidBytes: (Int) -> Int? = { Pids.all[it]?.bytes },
    ): List<EcuFrame> {
        val out = mutableListOf<EcuFrame>()
        for ((ecuKey, payloads) in IsoTp.assemble(lines)) {
            val ecu = ecuKey.takeIf { it != "?" }
            for (p in payloads) {
                if (p.isEmpty() || p[0] != 0x41) continue
                var i = 1
                while (i < p.size) {
                    val pid = p[i]
                    val len = pidBytes(pid) ?: break
                    if (i + 1 + len > p.size) break
                    if (pid in requestedPids) {
                        out += EcuFrame(ecu, pid, p.sliceArray(i + 1 until i + 1 + len))
                    }
                    i += 1 + len
                }
            }
        }
        return out
    }

    /** Ожидаемое число CAN-кадров ISO-TP для ответа `41 (PID + data)…` одного ЭБУ (для суффикса ELM). */
    fun expectedCanFrames(pids: List<Int>, pidBytes: (Int) -> Int? = { Pids.all[it]?.bytes }): Int {
        val payload = 1 + pids.sumOf { 1 + (pidBytes(it) ?: 1) }
        return if (payload <= 7) 1 else 1 + (payload - 6 + 6) / 7
    }

    /** Битовая маска 4 байт ответа на 01 [base] → номера поддерживаемых PID (base+1 … base+0x20). */
    fun supported(base: Int, data: IntArray): Set<Int> {
        val out = mutableSetOf<Int>()
        for (byte in 0 until minOf(4, data.size)) {
            for (bit in 0 until 8) {
                if (data[byte] and (0x80 shr bit) != 0) out += base + byte * 8 + bit + 1
            }
        }
        return out
    }
}
