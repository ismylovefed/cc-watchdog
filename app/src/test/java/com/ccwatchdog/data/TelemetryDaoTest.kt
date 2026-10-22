package com.ccwatchdog.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TelemetryDaoTest {
    private lateinit var db: WatchdogDatabase
    private lateinit var dao: TelemetryDao

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), WatchdogDatabase::class.java)
            .allowMainThreadQueries().build()
        dao = db.telemetry()
    }

    @After fun close() = db.close()

    private fun sample(session: Long, t: Long, pid: Int, v: Double?, status: String = if (v != null) "OK" else "NO_DATA") =
        TelemetrySample(sessionId = session, timestamp = t, pid = pid, ecu = "7E8", value = v, unit = "", status = status, raw = null, source = "OBD-II", formula = null)

    @Test fun statsIgnoreMissingValues() = runTest {
        val id = dao.insertSession(RecordingSession(startedAtMillis = 0))
        dao.insertSamples(listOf(sample(id, 1, 0x0C, 800.0), sample(id, 2, 0x0C, null), sample(id, 3, 0x0C, 1200.0)))
        val st = dao.stats(id).single()
        assertEquals(3, st.total)
        assertEquals(2, st.ok)
        assertEquals(800.0, st.min!!, 1e-9)
        assertEquals(1000.0, st.avg!!, 1e-9)
    }

    @Test fun summariesCountSamples() = runTest {
        val id = dao.insertSession(RecordingSession(startedAtMillis = 10))
        dao.insertSamples(listOf(sample(id, 11, 0x0D, 0.0), sample(id, 15, 0x0D, 5.0)))
        val s = dao.observeSummaries().first().single()
        assertEquals(2, s.sampleCount)
        assertEquals(15L, s.lastSampleMillis)
    }

    @Test fun zeroIsStoredAsZeroNotNull() = runTest {
        val id = dao.insertSession(RecordingSession(startedAtMillis = 0))
        dao.insertSamples(listOf(sample(id, 1, 0x0D, 0.0), sample(id, 2, 0x0D, null)))
        val s = dao.series(id, 0x0D)
        assertEquals(0.0, s[0].value!!, 1e-9)
        assertNull(s[1].value)
    }

    @Test fun deleteCascadesSamples() = runTest {
        val id = dao.insertSession(RecordingSession(startedAtMillis = 0))
        dao.insertSamples(listOf(sample(id, 1, 0x0C, 1.0)))
        dao.delete(id)
        assertTrue(dao.allSamples(id).isEmpty())
    }

    @Test fun openSessionsAreFound() = runTest {
        val a = dao.insertSession(RecordingSession(startedAtMillis = 0))
        val b = dao.insertSession(RecordingSession(startedAtMillis = 0))
        dao.finish(b, 100, interrupted = false)
        assertEquals(listOf(a), dao.openSessions().map { it.id })
    }
}
