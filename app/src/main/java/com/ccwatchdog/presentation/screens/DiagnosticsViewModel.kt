package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.data.safeDb
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.CodeHistory
import com.ccwatchdog.data.DiagnosticReport
import com.ccwatchdog.data.DtcEntry
import com.ccwatchdog.data.DtcNote
import com.ccwatchdog.data.DtcSnapshot
import com.ccwatchdog.data.OperationLog
import com.ccwatchdog.data.ReportContext
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.ClearResult
import com.ccwatchdog.obd.protocol.DtcList
import com.ccwatchdog.obd.protocol.DtcReadResult
import com.ccwatchdog.obd.protocol.DtcReader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DiagBusy { READING, CLEARING }

data class DiagUi(
    val busy: DiagBusy? = null,
    val result: DtcReadResult? = null,
    /** Итог последней очистки — показывается до следующего чтения. */
    val clearSummary: String? = null,
    val error: String? = null,
)

class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val dao = wa.database.diagnostics()

    private val _ui = MutableStateFlow(DiagUi())
    val ui: StateFlow<DiagUi> = _ui

    val history: StateFlow<List<CodeHistory>> = dao.observeCodeHistory().safeDb().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val notes: StateFlow<Map<String, String>> =
        dao.observeNotes().safeDb().map { l -> l.associate { it.code to it.comment } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val operations: StateFlow<List<OperationLog>> = dao.observeOperations().safeDb().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun read() {
        if (_ui.value.busy != null) return
        viewModelScope.launch {
            _ui.update { it.copy(busy = DiagBusy.READING, error = null) }
            val r = doRead("read")
            _ui.update { it.copy(busy = null, result = r ?: it.result, clearSummary = null, error = if (r == null) "нет связи с ЭБУ" else null) }
        }
    }

    /** Вызывается только из диалога с явным подтверждением. Без повторов. */
    fun clear() {
        if (_ui.value.busy != null) return
        val proto = wa.session.protocol ?: return
        if (wa.session.state.value.phase != Phase.READY) return
        viewModelScope.launch {
            _ui.update { it.copy(busy = DiagBusy.CLEARING, error = null) }
            val before = _ui.value.result?.let(::codesText)
            wa.exchangeLog.info("ОЧИСТКА ОШИБОК (сервис 04) по подтверждению пользователя")
            val res = wa.liveData.exclusive { DtcReader(it).clear() } ?: DtcReader(proto).clear()
            val after = doRead("after_clear")
            val (resultText, error) = when (res) {
                is ClearResult.Answered -> {
                    val parts = res.acked.map { "$it: подтвердил" } +
                        res.rejected.map { (ecu, nrc) -> "$ecu: отказ — ${DtcReader.nrcText(nrc)}" }
                    parts.joinToString("; ") to null
                }
                is ClearResult.NoAnswer -> "нет подтверждения" to res.reason
            }
            dao.insertOperation(
                OperationLog(
                    timestamp = System.currentTimeMillis(),
                    ecu = "функциональный запрос (все OBD-блоки)",
                    operation = "OBD-II 04: очистка кодов",
                    before = before,
                    after = after?.let(::codesText) ?: "перечитать не удалось",
                    result = resultText,
                    error = error,
                    carId = wa.vehicle.activeCarId.value,
                ),
            )
            val summary = "Очистка: $resultText. После перечитывания: " +
                (after?.let { "${allCodes(it).size} код(ов)" } ?: "не удалось перечитать — состояние неизвестно")
            _ui.update { it.copy(busy = null, result = after ?: it.result, clearSummary = summary, error = error) }
        }
    }

    fun setNote(code: String, text: String) {
        viewModelScope.launch {
            if (text.isBlank()) dao.deleteNote(code) else dao.upsertNote(DtcNote(code, text.trim(), System.currentTimeMillis()))
        }
    }

    fun report(json: Boolean): Pair<String, String>? {
        val r = _ui.value.result ?: return null
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(r.atMillis))
        return if (json) "ccwatchdog-dtc-$stamp.json" to DiagnosticReport.json(r, context(), notes.value)
        else "ccwatchdog-dtc-$stamp.txt" to DiagnosticReport.text(r, context(), notes.value)
    }

    private suspend fun doRead(reason: String): DtcReadResult? {
        val proto = wa.session.protocol ?: return null
        val primary = wa.liveData.state.value.discovery.primaryEcu ?: "7E8"
        // Исключительный доступ: опрос приборов не вклинивается и не меняет адресацию посреди чтения.
        val r = wa.liveData.exclusive { DtcReader(it).read(primary) } ?: DtcReader(proto).read(primary)
        if (r.disconnected) return null
        val id = dao.insertSnapshot(DtcSnapshot(timestamp = r.atMillis, mil = r.monitor?.mil, dtcCount = r.monitor?.dtcCount, reason = reason, reportJson = DiagnosticReport.json(r, context()), carId = wa.vehicle.activeCarId.value))
        dao.insertEntries(
            r.ecus.flatMap { e ->
                e.lists.mapNotNull { (k, l) -> (l as? DtcList.Codes)?.let { k to it } }
                    .flatMap { (k, l) -> l.codes.map { DtcEntry(snapshotId = id, ecu = e.ecu, kind = k.name, code = it) } }
            },
        )
        wa.exchangeLog.info("коды прочитаны: ${codesText(r)}")
        return r
    }

    private fun allCodes(r: DtcReadResult) = r.ecus.flatMap { e -> e.lists.values.filterIsInstance<DtcList.Codes>().flatMap { it.codes } }.distinct()

    private fun codesText(r: DtcReadResult) = r.ecus.joinToString("; ") { e ->
        e.ecu + ": " + e.lists.entries.joinToString(", ") { (k, l) ->
            "${k.name.lowercase()}=" + when (l) {
                null -> "нет ответа"
                is DtcList.Unsupported -> "не поддерж."
                is DtcList.Codes -> l.codes.joinToString(" ").ifEmpty { "нет" }
            }
        }
    }.ifEmpty { "нет ответов" }

    private fun context(): ReportContext {
        val s = wa.session.state.value
        val v = wa.vehicle.info.value
        val car = listOfNotNull(v.displayTitle, v.gearbox, v.ecus.takeIf { it.isNotEmpty() }?.joinToString("; "))
            .joinToString(" · ")
        return ReportContext(BuildConfig.VERSION_NAME, car, s.device?.name, s.protocol)
    }
}
