package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.InitReport
import com.ccwatchdog.obd.elm.InitStep
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun lines(vararg l: String) = AdapterResponse.Lines(l.toList(), l.joinToString("\r"))

private fun rpm(v: Int): (String) -> AdapterResponse? = { c ->
    if (c == "010C") lines("7E8 04 41 0C %02X %02X".format((v * 4) shr 8, (v * 4) and 0xFF)) else null
}

private val module01 = VagModules.ALL.first { it.address == 0x01 }

/** Блок UDS (климат 08): ошибки до стирания — одна, после — [afterClear]. */
private class FakeUdsBlock(private val rpm: Int = 0, private val clearReply: String = "7B0 01 54", private val afterClear: String = "7B0 03 59 02 FF") : AdapterProtocol {
    val sent = mutableListOf<String>()
    private var cleared = false
    override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
    override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
        sent += command
        return when (command) {
            "010C" -> lines("7E8 04 41 0C %02X %02X".format((rpm * 4) shr 8, (rpm * 4) and 0xFF))
            "1902FF" -> if (cleared) lines(afterClear) else lines("7B0 07 59 02 FF D1 11 00 08")
            "14FFFFFF" -> { cleared = true; lines(clearReply) }
            else -> if (command.startsWith("AT")) lines("OK") else AdapterResponse.NoData
        }
    }
}

class DtcClearerTest {
    private val log = ExchangeLog(clock = { 0L })

    @Test fun tp20ClearsOnceAndRereads() = runTest {
        var cleared = false
        val ecu = FakeTp20Ecu(0x01, obd = rpm(0)) { req ->
            when (req) {
                Tp20GroupReader.READ_DTC -> if (cleared) listOf(0x58, 0x00) else listOf(0x58, 0x01, 0x15, 0x70, 0x60)
                Tp20GroupReader.CLEAR_DTC -> { cleared = true; listOf(0x54, 0xFF, 0x00) }
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val out = DtcClearer(ecu, log, clock = { 0L }).clear(module01, uds = false) as ClearOutcome.Done
        assertEquals(DtcClearAnswer.Ok, out.answer)
        assertEquals(listOf("K:5488|96"), out.before)
        assertEquals(emptyList<String>(), out.after)
        assertEquals(1, ecu.kwp.count { it == Tp20GroupReader.CLEAR_DTC })
    }

    @Test fun tp20NegativeTriesSessionOnceAndReports() = runTest {
        val ecu = FakeTp20Ecu(0x01, obd = rpm(0)) { req ->
            when {
                req == Tp20GroupReader.READ_DTC -> listOf(0x58, 0x01, 0x15, 0x70, 0x60)
                req == listOf(0x10, 0x89) -> listOf(0x50, 0x89)
                else -> listOf(0x7F, req[0], 0x22)
            }
        }
        val out = DtcClearer(ecu, log, clock = { 0L }).clear(module01, uds = false) as ClearOutcome.Done
        assertEquals(DtcClearAnswer.Negative(0x22), out.answer)
        assertEquals(2, ecu.kwp.count { it == Tp20GroupReader.CLEAR_DTC }) // до и после 10 89, не больше
        assertEquals(listOf("K:5488|96"), out.after) // ошибка осталась
    }

    @Test fun engineRunningNothingSent() = runTest {
        val ecu = FakeTp20Ecu(0x01, obd = rpm(760)) { listOf(0x58, 0x00) }
        val out = DtcClearer(ecu, log, clock = { 0L }).clear(module01, uds = false)
        assertTrue(out is ClearOutcome.NotSent && out.reason.contains("двигатель работает"))
        assertTrue(ecu.kwp.isEmpty())
    }

    @Test fun noRpmNothingSent() = runTest {
        val ecu = FakeTp20Ecu(0x01) { listOf(0x58, 0x00) }
        val out = DtcClearer(ecu, log, clock = { 0L }).clear(module01, uds = false)
        assertTrue(out is ClearOutcome.NotSent)
        assertTrue(ecu.kwp.isEmpty())
    }

    @Test fun noCodesNothingCleared() = runTest {
        val ecu = FakeTp20Ecu(0x01, obd = rpm(0)) { listOf(0x58, 0x00) }
        val out = DtcClearer(ecu, log, clock = { 0L }).clear(module01, uds = false)
        assertTrue(out is ClearOutcome.NotSent)
        assertFalse(ecu.kwp.contains(Tp20GroupReader.CLEAR_DTC))
    }

    @Test fun airbagExcluded() = runTest {
        val ecu = FakeTp20Ecu(0x15, obd = rpm(0)) { listOf(0x58, 0x01, 0x00, 0x01, 0x60) }
        val out = DtcClearer(ecu, log, clock = { 0L }).clear(VagModules.ALL.first { it.address == 0x15 }, uds = false)
        assertTrue(out is ClearOutcome.NotSent)
        assertTrue(ecu.sent.isEmpty())
        assertFalse(DtcClearer.allowed(0x15))
        assertFalse(0x15 in Tp20GroupReader.CLEAR_MODULES)
        assertTrue(0x03 in Tp20GroupReader.CLEAR_MODULES)
    }

    @Test fun udsClearAndReread() = runTest {
        val car = FakeUdsBlock()
        val out = DtcClearer(car, log, clock = { 0L }).clear(VagModules.ALL.first { it.address == 0x08 }, uds = true) as ClearOutcome.Done
        assertEquals("UDS", out.protocol)
        assertEquals(DtcClearAnswer.Ok, out.answer)
        assertEquals(1, out.before.size)
        assertEquals(emptyList<String>(), out.after)
        assertEquals(1, car.sent.count { it == "14FFFFFF" })
        assertTrue(car.sent.contains("ATAR")) // адаптер возвращён к обычному приёму
    }

    @Test fun udsNegative() = runTest {
        val car = FakeUdsBlock(clearReply = "7B0 03 7F 14 22", afterClear = "7B0 07 59 02 FF D1 11 00 08")
        val out = DtcClearer(car, log, clock = { 0L }).clear(VagModules.ALL.first { it.address == 0x08 }, uds = true) as ClearOutcome.Done
        assertEquals(DtcClearAnswer.Negative(0x22), out.answer)
        assertEquals(1, out.after!!.size)
        assertEquals(1, car.sent.count { it == "14FFFFFF" })
    }
}
