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

    /** Журнал 18.11.2026 00:36:54: канал дан, на A0 — NO DATA; со второго раза блок ответил. */
    @Test fun channelIsReopenedWhenParamsGetNoAnswer() = runTest {
        val coding = listOf(0x62, 0x06, 0x00, 0x00, 0x08)
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when (req) {
                Tp20GroupReader.READ_F187 -> part
                Tp20GroupReader.READ_CODING -> coding
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        var a0 = 0
        val bus = object : com.ccwatchdog.obd.elm.AdapterProtocol {
            val sent = mutableListOf<String>()
            override suspend fun initialize(onStep: (com.ccwatchdog.obd.elm.InitStep) -> Unit) = bcm.initialize(onStep)
            override suspend fun sendNoWait(command: String, timeoutMs: Long) = bcm.sendNoWait(command, timeoutMs)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): com.ccwatchdog.obd.elm.AdapterResponse {
                sent += command
                if (command.startsWith("A0") && a0++ == 0) return com.ccwatchdog.obd.elm.AdapterResponse.NoData
                return bcm.send(command, timeoutMs, retries)
            }
        }
        val r = BcmCodingReader(bus, ExchangeLog(clock = { 0L })).read().getOrThrow()
        assertEquals(listOf(0x00, 0x08), r.bytes)
        // Между двумя открытиями — закрытие недооткрытого канала.
        val opens = bus.sent.withIndex().filter { it.value.startsWith("20C0") }.map { it.index }
        assertEquals(2, opens.size)
        assertTrue(bus.sent.subList(opens[0], opens[1]).contains("A8"))
    }

    @Test fun refusalIsReported() = runTest {
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req -> if (req == Tp20GroupReader.READ_F187) part else listOf(0x7F, 0x22, 0x31) }
        val e = BcmCodingReader(bcm, ExchangeLog(clock = { 0L })).read().exceptionOrNull()!!
        assertTrue(e.message!!.contains("отказал"))
    }

    /** Перебор DID у центральной электроники: только 22 в диапазоне, находки с байтами; ответы — данные теста. */
    @Test fun didProbeReadsOnlyRangeAndCollectsHits() = runTest {
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            val did = (req[1] shl 8) or req[2]
            when {
                req[0] == 0x22 && did == 0x0600 -> listOf(0x62, 0x06, 0x00, 0x00, 0x08)
                req[0] == 0x22 && did == 0x0611 -> listOf(0x62, 0x06, 0x11, 0x07, 0x80, 0xE1)
                else -> listOf(0x7F, req[0], 0x31)
            }
        }
        val rep = BcmDidProbe(bcm, ExchangeLog(clock = { 0L }), clock = { 0L }).probe(0x0600, 0x0612)
        assertEquals(0x13, rep.asked)
        assertEquals(listOf(0x0600, 0x0611), rep.hits.map { it.did })
        assertEquals("07 80 E1", rep.hits[1].hex)
        assertTrue(bcm.kwp.all { it.size == 3 && it[0] == 0x22 && ((it[1] shl 8) or it[2]) in 0x0600..0x0612 })
        assertTrue(BcmDidProbe.report(rep).contains("0611  (3 байт)  07 80 E1"))
    }

    @Test fun didProbeRefusesOtherAddresses() = runTest {
        val steering = FakeTp20Ecu(0x09) { listOf(0x7F, it[0], 0x11) }
        val e = runCatching { Tp20GroupReader(steering, ExchangeLog(clock = { 0L })).probeDidsAt(0x09, 0x0600, 0x0601) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(steering.sent.isEmpty())
    }

    @Test fun otherAddressesAreRefusedBeforeSending() = runTest {
        val steering = FakeTp20Ecu(0x09) { listOf(0x7F, it[0], 0x11) }
        val e = runCatching { Tp20GroupReader(steering, ExchangeLog(clock = { 0L })).readCodingAt(0x09) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(steering.sent.isEmpty())
    }

    @Test fun readsRlsCoding() = runTest {
        val rls = listOf(0x62, 0x06, 0x12, 0x02, 0x28, 0xDD)
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when (req) {
                Tp20GroupReader.READ_F187 -> part
                listOf(0x22, 0x06, 0x12) -> rls
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val r = BcmCodingReader(bcm, ExchangeLog(clock = { 0L })).readRls().getOrThrow()
        assertEquals("3AA937087R", r.partNumber)
        assertEquals(listOf(0x02, 0x28, 0xDD), r.bytes)
        assertTrue(bcm.kwp.none { it.first() == 0x2E || it.first() == 0x10 })
    }

    @Test fun writesRlsWithExtendedSessionAndReadBack() = runTest {
        val store = mutableListOf(0x02, 0x28, 0xDD)
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when {
                req == Tp20GroupReader.READ_F187 -> part
                req == listOf(0x22, 0x06, 0x12) -> listOf(0x62, 0x06, 0x12) + store
                req == listOf(0x10, 0x03) -> listOf(0x50, 0x03)
                req.take(3) == listOf(0x2E, 0x06, 0x12) -> {
                    store.clear()
                    store.addAll(req.drop(3))
                    listOf(0x6E, 0x06, 0x12)
                }
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val target = listOf(0x02, 0x28, 0xC9)
        val out = BcmCodingWriter(bcm, ExchangeLog(clock = { 0L })).write(RlsCoding.DID, listOf(0x02, 0x28, 0xDD), target)
        assertEquals(Tp20GroupReader.WriteOutcome.Done("3AA937087R", target, target), out)
        assertEquals(
            listOf(
                Tp20GroupReader.READ_F187,
                listOf(0x22, 0x06, 0x12),
                listOf(0x10, 0x03),
                listOf(0x2E, 0x06, 0x12, 0x02, 0x28, 0xC9),
                listOf(0x22, 0x06, 0x12),
            ),
            bcm.kwp,
        )
    }

    @Test fun writesFull30ByteBcmCodingOverMultiFrameTp20() = runTest {
        val coding30 = MutableList(30) { it }
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when {
                req == Tp20GroupReader.READ_F187 -> part
                req == Tp20GroupReader.READ_CODING -> listOf(0x62, 0x06, 0x00) + coding30
                req == listOf(0x10, 0x03) -> listOf(0x50, 0x03)
                req.take(3) == listOf(0x2E, 0x06, 0x00) -> {
                    coding30.clear()
                    coding30.addAll(req.drop(3))
                    listOf(0x6E, 0x06, 0x00)
                }
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val before = List(30) { it }
        val ch = BcmVerifiedBits.ALL.first { it.id == "ch" }
        val target = ch.toggled(before, true)!!
        val out = BcmCodingWriter(bcm, ExchangeLog(clock = { 0L })).write(0x0600, before, target)
        assertEquals(Tp20GroupReader.WriteOutcome.Done("3AA937087R", target, target), out)
        assertEquals(target, coding30)
    }

    @Test fun refusesWriteWhenPartMismatchOrSecurityDenied() = runTest {
        val otherPart = listOf(0x62, 0xF1, 0x87) + "3AA937087G ".map { it.code }
        val bcmWrong = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            if (req == Tp20GroupReader.READ_F187) otherPart else listOf(0x62, 0x06, 0x12, 0x02, 0x28, 0xDD)
        }
        val r1 = BcmCodingWriter(bcmWrong, ExchangeLog(clock = { 0L })).write(RlsCoding.DID, listOf(0x02, 0x28, 0xDD), listOf(0x02, 0x28, 0xC9))
        assertTrue(r1 is Tp20GroupReader.WriteOutcome.Refused)
        assertTrue(bcmWrong.kwp.none { it.first() == 0x10 || it.first() == 0x2E })

        val bcmDenied = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when (req) {
                Tp20GroupReader.READ_F187 -> part
                listOf(0x22, 0x06, 0x12) -> listOf(0x62, 0x06, 0x12, 0x02, 0x28, 0xDD)
                listOf(0x10, 0x03) -> listOf(0x7F, 0x10, 0x33)
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val r2 = BcmCodingWriter(bcmDenied, ExchangeLog(clock = { 0L })).write(RlsCoding.DID, listOf(0x02, 0x28, 0xDD), listOf(0x02, 0x28, 0xC9))
        assertTrue(r2 is Tp20GroupReader.WriteOutcome.Refused)
        assertTrue((r2 as Tp20GroupReader.WriteOutcome.Refused).reason.contains("доступ запрещён"))
        assertTrue(bcmDenied.kwp.none { it.first() == 0x2E })
        assertEquals(false, Tp20GroupReader.allowed(listOf(0x10, 0x03)))
        assertEquals(false, Tp20GroupReader.allowed(listOf(0x2E, 0x06, 0x12, 0x02, 0x28, 0xDD)))
    }

    @Test fun returnsUnknownAfterWriteWhenConnectionDropsOn2E() = runTest {
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when (req) {
                Tp20GroupReader.READ_F187 -> part
                listOf(0x22, 0x06, 0x12) -> listOf(0x62, 0x06, 0x12, 0x02, 0x28, 0xDD)
                listOf(0x10, 0x03) -> listOf(0x50, 0x03)
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val dropping = object : com.ccwatchdog.obd.elm.AdapterProtocol {
            override suspend fun initialize(onStep: (com.ccwatchdog.obd.elm.InitStep) -> Unit) = bcm.initialize(onStep)
            override suspend fun sendNoWait(command: String, timeoutMs: Long) = bcm.sendNoWait(command, timeoutMs)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): com.ccwatchdog.obd.elm.AdapterResponse {
                // Второй 0x1*-кадр 2E (последний байт C9) рвёт связь.
                if (command.startsWith("1") && command.contains("C9")) return com.ccwatchdog.obd.elm.AdapterResponse.Disconnected("обрыв")
                return bcm.send(command, timeoutMs, retries)
            }
        }
        val out = BcmCodingWriter(dropping, ExchangeLog(clock = { 0L })).write(RlsCoding.DID, listOf(0x02, 0x28, 0xDD), listOf(0x02, 0x28, 0xC9))
        assertTrue(out is Tp20GroupReader.WriteOutcome.UnknownAfterWrite)
    }

    @Test fun readRlsRetriesWithExtendedSessionOnRefusal() = runTest {
        var sessionExtended = false
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when (req) {
                Tp20GroupReader.READ_F187 -> part
                Tp20GroupReader.EXTENDED_SESSION -> {
                    sessionExtended = true
                    listOf(0x50, 0x03)
                }
                listOf(0x22, 0x06, 0x12) -> if (sessionExtended) listOf(0x62, 0x06, 0x12, 0x02, 0x28, 0xDD) else listOf(0x7F, 0x22, 0x31)
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val r = BcmCodingReader(bcm, ExchangeLog(clock = { 0L })).readRls().getOrThrow()
        assertEquals(listOf(0x02, 0x28, 0xDD), r.bytes)
        assertEquals(
            listOf(
                Tp20GroupReader.READ_F187,
                listOf(0x22, 0x06, 0x12),
                Tp20GroupReader.EXTENDED_SESSION,
                listOf(0x22, 0x06, 0x12),
            ),
            bcm.kwp,
        )
        assertTrue(bcm.kwp.none { it.first() == 0x2E })
    }

    @Test fun readRlsReportsNeighborWiperLinOnPersistentRefusal() = runTest {
        val bcm = FakeTp20Ecu(Tp20GroupReader.BCM_TP20) { req ->
            when (req) {
                Tp20GroupReader.READ_F187 -> part
                Tp20GroupReader.EXTENDED_SESSION -> listOf(0x50, 0x03)
                listOf(0x22, 0x06, 0x12) -> listOf(0x7F, 0x22, 0x31)
                listOf(0x22, 0x06, 0x41) -> listOf(0x62, 0x06, 0x41) + "3C8955119F ".map { it.code }
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val e = BcmCodingReader(bcm, ExchangeLog(clock = { 0L })).readRls().exceptionOrNull()!!
        assertTrue(e.message!!.contains("LIN 0641: 3C8955119F"))
        assertTrue(bcm.kwp.none { it.first() == 0x2E })
    }
}
