package com.ccwatchdog.data

import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.LiveState
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import com.ccwatchdog.presentation.components.carGeometry
import com.ccwatchdog.presentation.screens.CockpitData
import com.ccwatchdog.vehicle.CarModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Демо-состояние на секунде [t] как LiveState — так же, как его видит приложение. */
fun demoLive(t: Double, now: Long, fresh: Boolean = true): LiveState {
    val at = if (fresh) now - 100 else now - 10_000
    val readings = DemoDrive.values(DemoDrive.sample(t), 187_450.0, 42.0, at)
        .associate { (k, v) -> k to Reading(k.pid, v, at, ReadingStatus.OK, at, DemoDrive.RAW, k.ecu) }
    return LiveState(readings = readings)
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34])
class DemoAndCockpitTest {
    @Test fun demoCycleIsPlausible() {
        val idle = DemoDrive.sample(3.0)
        assertEquals(0.0, idle.speed, 0.0)
        assertEquals(8, idle.selector) // P
        assertTrue(idle.rpm in 700.0..850.0)
        val accel = DemoDrive.sample(30.0)
        assertEquals(5, accel.selector) // D
        assertTrue(accel.gear in 3..6)
        assertTrue(accel.rpm in 1100.0..6500.0)
        // Один откат цил. 3 за круг — чтобы увидеть плашку предупреждения (порог 3°).
        assertEquals(-3.8, DemoDrive.sample(61.4).knock3, 0.0)
        assertEquals(0.0, DemoDrive.sample(70.0).knock3, 0.0)
        (0..1000).map { DemoDrive.sample(it / 5.0) }.forEach {
            assertTrue("${it.rpm}", it.rpm in 600.0..7000.0)
            assertTrue("${it.speed}", it.speed in 0.0..140.0)
        }
    }

    @Test fun cockpitTakesFreshValuesOnly() {
        val now = 1_000_000L
        val d = CockpitData.from(demoLive(30.0, now), now)
        assertEquals(DemoDrive.sample(30.0).speed, d.speed!!, 1e-9)
        assertTrue(d.gearText!!.startsWith("D"))
        assertTrue(d.boost != null && d.coolant != null && d.fuel != null)
        val stale = CockpitData.from(demoLive(30.0, now, fresh = false), now)
        assertNull(stale.speed)
        assertNull(stale.gearText)
    }

    @Test fun cockpitFallsBackToObd() {
        val now = 1_000_000L
        val r = Reading(0x0D, 57.0, now - 100, ReadingStatus.OK, now - 100, null, "7E8")
        val d = CockpitData.from(LiveState(readings = mapOf(ReadKey("7E8", 0x0D) to r)), now)
        assertEquals(57.0, d.speed!!, 0.0)
        assertNull(d.rpm)
        assertNull(d.gearText) // нет ни селектора, ни передачи — «—», а не выдуманное
    }

    @Test fun modelFromVin() {
        assertEquals(CarModel.PASSAT_CC, CarModel.fromVin("WVWZZZ3CZDE567893"))
        assertEquals(CarModel.POLO_SEDAN, CarModel.fromVin("XW8ZZZ61ZDG012345"))
        assertEquals(CarModel.TIGUAN, CarModel.fromVin("WVGZZZ5NZBW012345"))
        assertNull(CarModel.fromVin("WVWZZZ7PZBD012345")) // Touareg — силуэта нет
        assertNull(CarModel.fromVin("не VIN"))
        assertNull(CarModel.fromVin(null))
    }

    @Test fun silhouettesFitTheGrid() {
        // Контуры из tools/cars.py: сетка 1000×340, земля 330; у каждой модели свой контур, стёкла и детали не пустые.
        CarModel.entries.forEach { m ->
            val g = carGeometry(m)
            val b = g.body.getBounds()
            assertTrue("${m.name} $b", b.left >= 0f && b.right <= 1000f && b.top >= 0f && b.bottom <= 340f)
            if (g.art != null) {
                // Трассировка чертежа (CarArt): графика одним путём, внешний контур внутри сетки.
                assertTrue(m.name, !g.art!!.isEmpty && g.wheels.isEmpty())
            } else {
                assertTrue(m.name, !g.glass.isEmpty && !g.details.isEmpty && g.wheels.size == 2)
                assertTrue(m.name, com.ccwatchdog.presentation.components.CarOutlines.ALL.containsKey(m.name))
            }
        }
    }

    @Test fun demoNeverMarkedAsCan() {
        // Метка источника — у каждого демо-значения; по ней Recorder и dropByRaw отличают демо от машины.
        assertTrue(demoLive(10.0, 1L).readings.values.all { it.raw == DemoDrive.RAW })
        assertTrue(demoLive(10.0, 1L).readings.keys.any { it == ReadKey(CanPids.CAN_ECU, CanPids.RPM) })
    }
}
