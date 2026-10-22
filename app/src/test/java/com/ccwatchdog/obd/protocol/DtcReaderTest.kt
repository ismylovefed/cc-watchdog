package com.ccwatchdog.obd.protocol

import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.InitReport
import com.ccwatchdog.obd.elm.InitStep
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Протокол-заглушка: ответы по командам, журнал отправленного. */
private class ScriptedProtocol(private val answers: (String) -> AdapterResponse) : AdapterProtocol {
    val sent = mutableListOf<String>()
    override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
    override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
        sent += command
        return answers(command)
    }
}

private fun lines(vararg l: String) = AdapterResponse.Lines(l.toList(), l.joinToString("\r"))

class DtcReaderTest {
    private fun car(cmd: String): AdapterResponse = when (cmd) {
        "ATH1" -> lines("OK")
        "0101" -> lines("7E8 06 41 01 82 07 65 04", "7E9 06 41 01 00 04 00 00")
        "03" -> lines("7E8 06 43 02 01 33 01 71", "7E9 02 43 00")
        "07" -> lines("7E8 02 47 00")
        "0A" -> lines("7E8 03 7F 0A 11")
        "020200" -> lines("7E8 05 42 02 00 01 33")
        "020000" -> lines("7E8 07 42 00 00 18 00 00 00") // 04, 05 (ox18 = 0001 1000 → PID 04,05)
        "020400" -> lines("7E8 04 42 04 00 80")
        "020500" -> lines("7E8 04 42 05 00 7B")
        else -> AdapterResponse.NoData
    }

    @Test fun readsAllKindsPerEcu() = runTest {
        val p = ScriptedProtocol(::car)
        val r = DtcReader(p) { 0L }.read("7E8")
        val engine = r.ecus.first()
        assertEquals("7E8", engine.ecu)
        assertEquals(DtcList.Codes(listOf("P0133", "P0171")), engine.lists[DtcKind.STORED])
        assertEquals(DtcList.Codes(emptyList()), engine.lists[DtcKind.PENDING])
        assertEquals(DtcList.Unsupported(0x11), engine.lists[DtcKind.PERMANENT])
        val tcu = r.ecus.first { it.ecu == "7E9" }
        assertEquals(DtcList.Codes(emptyList()), tcu.lists[DtcKind.STORED])
        assertNull("7E9 не ответил на 07 — не «ошибок нет»", tcu.lists[DtcKind.PENDING])
        assertTrue(r.monitor!!.mil)
        assertEquals(2, r.monitor!!.dtcCount)
    }

    @Test fun freezeFrame() = runTest {
        val r = DtcReader(ScriptedProtocol(::car)) { 0L }.read("7E8")
        val ff = r.freezeFrame!!
        assertEquals("P0133", ff.dtc)
        assertEquals(listOf(0x04 to 50.19607843137255, 0x05 to 83.0), ff.values)
    }

    @Test fun noDataIsNotedNotTreatedAsClean() = runTest {
        val r = DtcReader(ScriptedProtocol { if (it == "ATH1") lines("OK") else AdapterResponse.NoData }) { 0L }.read("7E8")
        assertTrue(r.ecus.isEmpty())
        assertTrue(r.notes.any { it.startsWith("03") })
    }

    @Test fun readNeverSendsClear() = runTest {
        val p = ScriptedProtocol(::car)
        DtcReader(p) { 0L }.read("7E8")
        assertFalse(p.sent.contains("04"))
        assertTrue(p.sent.all { it == "ATH1" || it.startsWith("01") || it.startsWith("02") || it in setOf("03", "07", "0A") })
    }

    @Test fun clearAckAndReject() = runTest {
        val p = ScriptedProtocol { lines("7E8 01 44", "7E9 03 7F 04 22") }
        val c = DtcReader(p) { 0L }.clear() as ClearResult.Answered
        assertEquals(listOf("7E8"), c.acked)
        assertEquals(mapOf("7E9" to 0x22), c.rejected)
        assertEquals(listOf("04"), p.sent)
    }

    @Test fun clearNoAnswer() = runTest {
        assertTrue(DtcReader(ScriptedProtocol { AdapterResponse.NoData }) { 0L }.clear() is ClearResult.NoAnswer)
    }

    @Test fun disconnectStopsReading() = runTest {
        val r = DtcReader(ScriptedProtocol { AdapterResponse.Disconnected(null) }) { 0L }.read("7E8")
        assertTrue(r.disconnected)
    }
}
