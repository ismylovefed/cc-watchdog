package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.data.safeDb
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.CaptureState
import com.ccwatchdog.data.EventRecorder
import com.ccwatchdog.data.EventType
import com.ccwatchdog.data.UserEvent
import com.ccwatchdog.domain.ChartPoint
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.ReadKey
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class EventDetail(
    val event: UserEvent,
    val window: Map<ReadKey, List<ChartPoint>>,
    val sameType: Int,
    /** Сколько других событий содержат хотя бы один из тех же кодов ошибок. */
    val sharedDtcEvents: Int,
)

class EventsViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val dao = wa.database.events()

    val events: StateFlow<List<UserEvent>> = dao.observeAll().safeDb().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val capture: StateFlow<CaptureState> = wa.events.state

    fun capture(type: EventType) = wa.events.capture(type)
    fun setComment(id: Long, text: String) = wa.events.setComment(id, text)
    fun delete(id: Long) {
        viewModelScope.launch { dao.delete(id) }
    }

    suspend fun detail(id: Long): EventDetail? {
        val e = dao.get(id) ?: return null
        val window = e.dataJson?.let { runCatching { EventRecorder.fromJson(it) }.getOrNull() }.orEmpty()
        val codes = codesOf(e)
        val shared = if (codes.isEmpty()) 0 else events.value.count { it.id != e.id && codesOf(it).any { c -> c in codes } }
        return EventDetail(e, window, dao.countByType(e.type), shared)
    }

    fun report(d: EventDetail): Pair<String, String> {
        val e = d.event
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
        val text = buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — событие")
            appendLine("${typeTitle(e.type)}, ${fmt.format(Date(e.timestamp))}")
            e.comment?.let { appendLine("Комментарий: $it") }
            appendLine("В момент нажатия: ${e.moment?.let(::momentText) ?: "свежих значений нет"}")
            appendLine("Коды ошибок: ${e.dtcs ?: "не прочитаны"}")
            appendLine("Полнота: ${e.completeness}")
            appendLine()
            appendLine("Значения в окне (с от события):")
            d.window.forEach { (k, pts) ->
                val def = Pids.all[k.pid]
                appendLine("${def?.name ?: "PID %02X".format(k.pid)} (${k.ecu}), ${def?.unit.orEmpty()}:")
                appendLine("  " + pts.joinToString("  ") { p -> "%+.1f:%s".format(Locale.US, (p.t - e.timestamp) / 1000.0, p.value?.let { v -> def?.format(v) ?: v.toString() } ?: "—") })
            }
            appendLine()
            appendLine("Событий этого типа всего: ${d.sameType}. Это наблюдения, а не диагноз.")
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(e.timestamp))
        return "ccwatchdog-event-$stamp.txt" to text
    }

    companion object {
        fun typeTitle(t: String) = runCatching { EventType.valueOf(t).title }.getOrDefault(t)

        /** «0C@7E8=1726;…» → «Обороты 1726 об/мин, …». */
        fun momentText(m: String) = m.split(";").joinToString(", ") { part ->
            val pid = part.substringBefore("@").toIntOrNull(16)
            val v = part.substringAfter("=")
            val def = pid?.let { Pids.all[it] }
            if (def == null) part else "${def.name} $v ${def.unit}".trim()
        }

        private val codeRe = Regex("[PCBU][0-9A-F]{4}")
        fun codesOf(e: UserEvent): Set<String> = e.dtcs?.let { codeRe.findAll(it).map { m -> m.value }.toSet() }.orEmpty()
    }
}
