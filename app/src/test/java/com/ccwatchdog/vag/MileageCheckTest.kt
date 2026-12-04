package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Байты — из полных выгрузок групп этой машины 24.10.2026 (CDAB, DQ200), щиток — 07.11.2026. */
class MileageCheckTest {
    companion object {
        private fun hex(s: String) = s.split('|', ' ').filter { it.isNotBlank() }.map { it.trim().toInt(16) }

        private val engine = mapOf(
            85 to hex("24 49 34 | 36 00 27 | 36 03 BF | 36 13 DC | 14 0C 97 | 14 32 6B | 14 64 80 | 10 FF C6"),
            93 to hex("01 C8 13 | 21 85 13 | 51 00 02 | 25 00 00 | 10 FF 08 | 5C 01 00 | 24 49 12 | 24 49 34"),
        )
        private val gearbox = mapOf(
            28 to hex("24 49 35 | 24 48 EA | 24 1C 42 | 24 19 9A | 6B 00 0F | 0D 64 DE | 0D 64 92 | 0D 64 7A"),
            52 to hex("24 49 35 | 24 48 BE | 24 48 BE | 24 37 6E"),
            55 to hex("36 00 09 | 24 3E DE | 6B 00 20 | 36 00 00 | 36 00 00 | 24 FF FF | 36 00 00 | 25 00 00"),
            109 to hex("24 49 62 | 77 28 F0 | 77 28 08 | 77 28 03 | 11 44 20 | 6B 00 A9 | 11 36 20 | 11 4E 20"),
        )

        private fun reads(m: Map<Int, List<Int>>) = m.map { (g, b) -> KwpGroups.parse(g, (listOf(0x61, g) + b).toIntArray()) }

        fun sampleMarks() = MileageCheck.marks(MileageCheck.ENGINE, reads(engine)) + MileageCheck.marks(MileageCheck.GEARBOX, reads(gearbox))
    }

    private fun report(can: Int? = null, cluster: Int? = null, part: String? = MileageCheck.CLUSTER_PART, marks: List<MileageMark> = sampleMarks()) =
        MileageReport(1L, cluster, part, can, marks, emptyList())

    @Test fun findsMileageFieldsAndSkipsEmpty() {
        val r = report()
        assertEquals(187_400, r.maxOf(MileageCheck.ENGINE))
        assertEquals(listOf(MileageRow(187_400, "085.1, 093.8"), MileageRow(187_060, "093.7")), r.rows(MileageCheck.ENGINE))
        // 055.6 «24 FF FF» — пусто, а не 655 350 км.
        assertEquals(MileageMark(MileageCheck.GEARBOX, 109, 1, 187_860), r.max)
        assertNull(MileageCheck.km(GroupField(0x24, 0xFF, 0xFF)))
        assertNull(MileageCheck.km(GroupField(0x24, 0, 0)))
        assertNull(MileageCheck.km(GroupField(0x36, 0x49, 0x34)))
    }

    @Test fun referencePrefersManualThenBusThenCluster() {
        val r = report(can = 187_363, cluster = 187_410)
        assertEquals(187_500, r.reference(187_500)!!.km)
        assertEquals(187_363, r.reference(null)!!.km)
        assertEquals(187_410, report(cluster = 187_410).reference(null)!!.km)
        assertNull(report().reference(null))
    }

    @Test fun clusterDidAndFormatting() {
        assertEquals(188_220, MileageCheck.clusterKm(listOf(0x49, 0x86)))
        assertNull(MileageCheck.clusterKm(listOf(0x49)))
        assertNull(MileageCheck.clusterKm(listOf(0xFF, 0xFF)))
        val ref = MileageRef(187_410, "")
        assertEquals("+450 км", MileageCheck.delta(187_860, ref))
        assertEquals("−115 070 км", MileageCheck.delta(72_340, ref))
        assertEquals("как на щитке", MileageCheck.delta(187_410, ref))
    }

    /** Отчёт показывает разницу, но приговора не выносит — ни на +450 км этой машины, ни на большой разнице. */
    @Test fun textShowsDifferenceWithoutVerdict() {
        val t = MileageCheck.text(report(), 187_410, "0", { "сейчас" })
        assertTrue(t, "Самая большая запись: 187 860 км (02 · 109.1), +450 км" in t)
        assertFalse("ВНИМАНИЕ" in t)
        assertFalse("Passat" in t)
        assertTrue("+87 860 км" in MileageCheck.text(report(), 100_000, "0", { "" }))
        assertTrue("впишите пробег" in MileageCheck.text(report(), null, "0", { "" }))
    }

