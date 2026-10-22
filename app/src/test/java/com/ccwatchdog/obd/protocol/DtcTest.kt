package com.ccwatchdog.obd.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DtcTest {
    @Test fun codeLetters() {
        assertEquals("P0133", DtcParser.code(0x01, 0x33))
        assertEquals("C0035", DtcParser.code(0x40, 0x35))
        assertEquals("B1234", DtcParser.code(0x92, 0x34))
        assertEquals("U0100", DtcParser.code(0xC1, 0x00))
        assertEquals("P2187", DtcParser.code(0x21, 0x87))
    }

    @Test fun singleFrameTwoCodes() {
        val p = IsoTp.assemble(listOf("7E8 06 43 02 01 33 01 71 55")).getValue("7E8").single()
        assertEquals(DtcList.Codes(listOf("P0133", "P0171")), DtcParser.parse(DtcKind.STORED, p))
    }

    @Test fun noCodesIsEmptyList() {
        val p = IsoTp.assemble(listOf("7E8 02 43 00 55 55 55 55 55")).getValue("7E8").single()
        assertEquals(DtcList.Codes(emptyList()), DtcParser.parse(DtcKind.STORED, p))
    }

    @Test fun multiFrameThreeCodesFromTwoEcus() {
        val r = IsoTp.assemble(
            listOf(
                "7E8 10 08 43 03 01 33 01",
                "7E9 02 43 00 55 55 55 55 55",
                "7E8 21 71 03 00 55 55 55 55",
            ),
        )
        assertEquals(DtcList.Codes(listOf("P0133", "P0171", "P0300")), DtcParser.parse(DtcKind.STORED, r.getValue("7E8").single()))
        assertEquals(DtcList.Codes(emptyList()), DtcParser.parse(DtcKind.STORED, r.getValue("7E9").single()))
    }

    @Test fun negativeResponseIsUnsupported() {
        val p = IsoTp.assemble(listOf("7E8 03 7F 0A 11 55 55 55 55")).getValue("7E8").single()
        assertEquals(DtcList.Unsupported(0x11), DtcParser.parse(DtcKind.PERMANENT, p))
    }

    @Test fun wrongServiceIsNull() = assertNull(DtcParser.parse(DtcKind.PENDING, intArrayOf(0x43, 0x00)))

    @Test fun withoutHeadersWholeLine() {
        val r = IsoTp.assemble(listOf("43 01 01 33"))
        assertArrayEquals(intArrayOf(0x43, 0x01, 0x01, 0x33), r.getValue("?").single())
    }

    @Test fun monitorStatusSpark() {
        // MIL вкл, 2 кода; все непрерывные доступны и завершены; катализатор доступен, не завершён.
        val m = MonitorStatus.decode(intArrayOf(0x82, 0x07, 0x01, 0x01))!!
        assertTrue(m.mil)
        assertEquals(2, m.dtcCount)
        assertFalse(m.compressionIgnition)
        val cat = m.monitors.first { it.name == "Катализатор" }
        assertTrue(cat.available)
        assertFalse(cat.complete)
        assertTrue(m.monitors.first { it.name == "Пропуски зажигания" }.complete)
        assertFalse(m.monitors.first { it.name == "Система EGR" }.available)
    }
}
