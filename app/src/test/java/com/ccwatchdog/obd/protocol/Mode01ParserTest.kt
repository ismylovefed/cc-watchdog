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

    @Test fun multiPidSingleAndMultiFrame() {
        // Одиночный кадр: 0C (2 байта) + 0D (1 байт) = 6 байт полезной нагрузки.
        val sf = Mode01Parser.parseMulti(listOf("7E8 06 41 0C 1A F8 0D 28 55"), setOf(0x0C, 0x0D))
        assertEquals(2, sf.size)
        assertEquals(0x0C, sf[0].pid)
        assertArrayEquals(intArrayOf(0x1A, 0xF8), sf[0].data)
        assertEquals(0x0D, sf[1].pid)
        assertArrayEquals(intArrayOf(0x28), sf[1].data)
        assertEquals(1, Mode01Parser.expectedCanFrames(listOf(0x0C, 0x0D)))

        // Многокадровый ISO-TP: 04 (1) + 05 (1) + 0C (2) + 0D (1) = 10 байт (0x0A) → 2 кадра.
        val mf = Mode01Parser.parseMulti(
            listOf(
                "7E8 10 0A 41 04 80 05 7A 0C",
                "7E8 21 1A F8 0D 40 AA AA AA",
            ),
            setOf(0x04, 0x05, 0x0C, 0x0D),
        )
        assertEquals(listOf(0x04, 0x05, 0x0C, 0x0D), mf.map { it.pid })
        assertArrayEquals(intArrayOf(0x7A), mf[1].data)
        assertArrayEquals(intArrayOf(0x1A, 0xF8), mf[2].data)
        assertArrayEquals(intArrayOf(0x40), mf[3].data)
        assertEquals(2, Mode01Parser.expectedCanFrames(listOf(0x04, 0x05, 0x0C, 0x0D)))
    }
}
