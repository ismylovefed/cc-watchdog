package com.ccwatchdog.obd

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.fake.FakeReply
import com.ccwatchdog.obd.fake.FakeTransport
import com.ccwatchdog.obd.fake.healthyElm
import com.ccwatchdog.obd.fake.reply
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.TransportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AdapterSessionTest {
    private val device = AdapterDevice("OBDII", "00:11:22:33:44:55", TransportKind.CLASSIC_SPP)
    private val created = mutableListOf<FakeTransport>()

    // Отдельный scope на том же планировщике: advanceUntilIdle его прогоняет, а runTest не ждёт его завершения.
    private fun TestScope.session(autoReconnect: Boolean = true, make: () -> FakeTransport) = AdapterSession(
        CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
        { make().also { created += it } },
        ExchangeLog(clock = { 0L }),
        clock = { 0L },
        autoReconnect = { autoReconnect },
    )

    @Test fun normalConnection() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        val st = s.state.value
        assertEquals(Phase.READY, st.phase)
        assertEquals(Check.OK, st.socket)
        assertEquals(Check.OK, st.init)
        assertEquals(Check.OK, st.testCommand)
        assertEquals(Check.OK, st.ecu)
        assertEquals("ELM327 v1.5", st.adapterId)
        assertEquals("12.4V", st.voltage)
        assertEquals("AUTO, ISO 15765-4 (CAN 11/500) (A6)", st.protocol)
        assertTrue(s.protocol != null)
    }

    @Test fun initSendsOnlySafeCommands() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        val allowed = setOf("ATZ", "ATE0", "ATL0", "ATH0", "ATI", "AT@1", "ATRV", "ATSP0", "0100", "ATDP", "ATDPN")
        assertTrue(created.single().written.all { it in allowed })
        // Mode 04 (стирание ошибок) никогда не отправляется при подключении.
        assertFalse(created.single().written.any { it.startsWith("04") })
    }

    @Test fun socketErrorIsReported() = runTest {
        val s = session { FakeTransport(IOException("read failed, socket might closed")) { FakeReply.Silent } }
        s.connect(device); advanceUntilIdle()
        assertEquals(Phase.FAILED, s.state.value.phase)
        assertEquals(Check.FAIL, s.state.value.socket)
        assertTrue(s.state.value.lastError!!.contains("socket might closed"))
        // Связи ещё не было — повторов нет.
        assertEquals(1, created.size)
        assertEquals(0, s.state.value.reconnectAttempt)
    }

    @Test fun silentAdapterFailsInit() = runTest {
        val s = session { FakeTransport { FakeReply.Silent } }
        s.connect(device); advanceUntilIdle()
        assertEquals(Phase.FAILED, s.state.value.phase)
        assertEquals(Check.OK, s.state.value.socket)
        assertEquals(Check.FAIL, s.state.value.init)
        assertTrue(created.single().disconnected)
    }

    @Test fun ecuNotRespondingIsNotAFailureOfAdapter() = runTest {
        val s = session { FakeTransport { cmd -> if (cmd == "0100") reply("SEARCHING...\rUNABLE TO CONNECT\r\r>") else healthyElm(cmd) } }
        s.connect(device); advanceUntilIdle()
        assertEquals(Phase.NO_ECU, s.state.value.phase)
        assertEquals(Check.OK, s.state.value.init)
        assertEquals(Check.FAIL, s.state.value.ecu)
        assertEquals(null, s.state.value.protocol)
    }

    @Test fun invalidAnswersDoNotCrash() = runTest {
        val s = session { FakeTransport { cmd -> if (cmd == "ATI") reply("\u0007\u0000>") else healthyElm(cmd) } }
        s.connect(device); advanceUntilIdle()
        assertEquals(Check.FAIL, s.state.value.testCommand)
        assertEquals(Phase.READY, s.state.value.phase)
    }

    @Test fun linkLossDuringInit() = runTest {
        val s = session { FakeTransport { cmd -> if (cmd == "ATI") FakeReply.DropAfter("ELM") else healthyElm(cmd) } }
        s.connect(device); advanceUntilIdle()
        assertEquals(Phase.FAILED, s.state.value.phase)
        assertTrue(s.state.value.lastError!!.startsWith("связь потеряна"))
        assertEquals(null, s.protocol)
    }

    @Test fun linkLossAfterReadyWithoutAutoReconnect() = runTest {
        val s = session(autoReconnect = false) { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        created.single().loseConnection()
        advanceUntilIdle()
        assertEquals(Phase.FAILED, s.state.value.phase)
        assertEquals(null, s.protocol)
        assertEquals(1, created.size)
    }

    /** Журнал 14.11.2026 17:06: VIECAR замолчал, BLE status 8 — сеанс должен подняться сам. */
    @Test fun linkLossAfterReadyReconnects() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        created.single().loseConnection()
        runCurrent()
        val waiting = s.state.value
        assertEquals(Phase.CONNECTING, waiting.phase)
        assertEquals(1, waiting.reconnectAttempt)
        assertTrue(waiting.lastError!!.startsWith("связь потеряна"))
        assertEquals(null, s.protocol)
        assertTrue("старый транспорт закрыт до нового", created[0].disconnected)
        assertEquals(1, created.size)

        advanceTimeBy(2_999); runCurrent()
        assertEquals(1, created.size)
        advanceUntilIdle()
        assertEquals(2, created.size)
        assertEquals(Phase.READY, s.state.value.phase)
        assertEquals(0, s.state.value.reconnectAttempt)
        assertTrue(s.protocol != null)
        // Повторное подключение — тот же безопасный набор команд, что и первое.
        assertEquals(created[0].written, created[1].written)
    }

    @Test fun reconnectBacksOffUntilAdapterIsBack() = runTest {
        var n = 0
        val s = session {
            n++
            if (n in 2..3) FakeTransport(IOException("BLE: подключение не удалось (status 133)")) { FakeReply.Silent }
            else FakeTransport(responder = ::healthyElm)
        }
        s.connect(device); advanceUntilIdle()
        created.single().loseConnection()
        runCurrent()
        advanceTimeBy(3_000); runCurrent() // попытка 1 — неудачно
        assertEquals(2, created.size)
        assertEquals(Phase.CONNECTING, s.state.value.phase)
        assertEquals(2, s.state.value.reconnectAttempt)
        advanceTimeBy(5_000); runCurrent() // попытка 2 — неудачно
        assertEquals(3, created.size)
        assertEquals(3, s.state.value.reconnectAttempt)
        advanceTimeBy(9_999); runCurrent() // пауза 10 с ещё не вышла
        assertEquals(3, created.size)
        advanceUntilIdle() // попытка 3 — адаптер вернулся
        assertEquals(4, created.size)
        assertEquals(Phase.READY, s.state.value.phase)
        assertEquals(0, s.state.value.reconnectAttempt)
        assertTrue(created.take(3).all { it.disconnected })
    }

    @Test fun secondLossStartsBackoffFromBeginning() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        created.last().loseConnection(); advanceUntilIdle()
        created.last().loseConnection(); runCurrent()
        assertEquals(1, s.state.value.reconnectAttempt)
        advanceTimeBy(3_000); runCurrent()
        assertEquals(3, created.size)
    }

    @Test fun disconnectStopsReconnecting() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        created.single().loseConnection(); runCurrent()
        s.disconnect(); advanceUntilIdle()
        assertEquals(Phase.IDLE, s.state.value.phase)
        assertEquals(0, s.state.value.reconnectAttempt)
        assertEquals(1, created.size)
    }

    @Test fun reconnectUsesFreshTransport() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        s.connect(device); advanceUntilIdle()
        assertEquals(2, created.size)
        assertTrue(created[0].disconnected)
        assertEquals(Phase.READY, s.state.value.phase)
    }

    @Test fun bleDeviceGoesThroughFactory() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device.copy(kind = TransportKind.BLE)); advanceUntilIdle()
        assertEquals(Phase.READY, s.state.value.phase)
        assertEquals(1, created.size)
    }

    /** Реальные ответы VIECAR из журнала ELM327 Identifier (2026-10-22). */
    @Test fun viecarRecordedAnswers() = runTest {
        val s = session {
            FakeTransport { cmd ->
                when (cmd) {
                    "ATZ" -> reply("ATZ\rÿ\r\rELM327 v1.5\r\r>")
                    "AT@1" -> reply("AT@1\rOBDII to RS232 Interpreter\r\r>")
                    "ATRV" -> reply("14.4V\r\r>")
                    "ATDP" -> reply("ISO 15765-4 (CAN 11/500)\r\r>")
                    "ATDPN" -> reply("6\r\r>")
                    else -> healthyElm(cmd)
                }
            }
        }
        s.connect(device.copy(name = "Viecar", kind = TransportKind.BLE)); advanceUntilIdle()
        assertEquals(Phase.READY, s.state.value.phase)
        assertEquals("ELM327 v1.5", s.state.value.adapterId)
        assertEquals("ISO 15765-4 (CAN 11/500) (6)", s.state.value.protocol)
    }

    @Test fun disconnectReturnsToIdle() = runTest {
        val s = session { FakeTransport(responder = ::healthyElm) }
        s.connect(device); advanceUntilIdle()
        s.disconnect(); advanceUntilIdle()
        assertEquals(Phase.IDLE, s.state.value.phase)
        assertTrue(created.single().disconnected)
    }
}
