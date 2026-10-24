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
import com.ccwatchdog.data.TripMath
import com.ccwatchdog.data.TripStats
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.TpPids
import com.ccwatchdog.data.PullMath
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
    val trip: TripStats? = null,
    /** Откуда скорость: «шина CAN» / «OBD». */
    val speedSource: String? = null,
    val pulls: com.ccwatchdog.data.PullSummary? = null,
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
            // Скорость: шина CAN (0x351, ~10 Гц) точнее, иначе OBD 0D.
            val okPids = stats.filter { it.ok > 1 }.map { it.pid }.toSet()
            val (speedPid, source) = when {
                CanPids.SPEED in okPids -> CanPids.SPEED to "по скорости с шины CAN"
                0x0D in okPids -> 0x0D to "по скорости OBD"
                else -> null to null
            }
            val speed = speedPid?.let { p -> dao.series(id, p).mapNotNull { smp -> smp.value?.let { smp.timestamp to it } } }.orEmpty()
            val odo = if (CanPids.ODOMETER in okPids) dao.series(id, CanPids.ODOMETER).mapNotNull { it.value } else emptyList()
            val end = s.endedAtMillis ?: dao.lastSampleTime(id)
            val trip = TripMath.stats(speed, odo, end?.let { it - s.startedAtMillis })
            // Разгоны — если в записи были группы двигателя (вкладка «Наддув и откаты»).
            suspend fun pts(p: Int) = if (p in okPids) dao.series(id, p).mapNotNull { smp -> smp.value?.let { smp.timestamp to it } } else emptyList()
            val pulls = PullMath.summary(
                pts(TpPids.pid(115, 3)), pts(TpPids.pid(115, 4)),
                pts(TpPids.pid(115, TpPids.BOOST_DEFICIT)).map { it.second },
                (1..4).flatMap { pts(TpPids.pid(20, it)) }.map { it.second },
                pts(TpPids.pid(115, 1)).map { it.second },
            )
            _detail.value = SessionDetail(s, stats, pid, pid?.let { chart(id, it) }.orEmpty(), trip, source, pulls)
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
