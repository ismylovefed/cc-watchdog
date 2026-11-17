package com.ccwatchdog.vag

import android.app.Application
import com.ccwatchdog.domain.SupportStatus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.ccwatchdog.logging.ExchangeLog
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** org.json в модульных тестах есть только под Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HealthCheckJsonTest {
    @Test fun jsonRoundTrip() {
        val t = HealthCheckTest()
        val list = listOf(t.sample(2000, KwpDtcRead.Ok(emptyList())), t.sample(1000, KwpDtcRead.Failed("нет ответа")))
        assertEquals(list, HealthCheck.fromJson(HealthCheck.toJson(list)))
        assertTrue(HealthCheck.fromJson("испорчено").isEmpty())
        assertTrue(HealthCheck.fromJson(null).isEmpty())
    }
}

/** Байты — из полной выгрузки групп этой машины 24.10.2026 (двигатель на ХХ, прогрет; DSG — тот же день). */
class HealthCheckTest {
    fun sample(at: Long, dtc: KwpDtcRead) = report(at = at, dtc = dtc)

    private fun hex(s: String) = s.split('|', ' ').filter { it.isNotBlank() }.map { it.trim().toInt(16) }

    private fun g(group: Int, s: String): GroupRead = KwpGroups.parse(group, (listOf(0x61, group) + hex(s)).toIntArray())

    private val e001 = "01 C8 13 | 05 0A C6 | 14 32 86 | 10 FF 7F | 25 00 00 | 25 00 00 | 25 00 00 | 25 00 00"
    private val e004 = "01 C8 13 | 15 5E 91 | 05 0A C6 | 05 0A 9D | 05 0A C6 | 25 00 00 | 05 0A BC | 25 00 00"
    private val e014 = "01 C8 13 | 21 85 13 | 36 00 01 | 25 00 67 | 53 00 1D | 63 FA 73 | 36 0B 73 | 53 0F 91"
    private val e016 = "36 00 00 | 25 00 00 | 25 00 00 | 25 00 67 | 01 C8 13 | 21 85 13 | 21 FF 00 | 10 FF 01"
    private val e032 = "14 0C 97 | 14 32 6B | 25 00 00 | 25 00 00 | 1A 3C A3 | 25 04 DB | 10 FF 01 | 25 00 EB"
    private val e091 = "01 C8 13 | 21 FF 10 | 22 32 CC | 22 32 CA | 50 00 0B | 25 00 D9 | 05 46 A0 | 10 FF 99"
    private val e093 = "01 C8 13 | 21 85 13 | 51 00 02 | 25 00 00 | 10 FF 08 | 5C 01 00 | 24 49 12 | 24 49 34"

    private val gearbox = mapOf(
        11 to listOf(g(11, "9F 5E 80 | 9F 72 80 | 25 00 00 | 25 00 00 | 36 FF FF | 36 FF FF | 25 00 00 | 25 00 00")),
        95 to listOf(g(95, "66 01 59 | 5E 01 80 | 66 01 66 | 5E 02 CB")),
        96 to listOf(g(96, "66 01 AB | 5E 0C FA | 66 01 D4 | 5E 15 F7")),
        97 to listOf(g(97, "66 01 12 | 66 02 81 | 66 01 43 | 66 02 81")),
        115 to listOf(g(115, "66 01 77 | 5E 01 80 | 66 01 8F")),
        116 to listOf(GroupRead.Failed(116, "нет ответа")),
        117 to listOf(GroupRead.Failed(117, "нет ответа")),
    )

    private fun engine(e001: String = this.e001, e032: String = this.e032, e093: String = this.e093) = mapOf(
        1 to listOf(g(1, e001)),
        4 to listOf(g(4, e004)),
        14 to listOf(g(14, e014)),
        15 to listOf(GroupRead.Failed(15, "ответ пришёл не целиком")),
        16 to listOf(g(16, e016)),
        32 to listOf(g(32, e032)),
        91 to listOf(g(91, e091)),
        93 to listOf(g(93, e093)),
    )

    private fun report(
        at: Long = 1000L,
        engine: Map<Int, List<GroupRead>> = engine(),
        dtc: KwpDtcRead? = KwpDtcRead.Ok(emptyList()),
        gb: Map<Int, List<GroupRead>> = gearbox,
        oil: DsgOilCalibration.Formula = DsgOilCalibration.TABLE,
    ) = HealthCheck.build(at, engine, gb, dtc, KwpDtcRead.Ok(listOf(KwpDtc(0x1570, 0x20))), emptyList(), oil)

    private fun HealthReport.v(key: String) = item(key)!!.value

