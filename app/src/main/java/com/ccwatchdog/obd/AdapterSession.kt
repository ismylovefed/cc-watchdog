package com.ccwatchdog.obd

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.ElmAdapterProtocol
import com.ccwatchdog.obd.elm.ElmChannel
import com.ccwatchdog.obd.elm.InitStep
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.ObdTransport
import com.ccwatchdog.obd.transport.TransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase { IDLE, CONNECTING, INITIALIZING, READY, NO_ECU, FAILED }

enum class Check { NOT_RUN, RUNNING, OK, FAIL }

data class SessionState(
    val phase: Phase = Phase.IDLE,
    val device: AdapterDevice? = null,
    val socket: Check = Check.NOT_RUN,
    val init: Check = Check.NOT_RUN,
    val testCommand: Check = Check.NOT_RUN,
    val protocolCheck: Check = Check.NOT_RUN,
    val ecu: Check = Check.NOT_RUN,
    val adapterId: String? = null,
    val voltage: String? = null,
    val protocol: String? = null,
    val lastError: String? = null,
    val lastErrorAtMillis: Long? = null,
    /** > 0 — связь была и оборвалась, идёт автопереподключение (номер попытки). */
    val reconnectAttempt: Int = 0,
) {
    val isLinkUp get() = phase == Phase.INITIALIZING || phase == Phase.READY || phase == Phase.NO_ECU
}

/**
 * Сеанс связи с адаптером: живёт в Application, переживает пересоздание Activity.
 * Порядок: сокет → безопасная инициализация ELM → проба ЭБУ (0100). Без команд записи.
 *
 * Если связь была (READY/NO_ECU) и оборвалась — повторяем то же подключение с паузами
 * [reconnectDelaysMs] (последняя повторяется), пока не вернётся или пользователь не отключит.
 * Первое подключение, не дошедшее до связи, не повторяется.
 */
class AdapterSession(
    private val scope: CoroutineScope,
    private val transportFactory: (AdapterDevice) -> ObdTransport,
    val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
    private val autoReconnect: () -> Boolean = { true },
    private val reconnectDelaysMs: List<Long> = listOf(3_000, 5_000, 10_000, 20_000, 30_000),
) {
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state

    private var job: Job? = null
    private var transport: ObdTransport? = null
    private var channel: ElmChannel? = null

    /** Протокол для следующих этапов (опрос PID). null — связи нет. */
    var protocol: AdapterProtocol? = null
        private set

    fun connect(device: AdapterDevice) {
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin()
            closeLink()
            keepConnected(device)
        }
    }

    private suspend fun keepConnected(device: AdapterDevice) {
        var attempt = 0
        var wasUp = false
        while (true) {
            if (run(device, attempt)) {
                wasUp = true
                attempt = 0
            }
            if (!wasUp || !autoReconnect()) return
            closeLink()
            attempt++
            val pause = reconnectDelaysMs[minOf(attempt, reconnectDelaysMs.size) - 1]
            log.info("автопереподключение: попытка $attempt через ${pause / 1000} с")
            _state.update { it.copy(phase = Phase.CONNECTING, socket = Check.NOT_RUN, reconnectAttempt = attempt) }
            delay(pause)
        }
    }

    fun disconnect() {
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin()
            closeLink()
            log.info("отключено пользователем")
            _state.update { SessionState(device = it.device) }
        }
    }

    /** true — связь была установлена (и затем потеряна); false — подключиться не удалось. Отмена — исключением. */
    private suspend fun run(device: AdapterDevice, attempt: Int): Boolean = coroutineScope {
        val prev = _state.value
        _state.value = SessionState(
            phase = Phase.CONNECTING, device = device, socket = Check.RUNNING, reconnectAttempt = attempt,
            // При повторе причина обрыва остаётся на экране.
            lastError = prev.lastError.takeIf { attempt > 0 }, lastErrorAtMillis = prev.lastErrorAtMillis.takeIf { attempt > 0 },
        )
        log.info("подключение к «${device.name ?: "без имени"}» ${ExchangeLog.maskAddress(device.address)}, тип ${device.kind}")

        val t = transportFactory(device)
        transport = t
        try {
            t.connect(device)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            fail("сокет: ${e.message}")
            _state.update { it.copy(socket = Check.FAIL) }
            return@coroutineScope false
        }
        log.info("сокет открыт")
        _state.update { it.copy(socket = Check.OK, phase = Phase.INITIALIZING, init = Check.RUNNING, testCommand = Check.RUNNING) }

        val ch = ElmChannel(t, log).also { it.attach(this) }
        channel = ch
        val proto = ElmAdapterProtocol(ch)

        // Разрыв связи в любой момент → немедленно FAILED.
        val watcher = launch {
            val failed = t.state.first { it is TransportState.Failed } as TransportState.Failed
            fail("связь потеряна: ${failed.reason}")
            ch.detach()
            protocol = null
        }

        val report = proto.initialize { step -> onStep(step) }
        if (_state.value.phase == Phase.FAILED) return@coroutineScope false

        if (!report.adapterResponds) {
            watcher.cancel()
            fail("адаптер не отвечает на команды ELM")
            _state.update { it.copy(init = Check.FAIL, testCommand = Check.FAIL) }
            closeLink()
            return@coroutineScope false
        }
        protocol = proto
        _state.update {
            it.copy(
                phase = if (report.ecuResponds) Phase.READY else Phase.NO_ECU,
                init = Check.OK,
                testCommand = if (report.testCommandOk) Check.OK else Check.FAIL,
                adapterId = report.adapterId,
                voltage = report.voltage,
                ecu = if (report.ecuResponds) Check.OK else Check.FAIL,
                protocol = report.protocol,
                protocolCheck = if (report.protocol != null) Check.OK else Check.FAIL,
                reconnectAttempt = 0,
            )
        }
        log.info(
            if (report.ecuResponds) "готово: ЭБУ отвечает, протокол ${report.protocol}"
            else "адаптер отвечает, ЭБУ — нет (зажигание выключено или протокол не найден)",
        )
        true // ждём здесь (watcher), пока связь не оборвётся
    }

    private fun onStep(step: InitStep) {
        when (step.command) {
            "0100" -> _state.update { it.copy(ecu = Check.RUNNING, protocolCheck = Check.RUNNING) }
            "ATRV" -> (step.response as? AdapterResponse.Lines)?.let { r -> _state.update { it.copy(voltage = r.lines.firstOrNull()) } }
        }
        val r = step.response
        if (r is AdapterResponse.Error || r is AdapterResponse.Timeout) {
            val msg = "${step.command}: " + when (r) {
                is AdapterResponse.Error -> r.message
                else -> "тайм-аут"
            }
            _state.update { it.copy(lastError = msg, lastErrorAtMillis = clock()) }
        }
    }

    private fun fail(message: String) {
        log.error(message)
        _state.update { it.copy(phase = Phase.FAILED, lastError = message, lastErrorAtMillis = clock()) }
    }

    private suspend fun closeLink() = withContext(NonCancellable) {
        protocol = null
        channel?.detach()
        channel = null
        transport?.let { runCatching { it.disconnect() } }
        transport = null
    }
}
