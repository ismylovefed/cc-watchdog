package com.ccwatchdog.obd.protocol

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.domain.ChartPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Профиль опроса: пауза между полными циклами. По умолчанию — щадящий (ТЗ §6). */
enum class PollProfile(val title: String, val pauseMs: Long) {
    GENTLE("Щадящий", 500),
    NORMAL("Обычный", 150),
    FAST("Быстрый", 0),
}

/** Результат последнего запроса PID. «Нет ответа», «ошибка» и 0 — разные вещи. */
enum class ReadingStatus { OK, NO_DATA, TIMEOUT, ERROR, DECODE_ERROR }

/** Параметр конкретного блока: один PID у разных ЭБУ — разные величины. */
data class ReadKey(val ecu: String, val pid: Int)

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
    fun isFresh(now: Long, staleAfterMs: Long = staleMs(pid)) =
        value != null && valueAtMillis != null && status == ReadingStatus.OK && now - valueAtMillis <= staleAfterMs

    companion object {
        const val STALE_MS = 3_000L
        /**
         * Группы TP2.0: каждая группа экрана обновляется раз в (число групп × ~0,35 с), а переоткрытие канала после
         * сбоя BLE — ещё ~1,5–2 с. С порогом 3 с значения откатов и наддува «моргали» утоплением на каждом
         * переоткрытии (владелец 07–08.11.2026). Старше 5 с — по-прежнему устаревшие.
         */
        const val STALE_GROUP_MS = 5_000L

        fun staleMs(pid: Int) = if (TpPids.group(pid) != null) STALE_GROUP_MS else STALE_MS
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
    fun supported(ecu: String): Set<Int> = ecus[ecu].orEmpty().filterNot { Pids.isSupportMask(it) }.toSet()
    val supported: Set<Int> get() = primaryEcu?.let { supported(it) }.orEmpty()
}

/**
 * Что опрашивать: [ecu] != null — физический запрос одному блоку (быстрее);
 * null — функциональный запрос всем блокам (7DF), ответы раскладываются по [keys].
 */
data class PollTarget(val ecu: String?, val keys: Set<ReadKey>)

data class LiveState(
    val discovery: Discovery = Discovery(),
    val readings: Map<ReadKey, Reading> = emptyMap(),
    /** Последние значения для мини-графиков. */
    val history: Map<ReadKey, List<ChartPoint>> = emptyMap(),
    val polling: Boolean = false,
    /** Как реально идёт опрос: «7E8 напрямую», «все блоки». */
    val addressing: String? = null,
)

/**
 * Обнаружение поддерживаемых PID и циклический опрос текущей цели.
 * Запускается, когда сеанс в READY. Все запросы — только сервис 01 (чтение).
 * Физическая адресация (ISO 15765-4, 11 бит): запрос на ID ответа − 8 (7E8 → 7E0).
 */