    @Test fun realIdleDumpDecodes() {
        val r = report()
        assertEquals(760.0, r.rpm!!, 1e-9)
        assertEquals(98.0, r.coolant!!, 1e-9)
        assertTrue(r.comparable)
        assertEquals(13.63, r.v("voltage")!!, 1e-9)
        assertEquals(SupportStatus.SUPPORTED, r.item("voltage")!!.status)
        // Значение поля — как показывает таблица (до десятых): 12·23/128 = 2,16 → 2,2; 50·(107−128)/128 = −8,20 → −8,2.
        assertEquals(2.2, r.v("trim_idle")!!, 1e-9)
        assertEquals(-8.2, r.v("trim_part")!!, 1e-9)
        assertEquals(38.0, r.v("cam_target")!!, 1e-9)
        assertEquals(37.0, r.v("cam_actual")!!, 1e-9)
        assertEquals(-1.0, r.v("cam_dev")!!, 1e-9)
        assertEquals(1.0, r.v("misfire_sum")!!, 1e-9)
        assertEquals(0.0, r.v("misfire_4")!!, 1e-9)
        assertEquals(0.0, r.v("engine_dtc")!!, 1e-9)
        assertEquals(1.0, r.v("gearbox_dtc")!!, 1e-9)
        assertEquals("P1570", r.item("gearbox_dtc")!!.note)
    }

    /** Тип 51 нет в открытых таблицах — значение не выдумываем, показываем байты. */
    @Test fun chainFieldIsRawOnly() {
        val c = report().item("chain")!!
        assertNull(c.value)
        assertEquals("51 00 02", c.raw)
        assertEquals(SupportStatus.UNVERIFIED, c.status)
    }

    @Test fun failedGroupLeavesItemsEmptyAndExplains() {
        val r = report()
        assertNull(r.v("misfire_1"))
        assertTrue(r.notes.any { it.contains("015") && it.contains("не целиком") })
    }

    @Test fun clutchVerdictsBySsp94() {
        val r = report()
        assertEquals(25.8 - 21.2, r.v("k1_reserve")!!, 1e-9)
        assertEquals(Verdict.OK, r.item("k1_reserve")!!.verdict)
        assertEquals(8.9 - 1.8, r.v("k1_gap")!!, 1e-9)
        assertEquals(Verdict.OK, r.item("k1_gap")!!.verdict)
        // K2 не прочиталась — ни значения, ни оценки.
        assertNull(r.v("k2_reserve"))
        assertNull(r.item("k2_reserve")!!.verdict)
        assertEquals(9.4, r.v("dsg_oil")!!, 1e-9)
        assertEquals("°C", r.item("dsg_oil")!!.unit)
        // Ниже нуля формула 9F занижает (17.11.2026: −21 при +0,5 за бортом) — не «сверено».
        assertEquals(SupportStatus.UNVERIFIED, r.item("dsg_oil")!!.status)
    }

    @Test fun lowClutchReserveIsAttention() {
        val worn = gearbox + (97 to listOf(g(97, "66 01 12 | 66 01 DC | 66 01 43 | 66 02 81"))) // 97.2 = 22,0 мм → запас 0,8
        val r = HealthCheck.build(0, engine(), worn, null, null, emptyList())
        assertEquals(Verdict.ATTENTION, r.item("k1_reserve")!!.verdict)
    }

    @Test fun repeatsAreAveraged() {
        val e = engine() + (32 to listOf(g(32, "14 0C 97 | 14 32 6B"), g(32, "14 0C 99 | 14 32 6D"), g(32, "14 0C 9B | 14 32 6F")))
        val r = HealthCheck.build(0, e, gearbox, null, null, emptyList())
        assertEquals((2.2 + 2.3 + 2.5) / 3, r.v("trim_idle")!!, 1e-9)
    }

    @Test fun unexpectedFieldTypeIsNotUsed() {
        val r = report(engine = engine(e032 = "25 00 00 | 14 32 6B"))
        assertNull(r.v("trim_idle"))
        assertTrue(r.item("trim_idle")!!.note!!.contains("тип поля 25"))
    }

    @Test fun coldOrStoppedEngineIsNotCompared() {
        val cold = report(at = 2000, engine = engine(e001 = "01 C8 13 | 05 0A 96")) // 50 °C
        assertFalse(cold.comparable)
        assertTrue(cold.notes.any { it.contains("не прогрет") })
        assertNull(HealthCheck.previousFor(cold, listOf(report(at = 1000))))
        val stopped = report(at = 3000, engine = engine(e001 = "01 C8 00 | 05 0A C6")) // 0 об/мин
        assertFalse(stopped.comparable)
        assertTrue(stopped.notes.any { it.contains("не заведён") })
    }

