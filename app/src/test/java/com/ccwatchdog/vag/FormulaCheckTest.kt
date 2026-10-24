package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Группы — байты из дампа двигателя 24.10.2026 (ХХ, прогретый); OBD — те же величины в кодировке J1979. */
class FormulaCheckTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16) }

    @Test fun groupsAgreeWithObdAtIdle() = runTest {
        val obd = mapOf(
            "010C" to "7E8 04 41 0C 0B E0", // 760 об/мин
            "0110" to "7E8 04 41 10 00 BF", // 1,91 г/с
            "010E" to "7E8 03 41 0E 79",    // −3,5°
            "0105" to "7E8 03 41 05 8A",    // 98 °C
            "0142" to "7E8 04 41 42 35 3E", // 13,63 В
            "010F" to "7E8 03 41 0F 61",    // 57 °C
        )
        val groups = mapOf(
            1 to hex("01 C8 13 05 0A C6 14 32 86 10 FF 7F"),
            3 to hex("01 C8 13 19 59 01 21 FF 03 1B 4B 7B"),
            4 to hex("01 C8 13 15 5E 91 05 0A C6 05 0A 9D"),
        )
        val ecu = FakeTp20Ecu(0x01, obd = { c -> obd[c]?.let { AdapterResponse.Lines(listOf(it), it) } }) { req ->
            listOf(0x61, req[1]) + groups.getValue(req[1])
        }
        val rows = FormulaCheck(ecu, ExchangeLog(clock = { 0L })).run(setOf(0x0C, 0x10, 0x0E, 0x05, 0x42, 0x0F)).getOrThrow()
        assertEquals(6, rows.size)
        rows.forEach { assertEquals(it.pair.name, true, it.ok) }
        assertEquals(760.0, rows.first { it.pair.pid == 0x0C }.group!!, 1e-9)
        // В блок ушли только чтения групп 1, 3, 4.
        assertEquals(listOf(listOf(0x21, 1), listOf(0x21, 3), listOf(0x21, 4)), ecu.kwp)
        assertTrue("ATSH7DF" in ecu.sent)
    }

    @Test fun unsupportedObdPidsAreSkipped() = runTest {
        val ecu = FakeTp20Ecu(0x01) { req -> listOf(0x61, req[1], 0x01, 0xC8, 0x13) }
        val rows = FormulaCheck(ecu, ExchangeLog(clock = { 0L })).run(setOf(0x0C)).getOrThrow()
        assertEquals(1, rows.size)
        assertEquals(null, rows[0].ok) // OBD не ответил — «нет данных», не «совпадает»
    }
}
