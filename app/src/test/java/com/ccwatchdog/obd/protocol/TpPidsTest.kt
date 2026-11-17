package com.ccwatchdog.obd.protocol

import com.ccwatchdog.vag.GroupField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TpPidsTest {
    @Test fun pidEncodesGroupAndField() {
        val p = TpPids.pid(115, 4)
        assertEquals(115, TpPids.group(p))
        assertEquals(4, TpPids.field(p))
        assertEquals(null, TpPids.group(0x0C))
        assertEquals(null, TpPids.group(CanPids.RPM))
        assertTrue(TpPids.defs.all { it.pid in Pids.all && it.pid in Pids.FORMULAS })
    }

    /** Значения с машины 24.10.2026: передача «1» в D, селектор « S», масло 11.1 = 9,4 °C, наддув 1980 мбар. */
    @Test fun valuesFromRealFields() {
        val gear = TpPids.pid(22, 2)
        val v = TpPids.value(gear, GroupField(0x11, 0x20, 0x31))!!
        assertEquals("1", Pids.all.getValue(gear).format(v))
        assertEquals("нет", Pids.all.getValue(gear).format(TpPids.value(gear, GroupField(0x11, 0x20, 0x20))!!))
        assertEquals("S", Pids.all.getValue(TpPids.pid(22, 1)).format(TpPids.value(TpPids.pid(22, 1), GroupField(0x11, 0x20, 0x53))!!))
        // Масло 11.1 — по калибровке холодных пусков; здесь проверяется формула таблицы.
        val saved = com.ccwatchdog.vag.DsgOilCalibration.current
        com.ccwatchdog.vag.DsgOilCalibration.current = com.ccwatchdog.vag.DsgOilCalibration.TABLE
        try {
            assertEquals(9.4, TpPids.value(TpPids.pid(11, 1), GroupField(0x9F, 0x5E, 0x80))!!, 1e-9)
        } finally {
            com.ccwatchdog.vag.DsgOilCalibration.current = saved
        }
        assertEquals(1980.0, TpPids.value(TpPids.pid(115, 4), GroupField(0x12, 0xFA, 0xC6))!!, 1e-9)
    }
}
