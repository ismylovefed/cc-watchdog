package com.ccwatchdog.data

import android.app.Application
import com.ccwatchdog.obd.protocol.DtcKind
import com.ccwatchdog.obd.protocol.DtcList
import com.ccwatchdog.obd.protocol.DtcReadResult
import com.ccwatchdog.obd.protocol.EcuDtcs
import com.ccwatchdog.obd.protocol.FreezeFrame
import com.ccwatchdog.obd.protocol.MonitorStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiagnosticReportTest {
    private val ctx = ReportContext("0.1.0", "VW Passat CC 2013", "Viecar", "ISO 15765-4 (CAN 11/500)")
    private val result = DtcReadResult(
        atMillis = 0,
        ecus = listOf(
            EcuDtcs("7E8", mapOf(DtcKind.STORED to DtcList.Codes(listOf("P0133", "P1234")), DtcKind.PENDING to DtcList.Codes(emptyList()), DtcKind.PERMANENT to DtcList.Unsupported(0x11))),
            EcuDtcs("7E9", mapOf(DtcKind.STORED to DtcList.Codes(emptyList()), DtcKind.PENDING to null, DtcKind.PERMANENT to null)),
        ),
        monitor = MonitorStatus.decode(intArrayOf(0x82, 0x07, 0x01, 0x01)),
        monitorEcu = "7E8",
        freezeFrame = FreezeFrame("7E8", "P0133", listOf(0x05 to 83.0)),
        notes = listOf("07: \"тайм-аут\""),
    )

    @Test fun jsonIsValidAndComplete() {
        val o = JSONObject(DiagnosticReport.json(result, ctx, mapOf("P0133" to "после замены зонда")))
        assertEquals(true, o.getJSONObject("monitor").getBoolean("mil"))
        val stored = o.getJSONArray("ecus").getJSONObject(0).getJSONArray("stored")
        assertEquals("P0133", stored.getJSONObject(0).getString("code"))
        assertEquals("после замены зонда", stored.getJSONObject(0).getString("comment"))
        assertTrue(stored.getJSONObject(1).isNull("description"))
        assertTrue(o.getJSONArray("ecus").getJSONObject(1).isNull("pending"))
        assertEquals(17, o.getJSONArray("ecus").getJSONObject(0).getJSONObject("permanent").getInt("unsupported_nrc"))
        assertEquals("P0133", o.getJSONObject("freeze_frame").getString("dtc"))
    }

    @Test fun textMarksUnknownAndNoAnswer() {
        val t = DiagnosticReport.text(result, ctx)
        assertTrue(t.contains("P1234 — описание отсутствует"))
        assertTrue(t.contains("Ожидающая: нет ответа"))
        assertTrue(t.contains("Лямбда-зонд"))
        assertTrue(t.contains("ГОРИТ"))
    }
}
