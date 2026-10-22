package com.ccwatchdog.data

import com.ccwatchdog.obd.protocol.Pids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class CsvExportTest {
    private val session = RecordingSession(id = 1, startedAtMillis = 1_000)

    private fun s(t: Long, pid: Int, v: Double?, status: String, raw: String?) =
        TelemetrySample(sessionId = 1, timestamp = t, pid = pid, ecu = "7E8", value = v, unit = "об/мин", status = status, raw = raw, source = "OBD-II 01 0C", formula = "(256A+B)/4")

    @Test fun rowsHaveHeaderAndValues() {
        val csv = CsvExport.build(session, listOf(s(1_500, 0x0C, 1726.0, "OK", "7E8 04 41 0C 1A F8")), TimeZone.getTimeZone("UTC"))
        val lines = csv.trim().lines()
        assertEquals(CsvExport.HEADER.joinToString(","), lines[0])
        assertEquals("1970-01-01T00:00:01.500Z,1500,0.500,0C,Обороты,7E8,1726,об/мин,OK,7E8 04 41 0C 1A F8,(256A+B)/4,OBD-II 01 0C", lines[1])
    }

    @Test fun missingValueIsEmptyNotZero() {
        val row = CsvExport.build(session, listOf(s(2_000, 0x0C, null, "NO_DATA", null))).trim().lines()[1].split(",")
        assertEquals("", row[6])
        assertEquals("NO_DATA", row[8])
    }

    @Test fun zeroStaysZero() {
        val row = CsvExport.build(session, listOf(s(2_000, 0x0D, 0.0, "OK", null))).trim().lines()[1].split(",")
        assertEquals("0", row[6])
    }

    @Test fun fractionalValue() {
        val row = CsvExport.build(session, listOf(s(2_000, 0x0E, -3.125, "OK", null))).trim().lines()[1].split(",")
        assertEquals("-3.125", row[6])
    }

    @Test fun escaping() {
        assertEquals("\"a,b\"", CsvExport.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvExport.escape("say \"hi\""))
        assertEquals("plain", CsvExport.escape("plain"))
    }

    @Test fun everyKnownPidHasFormula() {
        assertTrue(Pids.all.keys.all { it in Pids.FORMULAS })
    }
}
