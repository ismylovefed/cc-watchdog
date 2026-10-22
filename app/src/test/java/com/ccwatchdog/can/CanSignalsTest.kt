package com.ccwatchdog.can

import com.ccwatchdog.obd.protocol.CanPids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Кадры — из реальных дампов владельца (2026-10-23). */
class CanSignalsTest {
    private fun f(id: Int, hex: String) = CanFrame(id, false, hex.split(" ").map { it.toInt(16) }.toIntArray(), 0)
    private fun List<Pair<Int, Double>>.v(pid: Int) = first { it.first == pid }.second
    private fun List<Pair<Int, Double>>.opt(pid: Int) = firstOrNull { it.first == pid }?.second

    @Test fun rpmCoolantBrakeFrom35B() {
        val r = CanSignals().decode(f(0x35B, "00 F6 0B BC 03 18 0E 21"))
        assertEquals(765.5, r.v(CanPids.RPM), 1e-9)
        assertEquals(93.0, r.v(CanPids.COOLANT), 1e-9) // OBD в тот момент: 94 °C
        assertEquals(1.0, r.v(CanPids.BRAKE), 1e-9)
    }

    @Test fun coolantInitIsNoValue() = assertNull(CanSignals().decode(f(0x35B, "00 F6 0B 00 00 18 0E 21")).opt(CanPids.COOLANT))

    @Test fun speedFrom351() {
        // OBD в тот момент: 9 км/ч.
        assertEquals(9.02, CanSignals().decode(f(0x351, "00 0C 07 00 00 00 00 00")).v(CanPids.SPEED), 1e-9)
    }

    @Test fun selectorFrom359() {
        val s = CanSignals()
        assertEquals("P", CanPids.selectorText(s.decode(f(0x359, "80 11 07 68 18 2B 40 80")).v(CanPids.SELECTOR)))
        assertEquals("S", CanPids.selectorText(s.decode(f(0x359, "80 11 07 68 18 2B 40 C0")).v(CanPids.SELECTOR)))
        assertEquals("D", CanPids.selectorText(s.decode(f(0x359, "80 11 07 68 18 2B 40 50")).v(CanPids.SELECTOR)))
    }

    @Test fun voltageOutsideOilBoost() {
        val s = CanSignals()
        assertEquals(14.2, s.decode(f(0x571, "B8 00 00 00 00 00")).v(CanPids.VOLTAGE), 1e-9)
        assertEquals(2.5, s.decode(f(0x527, "10 0D 07 80 7B 69 6D 00")).v(CanPids.OUTSIDE), 1e-9)
        val e = s.decode(f(0x555, "08 6C 80 81 32 00 00 99"))
        assertEquals(93.0, e.v(CanPids.OIL), 1e-9)
        assertEquals(1.0, e.v(CanPids.BOOST), 1e-9)
    }

    @Test fun fuelOdometerDoorsLights() {
        val s = CanSignals()
        assertEquals(33.0, s.decode(f(0x621, "00 4D 28 21 00 0D 00")).v(CanPids.FUEL), 1e-9)
        assertEquals(187362.0, s.decode(f(0x65D, "75 E2 DB F2 F7 0F 22 17")).v(CanPids.ODOMETER), 1e-9)
        val l = s.decode(f(0x470, "00 01 00 1A 10 09 00 40"))
        assertEquals("открыто: водитель", CanPids.doorsText(l.v(CanPids.DOORS)))
        assertEquals("габариты, ближний, дальний", CanPids.lightsText(l.v(CanPids.LIGHTS)))
    }

    @Test fun steeringSign() {
        val s = CanSignals()
        assertEquals(43.75, s.decode(f(0x3C3, "E8 03 00 00 80 00 00 00")).v(CanPids.STEERING), 1e-9)
        assertTrue(s.decode(f(0x3C3, "E8 83 00 00 80 00 00 00")).v(CanPids.STEERING) < 0)
    }

    @Test fun otherIdsIgnored() {
        assertEquals(emptyList<Pair<Int, Double>>(), CanSignals().decode(f(0x5B5, "DF 0C 4F 48 09 B6 68 03")))
    }
}
