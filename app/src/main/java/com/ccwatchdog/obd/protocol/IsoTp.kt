package com.ccwatchdog.obd.protocol

/**
 * Сборка ответов ISO 15765-2 (ISO-TP) из строк ELM при включённых заголовках (ATH1).
 * Пример одиночного кадра: `7E8 06 43 02 01 33 01 71`.
 * Многокадровый: `7E8 10 0E 43 06 …`, затем `7E8 21 …`, `7E8 22 …`.
 * Возвращает полезную нагрузку (начиная с байта ответа сервиса) для каждого ЭБУ.
 */
object IsoTp {
    private val ws = Regex("\\s+")

    fun assemble(lines: List<String>): Map<String, List<IntArray>> {
        val out = LinkedHashMap<String, MutableList<IntArray>>()
        val pending = HashMap<String, Pair<Int, MutableList<Int>>>() // ecu -> (ожидаемая длина, байты)

        for (line in lines) {
            val t = line.trim().split(ws).filter { it.isNotEmpty() }
            if (t.isEmpty()) continue
            val headerLen = when {
                t[0].length == 3 -> 1                                              // CAN 11 бит: 7E8
                t.size > 4 && t[0] == "18" && (t[1] == "DA" || t[1] == "DB") -> 4  // CAN 29 бит: 18 DA F1 10
                else -> 0
            }
            val bytes = t.drop(headerLen).map { it.toIntOrNull(16) ?: -1 }
            if (bytes.isEmpty() || bytes.any { it !in 0..255 }) continue
            val ecu = if (headerLen == 0) "?" else t.take(headerLen).joinToString("").uppercase()

            if (headerLen == 0) {
                // Без заголовков PCI не виден — строка целиком считается ответом.
                out.getOrPut(ecu) { mutableListOf() } += bytes.toIntArray()
                continue
            }
            val pci = bytes[0]
            when (pci shr 4) {
                0 -> {
                    val len = pci and 0x0F
                    if (len in 1..bytes.size - 1) out.getOrPut(ecu) { mutableListOf() } += bytes.subList(1, 1 + len).toIntArray()
                }
                1 -> if (bytes.size >= 2) {
                    val len = ((pci and 0x0F) shl 8) or bytes[1]
                    pending[ecu] = len to bytes.drop(2).toMutableList()
                }
                2 -> pending[ecu]?.second?.addAll(bytes.drop(1))
            }
            pending[ecu]?.let { (len, acc) ->
                if (acc.size >= len) {
                    out.getOrPut(ecu) { mutableListOf() } += acc.take(len).toIntArray()
                    pending.remove(ecu)
                }
            }
        }
        // Незавершённые многокадровые ответы отдаём как есть — вызывающий видит неполные данные.
        pending.forEach { (ecu, p) -> out.getOrPut(ecu) { mutableListOf() } += p.second.toIntArray() }
        return out
    }
}
