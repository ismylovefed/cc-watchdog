package com.ccwatchdog.data

import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class AlertsAndTripsTest {
    private val now = 100_000L
    private fun r(ecu: String, pid: Int, v: Double, at: Long = now) = ReadKey(ecu, pid) to Reading(pid, v, at, ReadingStatus.OK, at, null, ecu)

    @Test fun rulesFireOnlyOnFreshValuesOverThreshold() {
        val cfg = AlertConfig()
        val hot = mapOf(r("7E8", 0x05, 112.0), r(TpPids.GEARBOX, TpPids.pid(11, 1), 95.0))
        assertEquals(setOf(AlertKind.COOLANT), AlertRules.evaluate(hot, now, cfg).keys)
        // Устаревшее значение не поднимает тревогу.
        assertTrue(AlertRules.evaluate(mapOf(r("7E8", 0x05, 120.0, at = now - 10_000)), now, cfg).isEmpty())
        // Выключено правило или всё — тишина.
        assertTrue(AlertRules.evaluate(hot, now, cfg.copy(off = setOf(AlertKind.COOLANT))).isEmpty())
        assertTrue(AlertRules.evaluate(hot, now, cfg.copy(enabled = false)).isEmpty())
    }

    @Test fun boostDeficitOnlyAtWideOpenThrottleAndVoltageOnlyWithEngineRunning() {
        val cfg = AlertConfig()
        val e = TpPids.ENGINE
        // Запись 18:16: 5520 об/мин, задано 2100, факт 1660 → недобор 440.
        val wot = mapOf(r(e, TpPids.pid(115, 3), 2100.0), r(e, TpPids.pid(115, TpPids.BOOST_DEFICIT), 440.0))
        assertEquals(440.0, AlertRules.evaluate(wot, now, cfg)[AlertKind.BOOST_DEFICIT]!!, 1e-9)
        val partial = mapOf(r(e, TpPids.pid(115, 3), 900.0), r(e, TpPids.pid(115, TpPids.BOOST_DEFICIT), 400.0))
        assertTrue(AlertRules.evaluate(partial, now, cfg).isEmpty())
        // 11,8 В при выключенном моторе — норма; при 800 об/мин — предупреждение.
        assertTrue(AlertRules.evaluate(mapOf(r("7E8", 0x42, 11.8)), now, cfg).isEmpty())
        val running = mapOf(r("7E8", 0x42, 11.8), r("7E8", 0x0C, 800.0))
        assertEquals(setOf(AlertKind.VOLTAGE_LOW), AlertRules.evaluate(running, now, cfg).keys)
        // Температура масла со щитка 17 (DID 202F).
        assertEquals(setOf(AlertKind.ENGINE_OIL), AlertRules.evaluate(mapOf(r(ClusterPids.ECU, ClusterPids.OIL, 132.0)), now, cfg).keys)
        // Откат: значения отрицательные (−2,3 в записи) — сравнивается модуль.
        assertTrue(AlertRules.evaluate(mapOf(r(e, TpPids.pid(20, 3), -2.3)), now, cfg).isEmpty())
        assertEquals(setOf(AlertKind.KNOCK), AlertRules.evaluate(mapOf(r(e, TpPids.pid(20, 3), -4.5)), now, cfg).keys)
    }

    @Test fun monitorNeedsTwoHitsBeepsOnceAndMutes() {
        var t = now
        var beeps = 0
        val readings = MutableStateFlow(mapOf(r("7E8", 0x05, 115.0)))
        val prefs = org.robolectric.RuntimeEnvironment.getApplication()
        val store = AlertStore(prefs.getSharedPreferences("alerts_test", 0))
        val m = AlertMonitor(TestScope(), readings, store, beep = { beeps++ }, clock = { t })
        m.tick()
        assertTrue(m.active.value.isEmpty()) // одиночный выброс — ещё не тревога
        m.tick()
        assertEquals(AlertKind.COOLANT, m.active.value.single().kind)
        m.tick()
        assertEquals(1, beeps)
        m.acknowledge(AlertKind.COOLANT)
        t += 60_000
        readings.value = mapOf(r("7E8", 0x05, 115.0, at = t))
        m.tick(); m.tick()
        assertTrue(m.active.value.isEmpty()) // заглушено на 5 мин
        t += AlertMonitor.MUTE_MS
        readings.value = mapOf(r("7E8", 0x05, 115.0, at = t))
        m.tick()
        assertFalse(m.active.value.isEmpty())
    }

    /** 26.10.2026: откат −4,5° держался ~1,5 с — сигнал был, плашка исчезла. Теперь держится до «Понятно». */
    @Test fun knockAlertStaysWithPeakAfterValueReturnsToNormal() {
        var t = now
        var beeps = 0
        val e = TpPids.ENGINE
        val readings = MutableStateFlow(mapOf(r(e, TpPids.pid(20, 2), -3.0), r(e, TpPids.pid(20, 3), -4.5)))
        val store = AlertStore(org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("alerts_knock", 0))
        val m = AlertMonitor(TestScope(), readings, store, beep = { beeps++ }, clock = { t })
        m.tick(); m.tick()
        t += 1000
        readings.value = mapOf(r(e, TpPids.pid(20, 3), -3.8, at = t))
        m.tick()
        t += 1000
        readings.value = mapOf(r(e, TpPids.pid(20, 3), 0.0, at = t))
        m.tick()
        val a = m.active.value.single()
        assertFalse(a.ongoing)
        assertEquals(4.5, a.peak, 1e-9)
        assertEquals("цил. 3", a.detail)
        assertEquals(1, beeps)
        t += 10 * 60_000
        m.tick()
        assertEquals(1, m.active.value.size) // без «Понятно» не уходит
        m.acknowledge(AlertKind.KNOCK)
        assertTrue(m.active.value.isEmpty())
    }

    @Test fun peaksTrackMinMaxOfEngineGaugesAndReset() {
        var t = now
        val p = PeakTracker { t }
        val e = TpPids.ENGINE
        p.update(mapOf(r(e, TpPids.pid(20, 3), 0.0), r(e, TpPids.pid(115, 4), 1940.0), r(TpPids.GEARBOX, TpPids.pid(11, 1), 60.0)))
        p.update(mapOf(r(e, TpPids.pid(20, 3), -4.5), r(e, TpPids.pid(115, 4), 2050.0)))
        p.update(mapOf(r(e, TpPids.pid(20, 3), -4.5, at = now - 10_000))) // устаревшее не считается
        assertEquals(Peak(-4.5, 0.0), p.peaks.value[ReadKey(e, TpPids.pid(20, 3))])
        assertEquals(Peak(1940.0, 2050.0), p.peaks.value[ReadKey(e, TpPids.pid(115, 4))])
        assertNull(p.peaks.value[ReadKey(TpPids.GEARBOX, TpPids.pid(11, 1))])
        t += 1
        p.reset()
        p.update(mapOf(r(e, TpPids.pid(20, 3), -4.5))) // снято до сброса
        assertTrue(p.peaks.value.isEmpty())
    }

    @Test fun tripDistanceBySpeedIntegration() {
        // 60 км/ч ровно 6 минут точками раз в секунду = 6 км; пропуск 31 с не считается.
        val pts = (0..360).map { now + it * 1000L to 60.0 } + (now + 391_000L to 60.0)
        val s = TripMath.stats(pts, listOf(187_400.0, 187_406.0), 391_000)
        assertEquals(6.0, s.distanceKm!!, 1e-6)
        assertEquals(31, s.gapSeconds)
        assertEquals(6.0, s.odometerKm!!, 1e-9)
        assertEquals(60.0, s.maxSpeedKmh!!, 1e-9)
        assertNull(TripMath.stats(emptyList(), emptyList(), null).distanceKm)
    }

    @Test fun fuelFullToFull() {
        val l = listOf(
            Refuel(1, 40.0, 60.0, 187_000.0, full = true),
            Refuel(2, 10.0, 62.0, 187_200.0, full = false),
            Refuel(3, 35.0, 64.0, 187_600.0, full = true),
        )
        val s = FuelMath.summary(l)
        assertEquals(85.0, s.totalLiters, 1e-9)
        assertEquals(600.0, s.distanceKm!!, 1e-9)
        assertEquals(45.0 / 600 * 100, s.litersPer100!!, 1e-9) // 7,5 л/100 км
        assertEquals((10 * 62.0 + 35 * 64.0) / 600, s.costPerKm!!, 1e-9)
        assertNull(FuelMath.summary(l.take(2)).litersPer100)
    }
}
