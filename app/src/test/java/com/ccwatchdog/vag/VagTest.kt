package com.ccwatchdog.vag

import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ExchangeLog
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

private fun lines(vararg l: String) = AdapterResponse.Lines(l.toList(), l.joinToString("\r"))

/**
 * Заглушка машины: помнит ATSH/ATCRA/ATCAF. По UDS отвечают двигатель (7E0) и коробка (7E1),
 * приборы (17) — только через TP2.0, остальные молчат.
 */
private class FakeCar : AdapterProtocol {
    val sent = mutableListOf<String>()
    var header = "7DF"
    var raw = false

    override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)

    override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
        sent += command
        when {
            command.startsWith("ATSH") -> { header = command.removePrefix("ATSH"); return lines("OK") }
            command == "ATCAF0" -> { raw = true; return lines("OK") }
            command == "ATCAF1" -> { raw = false; return lines("OK") }
            command.startsWith("AT") -> return lines("OK")
        }
        if (!raw) return uds(command)
        return tp20(command)
    }

    private fun uds(cmd: String): AdapterResponse = when (header) {
        "7E0" -> when (cmd) {
            // Многокадровый ответ: «03C906016BE» (11 символов) + 3 байта заголовка = 14 байт.
            "22F187" -> lines("7E8 10 0E 62 F1 87 30 33 43", "7E8 21 39 30 36 30 31 36 42", "7E8 22 45 AA AA AA AA AA AA")
            "22F189" -> lines("7E8 07 62 F1 89 34 30 30 31")
            "22F197" -> lines("7E8 03 7F 22 31")
            "1902FF" -> lines("7E8 07 59 02 FF 01 71 00 09")
            else -> AdapterResponse.NoData
        }
        "7E1" -> when (cmd) {
            "22F187" -> lines("7E9 03 7F 22 78", "7E9 08 62 F1 87 30 41 4D 33 30")
            "1902FF" -> lines("7E9 03 7F 19 31")
            "190208" -> lines("7E9 03 59 02 FF")
            else -> lines("7E9 03 7F 22 31")
        }
        else -> AdapterResponse.NoData
    }

    /** Рабочий способ TP2.0 (протокол B): в конце запроса — цифра числа ожидаемых кадров, она отбрасывается. */
    private fun tp20(raw: String): AdapterResponse {
        val cmd = if (raw.length % 2 == 1) raw.dropLast(1) else raw
        return when {
            header == "200" && cmd == "17C00010000301" -> lines("217 00 D0 00 03 40 07 01")
            header == "200" -> AdapterResponse.NoData
            header == "740" && cmd == "A00F8AFF32FF" -> lines("300 A1 0F 8A FF 4A FF")
            // Подтверждение B1, затем два кадра данных: «5A 9B» + «1K0920» … последний ждёт подтверждения.
            header == "740" && cmd == "1000021A9B" -> lines("300 B1", "300 20 00 08 5A 9B 31 4B 30", "300 11 39 32 30 20 20")
            header == "740" && cmd == "A8" -> lines("300 A8")
            else -> AdapterResponse.NoData
        }
    }
}

class VagTest {
    @Test fun udsInterpretSkipsResponsePending() {
        val r = UdsClient.interpret(listOf("7E9 03 7F 22 78", "7E9 06 62 F1 87 41 42 43"), 0x62)
        assertTrue(r is UdsResult.Ok)
        assertEquals("ABC", UdsClient.didText((r as UdsResult.Ok).payload))
    }

    @Test fun udsDtcParse() {
        val d = UdsClient.parseDtcs(intArrayOf(0x59, 0x02, 0xFF, 0x01, 0x71, 0x00, 0x09, 0x00, 0x00, 0x00, 0x00)).single()
        assertEquals("P0171 00", d.display)
        assertEquals("активна сейчас, подтверждённая", d.statusText)
    }

    @Test fun tp20SetupParse() {
        assertEquals(0x740 to 0x300, Tp20Client.parseSetup(intArrayOf(0x00, 0xD0, 0x00, 0x03, 0x40, 0x07, 0x01)))
        assertNull(Tp20Client.parseSetup(intArrayOf(0x00, 0xD8, 0x00, 0x03, 0x40, 0x07, 0x01)))
    }

    @Test fun monitorSummary() {
        assertEquals("кадров нет", Tp20Client.summary(emptyList()))
        assertEquals("3 кадров, ID: 201×2 7E8×1", Tp20Client.summary(listOf("201 00 D0 00 03 40 07 01", "201 A1", "7E8 02 41 00")))
    }

