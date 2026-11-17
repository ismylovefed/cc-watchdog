package com.ccwatchdog.vag

import android.app.Application
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.InitStep
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Шина из нескольких блоков TP2.0: открытие канала по адресу выбирает блок, остальные адреса молчат. */
private class FakeBus(private val ecus: Map<Int, FakeTp20Ecu>) : AdapterProtocol {
    val sent = mutableListOf<String>()
    private var current: FakeTp20Ecu? = null

    override suspend fun initialize(onStep: (InitStep) -> Unit) = ecus.values.first().initialize(onStep)

    override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
        sent += command
        if (isSetup(command)) {
            current = ecus[command.substring(0, 2).toInt(16)]
            return current?.send(command, timeoutMs, retries) ?: AdapterResponse.NoData
        }
        current?.let { return it.send(command, timeoutMs, retries) }
        return if (command.startsWith("AT")) AdapterResponse.Lines(listOf("OK"), "OK") else AdapterResponse.NoData
    }

    override suspend fun sendNoWait(command: String, timeoutMs: Long): AdapterResponse {
        sent += command
        return current?.sendNoWait(command, timeoutMs) ?: AdapterResponse.NoData
    }

    companion object {
        fun isSetup(c: String) = c.length >= 14 && c.substring(2, 4) == "C0"
    }
}

private fun hex(s: String) = s.split(' ').filter { it.isNotBlank() }.map { it.toInt(16) }

/** Ответ усилителя руля на 1A 9B — байты из журнала этой машины 07.11.2026 22:17:28 (адрес «09»). */
private val J500_IDENT = hex(
    "5A 9B 35 4E 31 39 30 39 31 34 34 50 20 20 31 32 30 32 03 00 01 02 00 00 00 00 14 BF 4A 35 30 30 5F 5F 41 50 41 2D 42 53 20 4B 4C 2E 33 30 33 20",
)

class Tp20AddressProbeTest {
    private fun ecu(address: Int, ident: List<Int>) = FakeTp20Ecu(address) { req ->
        if (req == listOf(0x1A, 0x9B)) ident else listOf(0x7F, req[0], 0x11)
    }

    @Test fun findsModulesClosesChannelsAndIdentifies() = runTest {
        val steering = ecu(0x09, J500_IDENT)
        // Условный второй блок (данные теста, не машины): опознание без J-номера.
        val other = ecu(0x20, listOf(0x5A, 0x9B) + "TEST123456 0001 PROBE".map { it.code })
        val bus = FakeBus(mapOf(0x09 to steering, 0x20 to other))
        val found = Tp20AddressProbe(bus, ExchangeLog(clock = { 0L })).sweep(0x01..0x30).getOrThrow()

        assertEquals(listOf(0x09, 0x20), found.map { it.address })
        assertTrue(found.all { it.answer == 0xD0 })
        val s = found.first()
        assertEquals("5N1909144P", s.partNumber)
        assertEquals("J500", s.component!!.code)
        assertTrue(s.component!!.critical)
        assertTrue(s.raw!!.startsWith("5A 9B 35 4E"))
        assertNull(found[1].component)
        assertEquals("TEST123456", found[1].partNumber)

        // Каждому адресу — одно открытие канала при поиске, найденным — ещё одно для опознания.
        assertEquals(0x30 + 2, bus.sent.count { FakeBus.isSetup(it) })
        // Канал, данный при поиске, закрыт сразу: заголовок канала, A8, обратно на 200.
        val i = bus.sent.indexOfFirst { it.startsWith("09C0") }
        assertTrue(bus.sent.subList(i, i + 4).contains("A8"))
        // В блоки ушло только опознание.
        assertTrue((steering.kwp + other.kwp).all { it == listOf(0x1A, 0x9B) })
        assertEquals(2, steering.kwp.size + other.kwp.size)
        // Адаптер возвращён в обычный режим.
        assertTrue("ATAR" in bus.sent && "ATSP6" in bus.sent)
    }

    /** Как 1F/20/28/33 на машине 17.11.2026: 1A 9B — «7F 1A 11», тогда номер детали и система — по 22 F187/F197. */
    @Test fun modulesWithout1A9BAreIdentifiedByF187AndF197() = runTest {
        // Ответы F187/F197 — данные теста, не машины.
        val bcm = FakeTp20Ecu(0x20) { req ->
            when (req) {
                listOf(0x1A, 0x9B) -> listOf(0x7F, 0x1A, 0x11)
                listOf(0x22, 0xF1, 0x87) -> listOf(0x62, 0xF1, 0x87) + "TEST000001".map { it.code }
                listOf(0x22, 0xF1, 0x97) -> listOf(0x62, 0xF1, 0x97) + "BCM PQ46".map { it.code }
                else -> listOf(0x7F, req[0], 0x11)
            }
        }
        val silent = FakeTp20Ecu(0x28) { req -> listOf(0x7F, req[0], 0x11) }
        val bus = FakeBus(mapOf(0x20 to bcm, 0x28 to silent))
        val found = Tp20AddressProbe(bus, ExchangeLog(clock = { 0L })).sweep(0x1E..0x29).getOrThrow()
        val b = found.first { it.address == 0x20 }
        assertEquals("TEST000001 BCM PQ46", b.identification)
        assertEquals("BCM", b.component!!.code)
        assertTrue(b.raw!!.contains("F187: 62 F1 87"))
        val s = found.first { it.address == 0x28 }
        assertNull(s.identification)
        assertTrue(s.note!!.contains("22 F187 — отказ 11"))
        // В блоки ушли только опознания.
        val allowed = setOf(listOf(0x1A, 0x9B), listOf(0x22, 0xF1, 0x87), listOf(0x22, 0xF1, 0x97))
        assertTrue((bcm.kwp + silent.kwp).all { it in allowed })
    }

