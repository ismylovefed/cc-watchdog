package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.elm.InitReport
import com.ccwatchdog.obd.elm.InitStep
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun lines(vararg l: String) = AdapterResponse.Lines(l.toList(), l.joinToString("\r"))

/**
 * Имитация ELM в протоколе B + блок по TP2.0: канал на 0x200, данные с номерами кадров,
 * подтверждения в обе стороны. [answer] — ответ KWP на запрос (без длины TP2.0).
 */
internal class FakeTp20Ecu(
    private val address: Int,
    private val countDigit: Boolean = true,
    /** Сколько первых попыток открыть канал блок отвечает D7 («временно недоступно»). */
    private var refuseOpens: Int = 0,
    /** Потерять второй кадр данных первого ответа (адаптер не слушал), без повтора от блока. */
    private var dropOnce: Boolean = false,
    /** Как DSG 0AM: после N-го ответа блок шлёт A3 и молчит, пока не получит A1 (журнал 24.10.2026 17:25). */
    private val channelTestAfter: Int? = null,
    /** То же, но A3 блока до адаптера не дошёл (адаптер не слушал): блок молчит, тестер об этом не знает. */
    private val hiddenChannelTestAfter: Int? = null,
    /** Пока блок ждёт A1, чужой запрос он просто пропускает (ждёт дальше); false — как DSG 24.10: замолкает насовсем. */
    private val patientWhileAwaitingA1: Boolean = false,
    /** Ответ на ATDPN: «A6» — машина; «B» — адаптер застрял в TP2.0 после прошлого сеанса (журнал 07.11.2026). */
    private val dpn: String = "A6",
    /** Ответы на OBD-запросы сервиса 01 («010C» и т. п.). */
    private val obd: (String) -> AdapterResponse? = { null },
    /** Подтверждения «без ожидания» не доходят до блока — он повторяет последний кадр в начале следующего ответа. */
    private val loseNoWaitAcks: Boolean = false,
    /** После N-го ответа блок на наше подтверждение отвечает A8 и закрывает канал (журнал 07.11.2026 23:39:11). */
    private val closeAfter: Int? = null,
    /** Блок закрывает канал (A8) на A1, которого не ждал, — проверка выключения упреждающего A1. */
    private val closeOnUnsolicitedA1: Boolean = false,
    private val answer: (List<Int>) -> List<Int>,
) : AdapterProtocol {
    val sent = mutableListOf<String>()
    val noWait = mutableListOf<String>()
    private var lastFrame: String? = null
    private var repeatLast = false

    override suspend fun sendNoWait(command: String, timeoutMs: Long): AdapterResponse {
        noWait += command
        if (!loseNoWaitAcks) return send(command, timeoutMs, 0)
        repeatLast = true
        return AdapterResponse.NoData
    }
    val kwp = mutableListOf<List<Int>>()
    var opens = 0
    private var replies = 0
    private var awaitA1 = false
    var acksBeforeA1 = 0
    private var silent = false
    private var rxSeq = 0
    private var txSeq = 0
    private val rxAssembly = mutableListOf<Int>()

    override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)

    override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
        sent += command
        if (command == "ATDPN") return lines(dpn)
        if (command.startsWith("AT")) return lines("OK")
        if (command.length == 4 && command.startsWith("01")) return obd(command) ?: AdapterResponse.NoData
        // Сырые кадры смешанного экрана: «02 01 pid 00…» (+цифра) → как обычный OBD; «03 22 hi lo 00…» → щиток.
        if (command.startsWith("0201") && command.length >= 14) {
            // Как Viecar: 8 байт + цифра не принимаются; 7 байт + цифра (15 знаков) — да.
            if (command.length > 15) return AdapterResponse.Error("команда не распознана адаптером", "?")
            return obd("01" + command.substring(4, 6)) ?: AdapterResponse.NoData
        }
        if (command.startsWith("0322") && command.length >= 14) {
            if (command.length > 15) return AdapterResponse.Error("команда не распознана адаптером", "?")
            return lines("77E 04 62 " + command.substring(4, 6) + " " + command.substring(6, 8) + " 99 00 00 00")
        }
        var hex = command
        if (hex.length % 2 == 1) {
            if (!countDigit) return AdapterResponse.Error("команда не распознана адаптером", "?")
            hex = hex.dropLast(1)
        }
        val b = hex.chunked(2).map { it.toInt(16) }
        if (awaitA1) {
            // Подтверждение данных до A1 — нормально (так и должно быть); любой другой кадр — блок замолкает.
            if (b[0] shr 4 == 0xB) {
                acksBeforeA1++
                return AdapterResponse.NoData
            }
            if (b[0] == 0xA1) {
                awaitA1 = false
                return AdapterResponse.NoData
            }
            if (patientWhileAwaitingA1) return AdapterResponse.NoData
            awaitA1 = false
            silent = true
        }
        if (silent && !(b.size == 7 && b[1] == 0xC0)) return AdapterResponse.NoData
        return when {
            b.size == 7 && b[1] == 0xC0 -> {
                silent = false
                opens++
                if (refuseOpens > 0) {
                    refuseOpens--
                    lines("%03X 00 D7 00 00 40 07 01".format(0x200 + address))
                } else {
                    rxSeq = 0
                    txSeq = 0
                    rxAssembly.clear()
                    lines("%03X 00 D0 00 03 40 07 01".format(0x200 + address))
                }
            }
            b[0] == 0xA0 -> lines("300 A1 0F 8A FF 4A FF")
            b[0] == 0xA3 -> lines("300 A1 0F 8A FF 4A FF")
            b[0] == 0xA8 -> AdapterResponse.NoData
            b[0] == 0xA1 && closeOnUnsolicitedA1 -> {
                silent = true
                lines("300 A8")
            }
            b[0] shr 4 == 0xB && replies == closeAfter -> {
                silent = true
                lines("300 A8")
            }
            b[0] shr 4 == 0x0 -> {
                assertEquals("номер промежуточного кадра тестера", rxSeq, b[0] and 0x0F)
                rxSeq = (rxSeq + 1) and 0x0F
                rxAssembly += b.drop(1)
                lines("300 B%X".format(rxSeq))
            }
            b[0] shr 4 == 0xB -> AdapterResponse.NoData // подтверждение тестера
            b[0] shr 4 == 0x1 -> {
                assertEquals("номер кадра тестера", rxSeq, b[0] and 0x0F)
                rxSeq = (rxSeq + 1) and 0x0F
                val full = (rxAssembly + b.drop(1)).toList()
                rxAssembly.clear()
                val req = full.drop(2)
                kwp += req
                val msg = answer(req)
                val payload = listOf(msg.size shr 8, msg.size and 0xFF) + msg
                val chunks = payload.chunked(7)
                val out = mutableListOf("300 B%X".format(rxSeq))
                if (repeatLast) lastFrame?.let { out.add(0, it) }
                repeatLast = false
                chunks.forEachIndexed { i, ch ->
                    val op = if (i == chunks.lastIndex) 0x1 else 0x2
                    val f = "300 " + (listOf((op shl 4) or txSeq) + ch).joinToString(" ") { "%02X".format(it) }
                    if (!(dropOnce && i == 1)) out += f
                    lastFrame = f
                    txSeq = (txSeq + 1) and 0x0F
                }
                dropOnce = false
                replies++
                if (replies == channelTestAfter) {
                    out += "300 A3"
                    awaitA1 = true
                }
                if (replies == hiddenChannelTestAfter) awaitA1 = true
                lines(*out.toTypedArray())
            }
            else -> AdapterResponse.NoData
        }
    }
}