    @Test fun scanFindsUdsAndTp20AndMarksSilentAsUnverified() = runTest {
        val car = FakeCar()
        val modules = VagModules.ALL.filter { it.address in setOf(0x01, 0x02, 0x17, 0x08) }
        val rep = ModuleScanner(car, ExchangeLog(clock = { 0L }), clock = { 0L }).scan(modules, readDtc = true, tp20 = true)
        assertFalse(rep.disconnected)
        val byAddr = rep.results.associateBy { it.module.address }

        val engine = byAddr.getValue(0x01)
        assertEquals("UDS", engine.protocol)
        assertEquals(SupportStatus.SUPPORTED, engine.status)
        assertEquals("03C906016BE", engine.partNumber)
        assertEquals("4001", engine.swVersion)
        assertNull(engine.systemName)
        assertTrue(engine.notes.any { it.contains("имя системы") })
        assertEquals(listOf("P0171 00"), engine.dtcs!!.map { it.display })

        val tcu = byAddr.getValue(0x02)
        assertEquals("0AM30", tcu.partNumber)
        assertEquals(emptyList<UdsDtc>(), tcu.dtcs)

        val cluster = byAddr.getValue(0x17)
        assertEquals("TP2.0", cluster.protocol)
        assertEquals("1K0920", cluster.identification)

        val climate = byAddr.getValue(0x08)
        assertNull(climate.protocol)
        assertEquals(SupportStatus.UNVERIFIED, climate.status)
    }

    @Test fun onlyReadServicesAndAdapterRestored() = runTest {
        val car = FakeCar()
        ModuleScanner(car, ExchangeLog(clock = { 0L }), clock = { 0L }).scan(VagModules.ALL, readDtc = true, tp20 = true)
        val nonAt = car.sent.filterNot { it.startsWith("AT") }
        // UDS: только 22 и 19 02; TP2.0: открытие канала, параметры, KWP 1A 9B, подтверждения, A3/A8 (с цифрой числа ответов).
        assertTrue(nonAt.toString(), nonAt.all { c ->
            c.startsWith("22F1") || c.startsWith("1902") || c.matches(Regex("[0-9A-F]{2}C00010000301[0-9A-F]?")) ||
                c.matches(Regex("A00F8AFF32FF[0-9A-F]?")) || c.matches(Regex("1000021A9B[0-9A-F]?")) ||
                c.matches(Regex("B[0-9A-F][0-9A-F]?")) || c.matches(Regex("A3[0-9A-F]?")) || c == "A8" ||
                // 07.11.2026: ответ A1 с параметрами тестера на пропущенную проверку канала молчащего блока (транспорт, не KWP)
                c.matches(Regex("A10F8AFF32FF[0-9A-F]?")) ||
                // 27.10.2026: ошибки по TP2.0 — KWP 18/13/17 и стандартная сессия 10 89 (последний кадр 1s LLLL …)
                c.matches(Regex("1[0-9A-F]00(041802FF00|041800FF00|0113|0317FF00|021089)[0-9A-F]?"))
        })
        assertFalse(nonAt.any { it.matches(Regex("10[0-9A-F]{2}")) }) // никаких смен сессии UDS (10 xx)
        assertTrue(nonAt.any { it.contains("1802FF00") }) // ошибки блоков без UDS читаются по TP2.0
        // Кадры TP2.0 начинаются не с сервиса: открытие канала — с адреса блока (14C0… — блок 14), данные «1s LLLL KWP…» —
        // с номера кадра. Запреты для них проверяем по самому KWP, открытие канала исключаем.
        val setup = nonAt.filter { it.matches(Regex("[0-9A-F]{2}C00010000301[0-9A-F]?")) }.toSet()
        val tpData = nonAt.filter { it.matches(Regex("1[0-9A-F]00[0-9A-F]{2}[0-9A-F]+")) && it !in setup }
        val forbidden = listOf("27", "2E", "14", "31", "3B")
        assertFalse((nonAt - tpData.toSet() - setup).any { c -> forbidden.any { c.startsWith(it) } })
        assertFalse(tpData.any { c -> forbidden.any { c.substring(6).startsWith(it) } })
        assertTrue(car.sent.contains("ATAR")) // фильтр приёма снят
        assertFalse(car.raw)
    }
}
