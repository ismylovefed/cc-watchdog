package com.ccwatchdog.data

import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class RecorderState(
    val active: Boolean = false,
    val sessionId: Long? = null,
    val startedAtMillis: Long? = null,
    val written: Int = 0,
)

/**
 * Запись результатов опроса в Room. Пишется каждый результат, включая «нет ответа»
 * (значение null) — так в логе видны пропуски. Сохранение пачками раз в секунду.
 */
class Recorder(
    private val scope: CoroutineScope,
    private val dao: TelemetryDao,
    private val engine: LiveDataEngine,
    private val session: AdapterSession,
    private val clock: () -> Long = System::currentTimeMillis,
    private val flushMs: Long = 1_000,
    private val carId: () -> String? = { null },
) {
    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state

    private val lock = Mutex()
    private var collector: Job? = null
    private var writer: Job? = null
    private var buffer = Channel<TelemetrySample>(Channel.UNLIMITED)

    /** Сеансы, оставшиеся открытыми после сбоя/закрытия, помечаются прерванными. */
    suspend fun recoverInterrupted() {
        dao.openSessions().forEach { s ->
            dao.finish(s.id, dao.lastSampleTime(s.id) ?: s.startedAtMillis, interrupted = true)
        }
    }

    fun start(title: String? = null) {
        scope.launch {
            lock.withLock {
                if (_state.value.active) return@withLock
                val st = session.state.value
                val now = clock()
                val id = dao.insertSession(
                    RecordingSession(
                        startedAtMillis = now,
                        title = title,
                        adapterName = st.device?.name,
                        protocol = st.protocol,
                        ecu = engine.state.value.discovery.primaryEcu,
                        pollProfile = engine.profile.value.name,
                        carId = carId(),
                    ),
                )
                val ch = Channel<TelemetrySample>(Channel.UNLIMITED)
                buffer = ch
                _state.value = RecorderState(active = true, sessionId = id, startedAtMillis = now)
                // Демо-значения в запись не попадают никогда.
                collector = scope.launch { engine.samples.collect { if (it.raw != DemoDrive.RAW) ch.trySend(it.toSample(id)) } }
                writer = scope.launch {
                    while (true) {
                        delay(flushMs)
                        flush(ch)
                    }
                }
            }
        }
    }

    fun stop() {
        scope.launch { stopNow() }
    }

    suspend fun stopNow() = withContext(NonCancellable) {
        lock.withLock {
            val id = _state.value.sessionId ?: return@withLock
            collector?.cancelAndJoin()
            writer?.cancelAndJoin()
            flush(buffer)
            dao.finish(id, clock(), interrupted = false)
            _state.value = RecorderState()
        }
    }

    private suspend fun flush(ch: Channel<TelemetrySample>) {
        val batch = mutableListOf<TelemetrySample>()
        while (true) batch += ch.tryReceive().getOrNull() ?: break
        if (batch.isEmpty()) return
        dao.insertSamples(batch)
        _state.update { it.copy(written = it.written + batch.size) }
    }

    private fun Reading.toSample(sessionId: Long): TelemetrySample {
        val def = Pids.all[pid]
        val ok = status == ReadingStatus.OK
        return TelemetrySample(
            sessionId = sessionId,
            timestamp = statusAtMillis,
            pid = pid,
            ecu = ecu,
            value = if (ok) value else null,
            unit = def?.unit ?: "",
            status = status.name,
            raw = raw,
            source = "OBD-II 01 %02X".format(pid),
            formula = Pids.FORMULAS[pid],
        )
    }
}
