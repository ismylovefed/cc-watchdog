package com.ccwatchdog.obd.elm

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.transport.ObdTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Единая очередь команд к адаптеру (ТЗ §4): одна команда в канале одновременно,
 * тайм-аут, ограниченные повторы (только при тайм-ауте), отмена через корутины,
 * немедленный отказ после разрыва соединения.
 */
class ElmChannel(
    private val transport: ObdTransport,
    private val log: ExchangeLog,
) {
    companion object {
        /** Сколько ждать завершения ответа адаптера после нашего тайм-аута. */
        const val RESYNC_MS = 3_000L
    }

    private val mutex = Mutex()
    private var inbox: Channel<ByteArray>? = null
    private var reader: Job? = null

    /** Запускает чтение входящих байтов в [scope]. Вызывать после успешного connect. */
    fun attach(scope: CoroutineScope) {
        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        inbox = ch
        reader = scope.launch {
            try {
                transport.incoming().collect { ch.send(it) }
            } finally {
                ch.close()
            }
        }
    }

    fun detach() {
        reader?.cancel()
        inbox?.close()
        inbox = null
    }

    suspend fun execute(command: String, timeoutMs: Long, retries: Int = 0): AdapterResponse = mutex.withLock {
        var r = once(command, timeoutMs)
        var attempt = 0
        while (r is AdapterResponse.Timeout && attempt < retries) {
            attempt++
            log.info("повтор $attempt/$retries: $command")
            r = once(command, timeoutMs)
        }
        r
    }

    /**
     * Команда без ожидания ответа из шины: сразу за ней — пробел. Занятый адаптер прерывает ожидание
     * («STOPPED») уже после отправки кадра; свободный пробел пропускает (ELM игнорирует пробелы в командах),
     * поэтому следующая команда не портится. «STOPPED» из ответа убирается — кадры, успевшие прийти, остаются.
     */
    suspend fun executeInterrupting(command: String, timeoutMs: Long): AdapterResponse = mutex.withLock {
        once(command, timeoutMs, interrupt = true)
    }

    private suspend fun once(command: String, timeoutMs: Long, interrupt: Boolean = false): AdapterResponse {
        val ch = inbox ?: return AdapterResponse.Disconnected(null).also { log.error("$command: нет соединения") }

        // Остатки предыдущего ответа (например, после тайм-аута) не должны попасть в новый.
        while (true) {
            val r = ch.tryReceive()
            if (r.isSuccess) {
                log.info("отброшены запоздавшие данные: ${ExchangeLog.visible(String(r.getOrThrow(), Charsets.US_ASCII))}")
                continue
            }
            if (r.isClosed) return disconnected(command, "")
            break
        }

        log.tx(command)
        try {
            transport.write((command + "\r").toByteArray(Charsets.US_ASCII))
            if (interrupt) transport.write(" ".toByteArray(Charsets.US_ASCII))
        } catch (e: Exception) {
            log.error("$command: ошибка записи: ${e.message}")
            return AdapterResponse.Disconnected(null)
        }

        val buf = StringBuilder()
        val completed = withTimeoutOrNull(timeoutMs) {
            while (buf.indexOf(">") < 0) {
                val r = ch.receiveCatching()
                if (r.isClosed) return@withTimeoutOrNull false
                buf.append(String(r.getOrThrow(), Charsets.US_ASCII))
            }
            true
        }
        val raw = buf.toString()
        return when (completed) {
            null -> {
                log.error("$command: тайм-аут ${timeoutMs} мс, получено: «${ExchangeLog.visible(raw)}»")
                resync(ch, buf)
                AdapterResponse.Timeout(raw)
            }
            false -> disconnected(command, raw)
            true -> {
                log.rx(ExchangeLog.visible(raw))
                ElmResponseParser.parse(if (interrupt) raw.replace("STOPPED", "") else raw, command)
            }
        }
    }

    /**
     * После тайм-аута адаптер может ещё отвечать (его собственное ожидание дольше нашего).
     * Дожидаемся prompt '>' и отбрасываем остаток, иначе поздний ответ достанется следующей команде.
     */
    private suspend fun resync(ch: Channel<ByteArray>, buf: StringBuilder) {
        if (buf.indexOf(">") >= 0) return
        val late = StringBuilder()
        val done = withTimeoutOrNull(RESYNC_MS) {
            while (late.indexOf(">") < 0) {
                val r = ch.receiveCatching()
                if (r.isClosed) return@withTimeoutOrNull false
                late.append(String(r.getOrThrow(), Charsets.US_ASCII))
            }
            true
        }
        if (late.isNotEmpty()) log.info("поздний ответ после тайм-аута отброшен: «${ExchangeLog.visible(late.toString())}»")
        if (done != true) log.error("адаптер не вернул prompt за ${RESYNC_MS} мс после тайм-аута")
    }

    private fun disconnected(command: String, raw: String): AdapterResponse {
        log.error("$command: соединение разорвано")
        return AdapterResponse.Disconnected(raw.ifEmpty { null })
    }
}
