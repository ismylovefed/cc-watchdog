package com.ccwatchdog.obd.elm

/**
 * Разбор ответа ELM327-совместимого адаптера (текст до prompt '>').
 * Терпим к разным окончаниям строк (\r, \n, \r\n), echo, NUL-байтам и пробелам.
 */
object ElmResponseParser {

    /** Ответы адаптера, означающие ошибку шины/протокола/адаптера. */
    private val errorMarkers = listOf(
        "UNABLE TO CONNECT", "CAN ERROR", "BUS ERROR", "BUS BUSY", "FB ERROR", "DATA ERROR",
        "BUFFER FULL", "STOPPED", "LV RESET", "ACT ALERT", "<RX ERROR", "<DATA ERROR",
    )
    private val errCode = Regex("^ERR\\d{2}$")

    fun parse(raw: String, command: String): AdapterResponse {
        // Управляющие символы (кроме \r и \n) — мусор линии, не данные.
        // Пример с VIECAR: ответ на ATZ начинается с байта 0xFF — не-ASCII тоже отбрасываем.
        val body = raw.substringBefore('>').filter { it == '\r' || it == '\n' || it in ' '..'~' }
        val lines = body.split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()

        // Echo: первая строка совпадает с командой (без учёта пробелов и регистра).
        if (lines.isNotEmpty() && normalize(lines[0]) == normalize(command)) lines.removeAt(0)
        // Служебные строки поиска протокола.
        lines.removeAll { it.uppercase().startsWith("SEARCHING") }

        if (lines.isEmpty()) return AdapterResponse.Error("пустой ответ", raw)
        val upper = lines.map { it.uppercase() }
        if (upper.any { it == "?" }) return AdapterResponse.Error("команда не распознана адаптером", raw)
        if (upper.any { it == "NO DATA" }) return AdapterResponse.NoData
        upper.firstOrNull { line -> errorMarkers.any { line.contains(it) } || errCode.matches(line) || isBusInitError(line) }
            ?.let { return AdapterResponse.Error(it, raw) }
        return AdapterResponse.Lines(lines, raw)
    }

    private fun isBusInitError(line: String) = line.startsWith("BUS INIT") && line.contains("ERROR")

    private fun normalize(s: String) = s.replace(" ", "").uppercase()
}
