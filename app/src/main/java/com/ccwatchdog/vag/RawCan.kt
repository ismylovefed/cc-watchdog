package com.ccwatchdog.vag

import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse

/**
 * OBD-II и UDS сырыми кадрами CAN — для смешанных экранов, где адаптер держит канал TP2.0 (протокол B, ATCAF0):
 * один кадр запроса с дополнением до 8 байт, одна цифра числа ответов, заголовок/фильтр ставит вызывающий
 * ([Tp20GroupReader.aside]). Только чтение: сервисы 01 и 22.
 */
object RawCan {
    /**
     * Кадр из 7 байт с цифрой числа ответов — как кадры TP2.0: 8 байт + цифра Viecar отвергает («?», журнал 07.11.2026
     * 23:52:49). Если и 7 байт с цифрой не принял — 8 байт без цифры (ответ ждёт ATST). Переменная длина кадра
     * (ATPBC001) — блок получает DLC 7; длину данных он берёт из PCI.
     */
    private suspend fun frame(proto: AdapterProtocol, hex14: String): AdapterResponse {
        val r = proto.send(hex14 + "1", 1500, 0)
        if (r is AdapterResponse.Error && r.message.contains("не распознана")) return proto.send(hex14 + "00", 1500, 0)
        return r
    }

    /** `01 pid` как кадр `02 01 pid 00 00 00 00`; ответ ELM с заголовком — тот же вид, что и при ATCAF1 (`7E8 03 41 0C ..`). */
    suspend fun obd(proto: AdapterProtocol, pid: Int): AdapterResponse = frame(proto, "0201%02X00000000".format(pid))

    /** `22 did` как кадр `03 22 hi lo 00 00 00`; null — нет ответа/отказ/не разобрано. Данные после `62 hi lo`. */
    suspend fun uds22(proto: AdapterProtocol, did: Int): IntArray? {
        val r = frame(proto, "0322%04X000000".format(did)) as? AdapterResponse.Lines ?: return null
        val hi = (did shr 8) and 0xFF
        val lo = did and 0xFF
        for (line in r.lines) {
            val t = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toIntOrNull(16) ?: return@map -1 }
            if (t.any { it < 0 }) continue
            // Заголовок (1 токен), PCI (длина), 62, hi, lo, данные…
            val i = (0 until t.size - 2).firstOrNull { t[it] == 0x62 && t[it + 1] == hi && t[it + 2] == lo } ?: continue
            val pci = if (i >= 1) t[i - 1] else 0
            val end = if (pci in 3..7) minOf(t.size, i + pci) else t.size
            return t.subList(i + 3, end).toIntArray()
        }
        return null
    }
}
