package com.ccwatchdog.obd.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Mode01ParserTest {
    @Test fun withoutHeaders() {
        val f = Mode01Parser.parse(listOf("41 0C 1A F8"), 0x0C).single()
        assertNull(f.ecu)
        assertArrayEquals(intArrayOf(0x1A, 0xF8), f.data)
    }

    @Test fun canHeadersTwoEcusAndPaddingTrimmed() {
        val frames = Mode01Parser.parse(listOf("7E8 04 41 0C 1A F8 55 55 55", "7E9 04 41 0C 1A F0 AA AA AA"), 0x0C)
        assertEquals(listOf("7E8", "7E9"), frames.map { it.ecu })
        assertArrayEquals(intArrayOf(0x1A, 0xF8), frames[0].data)
    }

    @Test fun otherPidIsIgnored() = assertTrue(Mode01Parser.parse(listOf("7E8 03 41 0D 00"), 0x0C).isEmpty())

    @Test fun garbageIsIgnored() = assertTrue(Mode01Parser.parse(listOf("41 0C ZZ 00"), 0x0C).isEmpty())

    /** Реальный ответ двигателя на 0100 (Passat CC, 2026-10-22). */
    @Test fun supportedMaskFromCar() {
        val s = Mode01Parser.supported(0x00, intArrayOf(0xBE, 0x1F, 0xA8, 0x13))
        for (p in listOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20)) {
            assertTrue("PID %02X".format(p), p in s)
        }
        assertFalse(0x0B in s)
        assertFalse(0x02 in s)
    }
}
