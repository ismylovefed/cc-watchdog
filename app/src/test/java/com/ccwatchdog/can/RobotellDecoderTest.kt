package com.ccwatchdog.can

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RobotellDecoderTest {
    private val dec = RobotellDecoder { 7L }

    @Test fun simpleFrame() {
        val f = dec.feed(RobotellDecoder.encodeForTest(0x320, intArrayOf(0x01, 0x02, 0x03))).single()
        assertEquals(0x320, f.id)
        assertEquals("320", f.idHex)
        assertArrayEquals(intArrayOf(1, 2, 3), f.data)
    }

    @Test fun escapedBytesInsideBody() {
        // ID и данные содержат AA, 55, A5 — должны пройти через экранирование.
        val f = dec.feed(RobotellDecoder.encodeForTest(0x55AA, intArrayOf(0xAA, 0x55, 0xA5, 0x00, 0xFF))).single()
        assertEquals(0x55AA, f.id)
        assertArrayEquals(intArrayOf(0xAA, 0x55, 0xA5, 0x00, 0xFF), f.data)
    }

    @Test fun splitAcrossReadsAndGarbage() {
        val a = RobotellDecoder.encodeForTest(0x101, intArrayOf(9))
        val b = RobotellDecoder.encodeForTest(0x102, intArrayOf(8, 7))
        val stream = byteArrayOf(0x12, 0x34) + a + byteArrayOf(0x00) + b
        val got = stream.toList().chunked(5).flatMap { dec.feed(it.toByteArray()) }
        assertEquals(listOf(0x101, 0x102), got.map { it.id })
    }

    @Test fun badChecksumDropped() {
        val p = RobotellDecoder.encodeForTest(0x200, intArrayOf(1, 2))
        p[p.size - 3] = (p[p.size - 3] + 1).toByte() // портим контрольную сумму
        assertTrue(dec.feed(p).isEmpty())
        assertEquals(1, dec.badChecksum)
    }

    @Test fun configPacketIgnored() {
        assertTrue(dec.feed(RobotellDecoder.encodeForTest(0x01FFFED0, intArrayOf(0x20, 0xA1, 0x07, 0x00), extended = true, channel = 0xFF)).isEmpty())
    }

    @Test fun extendedId() {
        val f = dec.feed(RobotellDecoder.encodeForTest(0x17330110, intArrayOf(1), extended = true)).single()
        assertEquals("17330110", f.idHex)
    }
}