    @Test fun previousIsLatestEarlierComparable() {
        val a = report(at = 1000)
        val coldB = report(at = 2000, engine = engine(e001 = "01 C8 13 | 05 0A 96"))
        val c = report(at = 3000)
        val d = report(at = 4000)
        assertEquals(c, HealthCheck.previousFor(d, listOf(d, coldB, c, a)))
        assertNull(HealthCheck.previousFor(a, listOf(d, coldB, c, a)))
    }

    @Test fun compareShowsNumericDiffAndChangedRawBytes() {
        val before = report(at = 1000)
        val after = report(at = 2000, engine = engine(e032 = "14 0C 97 | 14 32 70", e093 = "01 C8 13 | 21 85 13 | 51 00 05"))
        val d = HealthCheck.compare(after, before)
        assertEquals(-6.3 - -8.2, d.getValue("trim_part").diff!!, 1e-9) // 50·(112−128)/128 = −6,25 → −6,3
        assertTrue(d.getValue("chain").rawChanged)
        assertEquals("51 00 02", d.getValue("chain").previous.raw)
        assertFalse(d.getValue("voltage").rawChanged)
        assertTrue(HealthCheck.compare(after, null).isEmpty())
    }

    @Test fun textReportHasRawBytesAndChanges() {
        val before = report(at = 1000)
        val after = report(at = 2000, engine = engine(e093 = "01 C8 13 | 21 85 13 | 51 00 05"))
        val t = HealthCheck.text(after, before, "test") { "t$it" }
        assertTrue(t.contains("Сравнение с проверкой t1000"))
        assertTrue(t.contains("[51 00 05]"))
        assertTrue(t.contains("было [51 00 02]"))
        assertTrue(t.contains("ДВИГАТЕЛЬ") && t.contains("КОРОБКА"))
        assertTrue(t.contains("P1570"))
    }

    /** Масло DSG — по калибровке; на холодной после стоянки (ОЖ ≈ впуск) проверка даёт точку калибровки. */
    @Test fun dsgOilUsesCalibrationAndColdCheckGivesPoint() {
        val cold = engine(e001 = "01 C8 13 | 05 0A 65") + (4 to listOf(g(4, "01 C8 13 | 15 5E 91 | 05 0A 65 | 05 0A 64"))) // ОЖ 1,0; впуск (004.4) 0,0 °C
        val coldBox = gearbox + (11 to listOf(g(11, "9F 2A 7F | 9F 3E 7F"))) // R = −214
        val r = report(engine = cold, gb = coldBox, oil = DsgOilCalibration.fit(listOf(DsgOilCalibration.SEED)))
        assertEquals(-21.4 + 23.1, r.v("dsg_oil")!!, 1e-9)
        assertTrue(r.item("dsg_oil")!!.note!!.contains("оценка"))
        val p = HealthCheck.oilPoint(r)!!
        assertEquals(-214, p.raw)
        assertEquals(0.5, p.refC, 1e-9)
        // Прогретый мотор — не точка.
        assertNull(HealthCheck.oilPoint(report()))
    }

    /** Пробег (тип 24): 093.8 = 187 400 км, как счётчик 027.5 × 10. */
    @Test fun mileageType24() {
        assertEquals(187_400.0, GroupField(0x24, 0x49, 0x34).number!!, 1e-9)
        assertEquals("км", GroupField(0x24, 0x49, 0x34).decode()!!.second)
    }

    /** Прогон через имитацию TP2.0: в двигатель уходят только 21 xx и чтение ошибок, коробка не открылась — это в замечаниях. */
    @Test fun runnerReadsOnlyAllowedRequests() = runTest {
        val groups = mapOf(
            1 to hex(e001), 4 to hex(e004), 14 to hex(e014), 15 to hex("36 00 00 | 36 00 02 | 36 00 00"),
            16 to hex(e016), 32 to hex(e032), 91 to hex(e091), 93 to hex(e093),
        )
        val ecu = FakeTp20Ecu(0x01) { req ->
            when (req[0]) {
                0x21 -> groups[req[1]]?.let { listOf(0x61, req[1]) + it } ?: listOf(0x7F, 0x21, 0x31)
                0x18 -> listOf(0x58, 0x00)
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val r = HealthCheckRunner(ecu, ExchangeLog(clock = { 0L }), clock = { 5L }).run { }
        assertEquals(5L, r.at)
        assertEquals(2.0, r.v("misfire_2")!!, 1e-9)
        assertEquals(0.0, r.v("engine_dtc")!!, 1e-9)
        assertEquals(HealthCheck.ENGINE_REPEATS * HealthCheck.ENGINE_GROUPS.size, ecu.kwp.count { it[0] == 0x21 && it[1] in HealthCheck.ENGINE_GROUPS })
        assertTrue(ecu.kwp.all { Tp20GroupReader.allowed(it) })
        assertTrue(ecu.kwp.none { it == Tp20GroupReader.CLEAR_DTC })
    }
}