    /**
     * Медленный блок (как ABS 18.11.2026): на своё открытие не успел, его ответ (CAN ID 0x203) пришёл при опросе 04 —
     * записывается как 03 («ответил поздно»), а не как 04.
     */
    @Test fun lateAnswerIsCreditedToItsOwnAddress() = runTest {
        val abs = ecu(0x03, J500_IDENT)
        val bus = object : AdapterProtocol {
            val inner = FakeBus(mapOf(0x03 to abs))
            val sweepOpens = mutableListOf<String>()
            override suspend fun initialize(onStep: (InitStep) -> Unit) = inner.initialize(onStep)
            override suspend fun sendNoWait(command: String, timeoutMs: Long) = inner.sendNoWait(command, timeoutMs)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                if (FakeBus.isSetup(command)) sweepOpens += command
                // Первое открытие 03 (поиск) — блок молчит; ответ приходит вместе с опросом 04. Опознание потом — как обычно.
                if (command.startsWith("03C0") && sweepOpens.count { it.startsWith("03C0") } == 1) return AdapterResponse.NoData
                if (command.startsWith("04C0")) return AdapterResponse.Lines(listOf("203 00 D0 00 03 40 07 01"), "203 00 D0 00 03 40 07 01")
                return inner.send(command, timeoutMs, retries)
            }
        }
        val found = Tp20AddressProbe(bus, ExchangeLog(clock = { 0L })).sweep(0x01..0x06).getOrThrow()
        assertEquals(listOf(0x03), found.map { it.address })
        assertTrue(found.single().note!!.contains("поздно"))
        assertEquals("5N1909144P", found.single().partNumber)
    }

    /** Подушки 18.11.2026: ответ на 1A 9B пришёл без «5A 9B» — это текст опознания, 22 F187/F197 не нужны. */
    @Test fun headlessIdentificationIsText() = runTest {
        val airbag = ecu(0x05, hex("4A 32 33 34 5F 5F 35 30 4C 20 56 57 31 30 20 48 49 20 20 20"))
        val bus = FakeBus(mapOf(0x05 to airbag))
        val f = Tp20AddressProbe(bus, ExchangeLog(clock = { 0L })).sweep(0x04..0x06).getOrThrow().single()
        assertEquals("J234__50L VW10 HI", f.identification)
        assertEquals("J234", f.component!!.code)
        assertTrue(f.component!!.critical)
        assertEquals(listOf(listOf(0x1A, 0x9B)), airbag.kwp)
    }

    @Test fun silentBusFindsNothing() = runTest {
        val bus = FakeBus(emptyMap())
        val found = Tp20AddressProbe(bus, ExchangeLog(clock = { 0L })).sweep(0x01..0x10).getOrThrow()
        assertTrue(found.isEmpty())
        assertEquals(0x10, bus.sent.count { FakeBus.isSetup(it) })
    }

    @Test fun componentFromRealIdentifications() {
        assertEquals("J500", ModuleIdentity.component("5N1909144P 1202 J500__APA-BS KL.303")!!.code)
        assertEquals("J104", ModuleIdentity.component("3AA614109AQ 0030 z J104 C2 450M VD89")!!.code)
        assertEquals("IMMO", ModuleIdentity.component("3AA959433B 404 IMMO 043")!!.code)
        assertNull(ModuleIdentity.component("06J906027D 9494 MED17.5.2 03"))
        assertNull(ModuleIdentity.component("0AM300058Q 6563 GSG DSG AG7 431"))
    }

    /** Сканирование 08.11.2026: «09 Центральная электроника» ответил как J500, «14 Демпферы» — как иммобилайзер. */
    @Test fun mismatchWithAddressLabel() {
        assertEquals("J500", ModuleIdentity.mismatch("Центральная электроника", "5N1909144P 1202 J500__APA-BS KL.303")!!.code)
        assertEquals("IMMO", ModuleIdentity.mismatch("Демпферы (DCC)", "3AA959433B 404 IMMO 043")!!.code)
        assertNull(ModuleIdentity.mismatch("ABS/ESP", "3AA614109AQ 0030 z J104 C2 450M VD89"))
        assertNull(ModuleIdentity.mismatch("Двигатель", "06J906027D 9494 MED17.5.2 03"))
        assertNull(ModuleIdentity.mismatch("Иммобилайзер", "3AA959433B 404 IMMO 043"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FoundModuleJsonTest {
    @Test fun roundTrip() {
        val list = listOf(
            FoundModule(0x09, 0xD0, "5N1909144P 1202 J500__APA-BS KL.303", "5A 9B 35", null),
            FoundModule(0x20, 0xD7, null, null, "опознание: нет ответа"),
        )
        assertEquals(list, ModuleIdentity.fromJson(ModuleIdentity.toJson(list)))
        assertTrue(ModuleIdentity.fromJson("мусор").isEmpty())
    }
}
