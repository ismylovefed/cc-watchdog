package com.ccwatchdog.data

import android.app.Application
import com.ccwatchdog.domain.ChartPoint
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.LiveState
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EventRecorderTest {
    private val rpm = ReadKey("7E8", 0x0C)
    private val speed = ReadKey("7E8", 0x0D)
    private val t0 = 100_000L

    private val live = LiveState(
        readings = mapOf(
            rpm to Reading(0x0C, 2100.0, t0 - 300, ReadingStatus.OK, t0 - 300, null, "7E8"),
            // Устаревшее значение не должно попасть в «момент».
            speed to Reading(0x0D, 40.0, t0 - 9_000, ReadingStatus.NO_DATA, t0 - 200, null, "7E8"),
        ),
        history = mapOf(
            rpm to listOf(ChartPoint(t0 - 20_000, 900.0), ChartPoint(t0 - 5_000, 1800.0), ChartPoint(t0 + 2_000, null), ChartPoint(t0 + 4_000, 2500.0)),
            speed to listOf(ChartPoint(t0 - 30_000, 30.0)),
        ),
    )

    @Test fun momentHasOnlyFreshValues() {
        assertEquals("0C@7E8=2100", EventRecorder.moment(live, t0))
    }

    @Test fun windowCutsByTimeAndKeepsGaps() {
        val w = EventRecorder.window(live, t0, 10_000, 10_000)
        assertEquals(setOf(rpm), w.keys)
        assertEquals(listOf(1800.0, null, 2500.0), w.getValue(rpm).map { it.value })
    }

    @Test fun jsonRoundTripPreservesNulls() {
        val w = EventRecorder.window(live, t0, 10_000, 10_000)
        val back = EventRecorder.fromJson(EventRecorder.toJson(w, t0))
        assertEquals(w, back)
    }

    @Test fun completenessIsHonest() {
        val w = EventRecorder.window(live, t0, 10_000, 10_000)
        val c = EventRecorder.completeness(Phase.READY, Phase.FAILED, w, live, null)
        assertTrue(c.contains("с пропусками: 1"))
        assertTrue(c.contains("передача: нет источника"))
        assertTrue(c.contains("коды ошибок: не прочитаны"))
        assertTrue(c.contains("FAILED"))
    }

    @Test fun noConnectionNoData() {
        val c = EventRecorder.completeness(Phase.IDLE, Phase.IDLE, emptyMap(), LiveState(), null)
        assertTrue(c.contains("НЕТ"))
        assertTrue(c.contains("значений в окне нет"))
        assertNull(EventRecorder.moment(LiveState(), t0))
    }
}
