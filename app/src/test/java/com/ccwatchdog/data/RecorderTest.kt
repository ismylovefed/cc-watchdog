package com.ccwatchdog.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.fake.FakeReply
import com.ccwatchdog.obd.fake.FakeTransport
import com.ccwatchdog.obd.fake.healthyElm
import com.ccwatchdog.obd.fake.reply
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.PollProfile
import com.ccwatchdog.obd.protocol.PollTarget
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.TransportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RecorderTest {
    private fun car(cmd: String): FakeReply = when (cmd) {
        "ATH1" -> reply("OK\r\r>")
        "0100" -> reply("7E8 06 41 00 BE 1F A8 13 \r\r>")
        "0120" -> reply("7E8 06 41 20 80 00 00 00 \r\r>")
        "010C", "010C1" -> reply("7E8 04 41 0C 1A F8 55 55 55\r\r>")
        "0105", "01051" -> reply("NO DATA\r\r>")
        "01001" -> reply("7E8 06 41 00 BE 1F A8 13 \r\r>")
        else -> healthyElm(cmd)
    }

    @Test fun recordsOkAndMissingSamplesAndFinishes() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), WatchdogDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        val dao = db.telemetry()
        val sc = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val log = ExchangeLog(clock = { 0L })
        val session = AdapterSession(sc, { FakeTransport(responder = ::car) }, log, clock = { 0L })
        val engine = LiveDataEngine(sc, session, log, PollProfile.GENTLE, clock = { testScheduler.currentTime })
        engine.setTarget(PollTarget("7E8", setOf(ReadKey("7E8", 0x0C), ReadKey("7E8", 0x05))))
        val rec = Recorder(sc, dao, engine, session, clock = { testScheduler.currentTime })
        engine.start()
        session.connect(AdapterDevice("Viecar", "66:1E:87:01:2F:B5", TransportKind.BLE))
        advanceTimeBy(2_000)

        rec.start("тест")
        advanceTimeBy(3_000)
        assertTrue(rec.state.value.active)
        val id = rec.state.value.sessionId!!
        rec.stop()
        advanceTimeBy(100)
        runCurrent()

        assertFalse(rec.state.value.active)
        val s = dao.session(id)!!
        assertNotNull(s.endedAtMillis)
        assertFalse(s.interrupted)
        assertEquals("Viecar", s.adapterName)
        val all = dao.allSamples(id)
        assertTrue(all.any { it.pid == 0x0C && it.value == 1726.0 && it.status == "OK" && it.formula == "(256A+B)/4" })
        assertTrue(all.any { it.pid == 0x05 && it.value == null && it.status == "NO_DATA" })
        sc.cancel()
        db.close()
    }

    @Test fun interruptedSessionIsClosedOnRecovery() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), WatchdogDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        val dao = db.telemetry()
        val id = dao.insertSession(RecordingSession(startedAtMillis = 100))
        dao.insertSamples(listOf(TelemetrySample(sessionId = id, timestamp = 500, pid = 0x0C, ecu = null, value = 1.0, unit = "", status = "OK", raw = null, source = "", formula = null)))
        val sc = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val log = ExchangeLog()
        val session = AdapterSession(sc, { FakeTransport { FakeReply.Silent } }, log)
        Recorder(sc, dao, LiveDataEngine(sc, session, log), session).recoverInterrupted()
        val s = dao.session(id)!!
        assertEquals(500L, s.endedAtMillis)
        assertTrue(s.interrupted)
        assertNull(dao.openSessions().firstOrNull())
        sc.cancel()
        db.close()
    }
}
