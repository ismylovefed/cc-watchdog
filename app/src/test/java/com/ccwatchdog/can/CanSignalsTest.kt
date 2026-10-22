package com.ccwatchdog.can

import com.ccwatchdog.obd.protocol.CanPids
import org.junit.Assert.assertEquals
import org.junit.Test

/** Кадры — из реальных дампов владельца (2026-10-23). */
class CanSignalsTest {
    private fun f(id: Int, hex: String) = CanFrame(id, false, hex.split(" ").map { it.toInt(16) }.toIntArray(), 0)
    private fun List<Pair<Int, Double>>.v(pid: Int) = first { it.first == pid }.second

    @Test fun rpmAndBrakeFrom35B() {
        val s = CanSignals()
        val r = s.decode(f(0x35B, "00 F6 0B C2 03 18 0E 21"))
        assertEquals(765.5, r.v(CanPids.RPM), 1e-9)
        assertEquals(1.0, r.v(CanPids.BRAKE), 1e-9)
        assertEquals(0.0, s.decode(f(0x35B, "00 94 21 C2 00 18 0A 36")).v(CanPids.BRAKE), 1e-9)
    }

    @Test fun speedFrom351() {
        // OBD в тот момент: 9 км/ч.
        assertEquals(9.02, CanSignals().decode(f(0x351, "00 0C 07 00 00 00 00 00")).v(CanPids.SPEED), 1e-9)
    }

    @Test fun selectorSequence() {
        val s = CanSignals()
        fun sel(): Double = s.decode(f(0x35B, "00 F6 0B C2 03 18 0E 21")).firstOrNull { it.first == CanPids.SELECTOR }?.second ?: -1.0
        assertEquals(-1.0, sel(), 0.0) // ещё не знаем про P
        s.decode(f(0x2C1, "00 00 8D 00 02 00"))
        s.decode(f(0x351, "00 00 00 00 00 00 00 00"))
        assertEquals(0.0, sel(), 0.0) // P
        s.decode(f(0x2C1, "00 00 8D 00 82 00"))
        s.decode(f(0x351, "02 00 00 00 00 00 00 00"))
        assertEquals(1.0, sel(), 0.0) // R
        s.decode(f(0x351, "00 00 00 00 00 00 00 00"))
        assertEquals(2.0, s.decode(f(0x35B, "00 F6 0B C2 03 18 0E 21")).v(CanPids.SELECTOR), 0.0) // N (б6=0E)
        assertEquals(3.0, s.decode(f(0x35B, "00 F6 0B C2 03 18 0A 21")).v(CanPids.SELECTOR), 0.0) // D (б6=0A)
    }

    @Test fun otherIdsIgnored() {
        assertEquals(emptyList<Pair<Int, Double>>(), CanSignals().decode(f(0x5B5, "DF 0C 4F 48 09 B6 68 03")))
    }

    @Test fun selectorText() {
        assertEquals("D/S", CanPids.selectorText(3.0))
    }
}
