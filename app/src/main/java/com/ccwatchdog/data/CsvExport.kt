package com.ccwatchdog.data

import com.ccwatchdog.obd.protocol.Pids
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * CSV «длинного» формата: одна строка — одно измерение. Разделитель «,», десятичная точка, UTF-8.
 * Пустое value — значения нет (смотрите status), а не ноль.
 */
object CsvExport {
    val HEADER = listOf("timestamp_iso", "timestamp_ms", "elapsed_s", "pid", "name", "ecu", "value", "unit", "status", "raw", "formula", "source")

    fun build(session: RecordingSession, samples: List<TelemetrySample>, tz: TimeZone = TimeZone.getDefault()): String {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).apply { timeZone = tz }
        val sb = StringBuilder()
        sb.append(HEADER.joinToString(",")).append('\n')
        samples.forEach { s ->
            val row = listOf(
                iso.format(Date(s.timestamp)),
                s.timestamp.toString(),
                String.format(Locale.US, "%.3f", (s.timestamp - session.startedAtMillis) / 1000.0),
                "%02X".format(s.pid),
                Pids.all[s.pid]?.name ?: "",
                s.ecu ?: "",
                s.value?.let { String.format(Locale.US, "%.4f", it).trimEnd('0').trimEnd('.') } ?: "",
                s.unit,
                s.status,
                s.raw ?: "",
                s.formula ?: "",
                s.source,
            )
            sb.append(row.joinToString(",") { escape(it) }).append('\n')
        }
        return sb.toString()
    }

    fun escape(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    fun fileName(session: RecordingSession): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(session.startedAtMillis))
        return "ccwatchdog-log-$stamp.csv"
    }
}
