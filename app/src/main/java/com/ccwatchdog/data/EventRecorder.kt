package com.ccwatchdog.data

import com.ccwatchdog.domain.ChartPoint
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.LiveState
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.ReadKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

enum class EventType(val title: String) {
    JERK("Рывок DSG"),
    NOISE("Необычный звук"),
    WARNING("Предупреждение"),
    OTHER("Другое"),
}

data class CaptureState(val active: Boolean = false, val eventId: Long? = null, val startedAtMillis: Long? = null, val type: EventType? = null)

/**
 * Фиксация пользовательского события (ТЗ §11): момент нажатия, окно значений до/после,
 * коды ошибок сразу после окна, честная оценка полноты. Только реально полученные значения;
 * пропуски — null, передача не подставляется (источника нет).
 */
class EventRecorder(
    private val scope: CoroutineScope,
    private val dao: EventDao,
    private val engine: LiveDataEngine,
    private val session: AdapterSession,
    private val recordingSessionId: () -> Long?,
    /** Чтение кодов после окна; null — не удалось (нет связи). */
    private val readDtcs: suspend () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val preMs: Long = 10_000,
    private val postMs: Long = 10_000,
) {
    private val _state = MutableStateFlow(CaptureState())
    val state: StateFlow<CaptureState> = _state

    fun capture(type: EventType) {
        if (_state.value.active) return
        scope.launch {
            val t0 = clock()
            val phase = session.state.value.phase
            val before = engine.state.value
            val id = dao.insert(
                UserEvent(
                    timestamp = t0,
                    type = type.name,
                    comment = null,
                    connectionPhase = phase.name,
                    recordingSessionId = recordingSessionId(),
                    moment = moment(before, t0),
                    dataJson = null,
                    dtcs = null,
                    completeness = "идёт сбор данных после события…",
                ),
            )
            _state.value = CaptureState(true, id, t0, type)
            delay(postMs)
            val after = engine.state.value
            val dtcs = if (session.state.value.phase == Phase.READY) runCatching { readDtcs() }.getOrNull() else null
            val window = window(after, t0, preMs, postMs)
            dao.complete(id, toJson(window, t0), dtcs, completeness(phase, session.state.value.phase, window, before, dtcs))
            _state.value = CaptureState()
        }
    }

    fun setComment(id: Long, text: String) {
        scope.launch { dao.setComment(id, text.trim().ifEmpty { null }) }
    }

    companion object {
        /** Значения, свежие на момент нажатия: «0C@7E8=1726;…». */
        fun moment(live: LiveState, t0: Long): String? =
            live.readings.entries
                .filter { it.value.isFresh(t0) }
                .joinToString(";") { (k, r) -> "%02X@%s=%s".format(k.pid, k.ecu, Pids.all[k.pid]?.format(r.value!!) ?: r.value) }
                .ifEmpty { null }

        /** Точки истории каждого параметра в окне [t0 − pre, t0 + post]. */
        fun window(live: LiveState, t0: Long, pre: Long, post: Long): Map<ReadKey, List<ChartPoint>> =
            live.history.mapValues { (_, pts) -> pts.filter { it.t in (t0 - pre)..(t0 + post) } }.filterValues { it.isNotEmpty() }

        fun toJson(window: Map<ReadKey, List<ChartPoint>>, t0: Long): String = JSONObject().apply {
            put("event_ms", t0)
            put("params", JSONArray().apply {
                window.forEach { (k, pts) ->
                    put(
                        JSONObject().apply {
                            put("ecu", k.ecu)
                            put("pid", "%02X".format(k.pid))
                            put("name", Pids.all[k.pid]?.name)
                            put("unit", Pids.all[k.pid]?.unit)
                            put("points", JSONArray().apply {
                                pts.forEach { p -> put(JSONArray().put(p.t - t0).put(p.value ?: JSONObject.NULL)) }
                            })
                        },
                    )
                }
            })
        }.toString()

        /** Обратный разбор для графиков. */
        fun fromJson(s: String): Map<ReadKey, List<ChartPoint>> {
            val o = JSONObject(s)
            val t0 = o.getLong("event_ms")
            val arr = o.getJSONArray("params")
            return (0 until arr.length()).associate { i ->
                val p = arr.getJSONObject(i)
                val pts = p.getJSONArray("points")
                ReadKey(p.getString("ecu"), p.getString("pid").toInt(16)) to (0 until pts.length()).map { j ->
                    val a = pts.getJSONArray(j)
                    ChartPoint(t0 + a.getLong(0), if (a.isNull(1)) null else a.getDouble(1))
                }
            }
        }

        fun completeness(
            phaseAt: Phase,
            phaseAfter: Phase,
            window: Map<ReadKey, List<ChartPoint>>,
            before: LiveState,
            dtcs: String?,
        ): String = buildList {
            add(if (phaseAt == Phase.READY) "связь в момент события: есть" else "связь в момент события: НЕТ (${phaseAt.name})")
            if (phaseAfter != phaseAt) add("состояние связи после окна: ${phaseAfter.name}")
            if (window.isEmpty()) {
                add("значений в окне нет — опрос не шёл")
            } else {
                val missing = window.count { (_, pts) -> pts.any { it.value == null } }
                add("параметров в окне: ${window.size}" + if (missing > 0) ", с пропусками: $missing" else "")
            }
            if (before.readings.isEmpty()) add("буфер до события пуст")
            add("передача: нет источника данных (не записывается)")
            add(if (dtcs == null) "коды ошибок: не прочитаны" else "коды ошибок: прочитаны после окна")
        }.joinToString("; ")
    }
}
