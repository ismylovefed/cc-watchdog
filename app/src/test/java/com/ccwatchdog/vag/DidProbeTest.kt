package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.InitReport
import com.ccwatchdog.obd.elm.InitStep
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DidProbeTest {
    private val log = ExchangeLog(clock = { 0L })
    private val cluster = VagModules.ALL.first { it.address == 0x17 }

    /** Щиток: два DID отвечают (один — похоже на температуру), остальные — 7F 22 31 или молчание. */
    private class FakeCluster : AdapterProtocol {
        val sent = mutableListOf<String>()
        override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
        override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
            sent += command
            if (command.startsWith("AT")) return AdapterResponse.Lines(listOf("OK"), "OK")
            return when (command) {
                "222003" -> AdapterResponse.Lines(listOf("77E 04 62 20 03 7E"), "")
                "222010" -> AdapterResponse.Lines(listOf("77E 10 0A 62 20 10 01 02 03 04", "77E 21 05 06 07 AA AA AA AA"), "")
                "222005" -> AdapterResponse.NoData
                else -> AdapterResponse.Lines(listOf("77E 03 7F 22 31"), "")
            }
        }
    }

    @Test fun collectsPositiveAnswersOnlyAndRestoresAdapter() = runTest {
        val car = FakeCluster()
        var progress = 0
        val r = DidProbe(car, log, clock = { 0L }).probe(cluster, 0x2000, 0x2020) { _, _ -> progress++ }
        assertEquals(listOf(0x2003, 0x2010), r.hits.map { it.did })
        assertEquals("7E", r.hits[0].hex)
        assertEquals("01 02 03 04 05 06 07", r.hits[1].hex)
        assertEquals(0x21, r.asked)
        assertTrue(progress >= 1)
        // Только 22 xxxx — никаких других сервисов; адаптер возвращён (ATAR, ATAT1).
        assertTrue(car.sent.filterNot { it.startsWith("AT") }.all { it.startsWith("22") && it.length == 6 })
        assertTrue(car.sent.indexOf("ATAR") > car.sent.lastIndexOf("222020"))
        assertTrue("ATSH714" in car.sent && "ATCRA77E" in car.sent)
    }

    @Test fun onlyClusterIsAllowed() = runTest {
        val engine = VagModules.ALL.first { it.address == 0x01 }
        val r = runCatching { DidProbe(FakeCluster(), log).probe(engine, 0x2000, 0x2001) }
        assertTrue(r.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun hintsAndReport() {
        val hints = DidProbe.temperatureHints(intArrayOf(0x7E))
        assertTrue(hints.toString(), "b0=126" in hints && "b0−40=86" in hints)
        val rep = DidProbe.report(DidProbeReport(cluster, 0x2000, 0x2020, listOf(DidHit(0x2003, intArrayOf(0x7E))), 0x21, false, 0L, 1000L))
        assertTrue(rep.contains("2003  7E"))
        assertTrue(rep.contains("b0−40=86"))
        assertEquals(0x2000 to 0x2FFF, DidProbe.parseRange("2000–2FFF"))
        assertEquals(0x2003 to 0x2003, DidProbe.parseRange("0x2003"))
        assertEquals(null, DidProbe.parseRange("ЖЖ"))
    }
}
