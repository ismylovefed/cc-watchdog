package com.ccwatchdog.logging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogKind { TX, RX, INFO, ERROR }

data class LogEntry(val atMillis: Long, val kind: LogKind, val text: String)

/** Журнал обмена с адаптером в памяти (кольцевой буфер). */
class ExchangeLog(
    private val capacity: Int = 2000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries

    fun add(kind: LogKind, text: String) {
        val e = LogEntry(clock(), kind, text)
        _entries.update { (it + e).takeLast(capacity) }
    }

    fun tx(text: String) = add(LogKind.TX, text)
    fun rx(text: String) = add(LogKind.RX, text)
    fun info(text: String) = add(LogKind.INFO, text)
    fun error(text: String) = add(LogKind.ERROR, text)
    fun clear() { _entries.value = emptyList() }

    companion object {
        /** Видимые управляющие символы, чтобы в журнале были видны \r, \n и prompt. */
        fun visible(raw: String): String = raw.replace("\r", "\\r").replace("\n", "\\n").replace("\u0000", "\\0")

        /** MAC-адрес частично скрыт: в экспорт не уходят лишние идентификаторы. */
        fun maskAddress(address: String): String {
            val parts = address.split(':')
            return if (parts.size == 6) "**:**:**:**:${parts[4]}:${parts[5]}" else "скрыт"
        }

        fun format(entries: List<LogEntry>, header: String): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            return buildString {
                appendLine(header)
                appendLine()
                entries.forEach { appendLine("${fmt.format(Date(it.atMillis))}  ${it.kind.name.padEnd(5)} ${it.text}") }
            }
        }
    }
}
