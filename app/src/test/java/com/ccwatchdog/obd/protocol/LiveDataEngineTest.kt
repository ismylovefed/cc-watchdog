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
import kotlinx.coroutines.launch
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
    private var header = "7DF"

    /**
     * Двигатель 7E8 (маска с машины) и второй блок 7E9. Заглушка помнит ATSH:
     * на физический запрос отвечает только адресат.
     */
    private fun car(cmdIn: String): FakeReply {
        if (cmdIn.startsWith("ATSH")) {
            header = cmdIn.removePrefix("ATSH")
            return reply("OK\r\r>")
        }
        val cmd = if (cmdIn.length == 5 && cmdIn.startsWith("01")) cmdIn.dropLast(1) else cmdIn
        val e8 = header == "7DF" || header == "7E0"
        val e9 = header == "7DF" || header == "7E1"
        fun both(a: String?, b: String?) = reply(listOfNotNull(a.takeIf { e8 }, b.takeIf { e9 }).joinToString("\r") + "\r\r>")
        return when (cmd) {
            "ATH1" -> reply("OK\r\r>")
            "0100" -> both("7E8 06 41 00 BE 1F A8 13", "7E9 06 41 00 98 18 80 01")
            "0120" -> both("7E8 06 41 20 80 00 00 00", null)
            "010C" -> both("7E8 04 41 0C 1A F8 55 55 55", "7E9 04 41 0C 0F A0 AA AA AA")
            "010D" -> both("7E8 03 41 0D 00 55 55 55 55", "7E9 03 41 0D 05 AA AA AA AA")
            "0105" -> reply("NO DATA\r\r>")
            else -> healthyElm(cmd)
        }
    }

    private fun TestScope.setup(target: PollTarget?): Triple<AdapterSession, LiveDataEngine, CoroutineScope> {
        val sc = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val log = ExchangeLog(clock = { 0L })
        // Без автопереподключения: здесь проверяется, что после обрыва значения устаревают.
        val session = AdapterSession(sc, { FakeTransport(responder = ::car).also { transport = it } }, log, clock = { 0L }, autoReconnect = { false })
        val engine = LiveDataEngine(sc, session, log, PollProfile.GENTLE, clock = { testScheduler.currentTime })
        engine.setTarget(target)
        engine.start()
        session.connect(device)
        return Triple(session, engine, sc)
    }

    private fun one(ecu: String, vararg pids: Int) = PollTarget(ecu, pids.map { ReadKey(ecu, it) }.toSet())

    @Test fun discoveryPerEcuAndPrimaryIsEngine() = runTest {
        val (_, engine, sc) = setup(one("7E8", 0x0C))
        advanceTimeBy(3_000)
        val d = engine.state.value.discovery
        assertEquals("7E8", d.primaryEcu)
        assertEquals(setOf("7E8", "7E9"), d.ecus.keys)
        assertTrue(0x0C in d.supported)
        assertFalse(0x0B in d.supported)
        assertFalse(0x20 in d.supported)
        assertTrue(0x0D in d.supported("7E9"))
        sc.cancel()
    }

    @Test fun physicalAddressingToEngineWithCountSuffix() = runTest {
        val (_, engine, sc) = setup(one("7E8", 0x0C))
        advanceTimeBy(3_000)
        val r = engine.state.value.readings.getValue(ReadKey("7E8", 0x0C))
        assertEquals(1726.0, r.value!!, 1e-9)
        assertTrue(transport!!.written.contains("ATSH7E0"))
        assertTrue(transport!!.written.contains("010C1"))
        assertEquals("7E8 напрямую", engine.state.value.addressing)
        sc.cancel()
    }

    @Test fun secondEcuPageReadsItsOwnValues() = runTest {
        val (_, engine, sc) = setup(one("7E9", 0x0C, 0x0D))
        advanceTimeBy(3_000)
        assertTrue(transport!!.written.contains("ATSH7E1"))
        assertEquals(1000.0, engine.state.value.readings.getValue(ReadKey("7E9", 0x0C)).value!!, 1e-9)
        assertEquals(5.0, engine.state.value.readings.getValue(ReadKey("7E9", 0x0D)).value!!, 1e-9)
        assertNull(engine.state.value.readings[ReadKey("7E8", 0x0C)])
        sc.cancel()
    }

    @Test fun mixedPageUsesFunctionalAndSplitsByEcu() = runTest {
        val (_, engine, sc) = setup(PollTarget(null, setOf(ReadKey("7E8", 0x0C), ReadKey("7E9", 0x0C))))
        advanceTimeBy(3_000)
        val st = engine.state.value
        assertEquals(1726.0, st.readings.getValue(ReadKey("7E8", 0x0C)).value!!, 1e-9)
        assertEquals(1000.0, st.readings.getValue(ReadKey("7E9", 0x0C)).value!!, 1e-9)
        assertEquals("все блоки", st.addressing)
        assertFalse(transport!!.written.contains("010C1"))
        sc.cancel()
    }

    @Test fun zeroSpeedIsValueNotMissing() = runTest {
        val (_, engine, sc) = setup(one("7E8", 0x0D))
        advanceTimeBy(3_000)
        val r = engine.state.value.readings.getValue(ReadKey("7E8", 0x0D))
        assertEquals(0.0, r.value!!, 1e-9)
        assertEquals(ReadingStatus.OK, r.status)
        sc.cancel()
    }

    @Test fun noDataHasNoValue() = runTest {
        val (_, engine, sc) = setup(one("7E8", 0x05))
        advanceTimeBy(3_000)
        val r = engine.state.value.readings.getValue(ReadKey("7E8", 0x05))
        assertEquals(ReadingStatus.NO_DATA, r.status)
        assertNull(r.value)
        sc.cancel()
    }

    @Test fun unsupportedPidIsNeverRequested() = runTest {
        val (_, _, sc) = setup(one("7E8", 0x0B, 0x0C))
        advanceTimeBy(3_000)
        assertFalse(transport!!.written.any { it.startsWith("010B") })
        assertTrue(transport!!.written.contains("010C1"))
        sc.cancel()
    }

    @Test fun historyKeepsPoints() = runTest {
        val (_, engine, sc) = setup(one("7E8", 0x0C))
        advanceTimeBy(5_000)
        assertTrue(engine.state.value.history.getValue(ReadKey("7E8", 0x0C)).size >= 3)
        sc.cancel()
    }

    @Test fun valueBecomesStaleAfterLinkLoss() = runTest {
        val (_, engine, sc) = setup(one("7E8", 0x0C))
        advanceTimeBy(3_000)
        transport!!.loseConnection()
        advanceTimeBy(5_000)
        val r = engine.state.value.readings.getValue(ReadKey("7E8", 0x0C))
        assertFalse(r.isFresh(testScheduler.currentTime))
        assertFalse(engine.state.value.polling)
        sc.cancel()
    }

    @Test fun exclusiveRestoresFunctionalAndIsNotInterleaved() = runTest {
        val (_, engine, sc) = setup(one("7E8", 0x0C))
        advanceTimeBy(3_000)
        var sentInside: List<String>? = null
        sc.launch {
            engine.exclusive { p ->
                val before = transport!!.written.size
                p.send("03", 1000, 0)
                p.send("07", 1000, 0)
                sentInside = transport!!.written.drop(before)
            }
        }
        advanceTimeBy(3_000)
        assertEquals(listOf("03", "07"), sentInside)
        // Перед блоком включается функциональная адресация.
        val w = transport!!.written
        assertEquals("ATSH7DF", w[w.indexOf("03") - 1])
        sc.cancel()
    }

    @Test fun onlyReadCommandsAreSent() = runTest {
        val (_, _, sc) = setup(one("7E8", 0x0C, 0x0D, 0x05))
        advanceTimeBy(5_000)
        val obd = transport!!.written.filterNot { it.startsWith("AT") }
        assertTrue(obd.all { it.startsWith("01") })
        sc.cancel()
    }

    @Test fun requestIds() {
        assertEquals("7E0", LiveDataEngine.requestId("7E8"))
        assertEquals("7E1", LiveDataEngine.requestId("7E9"))
        assertNull(LiveDataEngine.requestId("18DAF110"))
        assertNull(LiveDataEngine.requestId("?"))
    }

    @Test fun multiPidBatchReadsSeveralPidsInOneRequest() = runTest {
        val sc = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val log = ExchangeLog(clock = { 0L })
        var h = "7DF"
        val tr = FakeTransport { cmdIn ->
            if (cmdIn.startsWith("ATSH")) {
                h = cmdIn.removePrefix("ATSH")
                reply("OK\r\r>")
            } else when (cmdIn) {
                "ATH1" -> reply("OK\r\r>")
                "0100", "01001" -> reply("7E8 06 41 00 BE 1F A8 13\r\r>")
                "0120" -> reply("7E8 06 41 20 80 00 00 00\r\r>")
                "010C0D1" -> if (h == "7E0") reply("7E8 06 41 0C 1A F8 0D 28 55\r\r>") else reply("NO DATA\r\r>")
                else -> healthyElm(cmdIn)
            }
        }
        val session = AdapterSession(sc, { tr }, log, clock = { 0L }, autoReconnect = { false })
        val engine = LiveDataEngine(sc, session, log, PollProfile.FAST, clock = { testScheduler.currentTime })
        engine.setTarget(one("7E8", 0x0C, 0x0D))
        engine.start()
        session.connect(device)
        advanceTimeBy(1_500)
        assertEquals(1726.0, engine.state.value.readings.getValue(ReadKey("7E8", 0x0C)).value!!, 1e-9)
        assertEquals(40.0, engine.state.value.readings.getValue(ReadKey("7E8", 0x0D)).value!!, 1e-9)
        assertTrue(tr.written.contains("010C0D1"))
        assertFalse(tr.written.contains("010C1"))
        assertFalse(tr.written.contains("010D1"))
        sc.cancel()
    }

    @Test fun yieldsToMixedTp20SourceWithoutSendingObd() = runTest {
        val mixed = com.ccwatchdog.data.DashboardStore.threeScreens()[0].target()
        assertTrue(LiveDataEngine.isExternallyPolled(mixed))
        val (_, _, sc) = setup(mixed)
        advanceTimeBy(3_000)
        // После discovery (0100/0120) движок OBD не должен слать запросы 01xx, пока активен смешанный экран TP2.0.
        val afterDiscovery = transport!!.written.dropWhile { it != "0120" }.drop(1)
        assertTrue("unexpected OBD writes: $afterDiscovery", afterDiscovery.isEmpty())
        sc.cancel()
    }
}
