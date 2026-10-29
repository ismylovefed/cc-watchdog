package com.ccwatchdog.vag

import com.ccwatchdog.data.AutoTripLogic
import com.ccwatchdog.data.PullMath
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.InitReport
import com.ccwatchdog.obd.elm.InitStep
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DtcAndCodingTest {
    private val log = ExchangeLog(clock = { 0L })

    @Test fun kwpDtcParseAndPCodeOnlyWhereKnown() {
        val r = KwpDtcs.parse(intArrayOf(0x58, 2, 0x41, 0x2C, 0x23, 0x46, 0x2D, 0x24)) as KwpDtcRead.Ok
        assertEquals("16684", r.codes[0].number)
        assertEquals("P0300", r.codes[0].pCode) // 16684 − 16384
        assertEquals("P1557", r.codes[1].pCode) // 17965 = 16384 + 1024 + 557
        assertEquals(KwpDtcRead.Ok(emptyList()), KwpDtcs.parse(intArrayOf(0x58, 0)))
        assertEquals(KwpDtcRead.Negative(0x11), KwpDtcs.parse(intArrayOf(0x7F, 0x18, 0x11)))
    }

    /** 27.10.2026: двигатель CDAB вернул 05488 — новый вид номера, P-код шестнадцатеричный. */
    @Test fun kwpDtcHexPCodeForNewModules() {
        val r = KwpDtcs.parse(intArrayOf(0x58, 3, 0x15, 0x70, 0x24, 0x03, 0x00, 0x24, 0x17, 0x7F, 0x24)) as KwpDtcRead.Ok
        assertEquals(listOf("05488", "00768", "06015"), r.codes.map { it.number })
        assertEquals(listOf("P1570", "P0300", "P177F"), r.codes.map { it.pCode })
    }

    /** 27.10.2026: ошибки по TP2.0 — у любого блока списка (ABS 03), группы — по-прежнему только 01/02. */
    @Test fun dtcsOfOtherModulesAllowedGroupsNot() = runTest {
        val ecu = FakeTp20Ecu(0x03) { req -> if (req == Tp20GroupReader.READ_DTC) listOf(0x58, 1, 0x01, 0x1F, 0x24) else listOf(0x7F, req[0], 0x11) }
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x03) { it.readDtcs() }.getOrThrow() as KwpDtcRead.Ok
        assertEquals(287, r.codes.single().vag)
        val g = runCatching { Tp20GroupReader(ecu, log, clock = { 0L }).session(0x03) { it.read(1) } }
        assertTrue(g.exceptionOrNull() is IllegalStateException)
        assertTrue(0x46 in Tp20GroupReader.DTC_MODULES && 0x15 in Tp20GroupReader.DTC_MODULES)
    }

    /** Сохранённые ошибки скана: номер VAG у кузовных блоков, P-код — у двигателя. */
    @Test fun storedDtcDependsOnModule() {
        val abs = StoredDtc.parse(0x03, "K:287|36")
        assertEquals("00287", abs.code)
        assertTrue(abs.description!!.text.contains("G44"))
        val ecm = StoredDtc.parse(0x01, "K:5488|36")
        assertEquals("05488 · P1570", ecm.code)
        assertTrue(ecm.description!!.text.contains("иммобилайзер"))
        assertEquals("статус 24", ecm.statusText)
    }

    /** Базы описаний в ресурсах: коды VAG (Ross-Tech, DQ200) и общие SAE. */
    @Test fun dtcDescriptionsFromBundledTables() {
        assertTrue(KwpDtc(5488, 0x24).description!!.text.contains("иммобилайзер"))
        assertEquals(KwpDtc(5488, 0).description, KwpDtc(17978, 0).description) // старый и новый номер — один код
        assertTrue(KwpDtc(0x17BF, 0).description!!.text.startsWith("DSG"))
        assertTrue(com.ccwatchdog.obd.protocol.DtcDescriptions.describe("P0325")!!.contains("G61")) // VAG-название раньше общего
        assertTrue(com.ccwatchdog.obd.protocol.DtcDescriptions.describe("U0101")!!.contains("коробк"))
        assertTrue(com.ccwatchdog.obd.protocol.DtcDescriptions.lookupVag(513)!!.text.contains("G28"))
        assertNull(KwpDtc(513, 0).description?.text?.takeIf { it.contains("G28") }) // 513 у MED17 — это P0201, не 00513
        assertNull(com.ccwatchdog.obd.protocol.DtcDescriptions.describe("P9999"))
    }

    @Test fun readAndClearAllDtcAllowedOnly() {
        assertTrue(Tp20GroupReader.allowed(Tp20GroupReader.READ_DTC))
        assertTrue(Tp20GroupReader.allowed(listOf(0x14, 0xFF, 0x00))) // стирание всех — разрешено 29.10.2026
        assertFalse(Tp20GroupReader.allowed(listOf(0x14, 0x01, 0x00))) // выборочное — нет
        assertTrue(Tp20GroupReader.allowed(listOf(0x18, 0x00, 0xFF, 0x00))) // разрешён 26.10.2026
        assertFalse(Tp20GroupReader.allowed(listOf(0x18, 0xFF, 0xFF, 0x00)))
    }

    @Test fun readsDtcsThroughTp20() = runTest {
        val ecu = FakeTp20Ecu(0x02) { req -> if (req == Tp20GroupReader.READ_DTC) listOf(0x58, 1, 0x48, 0x81, 0x24) else listOf(0x7F, req[0], 0x11) }
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.readDtcs() }.getOrThrow() as KwpDtcRead.Ok
        assertEquals(1, r.codes.size)
        assertEquals(listOf(Tp20GroupReader.READ_DTC), ecu.kwp)
    }

    /** 26.10.2026: двигатель на 18 02 FF 00 → 7F 18 12; пробуем следующие варианты. */
    @Test fun dtcFallsBackToOtherRequestVariants() = runTest {
        val ecu = FakeTp20Ecu(0x01) { req ->
            when (req) {
                listOf(0x18, 0x02, 0xFF, 0x00) -> listOf(0x7F, 0x18, 0x12)
                listOf(0x18, 0x00, 0xFF, 0x00) -> listOf(0x7F, 0x18, 0x12)
                listOf(0x13) -> listOf(0x53, 1, 0x41, 0x2C)
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x01) { it.readDtcs() }.getOrThrow() as KwpDtcRead.Ok
        assertEquals("P0300", r.codes.single().pCode)
        assertEquals(listOf(listOf(0x18, 0x02, 0xFF, 0x00), listOf(0x18, 0x00, 0xFF, 0x00), listOf(0x13)), ecu.kwp)
    }

    @Test fun allVariantsRefusedTriesStandardSessionOnce() = runTest {
        val ecu = FakeTp20Ecu(0x02) { req -> if (req == listOf(0x10, 0x89)) listOf(0x50, 0x89) else listOf(0x7F, req[0], 0x11) }
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.readDtcs() }.getOrThrow()
        assertEquals(KwpDtcRead.Negative(0x11), r)
        assertEquals(1, ecu.kwp.count { it == listOf(0x10, 0x89) })
        assertEquals(9, ecu.kwp.size) // 4 варианта + сессия + 4 варианта
    }

    @Test fun enginePagesSplitByGroup() {
        val e = com.ccwatchdog.obd.protocol.TpPids
        val g = { grp: Int, f: Int -> com.ccwatchdog.data.GaugeConf(e.ENGINE, e.pid(grp, f), com.ccwatchdog.data.GaugeStyle.NUMBER) }
        val page = com.ccwatchdog.data.DashPage("p", "Наддув и откаты", e.ENGINE, listOf(g(115, 4), g(20, 1), g(3, 2), g(115, 1)))
        val out = com.ccwatchdog.data.DashboardStore.TpPageSplit.splitTpPages(listOf(page))
        assertEquals(listOf("Наддув", "Откаты", "Воздух и угол"), out.map { it.title })
        assertEquals("p", out[0].id) // исходный экран сохранён
        assertEquals(listOf(g(115, 4), g(115, 1)), out[0].gauges)
    }

    private fun speed(v: Double, at: Long) = mapOf(ReadKey(CanPids.CAN_ECU, CanPids.SPEED) to Reading(CanPids.SPEED, v, at, ReadingStatus.OK, at, null, CanPids.CAN_ECU))

    @Test fun autoTripStartsAfter10sMovingAndStopsOnlyItsOwnAfter5min() {
        var t = 0L
        val l = AutoTripLogic { t }
        assertEquals(AutoTripLogic.Action.NONE, l.step(Phase.READY, speed(30.0, t), recording = false, enabled = true))
        t = 9_000
        assertEquals(AutoTripLogic.Action.NONE, l.step(Phase.READY, speed(30.0, t), false, true))
        t = 10_000
        assertEquals(AutoTripLogic.Action.START, l.step(Phase.READY, speed(30.0, t), false, true))
        t = 20_000
        assertEquals(AutoTripLogic.Action.NONE, l.step(Phase.READY, speed(0.0, t), true, true))
        t = 20_000 + AutoTripLogic.STOP_MS
        assertEquals(AutoTripLogic.Action.STOP, l.step(Phase.READY, speed(0.0, t), true, true))
        // Ручную запись (начатую не автоматом) не останавливает.
        val manual = AutoTripLogic { t }
        manual.step(Phase.READY, speed(0.0, t), true, true)
        t += AutoTripLogic.STOP_MS + 1000
        assertEquals(AutoTripLogic.Action.NONE, manual.step(Phase.READY, speed(0.0, t), true, true))
        // Выключено — ничего.
        assertEquals(AutoTripLogic.Action.NONE, AutoTripLogic { t }.step(Phase.READY, speed(50.0, t), false, false))
    }

    @Test fun pullSummaryCountsWideOpenSegments() {
        val spec = listOf(0L to 300.0, 1L to 2000.0, 2L to 2100.0, 3L to 250.0, 4L to 1900.0)
        val p = PullMath.summary(spec, listOf(2L to 1980.0, 4L to 1700.0), listOf(120.0, 440.0), listOf(0.0, -2.3), listOf(6200.0))!!
        assertEquals(2, p.count)
        assertEquals(1980.0, p.maxActualMbar!!, 1e-9)
        assertEquals(440.0, p.maxDeficitMbar!!, 1e-9)
        assertEquals(2.3, p.maxKnockDeg!!, 1e-9)
    }

    @Test fun codingReadOnlyFromAllowedBlocks() = runTest {
        val sent = mutableListOf<String>()
        val proto = object : AdapterProtocol {
            override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                sent += command
                return when {
                    command.startsWith("AT") -> AdapterResponse.Lines(listOf("OK"), "OK")
                    command == "220600" -> AdapterResponse.Lines(listOf("77E 06 62 06 00 01 0C 00"), "")
                    else -> AdapterResponse.NoData
                }
            }
        }
        val m = VagModules.ALL.first { it.address == 0x17 }
        assertEquals(listOf(0x01, 0x0C, 0x00), CodingReader(proto).read(m).getOrThrow())
        assertFalse(sent.any { it.startsWith("2E") }) // записи нет
        val abs = VagModules.ALL.first { it.address == 0x03 }
        assertTrue(runCatching { CodingReader(proto).read(abs) }.exceptionOrNull() is IllegalArgumentException)
    }
}
