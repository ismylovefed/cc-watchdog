package com.ccwatchdog.obd.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PidsTest {
    private fun v(pid: Int, vararg d: Int) = Pids.decode(Pids.all.getValue(pid), d)!!

    @Test fun rpm() = assertEquals(1726.0, v(0x0C, 0x1A, 0xF8), 1e-9)
    @Test fun speedZeroIsAValue() = assertEquals(0.0, v(0x0D, 0x00), 1e-9)
    @Test fun coolant() = assertEquals(83.0, v(0x05, 0x7B), 1e-9)
    @Test fun negativeTemperature() = assertEquals(-35.0, v(0x0F, 0x05), 1e-9)
    @Test fun loadFull() = assertEquals(100.0, v(0x04, 0xFF), 1e-9)
    @Test fun fuelTrimZeroAtMidpoint() = assertEquals(0.0, v(0x06, 0x80), 1e-9)
    @Test fun fuelTrimNegative() = assertEquals(-100.0, v(0x07, 0x00), 1e-9)
    @Test fun maf() = assertEquals(12.34, v(0x10, 0x04, 0xD2), 1e-9)
    @Test fun timing() = assertEquals(-64.0, v(0x0E, 0x00), 1e-9)
    @Test fun moduleVoltage() = assertEquals(14.4, v(0x42, 0x38, 0x40), 1e-9)
    @Test fun lambdaOne() = assertEquals(1.0, v(0x24, 0x80, 0x00, 0x00, 0x00), 1e-9)

    @Test fun tooFewBytesIsNotAValue() = assertNull(Pids.decode(Pids.all.getValue(0x0C), intArrayOf(0x1A)))

    @Test fun fuelSystemText() {
        val def = Pids.all.getValue(0x03)
        assertEquals("замкнутый контур", def.format(2.0))
    }

    @Test fun supportMaskPids() {
        assertTrue(Pids.isSupportMask(0x20))
        assertFalse(Pids.isSupportMask(0x0C))
    }
}