    /** Щиток по UDS и два блока по TP2.0 за одним адаптером. */
    private class FakeCar(val engine: FakeTp20Ecu, val gearbox: FakeTp20Ecu, val odometer: String = "49 86", val part: String = "3C8920880M ") : AdapterProtocol by engine {
        val uds = mutableListOf<String>()
        private var current = engine

        override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
            if (command.startsWith("22") && command.length == 6) {
                uds += command
                return when (command) {
                    "222203" -> AdapterResponse.Lines(listOf("77E 05 62 22 03 $odometer"), "")
                    "22F187" -> part.map { "%02X".format(it.code) }.let { p ->
                        AdapterResponse.Lines(
                            listOf("77E 10 0E 62 F1 87 " + p.take(3).joinToString(" "), "77E 21 " + p.subList(3, 10).joinToString(" "), "77E 22 " + p[10]), "",
                        )
                    }
                    else -> AdapterResponse.NoData
                }
            }
            if (command.startsWith("01C0")) current = engine
            if (command.startsWith("02C0")) current = gearbox
            return current.send(command, timeoutMs, retries)
        }

        override suspend fun sendNoWait(command: String, timeoutMs: Long) = current.sendNoWait(command, timeoutMs)
    }

    private fun ecu(address: Int, groups: Map<Int, List<Int>>) = FakeTp20Ecu(address) { req ->
        if (req[0] == 0x21) groups[req[1]]?.let { listOf(0x61, req[1]) + it } ?: listOf(0x7F, 0x21, 0x31) else listOf(0x7F, req[0], 0x11)
    }

    @Test fun runnerReadsClusterEngineGearboxOnlyWithReads() = runTest {
        val car = FakeCar(ecu(0x01, engine), ecu(0x02, gearbox))
        val r = MileageCheckRunner(car, ExchangeLog(clock = { 0L }), clock = { 5L }).run(null) { }
        assertEquals(188_220, r.clusterKm)
        assertEquals("3C8920880M", r.clusterPart)
        assertEquals(sampleMarks().toSet(), r.marks.toSet())
        assertEquals(emptyList<String>(), r.notes)
        assertEquals(listOf("22F187", "222203"), car.uds)
        // Полного перебора нет: пробег нашёлся в известных группах.
        assertEquals(MileageCheck.GROUPS.getValue(0x01), car.engine.kwp.map { it[1] })
        assertEquals(MileageCheck.GROUPS.getValue(0x02), car.gearbox.kwp.map { it[1] })
        assertTrue((car.engine.kwp + car.gearbox.kwp).all { it[0] == 0x21 })
    }

    /** Другой щиток (Passat B7): под 2203 может лежать не пробег — без вписанного пробега ничего не сравниваем. */
    @Test fun unknownClusterIsNeverReference() = runTest {
        val car = FakeCar(ecu(0x01, engine), ecu(0x02, gearbox), odometer = "00 14", part = "3AA920870A ")
        val r = MileageCheckRunner(car, ExchangeLog(clock = { 0L }), clock = { 5L }).run(null) { }
        assertEquals(200, r.clusterKm)
        assertNull(r.reference(null))
        assertEquals(187_500, r.reference(187_500)!!.km)
        val t = MileageCheck.text(r, null, "0", { "" })
        assertTrue(t, "другой щиток (3AA920870A)" in t && "впишите пробег" in t)
        assertFalse(t, "+187" in t)
        assertNull(report(cluster = 200, part = null).reference(null))
    }

    /** Другой мотор (1.4): пробег в другой группе — находится перебором. */
    @Test fun runnerSearchesAllGroupsWhenKnownAreEmpty() = runTest {
        val car = FakeCar(ecu(0x01, mapOf(40 to hex("24 49 34 | 25 00 00"))), ecu(0x02, gearbox))
        val r = MileageCheckRunner(car, ExchangeLog(clock = { 0L }), clock = { 5L }).run(null) { }
        assertEquals(listOf(MileageRow(187_400, "040.1")), r.rows(MileageCheck.ENGINE))
        assertTrue(r.notes.toString(), r.notes.single().startsWith("Двигатель: в известных группах пробега нет"))
        assertTrue(car.engine.kwp.all { it[0] == 0x21 && it[1] in MileageCheck.ALL_GROUPS })
    }
}
