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

/**
 * Имитация ELM в протоколе B + блок по TP2.0: канал на 0x200, данные с номерами кадров,
 * подтверждения в обе стороны. [answer] — ответ KWP на запрос (без длины TP2.0).
 */
private class FakeTp20Ecu(
    private val address: Int,
    private val countDigit: Boolean = true,
    private val answer: (List<Int>) -> List<Int>,
) : AdapterProtocol {
    val sent = mutableListOf<String>()
    val kwp = mutableListOf<List<Int>>()
    private var rxSeq = 0
    private var txSeq = 0

    override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)

    override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
        sent += command
        if (command == "ATDPN") return lines("A6")
        if (command.startsWith("AT")) return lines("OK")
        var hex = command
        if (hex.length % 2 == 1) {
            if (!countDigit) return AdapterResponse.Error("команда не распознана адаптером", "?")
            hex = hex.dropLast(1)
        }
        val b = hex.chunked(2).map { it.toInt(16) }
        return when {
            b.size == 7 && b[1] == 0xC0 -> lines("%03X 00 D0 00 03 40 07 01".format(0x200 + address))
            b[0] == 0xA0 -> lines("300 A1 0F 8A FF 4A FF")
            b[0] == 0xA3 -> lines("300 A1 0F 8A FF 4A FF")
            b[0] == 0xA8 -> AdapterResponse.NoData
            b[0] shr 4 == 0xB -> AdapterResponse.NoData // подтверждение тестера
            b[0] shr 4 == 0x1 -> {
                assertEquals("номер кадра тестера", rxSeq, b[0] and 0x0F)
                rxSeq = (rxSeq + 1) and 0x0F
                val req = b.drop(3)
                kwp += req
                val msg = answer(req)
                val payload = listOf(msg.size shr 8, msg.size and 0xFF) + msg
                val chunks = payload.chunked(7)
                val out = mutableListOf("300 B%X".format(rxSeq))
                chunks.forEachIndexed { i, ch ->
                    val op = if (i == chunks.lastIndex) 0x1 else 0x2
                    out += "300 " + (listOf((op shl 4) or txSeq) + ch).joinToString(" ") { "%02X".format(it) }
                    txSeq = (txSeq + 1) and 0x0F
                }
                lines(*out.toTypedArray())
            }
            else -> AdapterResponse.NoData
        }
    }
}

class Tp20GroupReaderTest {
    private val log = ExchangeLog(clock = { 0L })

    /** DSG: группы 96/97 — поля типа 0x0D (мм). */
    private fun dsg(req: List<Int>): List<Int> = when (req) {
        listOf(0x21, 97) -> listOf(0x61, 97, 0x0D, 100, 150, 0x0D, 100, 192, 0x0D, 100, 127, 0x05, 10, 130)
        listOf(0x21, 96) -> listOf(0x61, 96, 0x0D, 100, 140, 0x0D, 100, 140, 0x0D, 100, 177, 0x05, 10, 130)
        else -> listOf(0x7F, req[0], 0x12)
    }

    @Test fun readsGroupsAcrossFramesAcksAndRestoresAdapter() = runTest {
        val ecu = FakeTp20Ecu(0x02, answer = ::dsg)
        val reads = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { s -> listOf(97, 96).associateWith { s.read(it) } }.getOrThrow()

        val g97 = reads.getValue(97) as GroupRead.Ok
        assertEquals(4, g97.fields.size)
        assertEquals("6.500 мм", g97.fields[1].display.replace(',', '.'))
        assertEquals("30.0 °C", g97.fields[3].display.replace(',', '.'))
        val (k1, _) = KwpGroups.clutchReserve(reads)
        assertEquals(1.5, k1!!, 1e-9) // 6.5 − 5.0

        // Рецепт ELM: переменная длина кадра, без своего FC, фильтр на ответ шлюза, цифра числа ответов.
        listOf("ATPBC001", "ATSPB", "ATCAF0", "ATCFC0", "ATCRA202", "ATSH740", "ATCRA300", "02C000100003011").forEach {
            assertTrue("отправлено $it", it in ecu.sent)
        }
        // Каждое сообщение блока подтверждено (данные блока: 3 кадра на группу, номера 0–2 и 3–5).
        assertTrue("B3" + "1" in ecu.sent)
        assertTrue("B6" + "1" in ecu.sent)
        // В блок ушли только чтения групп.
        assertEquals(listOf(listOf(0x21, 97), listOf(0x21, 96)), ecu.kwp)
        // Канал закрыт, адаптер возвращён к прежнему протоколу.
        assertTrue("A8" in ecu.sent)
        assertEquals("ATSPA6", ecu.sent.last())
    }

    @Test fun startsStandardSessionOnlyAfterRefusal() = runTest {
        var session = false
        val ecu = FakeTp20Ecu(0x01) { req ->
            when {
                req == listOf(0x10, 0x89) -> listOf(0x50, 0x89).also { session = true }
                !session -> listOf(0x7F, 0x21, 0x80)
                else -> listOf(0x61, 1, 0x01, 50, 80)
            }
        }
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x01) { it.read(1) }.getOrThrow() as GroupRead.Ok
        assertEquals("800 об/мин", r.fields[0].display)
        assertEquals(listOf(listOf(0x21, 1), listOf(0x10, 0x89), listOf(0x21, 1)), ecu.kwp)
    }

    @Test fun missingGroupDoesNotTriggerSession() = runTest {
        val ecu = FakeTp20Ecu(0x02, answer = ::dsg)
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.read(200) }.getOrThrow()
        assertEquals(GroupRead.Negative(200, 0x12), r)
        assertEquals(listOf(listOf(0x21, 200)), ecu.kwp)
    }

    @Test fun worksWithoutResponseCountDigit() = runTest {
        val ecu = FakeTp20Ecu(0x02, countDigit = false, answer = ::dsg)
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.read(97) }.getOrThrow()
        assertTrue(r is GroupRead.Ok)
    }

    @Test fun onlyReadRequestsAndOnlyEngineAndGearbox() {
        assertTrue(Tp20GroupReader.allowed(listOf(0x21, 0x61)))
        assertTrue(Tp20GroupReader.allowed(listOf(0x10, 0x89)))
        // Запись, адаптация, базовая установка, программирование, стирание ошибок — запрещены.
        listOf(listOf(0x2E, 0x01), listOf(0x3B, 0x01), listOf(0x31, 0x01), listOf(0x10, 0x85), listOf(0x14, 0xFF, 0x00), listOf(0x21, 0), listOf(0x21))
            .forEach { assertFalse("$it", Tp20GroupReader.allowed(it)) }
        assertEquals(setOf(0x01, 0x02), Tp20GroupReader.ALLOWED_MODULES)
        val failed = runCatching { kotlinx.coroutines.runBlocking { Tp20GroupReader(FakeTp20Ecu(0x03) { emptyList() }, log).session(0x03) { } } }
        assertTrue(failed.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun dataFrameAndGroupList() {
        assertEquals("1300022161", Tp20GroupReader.dataFrame(3, listOf(0x21, 0x61)))
        assertEquals(listOf(1, 3, 20, 21, 22), KwpGroups.parseList("1, 3, 20-22, 0, 300, 3"))
    }
}