class Tp20GroupReaderTest {
    private val log = ExchangeLog(clock = { 0L })

    /** DSG: группы 96/97 — поля типа 0x0D (мм). */
    private fun dsg(req: List<Int>): List<Int> = when (req) {
        listOf(0x21, 97) -> listOf(0x61, 97, 0x0D, 100, 150, 0x0D, 100, 192, 0x0D, 100, 127, 0x05, 10, 130)
        listOf(0x21, 96) -> listOf(0x61, 96, 0x0D, 100, 140, 0x0D, 100, 140, 0x0D, 100, 177, 0x05, 10, 130)
        else -> listOf(0x7F, req[0], 0x12)
    }

    @Test fun readsGroupsAcrossFramesAcksAndRestoresAdapter() = runTest {
        val ecu = FakeTp20Ecu(0x02, answer = ::dsg)
        val reads = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { s -> listOf(97, 96).associateWith { s.read(it) } }.getOrThrow()

        val g97 = reads.getValue(97) as GroupRead.Ok
        assertEquals(4, g97.fields.size)
        assertEquals("6.500 мм", g97.fields[1].display.replace(',', '.'))
        assertEquals("30.0 °C", g97.fields[3].display.replace(',', '.'))
        val (k1, _) = KwpGroups.clutchReserve(reads)
        assertEquals(1.5, k1!!, 1e-9) // 6.5 − 5.0 (в тесте поля типа 0x0D)

        // Рецепт ELM: переменная длина кадра, без своего FC, фильтр на ответ шлюза, цифра числа ответов.
        listOf("ATPBC001", "ATSPB", "ATCAF0", "ATCFC0", "ATCRA202", "ATSH740", "ATCRA300", "02C000100003011").forEach {
            assertTrue("отправлено $it", it in ecu.sent)
        }
        // Каждое сообщение блока подтверждено (данные блока: 3 кадра на группу, номера 0–2 и 3–5).
        assertTrue("B3" + "1" in ecu.sent)
        assertTrue("B6" + "1" in ecu.sent)
        // В блок ушли только чтения групп.
        assertEquals(listOf(listOf(0x21, 97), listOf(0x21, 96)), ecu.kwp)
        // Канал закрыт, адаптер возвращён к прежнему протоколу.
        assertTrue("A8" in ecu.sent)
        // Фильтр приёма снят через ATAR (VIECAR не знает «ATCRA» без аргумента), протокол — без автопоиска.
        assertTrue("ATAR" in ecu.sent)
        assertFalse("ATCRA" in ecu.sent)
        assertEquals("ATSP6", ecu.sent.last())
    }