class LiveDataEngine(
    private val scope: CoroutineScope,
    private val session: AdapterSession,
    private val log: ExchangeLog,
    initialProfile: PollProfile = PollProfile.GENTLE,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onProfileChanged: (PollProfile) -> Unit = {},
) {
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state

    /** Каждый результат опроса (в т.ч. неуспешный) — для записи сессии. */
    private val _samples = MutableSharedFlow<Reading>(extraBufferCapacity = 1024)
    val samples: SharedFlow<Reading> = _samples.asSharedFlow()

    private val _profile = MutableStateFlow(initialProfile)
    val profile: StateFlow<PollProfile> = _profile

    private val _target = MutableStateFlow<PollTarget?>(null)
    val target: StateFlow<PollTarget?> = _target

    /** Канал адаптера: опрос и исключительные операции (DTC) не перемешиваются и не сбивают заголовок. */
    private val bus = Mutex()
    private var header: String? = null
    private var countSuffixOk: Boolean? = null

    fun start() {
        scope.launch {
            session.state.map { it.phase == Phase.READY }.distinctUntilChanged().collectLatest { ready ->
                if (ready) {
                    session.protocol?.let { run(it) }
                } else {
                    _state.update { it.copy(polling = false, addressing = null) }
                }
            }
        }
    }

    fun setTarget(t: PollTarget?) {
        _target.value = t
    }

    fun setProfile(p: PollProfile) {
        _profile.value = p
        onProfileChanged(p)
    }

    /**
     * Исключительный доступ к адаптеру для операций вне опроса (чтение/очистка DTC).
     * Перед блоком включается функциональная адресация (все блоки) и заголовки.
     */
    suspend fun <T> exclusive(block: suspend (AdapterProtocol) -> T): T? {
        val proto = session.protocol ?: return null
        return bus.withLock {
            setHeader(proto, FUNCTIONAL)
            try {
                block(proto)
            } finally {
                // Блок мог сменить заголовок/фильтры (UDS, TP2.0) — опрос заново выставит адресацию.
                header = null
                // Страховка: формат ISO-TP и протокол 6 — даже если возврат внутри блока сорвался (отмена при смене
                // экрана, журнал 07.11.2026 23:40:53). Вне отмены, с паузой, пока адаптер не ответит «OK».
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    for (c in listOf("ATCAF1", "ATSP6")) {
                        var ok = false
                        for (attempt in 0 until 4) {
                            val r = runCatching { proto.send(c, 2000, 1) }.getOrNull()
                            if (r is AdapterResponse.Disconnected) return@withContext
                            ok = (r as? AdapterResponse.Lines)?.lines?.any { it.contains("OK") } == true
                            if (ok) break
                            delay(150)
                        }
                        if (!ok) log.error("$c после исключительного доступа не принят — приборы могут остаться без данных")
                    }
                }
            }
        }
    }

    private suspend fun run(proto: AdapterProtocol) {
        header = null
        countSuffixOk = null
        _state.update { LiveState(discovery = Discovery(running = true)) }
        val discovery = bus.withLock { discover(proto) }
        _state.update { it.copy(discovery = discovery) }
        if (discovery.primaryEcu == null) return
        poll(proto)
    }

    /** Заголовки (ATH1) — чтобы различать ответы разных ЭБУ; затем 0100, 0120, … пока маска разрешает. */
    private suspend fun discover(proto: AdapterProtocol): Discovery {
        val headers = proto.send("ATH1", 2000, 1)
        if (headers !is AdapterResponse.Lines) log.info("ATH1 не принят — ответы ЭБУ без заголовков")
        setHeader(proto, FUNCTIONAL)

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
        return Discovery(done = true, ecus = ecus, primaryEcu = primary)
    }

    private suspend fun poll(proto: AdapterProtocol) {
        _state.update { it.copy(polling = true) }
        while (true) {
            val d = _state.value.discovery
            val t = _target.value ?: PollTarget(d.primaryEcu, d.supported.filter { it in Pids.DEFAULT_SELECTION }.map { ReadKey(d.primaryEcu!!, it) }.toSet())
            // Опрашиваются только поддерживаемые блоком PID с известной формулой.
            val keys = t.keys.filter { it.pid in Pids.all && it.pid in d.supported(it.ecu) }
            val pids = keys.map { it.pid }.distinct().sorted()
            if (pids.isEmpty()) {
                delay(500)
                continue
            }
            val physical = t.ecu?.takeIf { requestId(it) != null && keys.all { k -> k.ecu == t.ecu } }
            for (pid in pids) {
                val alive = bus.withLock {
                    val target = physical?.let { requestId(it) } ?: FUNCTIONAL
                    if (!setHeader(proto, target)) return@withLock true
                    val suffix = if (physical != null && countSuffix(proto)) "1" else ""
                    _state.update { it.copy(addressing = if (physical != null) "$physical напрямую" else "все блоки") }
                    val r = proto.send("01%02X".format(pid) + suffix, 1500, 0)
                    if (r is AdapterResponse.Disconnected) return@withLock false
                    record(pid, r, keys.filter { it.pid == pid })
                    true
                }
                if (!alive) {
                    _state.update { it.copy(polling = false) }
                    return
                }
            }
            delay(_profile.value.pauseMs)
        }
    }

    /** Ставит заголовок запроса, если он ещё не такой. false — адаптер не принял. */
    private suspend fun setHeader(proto: AdapterProtocol, id: String): Boolean {
        if (header == id) return true
        val r = proto.send("ATSH$id", 2000, 1)
        return if (r is AdapterResponse.Lines) {
            header = id
            log.info(if (id == FUNCTIONAL) "адресация: все блоки (7DF)" else "адресация: напрямую $id")
            true
        } else {
            log.error("ATSH$id не принят")
            false
        }
    }

    /**
     * Число ожидаемых ответов в конце запроса («010C1») — ELM возвращается сразу после ответа,
     * не дожидаясь тайм-аута. Проверяется один раз на безопасном 0100; не поддерживается — не используется.
     */
    private suspend fun countSuffix(proto: AdapterProtocol): Boolean {
        countSuffixOk?.let { return it }
        val ok = proto.send("01001", 2000, 0).let { it is AdapterResponse.Lines && it.lines.any { l -> l.replace(" ", "").contains("4100") } }
        countSuffixOk = ok
        log.info(if (ok) "ускоренный режим (число ответов в запросе) поддерживается" else "число ответов в запросе не поддерживается")
        return ok
    }

    /** Ответ на `01 pid`, полученный вне опроса движка (смешанный экран): в показания, историю и запись как обычно. */
    fun recordObd(pid: Int, r: AdapterResponse, keys: List<ReadKey>) = record(pid, r, keys)

    private fun record(pid: Int, r: AdapterResponse, keys: List<ReadKey>) {
        val now = clock()
        val def = Pids.all.getValue(pid)
        val emitted = mutableListOf<Reading>()
        _state.update { st ->
            val readings = st.readings.toMutableMap()
            val history = st.history.toMutableMap()
            val frames = (r as? AdapterResponse.Lines)?.let { Mode01Parser.parse(it.lines, pid) }.orEmpty()
            for (key in keys) {
                val prev = readings[key]
                val next = when (r) {
                    is AdapterResponse.Lines -> {
                        val f = frames.firstOrNull { it.ecu == key.ecu } ?: frames.firstOrNull { it.ecu == null }
                        val v = f?.let { Pids.decode(def, it.data) }
                        if (v != null) Reading(pid, v, now, ReadingStatus.OK, now, r.lines.joinToString(" | "), key.ecu)
                        else failed(prev, pid, key.ecu, ReadingStatus.DECODE_ERROR, now, r.raw)
                    }
                    AdapterResponse.NoData -> failed(prev, pid, key.ecu, ReadingStatus.NO_DATA, now, null)
                    is AdapterResponse.Timeout -> failed(prev, pid, key.ecu, ReadingStatus.TIMEOUT, now, r.partial)
                    is AdapterResponse.Error -> failed(prev, pid, key.ecu, ReadingStatus.ERROR, now, r.raw)
                    is AdapterResponse.Disconnected -> failed(prev, pid, key.ecu, ReadingStatus.ERROR, now, null)
                }
                readings[key] = next
                history[key] = (history[key].orEmpty() + ChartPoint(now, if (next.status == ReadingStatus.OK) next.value else null)).takeLast(HISTORY)
                emitted += next
            }
            st.copy(readings = readings, history = history)
        }
        emitted.forEach { _samples.tryEmit(it) }
    }

    /**
     * Значение из внешнего пассивного источника (шина CAN): попадает в приборы, историю и запись,
     * как обычное измерение. Опрос OBD при этом не затрагивается.
     */
    fun external(key: ReadKey, value: Double, atMillis: Long, raw: String?) {
        val r = Reading(key.pid, value, atMillis, ReadingStatus.OK, atMillis, raw, key.ecu)
        _state.update { st ->
            st.copy(
                readings = st.readings + (key to r),
                history = st.history + (key to (st.history[key].orEmpty() + ChartPoint(atMillis, value)).takeLast(HISTORY)),
            )
        }
        _samples.tryEmit(r)
    }

    /** Убрать значения с данным [raw] (источник «DEMO» после выключения демо-режима) вместе с их историей. */
    fun dropByRaw(raw: String) {
        _state.update { st ->
            val gone = st.readings.filterValues { it.raw == raw }.keys
            st.copy(readings = st.readings - gone, history = st.history - gone)
        }
    }

    private fun failed(prev: Reading?, pid: Int, ecu: String, status: ReadingStatus, now: Long, raw: String?) =
        Reading(pid, prev?.value, prev?.valueAtMillis, status, now, raw, ecu)

    companion object {
        const val FUNCTIONAL = "7DF"
        private const val HISTORY = 120

        /** 7E8…7EF → 7E0…7E7 (ISO 15765-4, 11 бит). Для других ID физическая адресация не используется. */
        fun requestId(ecu: String): String? {
            val id = ecu.toIntOrNull(16) ?: return null
            return if (ecu.length == 3 && id in 0x7E8..0x7EF) "%03X".format(id - 8) else null
        }
    }
}
