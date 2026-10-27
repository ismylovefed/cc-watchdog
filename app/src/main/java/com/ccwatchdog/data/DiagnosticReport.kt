package com.ccwatchdog.data

import com.ccwatchdog.obd.protocol.DtcDescriptions
import com.ccwatchdog.obd.protocol.DtcKind
import com.ccwatchdog.obd.protocol.DtcList
import com.ccwatchdog.obd.protocol.DtcReadResult
import com.ccwatchdog.obd.protocol.Pids
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Шапка отчёта: без персональных данных и полного MAC-адреса. */
data class ReportContext(val appVersion: String, val vehicle: String, val adapter: String?, val protocol: String?)

/** Отчёт о кодах: текст для диагноста и JSON для технического разбора (ТЗ §8, §14). */
object DiagnosticReport {

    fun text(r: DtcReadResult, ctx: ReportContext, notes: Map<String, String> = emptyMap()): String = buildString {
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
        appendLine("CC Watchdog ${ctx.appVersion} — отчёт об ошибках OBD-II")
        appendLine("Время чтения: ${fmt.format(Date(r.atMillis))}")
        appendLine("Автомобиль: ${ctx.vehicle}")
        appendLine("Адаптер: ${ctx.adapter ?: "—"}; протокол: ${ctx.protocol ?: "—"}")
        appendLine()
        r.monitor?.let { m ->
            appendLine("Лампа MIL: ${if (m.mil) "ГОРИТ" else "не горит"}; кодов по данным ЭБУ ${r.monitorEcu ?: ""}: ${m.dtcCount}")
            appendLine("Готовность мониторов:")
            m.monitors.filter { it.available }.forEach { appendLine("  ${it.name}: ${if (it.complete) "завершён" else "НЕ завершён"}") }
            appendLine()
        } ?: appendLine("MIL/готовность: нет данных\n")
        if (r.ecus.isEmpty()) appendLine("Ни один ЭБУ не ответил на запросы кодов. Это не означает отсутствие ошибок.")
        r.ecus.forEach { e ->
            appendLine("Блок ${e.ecu}:")
            DtcKind.entries.forEach { k ->
                when (val l = e.lists[k]) {
                    null -> appendLine("  ${k.title}: нет ответа")
                    is DtcList.Unsupported -> appendLine("  ${k.title}: сервис не поддерживается")
                    is DtcList.Codes -> if (l.codes.isEmpty()) appendLine("  ${k.title}: кодов нет") else {
                        appendLine("  ${k.title}:")
                        l.codes.forEach { c ->
                            appendLine("    $c — ${DtcDescriptions.describe(c) ?: "описание отсутствует"}")
                            notes[c]?.let { appendLine("      комментарий: $it") }
                        }
                    }
                }
            }
        }
        r.freezeFrame?.let { ff ->
            appendLine()
            appendLine("Стоп-кадр (блок ${ff.ecu}, код ${ff.dtc}):")
            ff.values.forEach { (pid, v) ->
                val d = Pids.all.getValue(pid)
                appendLine("  ${d.name}: ${d.format(v)} ${d.unit}")
            }
        }
        if (r.notes.isNotEmpty()) {
            appendLine()
            appendLine("Замечания: " + r.notes.joinToString("; "))
        }
        appendLine()
        append("Описания — вики Ross-Tech (коды VAG) и SAE J2012 (общие коды), перевод приложения. Отчёт не является диагнозом.")
    }

    fun json(r: DtcReadResult, ctx: ReportContext, notes: Map<String, String> = emptyMap()): String {
        val j = Json()
        j.obj {
            field("generator", "CC Watchdog ${ctx.appVersion}")
            field("read_at_ms", r.atMillis)
            field("vehicle", ctx.vehicle)
            field("adapter", ctx.adapter)
            field("protocol", ctx.protocol)
            key("monitor")
            val m = r.monitor
            if (m == null) raw("null") else obj {
                field("ecu", r.monitorEcu)
                field("mil", m.mil)
                field("dtc_count", m.dtcCount)
                key("monitors")
                arr(m.monitors) { mon -> obj { field("name", mon.name); field("available", mon.available); field("complete", mon.complete) } }
            }
            key("ecus")
            arr(r.ecus) { e ->
                obj {
                    field("ecu", e.ecu)
                    DtcKind.entries.forEach { k ->
                        key(k.name.lowercase())
                        when (val l = e.lists[k]) {
                            null -> raw("null")
                            is DtcList.Unsupported -> obj { field("unsupported_nrc", l.nrc) }
                            is DtcList.Codes -> arr(l.codes) { c ->
                                obj { field("code", c); field("description", DtcDescriptions.describe(c)); field("comment", notes[c]) }
                            }
                        }
                    }
                }
            }
            key("freeze_frame")
            val ff = r.freezeFrame
            if (ff == null) raw("null") else obj {
                field("ecu", ff.ecu)
                field("dtc", ff.dtc)
                key("values")
                arr(ff.values) { (pid, v) -> obj { field("pid", "%02X".format(pid)); field("value", v); field("unit", Pids.all[pid]?.unit) } }
            }
            key("notes")
            arr(r.notes) { str(it) }
        }
        return j.toString()
    }

    /** Минимальный JSON-писатель без зависимостей (org.json недоступен в unit-тестах). */
    private class Json {
        private val sb = StringBuilder()
        private val first = ArrayDeque<Boolean>()
        private var afterKey = false

        private fun sep() {
            if (afterKey) {
                afterKey = false
                return
            }
            if (first.isNotEmpty()) {
                if (!first.last()) sb.append(',')
                first[first.lastIndex] = false
            }
        }

        fun obj(body: Json.() -> Unit) {
            sep(); sb.append('{'); first.addLast(true); body(); first.removeLast(); sb.append('}')
        }

        fun <T> arr(items: List<T>, each: Json.(T) -> Unit) {
            sep(); sb.append('['); first.addLast(true); items.forEach { each(it) }; first.removeLast(); sb.append(']')
        }

        fun key(k: String) {
            sep(); sb.append(quote(k)).append(':'); afterKey = true
        }

        private fun value(v: String) {
            sep(); sb.append(v)
        }

        fun raw(v: String) = value(v)
        fun str(v: String?) = value(v?.let(::quote) ?: "null")
        fun field(k: String, v: String?) { key(k); str(v) }
        fun field(k: String, v: Number?) { key(k); value(v?.toString() ?: "null") }
        fun field(k: String, v: Boolean?) { key(k); value(v?.toString() ?: "null") }

        override fun toString() = sb.toString()

        private fun quote(s: String) = buildString {
            append('"')
            s.forEach { c ->
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                }
            }
            append('"')
        }
    }
}
