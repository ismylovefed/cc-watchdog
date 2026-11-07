package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.InitReport
import com.ccwatchdog.obd.elm.InitStep
import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.Pids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

class ClusterLiveSourceTest {
    /** Щиток 07.11.2026 23:07: 202F=82, 2203=49 86, 222A=4F, 2270=83. */
    private class FakeCluster : AdapterProtocol {
        val sent = mutableListOf<String>()
        override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
        override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
            sent += command
            if (command.startsWith("AT")) return AdapterResponse.Lines(listOf("OK"), "OK")
            return when (command) {
                "22202F" -> AdapterResponse.Lines(listOf("77E 04 62 20 2F 99"), "")
                "222203" -> AdapterResponse.Lines(listOf("77E 05 62 22 03 49 86"), "")
                "22222A" -> AdapterResponse.Lines(listOf("77E 04 62 22 2A 4F"), "")
                "222270" -> AdapterResponse.Lines(listOf("77E 04 62 22 70 83"), "")
                else -> AdapterResponse.Lines(listOf("77E 03 7F 22 31"), "")
            }
        }
    }

    @Test fun decodesClusterDidsAsOnTheCar() {
        fun v(pid: Int, vararg b: Int) = ClusterPids.BY_PID.getValue(pid).decode(b)
        // Пары со щитком 07.11.2026: байт 99 ↔ 95 °C, 9C ↔ 98 °C → A − 58; не проверено на холодной.
        assertEquals(95.0, v(ClusterPids.OIL, 0x99), 0.0)
        assertEquals(98.0, v(ClusterPids.OIL, 0x9C), 0.0)
        ClusterPids.ALL.forEach { assertNotNull(Pids.all[it]); assertTrue(!Pids.all.getValue(it).verified) }
        assertEquals(listOf(ClusterPids.OIL), ClusterPids.ALL)
        assertEquals(0x202F, ClusterPids.did(ClusterPids.OIL))
    }

    @Test fun onlyReadDidRequestsAndAdapterRestored() = kotlinx.coroutines.test.runTest {
        val car = FakeCluster()
        val log = ExchangeLog(clock = { 0L })
        // Движок не нужен: только обмен через фальшивый протокол; цикл опроса прерываем отменой после первого круга.
        val got = mutableListOf<Triple<Int, Double, String>>()
        val keys = listOf(com.ccwatchdog.obd.protocol.ReadKey(ClusterPids.ECU, ClusterPids.OIL))
        val job = launch { ClusterLiveSource.poll(car, keys, { 1L }) { k, v, _, raw -> got += Triple(k.pid, v, raw); if (got.size >= 2) throw CancellationException("хватит") } }
        testScheduler.advanceUntilIdle()
        job.cancel()
        testScheduler.advanceUntilIdle()
        val non = car.sent.filterNot { it.startsWith("AT") }
        assertTrue(non.toString(), non.isNotEmpty() && non.all { it == "22202F" })
        assertTrue("ATSH714" in car.sent && "ATAR" in car.sent)
        assertEquals(Triple(ClusterPids.OIL, 95.0, "99"), got[0])
    }
}
