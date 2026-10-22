package com.ccwatchdog.obd.protocol

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.fake.FakeReply
import com.ccwatchdog.obd.fake.FakeTransport
import com.ccwatchdog.obd.fake.healthyElm
import com.ccwatchdog.obd.fake.reply
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.TransportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveDataEngineTest {
    private val device = AdapterDevice("Viecar", "00:11:22:33:44:55", TransportKind.BLE)
    private var transport: FakeTransport? = null

    /** Двигатель 7E8 (маска с машины) и коробка 7E9; MAP (0B) двигатель не поддерживает. */
    private fun car(cmd: String): FakeReply = when (cmd) {
        "ATH1" -> reply("OK\r\r>")
        "0100" -> reply("7E8 06 41 00 BE 1F A8 13 \r7E9 06 41 00 98 18 80 01 \r\r>")
        "0120" -> reply("7E8 06 41 20 80 00 00 00 \r\r>")
        "010C" -> reply("7E9 04 41 0C 0F A0 AA AA AA\r7E8 04 41 0C 1A F8 55 55 55\r\r>")
        "010D" -> reply("7E8 03 41 0D 00 55 55 55 55\r\r>")
        "0105" -> reply("NO DATA\r\r>")
        else -> healthyElm(cmd)
    }

    private fun TestScope.setup(selection: Set<Int>, responder: (String) -> FakeReply = ::car): Triple<AdapterSession, LiveDataEngine, CoroutineScope> {
        val sc = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val log = ExchangeLog(clock = { 0L })
        val session = AdapterSession(sc, { FakeTransport(responder = responder).also { transport = it } }, log, clock = { 0L })
        val engine = LiveDataEngine(sc, session, log, selection, PollProfile.GENTLE, clock = { testScheduler.currentTime })
        engine.start()
        session.connect(device)
        return Triple(session, engine, sc)
    }

    @Test fun discoveryPerEcuAndPrimaryIsEngine() = runTest {
        val (_, engine, sc) = setup(setOf(0x0C))
        advanceTimeBy(3_000)
        val d = engine.state.value.discovery
        assertEquals("7E8", d.primaryEcu)
        assertEquals(setOf("7E8", "7E9"), d.ecus.keys)
        assertTrue(0x0C in d.supported)
        assertFalse(0x0B in d.supported)
        assertFalse(0x20 in d.supported)
        sc.cancel()
    }

    @Test fun rpmFromPrimaryEcuOnly() = runTest {
        val (_, engine, sc) = setup(setOf(0x0C))
        advanceTimeBy(3_000)
        val r = engine.state.value.readings.getValue(0x0C)
        assertEquals(ReadingStatus.OK, r.status)
        assertEquals(1726.0, r.value!!, 1e-9)
        assertEquals("7E8", r.ecu)
        sc.cancel()
    }

    @Test fun zeroSpeedIsValueNotMissing() = runTest {
        val (_, engine, sc) = setup(setOf(0x0D))
        advanceTimeBy(3_000)
        val r = engine.state.value.readings.getValue(0x0D)
        assertEquals(0.0, r.value!!, 1e-9)
        assertEquals(ReadingStatus.OK, r.status)
        sc.cancel()
    }

    @Test fun noDataHasNoValue() = runTest {
        val (_, engine, sc) = setup(setOf(0x05))
        advanceTimeBy(3_000)
        val r = engine.state.value.readings.getValue(0x05)
        assertEquals(ReadingStatus.NO_DATA, r.status)
        assertNull(r.value)
        sc.cancel()
    }

    @Test fun unsupportedPidIsNeverRequested() = runTest {
        val (_, _, sc) = setup(setOf(0x0B, 0x0C))
        advanceTimeBy(3_000)
        assertFalse(transport!!.written.contains("010B"))
        assertTrue(transport!!.written.contains("010C"))
        sc.cancel()
    }

    @Test fun valueBecomesStaleAfterLinkLoss() = runTest {
        val (_, engine, sc) = setup(setOf(0x0C))
        advanceTimeBy(3_000)
        transport!!.loseConnection()
        advanceTimeBy(5_000)
        val r = engine.state.value.readings.getValue(0x0C)
        assertFalse(r.isFresh(testScheduler.currentTime))
        assertFalse(engine.state.value.polling)
        sc.cancel()
    }

    @Test fun onlyReadCommandsAreSent() = runTest {
        val (_, _, sc) = setup(setOf(0x0C, 0x0D, 0x05))
        advanceTimeBy(5_000)
        val obd = transport!!.written.filterNot { it.startsWith("AT") }
        assertTrue(obd.all { it.startsWith("01") })
        sc.cancel()
    }
}
