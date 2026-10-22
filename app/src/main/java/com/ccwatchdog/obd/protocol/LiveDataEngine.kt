package com.ccwatchdog.obd.protocol

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Профиль опроса: пауза между полными циклами. По умолчанию — щадящий (ТЗ §6). */
enum class PollProfile(val title: String, val pauseMs: Long) {
    GENTLE("Щадящий", 500),
    NORMAL("Обычный", 150),
    FAST("Быстрый", 0),
}

/** Результат последнего запроса PID. «Нет ответа», «ошибка» и 0 — разные вещи. */
enum class ReadingStatus { OK, NO_DATA, TIMEOUT, ERROR, DECODE_ERROR }

/**
 * Последнее значение PID. [value]/[valueAtMillis] — последнее УСПЕШНОЕ значение; [status]/[statusAtMillis] —
 * итог последнего запроса. Свежесть решает UI по возрасту [valueAtMillis].
 */
data class Reading(
    val pid: Int,
    val value: Double?,
    val valueAtMillis: Long?,
    val status: ReadingStatus,
    val statusAtMillis: Long,
    val raw: String?,
    val ecu: String?,
) {
    fun isFresh(now: Long, staleAfterMs: Long = STALE_MS) =
        value != null && valueAtMillis != null && status == ReadingStatus.OK && now - valueAtMillis <= staleAfterMs

    companion object {
        const val STALE_MS = 3_000L
    }
}

data class Discovery(
    val running: Boolean = false,
    val done: Boolean = false,
    /** ЭБУ (CAN ID ответа) → поддерживаемые PID сервиса 01. */
    val ecus: Map<String, Set<Int>> = emptyMap(),
    val primaryEcu: String? = null,
    val error: String? = null,
) {
    val supported: Set<Int> get() = primaryEcu?.let { ecus[it] }.orEmpty().filterNot { Pids.isSupportMask(it) }.toSet()
}

data class LiveState(
    val discovery: Discovery = Discovery(),
    val readings: Map<Int, Reading> = emptyMap(),
    val polling: Boolean = false,
)

/**
 * Обнаружение поддерживаемых PID и циклический опрос выбранных параметров.
 * Запускается, когда сеанс в READY; останавливается при любом другом состоянии.
 * Все запросы — только сервис 01 (чтение текущих данных) через общую очередь адаптера.
 */
