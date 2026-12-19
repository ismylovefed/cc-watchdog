package com.ccwatchdog.vag

import android.app.Application
import com.ccwatchdog.data.DashboardStore
import com.ccwatchdog.obd.protocol.TpPids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class DsgOilCalibrationTest {
    private fun p(raw: Int, ref: Double, at: Long = raw.toLong() * 10_000_000L) = DsgOilCalibration.Point(at, raw, ref, "тест")

    @Test fun noPointsIsTableFormula() {
        val f = DsgOilCalibration.fit(emptyList())
        assertEquals(DsgOilCalibration.Kind.TABLE, f.kind)
        assertEquals(9.4, f.of(94), 1e-9) // 24.10.2026: 9F 5E 80
    }

    /** Одна точка 08.11 (R −236 при −0,5 °C): сдвиг +23,1, наклон таблицы. 17.11 −21,4 по таблице → около +1,7 °C. */
    @Test fun seedGivesOffsetOnly() {
        val f = DsgOilCalibration.fit(listOf(DsgOilCalibration.SEED))
        assertEquals(DsgOilCalibration.Kind.OFFSET, f.kind)
        assertEquals(23.1, f.offset, 1e-9)
        assertEquals(-0.5, f.of(-236), 1e-9)
        assertEquals(1.7, f.of(-214), 1e-9)
    }

    @Test fun narrowRangeKeepsOffsetMedian() {
        // Разброс улицы широкий, но наклон по МНК ≈ 0,78 — вне 0,01…0,5: не доверяем, остаётся только сдвиг.
        val f = DsgOilCalibration.fit(listOf(p(-236, -0.5), p(-214, 0.5), p(-200, 30.0)))
        // Узкий разброс (все около 0 °C) — только сдвиг, медиана.
        val narrow = DsgOilCalibration.fit(listOf(p(-236, -0.5), p(-214, 0.5), p(-226, 0.0)))
        assertEquals(DsgOilCalibration.Kind.OFFSET, narrow.kind)
        assertEquals(0.0 - 0.1 * -226, narrow.offset, 1e-9) // медиана сдвигов
        assertEquals(DsgOilCalibration.Kind.OFFSET, f.kind)
    }

    /** Точки по прямой T = 0,05·R + 10 с разбросом улицы ≥ 8 °C — наклон и сдвиг восстанавливаются. */
    @Test fun wideRangeFitsSlopeAndOffset() {
        val pts = listOf(p(-200, 0.0), p(0, 10.0), p(200, 20.0), p(100, 15.0))
        val f = DsgOilCalibration.fit(pts)
        assertEquals(DsgOilCalibration.Kind.FIT, f.kind)
        assertEquals(0.05, f.slope, 1e-9)
        assertEquals(10.0, f.offset, 1e-9)
    }

    @Test fun coldPointNeedsParkedCar() {
        // ОЖ 1,0, впуск 0,0 — простояла: точка со средней 0,5.
        assertEquals(0.5, DsgOilCalibration.coldPoint(-214, 1.0, 0.0, null, 0, "т")!!.refC, 1e-9)
        // Улица тоже учитывается.
        assertEquals(1.0, DsgOilCalibration.coldPoint(-214, 1.0, 0.0, 2.0, 0, "т")!!.refC, 1e-9)
        // Мотор тёплый.
        assertNull(DsgOilCalibration.coldPoint(-214, 40.0, 39.0, null, 0, "т"))
        // ОЖ остыла не до улицы (разница > 3 °C) — стоянка короткая.
        assertNull(DsgOilCalibration.coldPoint(-214, 12.0, 2.0, null, 0, "т"))
        // Одной ОЖ мало.
        assertNull(DsgOilCalibration.coldPoint(-214, 1.0, null, null, 0, "т"))
        assertNull(DsgOilCalibration.coldPoint(null, 1.0, 0.0, null, 0, "т"))
    }

    @Test fun oneParkingOnePoint() {
        val a = p(-214, 0.5, at = 1_000_000L)
        assertFalse(DsgOilCalibration.accepts(listOf(a), a.copy(at = a.at + 3_600_000L)))
        assertTrue(DsgOilCalibration.accepts(listOf(a), a.copy(at = a.at + 3 * 3_600_000L)))
    }

    @Test fun rawFromReadingText() {
        assertEquals(-236, DsgOilCalibration.rawFromText("9F 14 7F"))
        assertEquals(94, DsgOilCalibration.rawFromText("9F 5E 80"))
        assertNull(DsgOilCalibration.rawFromText("05 0A C6"))
        assertNull(DsgOilCalibration.rawFromText(null))
    }

    /** Приборы: масло DSG 11.1 — по текущей калибровке. */
    @Test fun gaugeValueUsesCalibration() {
        val saved = DsgOilCalibration.current
        try {
            DsgOilCalibration.current = DsgOilCalibration.fit(listOf(DsgOilCalibration.SEED))
            assertEquals(-0.5, TpPids.value(TpPids.pid(11, 1), GroupField(0x9F, 0x14, 0x7F))!!, 1e-9)
            DsgOilCalibration.current = DsgOilCalibration.TABLE
            assertEquals(-23.6, TpPids.value(TpPids.pid(11, 1), GroupField(0x9F, 0x14, 0x7F))!!, 1e-9)
            // Другие поля 9F (группа 26) — по таблице.
            DsgOilCalibration.current = DsgOilCalibration.fit(listOf(DsgOilCalibration.SEED))
            assertEquals(-23.6, TpPids.value(TpPids.pid(26, 1), GroupField(0x9F, 0x14, 0x7F))!!, 1e-9)
            // Карточка DSG («Проверить коробку», KwpGroups.dsgOil) и таблица групп (fieldDisplay) используют ту же калибровку.
            DsgOilCalibration.current = DsgOilCalibration.fit(listOf(DsgOilCalibration.SEED))
            val reads = mapOf(11 to GroupRead.Ok(11, listOf(GroupField(0x9F, 0xD4, 0x7E))))
            assertEquals(-6.9, KwpGroups.dsgOil(reads)!!, 1e-9)
            assertEquals("-6.9", KwpGroups.fieldDisplay(0x02, 11, 1, GroupField(0x9F, 0xD4, 0x7E)).replace(',', '.'))
            // Поле 11.2 и другие блоки остаются сырыми по таблице.
            assertEquals("-28.0", KwpGroups.fieldDisplay(0x02, 11, 2, GroupField(0x9F, 0xE8, 0x7E)).replace(',', '.'))
        } finally {
            DsgOilCalibration.current = saved
        }
    }

    /** Пропуски зажигания: приборы двигателя (14.3, 15.1–15.3, 16.1), на экран «Двигатель» добавляется «всего». */
    @Test fun misfireGauges() {
        val pids = TpPids.forEcu(TpPids.ENGINE)
        listOf(TpPids.pid(14, 3), TpPids.pid(15, 1), TpPids.pid(15, 2), TpPids.pid(15, 3), TpPids.pid(16, 1)).forEach { assertTrue(it in pids) }
        assertEquals(1.0, TpPids.value(TpPids.pid(14, 3), GroupField(0x36, 0x00, 0x01))!!, 1e-9) // 24.10.2026 на ХХ
        val pages = DashboardStore.threeScreens().map { p -> if (p.id == "engine") p.copy(gauges = p.gauges.filterNot { it.pid == TpPids.pid(14, 3) }) else p }
        val once = DashboardStore.addMisfires(pages)
        assertEquals(1, once.first { it.id == "engine" }.gauges.count { it.pid == TpPids.pid(14, 3) })
        assertEquals(once, DashboardStore.addMisfires(once))
        assertTrue(DashboardStore.threeScreens().first { it.id == "engine" }.gauges.any { it.pid == TpPids.pid(14, 3) })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DsgOilCalibrationJsonTest {
    @Test fun roundTrip() {
        val pts = listOf(DsgOilCalibration.SEED, DsgOilCalibration.Point(2L, -214, 0.5, "холодный пуск"))
        assertEquals(pts, DsgOilCalibration.fromJson(DsgOilCalibration.toJson(pts)))
        assertNull(DsgOilCalibration.fromJson("мусор"))
        assertNull(DsgOilCalibration.fromJson(null))
    }

    /** Холодный пуск при подключении: коллектор сам читает группу 11 у DSG (21 0B) и сохраняет точку; на тёплом моторе TP2.0 не трогает. */
    @Test fun collectorAutoReadsGroup11OnColdStartOnly() = kotlinx.coroutines.test.runTest {
        val saved = DsgOilCalibration.current
        try {
            val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
            val log = com.ccwatchdog.logging.ExchangeLog(clock = { 0L })
            val store = com.ccwatchdog.data.DsgOilStore(
                ctx.getSharedPreferences("dsg_auto_cold", android.content.Context.MODE_PRIVATE),
                log,
                isLegacyCar = { it == "CC" },
                initialCarId = "CC",
            )
            val session = com.ccwatchdog.obd.AdapterSession(
                backgroundScope,
                transportFactory = { com.ccwatchdog.obd.fake.FakeTransport { com.ccwatchdog.obd.fake.FakeReply.Silent } },
                log = log,
            )
            val engine = com.ccwatchdog.obd.protocol.LiveDataEngine(backgroundScope, session, log)
            val collector = com.ccwatchdog.data.DsgOilCollector(backgroundScope, engine, store, log)

            // 1) Тёплый мотор (ОЖ 70 °C = 0x6E, впуск 15 °C = 0x37) → канал TP2.0 к коробке не открывается.
            val warmDsg = FakeTp20Ecu(0x02) { listOf(0x61, 11, 0x9F, 0x5E, 0x80) }
            val warmProto = object : com.ccwatchdog.obd.elm.AdapterProtocol by warmDsg {
                override suspend fun send(command: String, timeoutMs: Long, retries: Int): com.ccwatchdog.obd.elm.AdapterResponse = when (command) {
                    "ATH1" -> com.ccwatchdog.obd.elm.AdapterResponse.Lines(listOf("OK"), "OK")
                    "0105" -> com.ccwatchdog.obd.elm.AdapterResponse.Lines(listOf("7E8 03 41 05 6E"), "")
                    "010F" -> com.ccwatchdog.obd.elm.AdapterResponse.Lines(listOf("7E8 03 41 0F 37"), "")
                    else -> warmDsg.send(command, timeoutMs, retries)
                }
            }
            collector.readStart(warmProto, now = 1_800_000_000_000L, carId = "CC")
            assertTrue(warmDsg.kwp.isEmpty())
            assertEquals(1, store.points.value.size)

            // 2) Холодный пуск на морозе (ОЖ −9 °C = 0x1F, впуск −12 °C = 0x1C, 11.1 = 9F AC 7E → R = −340).
            val coldDsg = FakeTp20Ecu(0x02) { req ->
                if (req == listOf(0x21, 11)) listOf(0x61, 11, 0x9F, 0xAC, 0x7E) else listOf(0x7F, req[0], 0x11)
            }
            val coldProto = object : com.ccwatchdog.obd.elm.AdapterProtocol by coldDsg {
                override suspend fun send(command: String, timeoutMs: Long, retries: Int): com.ccwatchdog.obd.elm.AdapterResponse = when (command) {
                    "ATH1" -> com.ccwatchdog.obd.elm.AdapterResponse.Lines(listOf("OK"), "OK")
                    "0105" -> com.ccwatchdog.obd.elm.AdapterResponse.Lines(listOf("7E8 03 41 05 1F"), "")
                    "010F" -> com.ccwatchdog.obd.elm.AdapterResponse.Lines(listOf("7E8 03 41 0F 1C"), "")
                    else -> coldDsg.send(command, timeoutMs, retries)
                }
            }
            collector.readStart(coldProto, now = 1_800_100_000_000L, carId = "CC")
            assertEquals(listOf(listOf(0x21, 11)), coldDsg.kwp)
            assertEquals(2, store.points.value.size)
            assertEquals(-340, store.points.value.last().raw)
            assertEquals(-10.5, store.points.value.last().refC, 1e-9)
        } finally {
            DsgOilCalibration.current = saved
        }
    }
}
