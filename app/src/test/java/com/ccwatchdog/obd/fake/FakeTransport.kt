package com.ccwatchdog.obd.fake

import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.ObdTransport
import com.ccwatchdog.obd.transport.TransportState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.IOException

sealed interface FakeReply {
    /** Ответ, пришедший несколькими кусками. */
    data class Chunks(val parts: List<String>) : FakeReply
    /** Адаптер молчит. */
    data object Silent : FakeReply
    /** Пришла часть ответа, затем связь оборвалась. */
    data class DropAfter(val partial: String) : FakeReply
}

fun reply(vararg parts: String) = FakeReply.Chunks(parts.toList())

/** Записанные ответы адаптера/ЭБУ вместо реального Bluetooth. Команды в автомобиль не уходят. */
class FakeTransport(
    private val connectError: IOException? = null,
    private val responder: (String) -> FakeReply,
) : ObdTransport {
    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override val state: StateFlow<TransportState> = _state
    private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
    val written = mutableListOf<String>()
    var disconnected = false
        private set

    override suspend fun connect(device: AdapterDevice) {
        connectError?.let {
            _state.value = TransportState.Failed(it.message ?: "", 0)
            throw it
        }
        _state.value = TransportState.Connected(device)
    }

    override suspend fun disconnect() {
        disconnected = true
        _state.value = TransportState.Disconnected
        inbox.close()
    }

    override suspend fun write(bytes: ByteArray) {
        if (_state.value !is TransportState.Connected) throw IOException("нет соединения")
        val cmd = String(bytes, Charsets.US_ASCII).trimEnd('\r')
        written += cmd
        when (val r = responder(cmd)) {
            is FakeReply.Chunks -> r.parts.forEach { push(it) }
            FakeReply.Silent -> Unit
            is FakeReply.DropAfter -> loseConnection(r.partial)
        }
    }

    override fun incoming(): Flow<ByteArray> = inbox.receiveAsFlow()

    fun push(data: String) {
        inbox.trySend(data.toByteArray(Charsets.US_ASCII))
    }

    fun loseConnection(partial: String? = null) {
        partial?.let { push(it) }
        _state.value = TransportState.Failed("обрыв", 0)
        inbox.close()
    }
}

/** Типичный ELM327 v1.5 + CAN-автомобиль. */
fun healthyElm(cmd: String): FakeReply = if (cmd.startsWith("ATSH")) reply("OK\r\r>") else when (cmd) {
    "ATZ" -> reply("\r\rELM327 v1.5\r\r>")
    "ATE0" -> reply("ATE0\rOK\r\r>")
    "ATL0", "ATH0", "ATSP0" -> reply("OK\r\r>")
    "ATI" -> reply("ELM327 v1.5\r\r>")
    "AT@1" -> reply("?\r\r>")
    "ATRV" -> reply("12.4V\r\r>")
    "0100" -> reply("SEARCHING...\r", "41 00 BE 3F A8 13\r\r>")
    "ATDP" -> reply("AUTO, ISO 15765-4 (CAN 11/500)\r\r>")
    "ATDPN" -> reply("A6\r\r>")
    else -> reply("?\r\r>")
}
