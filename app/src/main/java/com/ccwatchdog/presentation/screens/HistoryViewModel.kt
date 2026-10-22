package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.data.safeDb
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.CsvExport
import com.ccwatchdog.data.PidStats
import com.ccwatchdog.data.RecordingSession
import com.ccwatchdog.data.SessionSummary
import com.ccwatchdog.domain.ChartPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SessionDetail(
    val session: RecordingSession,
    val stats: List<PidStats>,
    val chartPid: Int?,
    val chart: List<ChartPoint>,
)

class HistoryViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = (app as WatchdogApp).database.telemetry()

    val summaries: StateFlow<List<SessionSummary>> =
        dao.observeSummaries().safeDb().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _detail = MutableStateFlow<SessionDetail?>(null)
    val detail: StateFlow<SessionDetail?> = _detail

    fun open(id: Long) {
        viewModelScope.launch {
            val s = dao.session(id) ?: return@launch
            val stats = dao.stats(id)
            val pid = stats.firstOrNull { it.ok > 0 }?.pid ?: stats.firstOrNull()?.pid
            _detail.value = SessionDetail(s, stats, pid, pid?.let { chart(id, it) }.orEmpty())
        }
    }

    fun close() {
        _detail.value = null
    }

    fun selectPid(pid: Int) {
        val d = _detail.value ?: return
        viewModelScope.launch { _detail.value = d.copy(chartPid = pid, chart = chart(d.session.id, pid)) }
    }

    fun rename(title: String, comment: String) {
        val d = _detail.value ?: return
        viewModelScope.launch {
            dao.rename(d.session.id, title.ifBlank { null }, comment.ifBlank { null })
            open(d.session.id)
        }
    }

    fun delete() {
        val d = _detail.value ?: return
        viewModelScope.launch {
            dao.delete(d.session.id)
            _detail.value = null
        }
    }

    /** Имя файла и содержимое CSV текущей сессии. */
    suspend fun csv(): Pair<String, String>? {
        val d = _detail.value ?: return null
        return CsvExport.fileName(d.session) to CsvExport.build(d.session, dao.allSamples(d.session.id))
    }

    private suspend fun chart(id: Long, pid: Int) = dao.series(id, pid).map { ChartPoint(it.timestamp, it.value) }
}
