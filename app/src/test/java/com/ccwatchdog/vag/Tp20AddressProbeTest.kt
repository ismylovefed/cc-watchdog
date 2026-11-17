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
