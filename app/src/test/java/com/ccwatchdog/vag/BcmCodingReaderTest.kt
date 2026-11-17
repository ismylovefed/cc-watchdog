package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Центральная электроника по TP2.0 20: номер детали (как на машине 18.11.2026) и кодирование — только чтение. */
class BcmCodingReaderTest {
    private val part = listOf(0x62, 0xF1, 0x87) + "3AA937087R ".map { it.code }

    @Test fun readsPartAndCodingOnly() = runTest {
        // Байты кодирования — данные теста, не машины.
        val coding = listOf(0x62, 0x06, 0x00, 0x01, 0x02, 0x03, 0x04)
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when (req) {
                Tp20GroupReader.READ_F187 -> part
                Tp20GroupReader.READ_CODING -> coding
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val r = BcmCodingReader(bcm, ExchangeLog(clock = { 0L })).read().getOrThrow()
        assertEquals("3AA937087R", r.partNumber)
        assertEquals(listOf(0x01, 0x02, 0x03, 0x04), r.bytes)
        // В блок ушли только два чтения: ни записи (2E), ни смены сессии.
        assertEquals(listOf(Tp20GroupReader.READ_F187, Tp20GroupReader.READ_CODING), bcm.kwp)
        assertTrue(bcm.kwp.none { it.first() == 0x2E || it.first() == 0x3B })
    }

    @Test fun refusalIsReported() = runTest {
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req -> if (req == Tp20GroupReader.READ_F187) part else listOf(0x7F, 0x22, 0x31) }
        val e = BcmCodingReader(bcm, ExchangeLog(clock = { 0L })).read().exceptionOrNull()!!
        assertTrue(e.message!!.contains("отказал"))
    }

    @Test fun otherAddressesAreRefusedBeforeSending() = runTest {
        val steering = FakeTp20Ecu(0x09) { listOf(0x7F, it[0], 0x11) }
        val e = runCatching { Tp20GroupReader(steering, ExchangeLog(clock = { 0L })).readCodingAt(0x09) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(steering.sent.isEmpty())
    }
}
