package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.fake.FakeTransport
import com.ccwatchdog.obd.fake.reply
import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.PollTarget
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Смешанный экран: группы DSG по TP2.0, OBD-обороты и масло щитка в одном канале, без закрытия канала между кругами. */
class MixedLiveSourceTest {
    private fun lines(vararg l: String) = AdapterResponse.Lines(l.toList(), l.joinToString("\r"))

    private fun dsg(req: List<Int>): List<Int> = when (req) {
        listOf(0x21, 11) -> listOf(0x61, 11, 0x9F, 0x5E, 0x80, 0x9F, 0x5E, 0x80, 0x25, 0, 0, 0x25, 0, 0)
        else -> listOf(0x7F, req[0], 0x12)
    }

    @Test fun tpObdAndClusterShareOneChannel() = runTest {
        val sc = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val log = ExchangeLog(clock = { 0L })
        val session = AdapterSession(sc, { FakeTransport(responder = { reply("OK\r\r>") }) }, log, clock = { 0L })
        val engine = LiveDataEngine(sc, session, log, clock = { 5L })
        // Заглушка отвечает синхронно, поэтому «смену экрана» делаем изнутри: третий OBD-запрос — отмена.
        var obdCalls = 0
        val ecu = FakeTp20Ecu(0x02, obd = { c ->
            if (c == "010C") {
                obdCalls++
                if (obdCalls >= 3) throw CancellationException("смена экрана")
                lines("7E8 04 41 0C 0B F6 00 00 00")
            } else null
        }, answer = ::dsg)
        val keys = setOf(
            ReadKey(TpPids.GEARBOX, TpPids.pid(11, 1)),
            ReadKey("7E8", 0x0C),
            ReadKey(ClusterPids.ECU, ClusterPids.OIL),
        )
        val src = MixedLiveSource(sc, engine, log, clock = { 7L })
        val job = launch { src.cycle(ecu, PollTarget(null, keys)) }
        testScheduler.advanceUntilIdle()
        assertTrue(job.isCancelled)
        val st = engine.state.value
        // 9F 5E 80: по таблице 9,4 °C; в приборы идёт по калибровке холодных пусков ([DsgOilCalibration.current]).
        assertEquals(DsgOilCalibration.current.of(94), st.readings.getValue(ReadKey(TpPids.GEARBOX, TpPids.pid(11, 1))).value!!, 0.01)
        assertEquals(765.5, st.readings.getValue(ReadKey("7E8", 0x0C)).value!!, 0.01) // (256·0B + F6)/4 — считает движок
        assertEquals(95.0, st.readings.getValue(ReadKey(ClusterPids.ECU, ClusterPids.OIL)).value!!, 0.0)
        // Канал открыт один раз, OBD и щиток — «в стороне» с возвратом заголовка канала; закрытие — только в конце.
        assertEquals(1, ecu.opens)
        val s = ecu.sent
        val firstObd = s.indexOfFirst { it.startsWith("0201") }
        assertTrue(s.toString(), s[firstObd - 2] == "ATSH7E0" && s[firstObd - 1] == "ATCRA7E8")
        assertTrue(s.subList(firstObd, s.size).contains("ATSH740") && s.subList(firstObd, s.size).contains("ATCRA300")) // заглушка открывает канал 740/300
        assertTrue("ATSH714" in s && "ATCRA77E" in s)
        assertEquals(1, s.count { it == "A8" })
        // Кадры OBD/щитка — 7 байт + цифра (15 знаков), как принимает Viecar.
        assertTrue(s.filter { it.startsWith("0201") || it.startsWith("0322") }.all { it.length == 15 })
        assertTrue(s.indexOf("A8") > s.lastIndexOf("0201"))
    }

    @Test fun fallsBackToObdWhenTp20FailsOnNonTp20Car() = runTest {
        val sc = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val log = ExchangeLog(clock = { 0L })
        val session = AdapterSession(sc, { FakeTransport(responder = { reply("OK\r\r>") }) }, log, clock = { 0L })
        val engine = LiveDataEngine(sc, session, log, clock = { 5L })
        var obdCalls = 0
        val noTp20 = object : com.ccwatchdog.obd.elm.AdapterProtocol {
            override suspend fun initialize(onStep: (com.ccwatchdog.obd.elm.InitStep) -> Unit) =
                com.ccwatchdog.obd.elm.InitReport(emptyList(), true, null, null, true, null, true)
            override suspend fun sendNoWait(command: String, timeoutMs: Long) = AdapterResponse.NoData
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                if (command.startsWith("AT")) return lines("OK")
                if (command.startsWith("0105")) {
                    obdCalls++
                    if (obdCalls >= 2) throw CancellationException("стоп")
                    return lines("7E8 03 41 05 7A")
                }
                return AdapterResponse.NoData
            }
        }
        val keys = setOf(ReadKey(TpPids.ENGINE, TpPids.pid(115, 1)), ReadKey("7E8", 0x05))
        val src = MixedLiveSource(sc, engine, log, clock = { 7L })
        val job = launch { src.cycle(noTp20, PollTarget(null, keys)) }
        testScheduler.advanceUntilIdle()
        assertTrue(job.isCancelled)
        assertEquals(82.0, engine.state.value.readings.getValue(ReadKey("7E8", 0x05)).value!!, 0.01)
    }
}
