package com.ccwatchdog.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExchangeLogTest {
    @Test fun ringBufferKeepsLast() {
        val log = ExchangeLog(capacity = 3, clock = { 0L })
        repeat(5) { log.info("e$it") }
        assertEquals(listOf("e2", "e3", "e4"), log.entries.value.map { it.text })
    }

    @Test fun addressIsMasked() {
        assertEquals("**:**:**:**:44:55", ExchangeLog.maskAddress("00:11:22:33:44:55"))
        assertEquals("скрыт", ExchangeLog.maskAddress("garbage"))
    }

    @Test fun controlCharsVisible() = assertEquals("OK\\r\\n>", ExchangeLog.visible("OK\r\n>"))

    @Test fun exportContainsHeaderAndEntries() {
        val log = ExchangeLog(clock = { 0L })
        log.tx("ATZ")
        log.rx("ELM327 v1.5")
        val text = ExchangeLog.format(log.entries.value, "HEADER")
        assertTrue(text.startsWith("HEADER"))
        assertTrue(text.contains("TX    ATZ"))
        assertFalse(text.contains("00:11:22"))
    }
}