class LiveDataEngine(
    private val scope: CoroutineScope,
    private val session: AdapterSession,
    private val log: ExchangeLog,
    initialSelection: Set<Int> = Pids.DEFAULT_SELECTION,
    initialProfile: PollProfile = PollProfile.GENTLE,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onSettingsChanged: (Set<Int>, PollProfile) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state

    /** Каждый результат опроса (в т.ч. неуспешный) — для записи сессии. */
    private val _samples = MutableSharedFlow<Reading>(extraBufferCapacity = 1024)
    val samples: SharedFlow<Reading> = _samples.asSharedFlow()

    private val _selected = MutableStateFlow(initialSelection)
    val selected: StateFlow<Set<Int>> = _selected
    private val _profile = MutableStateFlow(initialProfile)
    val profile: StateFlow<PollProfile> = _profile

    fun start() {
        scope.launch {
            session.state.map { it.phase == Phase.READY }.distinctUntilChanged().collectLatest { ready ->
                if (ready) {
                    session.protocol?.let { run(it) }
                } else {
                    _state.update { it.copy(polling = false) }
                }
            }
        }
    }

    fun setSelected(pids: Set<Int>) {
        _selected.value = pids
        onSettingsChanged(pids, _profile.value)
    }

    fun setProfile(p: PollProfile) {
        _profile.value = p
        onSettingsChanged(_selected.value, p)
    }

    private suspend fun run(proto: AdapterProtocol) {
        _state.value = LiveState(discovery = Discovery(running = true))
        val discovery = discover(proto)
        _state.update { it.copy(discovery = discovery) }
        if (discovery.primaryEcu == null) return
        poll(proto, discovery)
    }

    /** Заголовки (ATH1) — чтобы различать ответы разных ЭБУ; затем 0100, 0120, … пока маска разрешает. */
    private suspend fun discover(proto: AdapterProtocol): Discovery {
        val headers = proto.send("ATH1", 2000, 1)
        if (headers !is AdapterResponse.Lines) log.info("ATH1 не принят — ответы ЭБУ без заголовков")

        val ecus = mutableMapOf<String, MutableSet<Int>>()
        var base = 0x00
        while (base <= 0xE0) {
            if (base != 0 && ecus.values.none { base in it }) break
            val cmd = "01%02X".format(base)
            when (val r = proto.send(cmd, if (base == 0) 5000 else 2000, 1)) {
                is AdapterResponse.Lines -> Mode01Parser.parse(r.lines, base).forEach { f ->
                    ecus.getOrPut(f.ecu ?: "?") { mutableSetOf() } += Mode01Parser.supported(base, f.data)
                }
                is AdapterResponse.Disconnected -> return Discovery(done = true, error = "связь потеряна")
                else -> if (base == 0) return Discovery(done = true, error = "ЭБУ не ответил на 0100").also { log.error(it.error!!) }
            }
            base += 0x20
        }
        if (ecus.isEmpty()) return Discovery(done = true, error = "ответ 0100 не разобран").also { log.error(it.error!!) }

        // ISO 15765-4: 7E8 — ответ ЭБУ №1 (обычно двигатель). Иначе — блок с наибольшим числом PID.
        val primary = if ("7E8" in ecus) "7E8" else ecus.maxBy { it.value.size }.key
        ecus.forEach { (ecu, pids) ->
            log.info("ЭБУ $ecu: PID ${pids.filterNot { Pids.isSupportMask(it) }.sorted().joinToString(" ") { "%02X".format(it) }}")
        }
        log.info("основной ЭБУ для приборов: $primary")
        return Discovery(done = true, ecus = ecus, primaryEcu = primary)
    }

    private suspend fun poll(proto: AdapterProtocol, d: Discovery) {
        _state.update { it.copy(polling = true) }
        while (true) {
            val pids = (_selected.value intersect d.supported).filter { it in Pids.all }.sorted()
            if (pids.isEmpty()) {
                delay(500)
                continue
            }
            for (pid in pids) {
                val r = proto.send("01%02X".format(pid), 1500, 0)
                if (r is AdapterResponse.Disconnected) {
                    _state.update { it.copy(polling = false) }
                    return
                }
                record(pid, r, d.primaryEcu)
            }
            delay(_profile.value.pauseMs)
        }
    }

    private fun record(pid: Int, r: AdapterResponse, primary: String?) {
        val now = clock()
        val def = Pids.all.getValue(pid)
        var emitted: Reading? = null
        _state.update { st ->
            val prev = st.readings[pid]
            val next = when (r) {
                is AdapterResponse.Lines -> {
                    val frames = Mode01Parser.parse(r.lines, pid)
                    val f = frames.firstOrNull { it.ecu == primary } ?: frames.firstOrNull { it.ecu == null }
                    val v = f?.let { Pids.decode(def, it.data) }
                    if (v != null) Reading(pid, v, now, ReadingStatus.OK, now, r.lines.joinToString(" | "), f.ecu)
                    else failed(prev, pid, ReadingStatus.DECODE_ERROR, now, r.raw)
                }
                AdapterResponse.NoData -> failed(prev, pid, ReadingStatus.NO_DATA, now, null)
                is AdapterResponse.Timeout -> failed(prev, pid, ReadingStatus.TIMEOUT, now, r.partial)
                is AdapterResponse.Error -> failed(prev, pid, ReadingStatus.ERROR, now, r.raw)
                is AdapterResponse.Disconnected -> failed(prev, pid, ReadingStatus.ERROR, now, null)
            }
            emitted = next
            st.copy(readings = st.readings + (pid to next))
        }
        emitted?.let { _samples.tryEmit(it) }
    }

    private fun failed(prev: Reading?, pid: Int, status: ReadingStatus, now: Long, raw: String?) =
        Reading(pid, prev?.value, prev?.valueAtMillis, status, now, raw, prev?.ecu)
}