    /** Реальные кадры DSG 24.10.2026: группа 115 — 26 байт, 4 кадра данных и A3 от блока посреди ответа. */
    @Test fun realLongGroup115WithEcuChannelTest() = runTest {
        val proto = object : AdapterProtocol {
            val sent = mutableListOf<String>()
            override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                sent += command
                return when {
                    command == "ATDPN" -> lines("A6")
                    command.startsWith("AT") -> lines("OK")
                    command.startsWith("02C0") -> lines("202 00 D0 00 03 60 07 01")
                    command.startsWith("A0") -> lines("300 A1 0F CA FF 54 FF")
                    command.startsWith("1000022173") -> lines(
                        "300 A3", "300 B1", "300 20 00 1A 61 73 66 01 77", "300 21 5E 01 80 66 01 8F 5E",
                        "300 22 02 CD 06 64 8E 06 64", "300 13 8E 9F A4 80 9F 68 8F",
                    )
                    else -> AdapterResponse.NoData
                }
            }
        }
        val r = Tp20GroupReader(proto, log, clock = { 0L }).session(0x02) { it.read(115) }.getOrThrow() as GroupRead.Ok
        assertEquals(8, r.fields.size)
        assertEquals("11.9 мм", r.fields[0].display.replace(',', '.'))
        assertEquals("0.0 Нм", r.fields[1].display.replace(',', '.'))
        assertEquals("14.20 В", r.fields[4].display.replace(',', '.'))
        assertTrue("B41" in proto.sent) // подтверждение последнего кадра (номер 3 → B4)
        assertTrue("1000022173F" in proto.sent) // ждём до 15 кадров, а не 4
    }

    @Test fun answersEcuChannelTestSoChannelStaysAlive() = runTest {
        val ecu = FakeTp20Ecu(0x02, channelTestAfter = 1, answer = ::dsg)
        val reads = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { s -> listOf(97, 96, 97).map { s.read(it) } }.getOrThrow()
        assertTrue(reads.all { it is GroupRead.Ok })
        assertEquals(1, ecu.opens) // без переоткрытия канала
        assertTrue("A10F8AFF32FF" in ecu.sent)
        assertEquals(1, ecu.acksBeforeA1) // сначала подтверждение данных, потом A1
    }

    /**
     * Журнал 26.10.2026 19:29:23: блок послал A3, пока адаптер не слушал, и замолчал; запрос остался без ответа.
     * Раньше — 12 × «A3 → NO DATA» и переоткрытие канала (~4 с без значений). Теперь: A1, повтор запроса, канал тот же.
     */
    @Test fun silentEcuAfterMissedChannelTestRecoversWithoutReopening() = runTest {
        val ecu = FakeTp20Ecu(0x02, hiddenChannelTestAfter = 1, patientWhileAwaitingA1 = true, answer = ::dsg)
        val reads = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { s -> listOf(97, 96, 97).map { s.read(it) } }.getOrThrow()
        assertTrue(reads.toString(), reads.all { it is GroupRead.Ok })
        assertEquals(1, ecu.opens)
        assertTrue(ecu.sent.any { it.startsWith("A10F8AFF32FF") })
        // Запрос группы 96 ушёл дважды: до A1 (без ответа) и после.
        assertEquals(2, ecu.sent.count { it.startsWith("1") && it.length >= 10 && it.substring(6, 10) == "2160" })
        assertTrue("без слепого прослушивания A3", ecu.sent.none { it.startsWith("A3") })
    }

    /** Блок замолчал насовсем (как DSG 24.10): канал заново, но после 4 попыток (~0,7 с), а не 12 (~2,2 с). */
    @Test fun deafEcuReopensAfterFewTriesNotTwelve() = runTest {
        val ecu = FakeTp20Ecu(0x02, hiddenChannelTestAfter = 1, answer = ::dsg)
        val reads = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { s -> listOf(97, 96, 97).map { s.read(it) } }.getOrThrow()
        assertTrue(reads.toString(), reads.all { it is GroupRead.Ok }) // группа 96 перечитана после переоткрытия
        assertEquals(2, ecu.opens)
        // Быстрый блок (T1 = 8A): после A1 и повтора — сразу переоткрытие, без слепого A3 (журнал 07.11.2026 23:38–23:40).
        assertEquals(0, ecu.sent.count { it.startsWith("A3") })
    }

    /** Журнал 07.11.2026 23:39:11: A8 блока в ответ на наше подтверждение — сразу короткое переоткрытие, без «блок молчит». */
    @Test fun ecuA8AfterAckReopensQuicklyWithoutProbing() = runTest {
        val ecu = FakeTp20Ecu(0x01, closeAfter = 1, answer = ::dsg)
        val reader = Tp20GroupReader(ecu, log, clock = { 0L })
        val reads = reader.session(0x01) { s -> listOf(97, 96, 97).map { s.read(it) } }.getOrThrow()
        assertTrue(reads.toString(), reads.all { it is GroupRead.Ok }) // первый ответ целый — не теряется
        assertEquals(2, ecu.opens)
        assertTrue(reader.trace.any { it.contains("блок закрыл канал (A8)") })
        assertFalse("без попыток достучаться", ecu.sent.any { it.startsWith("A1") })
        // Канал заново — без полной настройки адаптера (ATPBC001/ATSPB/ATCAF0 только один раз).
        assertEquals(1, ecu.sent.count { it == "ATPBC001" })
        assertEquals(1, ecu.sent.count { it == "ATSPB" })
        assertEquals(2, ecu.sent.count { it == "ATCRA201" })
        // Запросы: 97, 96, 97 — ни одного повтора.
        assertEquals(3, ecu.kwp.size)
    }

    /** A3 двигателя теряется в «глухих» окнах BLE: дольше 1,3 с без A1 — A1 упреждающе, после подтверждения данных. */
    @Test fun proactiveA1WhenEcuChannelTestNotSeen() = runTest {
        var t = 0L
        val ecu = FakeTp20Ecu(0x01, answer = ::dsg)
        val reader = Tp20GroupReader(ecu, log, clock = { t += 50; t })
        reader.session(0x01) { s -> repeat(12) { s.read(97) } }.getOrThrow()
        val a1 = ecu.sent.withIndex().filter { it.value == "A10F8AFF32FF1" }
        assertTrue(ecu.sent.toString(), a1.isNotEmpty())
        // Не чаще, чем раз в 1,3 с: на 12 групп (~3 с по этим часам) — несколько, а не после каждой.
        assertTrue(a1.size in 1..4)
        // Каждый — сразу после подтверждения последнего кадра, не посреди ответа.
        a1.forEach { assertTrue(ecu.sent[it.index - 1].startsWith("B")) }
        assertEquals(1, ecu.opens)
    }

    /** Блок закрывает канал сразу после упреждающего A1 — после трёх раз подряд A1 упреждающе больше не шлём. */
    @Test fun proactiveA1DisabledWhenEcuClosesAfterIt() = runTest {
        var t = 0L
        val ecu = FakeTp20Ecu(0x01, closeOnUnsolicitedA1 = true, answer = ::dsg)
        val reader = Tp20GroupReader(ecu, log, clock = { t += 50; t })
        reader.session(0x01) { s -> repeat(40) { s.read(97) } }.getOrThrow()
        assertEquals(3, ecu.sent.count { it == "A10F8AFF32FF1" })
        assertTrue(reader.trace.any { it.contains("упреждающего A1 — выключен") })
    }

    /** DSG (T1 = 1 с) упреждающий A1 не получает: у него A3 не терялись. */
    @Test fun noProactiveA1ForSlowEcu() = runTest {
        var t = 0L
        var ecuSeq = 0
        val proto = object : AdapterProtocol {
            val sent = mutableListOf<String>()
            override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                sent += command
                return when {
                    command == "ATDPN" -> lines("A6")
                    command.startsWith("AT") -> lines("OK")
                    command.startsWith("02C0") -> lines("202 00 D0 00 03 60 07 01")
                    command.startsWith("A0") -> lines("300 A1 0F CA FF 54 FF")
                    command.startsWith("1") && command.length >= 10 -> {
                        val seq = command.substring(1, 2).toInt(16)
                        lines("300 B%X".format((seq + 1) and 0xF), "300 1%X 00 04 61 61 05 0A".format(ecuSeq++ and 0xF))
                    }
                    else -> AdapterResponse.NoData
                }
            }
        }
        Tp20GroupReader(proto, log, clock = { t += 50; t }).session(0x02) { s -> repeat(12) { s.read(97) } }
        assertFalse(proto.sent.any { it.startsWith("A1") })
    }

    /** Журнал 07.11.2026: ATDPN → «B», возврат ATSPB — адаптер навсегда в TP2.0, приборы и UDS без данных. */
    @Test fun neverRestoresAdapterIntoTp20ProtocolB() = runTest {
        val ecu = FakeTp20Ecu(0x02, dpn = "B", answer = ::dsg)
        Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.read(97) }.getOrThrow()
        assertTrue(ecu.sent.toString(), "ATSP6" in ecu.sent)
        assertEquals(1, ecu.sent.count { it.startsWith("ATSPB") }) // только установка перед каналом, не возврат
        assertTrue(ecu.sent.indexOf("ATSP6") > ecu.sent.lastIndexOf("A8"))
    }

    /** Возврат адаптера: каждая команда один раз, если «OK» пришло сразу (08.11.2026: цикл с return@repeat слал всё дважды). */
    @Test fun restoreSendsEachCommandOnceWhenAcknowledged() = runTest {
        val ecu = FakeTp20Ecu(0x02, answer = ::dsg)
        Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.read(97) }.getOrThrow()
        val after = ecu.sent.subList(ecu.sent.lastIndexOf("A8"), ecu.sent.size)
        assertEquals(listOf("A8", "ATCAF1", "ATCFC1", "ATAT1", "ATST32", "ATAR", "ATSP6"), after)
    }

    @Test fun fastAckSendsLastAckWithoutWaiting() = runTest {
        val ecu = FakeTp20Ecu(0x02, answer = ::dsg)
        val reads = Tp20GroupReader(ecu, log, clock = { 0L }, fastAck = true).session(0x02) { s -> listOf(97, 96).map { s.read(it) } }.getOrThrow()
        assertTrue(reads.all { it is GroupRead.Ok })
        assertEquals(listOf("B31", "B61"), ecu.noWait)
    }

    /** Подтверждение без ожидания не дошло — блок повторил кадр; дальше подтверждения как раньше, данные целы. */
    @Test fun lostFastAckFallsBackToNormalAck() = runTest {
        val ecu = FakeTp20Ecu(0x02, loseNoWaitAcks = true, answer = ::dsg)
        val reader = Tp20GroupReader(ecu, log, clock = { 0L }, fastAck = true)
        val reads = reader.session(0x02) { s -> listOf(97, 96, 97).map { s.read(it) } }.getOrThrow()
        assertTrue(reads.all { it is GroupRead.Ok })
        assertEquals(listOf("B31"), ecu.noWait)
        assertTrue("B61" in ecu.sent && "B91" in ecu.sent)
        assertTrue(reader.trace.any { it.contains("быстрое подтверждение не дошло") })
    }

    /** Двигатель: T1 = 8A (100 мс) — точное число кадров, чтобы адаптер не ждал ATST перед подтверждением. */
    @Test fun fastEcuGetsExactFrameCount() = runTest {
        val ecu = FakeTp20Ecu(0x01) { req -> listOf(0x61, req[1]) + List(8) { listOf(0x01, 0xC8, 0x13) }.flatten() }
        Tp20GroupReader(ecu, log, clock = { 0L }).session(0x01) { s -> repeat(2) { s.read(115) } }.getOrThrow()
        // 26 байт ответа = подтверждение + 4 кадра → цифра 5; не F.
        assertTrue("10000221735" in ecu.sent)
        assertTrue("11000221735" in ecu.sent)
        assertFalse(ecu.sent.any { it.startsWith("1000022173") && it.endsWith("F") })
    }

    /** Журнал 18:17:06: A3 блока посреди ответа съел место последнего кадра, а тот пришёл в ответ на наш A1. */
    @Test fun missingLastFrameArrivesAfterA1() = runTest {
        val proto = object : AdapterProtocol {
            val sent = mutableListOf<String>()
            override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                sent += command
                return when {
                    command == "ATDPN" -> lines("A6")
                    command.startsWith("AT") -> lines("OK")
                    command.startsWith("01C0") -> lines("201 00 D0 00 03 40 07 01")
                    command.startsWith("A0") -> lines("300 A1 0F 8A FF 4A FF")
                    command.startsWith("1000022173") -> lines(
                        "300 B1", "300 20 00 1A 61 73 01 C8 91", "300 21 21 85 D3 12 FA C5 12", "300 A3", "300 22 FA 9E 1F A0 18 05 6B",
                    )
                    command == "A10F8AFF32FFF" -> lines("300 13 A0 1F 50 30 10 FF 05")
                    else -> AdapterResponse.NoData
                }
            }
        }
        val r = Tp20GroupReader(proto, log, clock = { 0L }).session(0x01) { it.read(115) }.getOrThrow() as GroupRead.Ok
        assertEquals(8, r.fields.size)
        assertTrue("B41" in proto.sent) // последний кадр подтверждён
        assertFalse(proto.sent.any { it.startsWith("A3") }) // без лишнего «слушания» и переоткрытия
    }

    /**
     * Журнал 08.11.2026 12:01:30: A3 блока посреди ответа, последний кадр ушёл в «глухое» окно и после A1 не повторился;
     * блок ждёт подтверждения. Раньше — 12 × «A3 → NO DATA» и переоткрытие (~2,4 с); теперь подтверждение вслепую.
     */
    @Test fun lastFrameLostAfterMidChannelTestIsAckedBlindly() = runTest {
        var acked = false
        val proto = object : AdapterProtocol {
            val sent = mutableListOf<String>()
            var opens = 0
            override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                sent += command
                return when {
                    command == "ATDPN" -> lines("A6")
                    command.startsWith("AT") -> lines("OK")
                    command.startsWith("01C0") -> { opens++; lines("201 00 D0 00 03 40 07 01") }
                    command.startsWith("A0") -> lines("300 A1 0F 8A FF 4A FF")
                    command.startsWith("1000022173") -> lines(
                        "300 B1", "300 20 00 1A 61 73 01 C8 91", "300 21 21 85 D3 12 FA C5 12", "300 A3", "300 22 FA 9E 1F A0 18 05 6B",
                    )
                    command == "B41" -> { acked = true; AdapterResponse.NoData }
                    command.startsWith("1100022173") && acked -> lines(
                        "300 B2", "300 24 00 1A 61 73 01 C8 91", "300 25 21 85 D3 12 FA C5 12", "300 26 FA 9E 1F A0 18 05 6B", "300 17 A0 1F 50 30 10 FF 05",
                    )
                    else -> AdapterResponse.NoData
                }
            }
        }
        val reader = Tp20GroupReader(proto, log, clock = { 0L })
        val reads = reader.session(0x01) { s -> listOf(s.read(115), s.read(115)) }.getOrThrow()
        assertTrue(reads[0].toString(), reads[0] is GroupRead.Failed) // одно чтение пропущено
        assertTrue(reads[1].toString(), reads[1] is GroupRead.Ok) // следующее — по тому же каналу
        assertEquals(1, proto.opens)
        assertTrue("B41" in proto.sent)
        // Сначала A1 (часто приносит недостающий кадр), потом подтверждение вслепую; без 12 «слушаний» A3.
        assertTrue(proto.sent.indexOf("A10F8AFF32FFF") < proto.sent.indexOf("B41"))
        assertFalse(proto.sent.any { it == "A3F" })
        assertTrue(reader.trace.any { it.contains("подтверждён вслепую") })
    }

    /** Журнал 18:56:38: BLE исказил заголовок кадра «24» — кадр пропал, остальные пришли. */
    @Test fun garbledFrameSkipsOneReadWithoutReopening() = runTest {
        var n = 0
        val proto = object : com.ccwatchdog.obd.elm.AdapterProtocol {
            val sent = mutableListOf<String>()
            override suspend fun initialize(onStep: (InitStep) -> Unit) = InitReport(emptyList(), true, null, null, true, null, true)
            override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse {
                sent += command
                return when {
                    command == "ATDPN" -> lines("A6")
                    command.startsWith("AT") -> lines("OK")
                    command.startsWith("01C0") -> lines("201 00 D0 00 03 40 07 01")
                    command.startsWith("A0") -> lines("300 A1 0F 8A FF 4A FF")
                    command.startsWith("1000022114") -> lines(
                        "300 B1", "&&LH 00 1A 61 14 22 4B 80", "300 21 22 4B 80 22 4B 80 22", "300 22 4B 80 25 00 00 25 00", "300 13 00 25 00 00 25 00 00",
                    )
                    command.startsWith("1100022114") -> { n++; lines("300 B2", "300 24 00 1A 61 14 22 4B 80", "300 25 22 4B 80 22 4B 80 22", "300 26 4B 80 25 00 00 25 00", "300 17 00 25 00 00 25 00 00") }
                    else -> AdapterResponse.NoData
                }
            }
        }
        val reads = Tp20GroupReader(proto, log, clock = { 0L }).session(0x01) { s -> listOf(s.read(20), s.read(20)) }.getOrThrow()
        assertTrue(reads[0] is GroupRead.Failed)
        assertTrue(reads[1] is GroupRead.Ok)
        assertEquals(1, n)
        assertEquals(1, proto.sent.count { it.startsWith("01C0") }) // канал не переоткрывался
        assertTrue("B41" in proto.sent) // пришедший последний кадр подтверждён
    }

    @Test fun retriesOpenOnTemporaryRefusal() = runTest {
        val ecu = FakeTp20Ecu(0x01, refuseOpens = 2) { listOf(0x61, 1, 0x01, 50, 80) }
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x01) { it.read(1) }.getOrThrow()
        assertTrue(r is GroupRead.Ok)
        assertEquals(3, ecu.opens)
    }

    /** Пропал кадр из середины ответа: это чтение пропускается, канал не переоткрывается (одна точка вместо ~5 с). */
    @Test fun lostMiddleFrameSkipsReadWithoutReopening() = runTest {
        val ecu = FakeTp20Ecu(0x02, dropOnce = true, answer = ::dsg)
        val reads = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { s -> listOf(97, 96).map { s.read(it) } }.getOrThrow()
        assertTrue(reads[0] is GroupRead.Failed)
        assertTrue(reads[1] is GroupRead.Ok)
        assertEquals(1, ecu.opens)
    }

    /** Ответы с машины 24.10.2026. */
    @Test fun parsesTextFieldsAndDsgRefusals() {
        // Двигатель, группа 81: VIN текстом (5F, длина 0x28) и обычные поля после него.
        val vin = "WVWZZZ3CZDE567893 VWZCZ00000000 <     >".map { it.code }
        val msg = (listOf(0x61, 81, 0x5F, vin.size) + vin + listOf(0x05, 0x0A, 0x9C)).toIntArray()
        val r = KwpGroups.parse(81, msg) as GroupRead.Ok
        assertEquals("WVWZZZ3CZDE567893 VWZCZ00000000 < >", r.fields[0].display)
        assertEquals("56.0 °C", r.fields[1].display.replace(',', '.'))
        // DSG 0AM на несуществующие группы 129+ отвечает «61 21 12».
        assertEquals(GroupRead.Negative(129, 0x12), KwpGroups.parse(129, intArrayOf(0x61, 0x21, 0x12)))
        // Пустое поле и градусы коленвала (откаты 020).
        assertEquals("—", GroupField(0x25, 0, 0).display)
        assertEquals("0.0 ° кв", GroupField(0x22, 0x4B, 0x80).display.replace(',', '.'))
    }

    @Test fun dq200TypesMatchSsp94Examples() {
        assertEquals(249.9, GroupField(0x5E, 0x15, 0xF7).number!!, 1e-9)
        assertEquals(0.0, GroupField(0x5E, 0x01, 0x80).number!!, 1e-9)
        assertEquals(25.8, GroupField(0x66, 0x02, 0x81).number!!, 1e-9)
        // G510: холодный замер 24.10.2026 при +8 °C и после часа на ХХ; отрицательные значения тоже бывают.
        assertEquals(9.4, GroupField(0x9F, 0x5E, 0x80).number!!, 1e-9)
        assertEquals(36.4, GroupField(0x9F, 0x6C, 0x81).number!!, 1e-9)
        assertEquals(-16.6, GroupField(0x9F, 0x5A, 0x7F).number!!, 1e-9)
    }

    @Test fun startsStandardSessionOnlyAfterRefusal() = runTest {
        var session = false
        val ecu = FakeTp20Ecu(0x01) { req ->
            when {
                req == listOf(0x10, 0x89) -> listOf(0x50, 0x89).also { session = true }
                !session -> listOf(0x7F, 0x21, 0x80)
                else -> listOf(0x61, 1, 0x01, 50, 80)
            }
        }
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x01) { it.read(1) }.getOrThrow() as GroupRead.Ok
        assertEquals("800 об/мин", r.fields[0].display)
        assertEquals(listOf(listOf(0x21, 1), listOf(0x10, 0x89), listOf(0x21, 1)), ecu.kwp)
    }

    @Test fun missingGroupDoesNotTriggerSession() = runTest {
        val ecu = FakeTp20Ecu(0x02, answer = ::dsg)
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.read(200) }.getOrThrow()
        assertEquals(GroupRead.Negative(200, 0x12), r)
        assertEquals(listOf(listOf(0x21, 200)), ecu.kwp)
    }

    @Test fun worksWithoutResponseCountDigit() = runTest {
        val ecu = FakeTp20Ecu(0x02, countDigit = false, answer = ::dsg)
        val r = Tp20GroupReader(ecu, log, clock = { 0L }).session(0x02) { it.read(97) }.getOrThrow()
        assertTrue(r is GroupRead.Ok)
    }

    @Test fun onlyReadRequestsAndOnlyEngineAndGearbox() {
        assertTrue(Tp20GroupReader.allowed(listOf(0x21, 0x61)))
        assertTrue(Tp20GroupReader.allowed(listOf(0x10, 0x89)))
        // Запись, адаптация, базовая установка, программирование, стирание ошибок — запрещены.
        listOf(listOf(0x2E, 0x01), listOf(0x3B, 0x01), listOf(0x31, 0x01), listOf(0x10, 0x85), listOf(0x14, 0xFF, 0xFF), listOf(0x21, 0), listOf(0x21))
            .forEach { assertFalse("$it", Tp20GroupReader.allowed(it)) }
        assertEquals(setOf(0x01, 0x02), Tp20GroupReader.ALLOWED_MODULES)
        // Блок не из согласованного списка — канал не открывается вовсе.
        val unknown = runCatching { kotlinx.coroutines.runBlocking { Tp20GroupReader(FakeTp20Ecu(0x99) { emptyList() }, log).session(0x99) { } } }
        assertTrue(unknown.exceptionOrNull() is IllegalArgumentException)
        // ABS (03): канал для опознания можно, группы — нельзя.
        val abs = runCatching { kotlinx.coroutines.runBlocking { Tp20GroupReader(FakeTp20Ecu(0x03) { emptyList() }, log).session(0x03) { it.read(1) } } }
        assertTrue(abs.exceptionOrNull() is IllegalStateException)
    }

    @Test fun dataFrameAndGroupList() {
        assertEquals("1300022161", Tp20GroupReader.dataFrame(3, listOf(0x21, 0x61)))
        assertEquals(listOf(1, 3, 20, 21, 22), KwpGroups.parseList("1, 3, 20-22, 0, 300, 3"))
    }
}
