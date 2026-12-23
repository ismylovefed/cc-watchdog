package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Чтение групп измерений (KWP 21 xx) по VW TP2.0 через ELM327 — «рецепт ELM»
 * (docs/research/can-vag-research-2026-10-23.md, §3):
 *  - `ATPB C0 01` + `ATSPB`: 11-бит ID, переменная длина кадра (без дополнения до 8 байт), 500 кбит/с;
 *  - `ATCAF0`, `ATCFC0`: без форматирования ISO-TP и без своего Flow Control;
 *  - `ATCRA` на ID ответа и цифра числа ожидаемых кадров в конце запроса — адаптер возвращает ответ сразу,
 *    не дожидаясь тайм-аута (тайминги TP2.0 ~100 мс).
 *
 * Разрешено владельцем 24.10.2026: только блоки 01 и 02, только чтение групп `21 xx`, без записи и адаптаций.
 * 27.10.2026: чтение ошибок — у всех блоков списка [VagModules.ALL]; 29.10.2026: стирание ошибок `14 FF 00` —
 * у всех, кроме подушек, только по кнопке с подтверждением ([DtcClearer]).
 * Кроме этого отправляется лишь `10 89` (стандартная диагностическая сессия) — один раз и только если блок
 * отказал. Любой другой KWP-запрос отклоняется до отправки ([allowed]).
 */
class Tp20GroupReader(
    private val proto: AdapterProtocol,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
    private val fastAck: Boolean = fastAckDefault,
) {

    class Disconnected : Exception("связь с адаптером потеряна")

    private var txSeq = 0
    private var rxSeq: Int? = null
    private var countDigit = true
    private var sessionTried = false
    private var lastTx = 0L

    /** Что произошло при открытии канала — для отчёта. */
    val trace = mutableListOf<String>()

    /**
     * Открывает канал, выполняет [block], всегда закрывает канал и возвращает адаптер в обычный режим.
     * Ошибка открытия — [Result.failure] с понятным текстом.
     */
    suspend fun <T> session(address: Int, block: suspend (Tp20GroupReader) -> T): Result<T> {
        // Канал — к любому блоку согласованного списка (опознание 1A 9B при сканировании, 22.10.2026);
        // группы — только 01/02, ошибки — все блоки списка (проверка в read/readDtcs).
        require(address in VagModules.ALL.map { it.address }) { "блок %02X не разрешён".format(address) }
        return openSession(address, block)
    }

    /** Ответы на опознание: 1A 9B, а если блок его не поддерживает — 22 F187 (номер детали) и 22 F197 (система). */
    class Ident(val kwp9b: IntArray?, val f187: IntArray? = null, val f197: IntArray? = null)

    /**
     * Опознание по любому адресу TP2.0 — поиск блоков (согласие владельца 17.11.2026: канал, 1A 9B, закрытие;
     * 18.11.2026 в TG: при отказе 1A 9B — чтение 22 F187/F197). Группы и ошибки по таким адресам не читаются
     * (проверки в [read]/[readDtcs]).
     */
    suspend fun identifyAt(address: Int): Result<Ident> {
        require(address in Tp20AddressProbe.RANGE) { "адрес %02X вне поиска".format(address) }
        return openSession(address) { s ->
            s.keepAlive()
            val kwp = s.request(IDENTIFY)
            // 22 F187/F197 — только если блок отказал в 1A 9B или промолчал; ответ без начала (потерян кадр) — тоже опознание.
            if (kwp != null && kwp.isNotEmpty() && kwp[0] != 0x7F) Ident(kwp) else Ident(kwp, s.request(READ_F187), s.request(READ_F197))
        }
    }

    /** Кодирование центральной электроники: номер детали (22 F187) и кодирование (22 0600) — ответы как пришли. */
    class CodingRead(val f187: IntArray?, val coding: IntArray?, val diagnosticNote: String? = null)

    /**
     * Чтение кодирования блока по TP2.0 (согласие владельца 18.11.2026 00:28: центральная электроника,
     * TP2.0 20 = 3AA937087R BCM PQ47 — копия, только чтение 22 0600). Запись (2E) здесь отсутствует.
     */
    suspend fun readCodingAt(address: Int): Result<CodingRead> {
        require(address in CODING_READ_TP20) { "чтение кодирования по адресу %02X не разрешено".format(address) }
        return openSession(address) { s ->
            s.keepAlive()
            CodingRead(s.request(READ_F187), s.request(READ_CODING))
        }
    }

    /** Идёт перебор DID ([probeDidsAt]): разрешены чтения 22 xxxx в его диапазоне. */
    private var didProbe: IntRange? = null
    /** Разрешена расширенная сессия `10 03` при повторном чтении DID после отказа (без права записи). */
    private var allowExtendedSession = false
    /** Разрешённые для записи команды в рамках [writeBcmDidAt] (10 03 и 2E <did>). */
    private var activeWriteDid: Int? = null

    /**
     * Чтение номера детали (22 F187) и одного DID блока (22 xxxx) у центральной электроники (TP2.0 20). Только чтение.
     * Если DID (например, подблок RLS 0612) отвечает 7F 22 xx, один раз пробует расширенную сессию `10 03` и повторяет
     * чтение; при повторном отказе на 0612 читает соседний LIN-подблок 0641 для диагностики.
     */
    suspend fun readBcmDidAt(address: Int, did: Int): Result<CodingRead> {
        require(address in CODING_READ_TP20) { "чтение DID по адресу %02X не разрешено".format(address) }
        require(did in READABLE_BCM_DIDS) { "DID %04X не в списке чтения".format(did) }
        return openSession(address) { s ->
            s.didProbe = did..did
            try {
                s.keepAlive()
                val f187 = s.request(READ_F187)
                val value = s.readBcmDidWithSessionRetry(did)
                val diag = if (did == 0x0612 && value?.firstOrNull() == 0x7F) s.probeWiperLinSubunit() else null
                CodingRead(f187, value, diag)
            } finally {
                s.didProbe = null
            }
        }
    }

    /**
     * Чтение DID [did]: при отказе `7F 22 xx` у подблока (кроме 0600) один раз переводит канал в `10 03`
     * (без Security Access) и повторяет `22 <did>`.
     */
    private suspend fun readBcmDidWithSessionRetry(did: Int): IntArray? {
        val cmd = listOf(0x22, did shr 8, did and 0xFF)
        val first = request(cmd)
        if (first == null || first.firstOrNull() != 0x7F || did == 0x0600) return first
        val nrc = first.getOrElse(2) { 0 }
        reopenIfNeeded("10 03")?.let {
            log.info("BCM 20: перед 10 03 для %04X канал не переоткрылся ($it)".format(did))
            return first
        }
        allowExtendedSession = true
        val ext = try {
            request(EXTENDED_SESSION)
        } finally {
            allowExtendedSession = false
        }
        val extHex = ext?.joinToString(" ") { "%02X".format(it) } ?: "нет ответа"
        log.info("BCM 20: отказ %04X (NRC %02X), сессия 10 03 → $extHex".format(did, nrc))
        if (ext?.firstOrNull() != 0x50) return first
        reopenIfNeeded("повтор %04X".format(did))?.let { return first }
        val retried = request(cmd)
        log.info("BCM 20: повтор %04X после 10 03 → %s".format(did, retried?.joinToString(" ") { "%02X".format(it) } ?: "нет ответа"))
        return retried ?: first
    }

    /** Диагностика при отказе RLS 0612: проверяет соседний LIN-подблок моторчика дворников (0641), только чтение. */
    private suspend fun probeWiperLinSubunit(): String? {
        val prev = didProbe
        didProbe = WIPER_SUBUNIT_DID..WIPER_SUBUNIT_DID
        return try {
            reopenIfNeeded("0641")?.let { return null }
            val r = request(listOf(0x22, WIPER_SUBUNIT_DID shr 8, WIPER_SUBUNIT_DID and 0xFF))
            val summary = when {
                r == null -> "нет ответа"
                r.size > 3 && r[0] == 0x62 -> r.drop(3).map { if (it in 0x20..0x7E) it.toChar() else ' ' }.joinToString("").trim()
                r.firstOrNull() == 0x7F -> "отказ %02X".format(r.getOrElse(2) { 0 })
                else -> r.joinToString(" ") { "%02X".format(it) }
            }
            log.info("BCM 20: соседний LIN-подблок 0641 → $summary")
            "LIN 0641: $summary"
        } finally {
            didProbe = prev
        }
    }

    sealed interface WriteOutcome {
        /** Записано и перечитано; [readBack] — байты после 62 <did>. */
        data class Done(val partNumber: String?, val written: List<Int>, val readBack: List<Int>?) : WriteOutcome
        /** До отправки 2E: номер детали не совпал, текущее значение изменилось, либо блок отказал в 10 03. */
        data class Refused(val reason: String) : WriteOutcome
        /** Блок ответил 7F 2E <nrc> на команду записи. */
        data class Negative(val nrc: Int) : WriteOutcome
        /** Связь оборвалась после отправки 2E — состояние блока неизвестно (UNKNOWN_AFTER_WRITE). */
        data class UnknownAfterWrite(val reason: String) : WriteOutcome
    }

    /**
     * Этап 6: запись DID в центральную электронику (TP2.0 20, [expectedPart]):
     *  1) проверка номера детали (22 F187),
     *  2) чтение текущего значения (22 <did>) и сверка с [expectedBefore],
     *  3) расширенная сессия (10 03) — при NRC 33 / отказе запись НЕ отправляется,
     *  4) одиночная запись (2E <did> <data>) без повторов,
     *  5) перечитывание (22 <did>).
     */
    suspend fun writeBcmDidAt(
        address: Int,
        did: Int,
        expectedPart: String,
        expectedBefore: List<Int>?,
        data: List<Int>,
    ): WriteOutcome {
        require(address in CODING_WRITE_TP20) { "запись по адресу %02X не разрешена".format(address) }
        require(did in WRITABLE_BCM_DIDS) { "запись DID %04X не разрешена".format(did) }
        require(data.isNotEmpty() && data.all { it in 0..0xFF }) { "некорректные байты для записи" }

        var writeSent = false
        var partNumber: String? = null
        val res = openSession(address) { s ->
            s.didProbe = did..did
            try {
                s.keepAlive()
                val f187 = s.request(READ_F187)
                partNumber = f187?.takeIf { it.size > 3 && it[0] == 0x62 }?.drop(3)
                    ?.map { if (it in 0x20..0x7E) it.toChar() else ' ' }?.joinToString("")?.trim()
                if (partNumber == null) {
                    return@openSession WriteOutcome.Refused("номер детали не прочитан (22 F187) — запись отменена")
                }
                if (partNumber != expectedPart) {
                    return@openSession WriteOutcome.Refused("номер детали $partNumber, а не $expectedPart — другой блок, запись отменена")
                }
                val beforeMsg = s.readBcmDidWithSessionRetry(did)
                    ?: return@openSession WriteOutcome.Refused("не удалось прочитать текущее значение %04X перед записью".format(did))
                if (beforeMsg.firstOrNull() == 0x7F) {
                    return@openSession WriteOutcome.Refused("чтение %04X: ".format(did) + UdsClient.nrcText(beforeMsg.getOrElse(2) { 0 }))
                }
                if (beforeMsg.size <= 3 || beforeMsg[0] != 0x62) {
                    return@openSession WriteOutcome.Refused("неожиданный ответ при чтении %04X".format(did))
                }
                val current = beforeMsg.drop(3)
                if (expectedBefore != null && current != expectedBefore) {
                    return@openSession WriteOutcome.Refused(
                        "значение в блоке изменилось (${current.joinToString(" ") { "%02X".format(it) }}) — перечитайте и повторите",
                    )
                }

                s.activeWriteDid = did
                s.reopenIfNeeded("10 03")?.let {
                    return@openSession WriteOutcome.Refused("канал не переоткрылся: $it")
                }
                val ext = s.request(EXTENDED_SESSION)
                    ?: return@openSession WriteOutcome.Refused("блок не ответил на расширенную сессию (10 03)")
                if (ext.firstOrNull() == 0x7F) {
                    return@openSession WriteOutcome.Refused("расширенная сессия (10 03): " + UdsClient.nrcText(ext.getOrElse(2) { 0 }))
                }
                if (ext.firstOrNull() != 0x50) {
                    return@openSession WriteOutcome.Refused("неожиданный ответ на 10 03: " + ext.joinToString(" ") { "%02X".format(it) })
                }

                val writeCmd = listOf(0x2E, did shr 8, did and 0xFF) + data
                writeSent = true
                val wr = s.request(writeCmd)
                    ?: return@openSession WriteOutcome.UnknownAfterWrite("нет ответа на 2E %04X — перечитайте блок".format(did))
                if (wr.firstOrNull() == 0x7F) {
                    return@openSession WriteOutcome.Negative(wr.getOrElse(2) { 0 })
                }
                if (wr.firstOrNull() != 0x6E) {
                    return@openSession WriteOutcome.UnknownAfterWrite("неожиданный ответ на 2E: " + wr.joinToString(" ") { "%02X".format(it) })
                }

                val afterMsg = s.request(listOf(0x22, did shr 8, did and 0xFF))
                val after = afterMsg?.takeIf { it.size > 3 && it[0] == 0x62 }?.drop(3)
                WriteOutcome.Done(partNumber, data, after)
            } finally {
                s.activeWriteDid = null
                s.didProbe = null
            }
        }
        return res.getOrElse { e ->
            if (writeSent) WriteOutcome.UnknownAfterWrite(e.message ?: "связь потеряна после отправки записи")
            else WriteOutcome.Refused(e.message ?: "канал не открылся")
        }
    }

    /**
     * Перебор DID сервисом 22 по TP2.0 — поиск кодирования подблока датчика дождя (согласие владельца 18.11.2026
     * 00:49 «Разрешаю»: только чтение, центральная электроника TP2.0 20). Положительные ответы — в [DidHit].
     */
    suspend fun probeDidsAt(address: Int, from: Int, to: Int, onProgress: (did: Int, hits: Int) -> Unit = { _, _ -> }): Result<Pair<List<DidHit>, Int>> {
        require(address in DID_PROBE_TP20) { "перебор DID по адресу %02X не разрешён".format(address) }
        require(from in 0..0xFFFF && to in from..0xFFFF) { "неверный диапазон" }
        return openSession(address) { s ->
            s.didProbe = from..to
            try {
                val hits = mutableListOf<DidHit>()
                var asked = 0
                var did = from
                while (did <= to && kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive != false) {
                    s.reopenIfNeeded("DID %04X".format(did))?.let { throw IllegalStateException("канал не открылся заново: $it") }
                    s.keepAlive()
                    val m = s.request(listOf(0x22, did shr 8, did and 0xFF))
                    if (m != null && m.size >= 3 && m[0] == 0x62 && m[1] == did shr 8 && m[2] == did and 0xFF) {
                        hits += DidHit(did, m.copyOfRange(3, m.size))
                        log.info("DID %04X: %s".format(did, m.drop(3).joinToString(" ") { "%02X".format(it) }))
                    }
                    asked++
                    if (asked % 8 == 0 || did == to) onProgress(did, hits.size)
                    did++
                }
                hits.toList() to asked
            } finally {
                s.didProbe = null
            }
        }
    }

    private suspend fun <T> openSession(address: Int, block: suspend (Tp20GroupReader) -> T): Result<T> {
        // Номер протокола без «A» (автопоиск): иначе первый OBD-запрос после возврата уходит в SEARCHING… на 1,5 с.
        // «B» — это наш же TP2.0 (адаптер остался в нём после прошлого сеанса или обрыва): возвращать в него нельзя —
        // OBD и UDS тогда получают только NO DATA (журналы 07.11.2026: 65 × ATSPB, приборы без данных после экрана
        // откатов, перебор DID щитка пустой). Машина — ISO 15765-4 CAN 11/500 = протокол 6.
        val saved = (proto.send("ATDPN", 2000, 1) as? AdapterResponse.Lines)?.lines?.firstOrNull()?.trim()?.removePrefix("A")
            ?.takeIf { it.matches(Regex("[0-9AC]")) } ?: OBD_PROTOCOL
        this.address = address
        var opened = false
        try {
            openWithRetry()?.let { return Result.failure(IllegalStateException(it)) }
            opened = true
            return Result.success(block(this))
        } catch (e: Disconnected) {
            return Result.failure(e)
        } finally {
            withContext(NonCancellable) {
                if (opened) runCatching { proto.send("A8", 2000, 0) }
                // ATAR снимает фильтр ATCRA (VIECAR не знает «ATCRA» без аргумента — проверено 24.10.2026:
                // фильтр оставался на 300, и опрос приборов получал NO DATA до переподключения).
                // Каждая команда возврата должна подтвердиться «OK»: после A8 адаптер может ещё печатать хвост шины
                // (журнал 26.10.2026: «300 A8 STOPPED ?» на ATCAF1), и команда теряется — тогда повтор.
                // Смена экрана отменяет сеанс посреди записи BLE: первые команды возврата могут упасть, пока стек
                // GATT занят (журнал 07.11.2026 23:40:53) — пауза и повтор, пока адаптер не ответит «OK».
                for (c in listOf("ATCAF1", "ATCFC1", "ATAT1", "ATST32", "ATAR", "ATSP$saved")) {
                    var ok = false
                    for (attempt in 0 until 4) {
                        val r = runCatching { proto.send(c, 2000, 1) }.getOrNull()
                        if (r is AdapterResponse.Disconnected) return@withContext
                        ok = (r as? AdapterResponse.Lines)?.lines?.any { it.contains("OK") } == true
                        if (ok) break
                        delay(150)
                    }
                    if (!ok) log.info("TP2.0: адаптер не подтвердил $c при возврате")
                }
            }
        }
    }

    private var address = 0
    /** CAN ID открытого канала: наш → блок и блок → нам (для возврата после [aside]). */
    private var chanTx = 0
    private var chanRx = 0

    /**
     * Чужой обмен внутри сеанса TP2.0 (смешанные экраны): заголовок/фильтр на [txId]/[rxId], [block] шлёт сырые кадры
     * ([RawCan]), затем заголовок и фильтр канала возвращаются, а следующий запрос начнётся с проверки канала A3.
     * Канал при этом открыт; блок может прислать свою проверку A3, пока мы «в стороне», — это разбирает [request]
     * (молчание → A1 → повтор). Держать [block] коротким (≤ 1 с).
     */
    suspend fun <T> aside(txId: Int, rxId: Int, block: suspend (AdapterProtocol) -> T): T {
        flushChannelTest()
        cmd("ATSH%03X".format(txId))
        cmd("ATCRA%03X".format(rxId))
        try {
            return block(proto)
        } finally {
            withContext(NonCancellable) {
                runCatching { cmd("ATSH%03X".format(chanTx)); cmd("ATCRA%03X".format(chanRx)) }
            }
            lastTx = 0L
        }
    }

    /** Последний ответ не собран (кадры потеряны) — перед следующим запросом канал открывается заново. */
    private var broken = false

    /**
     * Блок сам закрыл канал (A8 в любом ответе) — данные последнего ответа целы, но следующий запрос сразу идёт
     * через новое открытие, без попыток достучаться (журнал 07.11.2026 23:39:11, 23:40:02: A8 пришёл в ответ на
     * наше подтверждение и не замечался — ещё ~0,6 с «блок молчит» перед переоткрытием).
     */
    private var ecuClosed = false

    /** Когда мы последний раз отвечали A1 (на A3 блока или упреждающе). */
    private var lastA1At = 0L
    /** Упреждающий A1 разрешён (выключается, если блок трижды подряд закрыл канал сразу после него). */
    private var proactiveA1 = true
    /** После упреждающего A1 ещё не было успешного ответа. */
    private var afterProactive = false
    /** Сколько переоткрытий подряд случилось сразу после упреждающего A1. */
    private var proactiveHarm = 0

    /**
     * Открытие с повтором: ответ D7/D8 — «временно недоступно / нет ресурсов» (двигатель 24.10.2026 ответил D7).
     * Пауза даёт блоку завершить предыдущий диагностический обмен (опрос OBD до паузы приборов).
     * [quick] — переоткрытие внутри сеанса: адаптер уже в протоколе B, без форматирования и с переменной длиной
     * кадра, поэтому только ATST/ATSH/ATCRA (3 команды вместо 9, ~0,6 с). Не открылось — полная настройка.
     */
    private suspend fun openWithRetry(quick: Boolean = false): String? {
        var err = open(address, quick)
        if (err != null && quick && !err.startsWith(TEMPORARY)) {
            trace += "короткое переоткрытие не удалось — полная настройка адаптера"
            err = open(address)
        }
        // Канал дан (D0), но на параметры A0 блок промолчал (центральная электроника 18.11.2026 00:36:54 — со второго
        // раза ответила сразу): закрыть недооткрытый канал и открыть ещё раз.
        if (err != null && err.startsWith(NO_PARAMS)) {
            trace += "блок не ответил на параметры канала — закрываем и открываем заново"
            cmd("A8")
            delay(300)
            err = open(address)
        }
        var attempt = 0
        // Двигатель отвечает D7 ~5–7 с после остановки OBD-опроса (журнал 24.10.2026 18:02:58–18:03:05).
        while (err != null && err.startsWith(TEMPORARY) && attempt < 6) {
            attempt++
            trace += "повтор открытия через 1,5 с ($attempt/6)"
            delay(1500)
            err = open(address)
        }
        return err
    }

    /**
     * Сколько блок ждёт нашего подтверждения (T1 из его A1), мс. Двигатель: 8A = 100 мс, DSG: CA = 1000 мс.
     * Короткое T1 — «быстрый» блок: адаптеру нужно точное число кадров, иначе он ждёт ATST (100 мс) после
     * последнего кадра, подтверждение опаздывает, блок повторяет кадр и шлёт A3 (журнал 18:03:07).
     */
    private var ecuT1Ms = 1000
    private val fast get() = ecuT1Ms < 300
    /** Число кадров ответа (подтверждение + данные), выученное по прошлому ответу на тот же запрос. */
    private val expected = mutableMapOf<List<Int>, Int>()
    /** Блок прислал A3 — ответить A1 сразу после текущего подтверждения (подтверждение важнее по времени). */
    private var channelTestPending = false

    /** null — канал открыт; иначе причина. */
    private suspend fun open(address: Int, quick: Boolean = false): String? {
        txSeq = 0
        rxSeq = null
        sessionTried = false
        channelTestPending = false
        val setup = if (quick) {
            listOf("ATST32", "ATSH200", "ATCRA%03X".format(0x200 + address))
        } else {
            listOf("ATH1", "ATPBC001", "ATSPB", "ATCAF0", "ATCFC0", "ATAT0", "ATST32", "ATSH200", "ATCRA%03X".format(0x200 + address))
        }
        for (c in setup) {
            val r = cmd(c)
            if (r !is AdapterResponse.Lines) return "адаптер не принял $c (${Tp20Client.rawText(r)})".also { trace += it }
        }
        // Открытие канала: 7 байт, ровно столько уходит в шину благодаря переменной длине кадра.
        var resp = tx("%02XC00010000301".format(address), 1)
        if (Tp20Client.frames(resp).isEmpty()) resp = tx("%02XC00010000301".format(address), 1)
        trace += "открытие канала: " + Tp20Client.rawText(resp)
        val frame = Tp20Client.frames(resp).firstOrNull { it.size >= 2 && it[1] in 0xD0..0xDF }
            ?: return "блок не ответил на открытие канала (${Tp20Client.rawText(resp)})"
        val hex = frame.joinToString(" ") { "%02X".format(it) }
        if (frame[1] == 0xD7 || frame[1] == 0xD8) return "$TEMPORARY (%02X): $hex".format(frame[1])
        val (tx, rx) = Tp20Client.parseSetup(frame) ?: return "блок отказал в канале: $hex"
        trace += "канал: передача %03X, приём %03X".format(tx, rx)
        log.info("TP2.0 %02X (ELM PB): tx=%03X rx=%03X".format(address, tx, rx))
        chanTx = tx
        chanRx = rx
        for (c in listOf("ATSH%03X".format(tx), "ATCRA%03X".format(rx))) {
            val r = cmd(c)
            if (r !is AdapterResponse.Lines) return "адаптер не принял $c"
        }
        val params = tx("A0$PARAMS", 1)
        trace += "параметры канала: " + Tp20Client.rawText(params)
        val a1 = Tp20Client.frames(params).firstOrNull { it.firstOrNull() == 0xA1 }
            ?: return "$NO_PARAMS (${Tp20Client.rawText(params)})"
        a1.getOrNull(2)?.let { t1 ->
            val unitUs = intArrayOf(100, 1_000, 10_000, 100_000)[t1 shr 6]
            ecuT1Ms = (t1 and 0x3F) * unitUs / 1000
        }
        if (fast) {
            trace += "блок ждёт подтверждение $ecuT1Ms мс — точный счёт кадров"
            // Короче ожидание адаптера: ответы с точным числом кадров возвращаются сразу, а «пустое» ожидание после
            // нашего подтверждения (ответа на него нет) — 64 мс вместо 100 (запись 26.10.2026: ~1 обновление/с на 3 группы).
            cmd("ATST10")
        } else {
            cmd("ATST19")
        }
        // Канал свежий: таймеры проверки канала у блока начались заново; хвосты шины при настройке — не в счёт.
        lastA1At = clock()
        ecuClosed = false
        return null
    }

    /** Чтение одной группы; при отказе — один раз стандартная сессия 10 89 и повтор. */
    suspend fun read(group: Int): GroupRead {
        check(address in ALLOWED_MODULES) { "группы блока %02X не разрешены".format(address) }
        val r = readOnce(group)
        // Блок закрыл канал посреди ответа — перечитать сразу; закрыл после целого ответа — данные годятся.
        if (!broken && !(ecuClosed && r !is GroupRead.Ok)) return r
        // Примерно каждый 17-й ответ теряется (дампы 24.10.2026) — канал заново и та же группа ещё раз.
        trace += "группа $group: повтор после переоткрытия канала"
        return readOnce(group)
    }

    /** Перед запросом: блок закрыл канал или кадры потеряны — открыть заново. null — канал готов, иначе причина. */
    private suspend fun reopenIfNeeded(what: String): String? {
        if (!broken && !ecuClosed) return null
        noteReopenAfterProactive()
        if (ecuClosed) {
            trace += "перед $what: блок закрыл канал — открываем заново"
        } else {
            trace += "перед $what: канал открыт заново после потери кадров"
            proto.send("A8", 2000, 0).also { if (it is AdapterResponse.Disconnected) throw Disconnected() }
        }
        openWithRetry(quick = true)?.let { return it }
        broken = false
        return null
    }

    private suspend fun readOnce(group: Int): GroupRead {
        reopenIfNeeded("группой $group")?.let { return GroupRead.Failed(group, "канал не открылся заново: $it") }
        keepAlive()
        var r = parseOrIncomplete(group, request(listOf(0x21, group)))
        if (r is GroupRead.Negative && r.code != 0x12 && r.code != 0x31 && !sessionTried) {
            sessionTried = true
            val s = request(listOf(0x10, 0x89))
            trace += "сессия 10 89: " + (s?.joinToString(" ") { "%02X".format(it) } ?: "нет ответа")
            if (s != null && s.firstOrNull() == 0x50) r = parseOrIncomplete(group, request(listOf(0x21, group)))
        }
        return r
    }

    /**
     * Ошибки блока. Варианты запроса — по очереди, пока блок не ответит положительно (24.10.2026: двигатель на
     * 18 02 FF 00 ответил 7F 18 12 «неверный формат», DSG — 7F 18 11 «сервис не поддерживается»; другие варианты
     * разрешены владельцем 26.10.2026). Перед вторым кругом — стандартная сессия 10 89. Только чтение.
     */
    suspend fun readDtcs(): KwpDtcRead {
        check(address in DTC_MODULES) { "ошибки блока %02X не разрешены".format(address) }
        keepAlive()
        val tried = mutableListOf<String>()
        var last: KwpDtcRead = KwpDtcRead.Failed("нет ответа")
        for (round in 0..1) {
            if (round == 1) {
                if (sessionTried) break
                sessionTried = true
                val s = request(listOf(0x10, 0x89))
                if (s == null || s.firstOrNull() != 0x50) break
            }
            for (req in DTC_REQUESTS) {
                val msg = request(req)
                last = when {
                    broken -> return KwpDtcRead.Failed("ответ пришёл не целиком")
                    lostFrame -> KwpDtcRead.Failed("кадр потерян (помехи связи)")
                    else -> KwpDtcs.parse(msg)
                }
                tried += req.joinToString(" ") { "%02X".format(it) } + " → " + when (val l = last) {
                    is KwpDtcRead.Ok -> "кодов ${l.codes.size}"
                    is KwpDtcRead.Negative -> "отказ %02X".format(l.code)
                    is KwpDtcRead.Failed -> l.reason
                }
                if (last is KwpDtcRead.Ok) {
                    trace += "ошибки: " + tried.joinToString("; ")
                    return last
                }
            }
        }
        trace += "ошибки: " + tried.joinToString("; ")
        return last
    }

    /**
     * Стирание ошибок KWP 14 FF 00 (ClearDiagnosticInformation, группа FF00 — все ошибки; ISO 14230-3).
     * Согласие владельца 29.10.2026: все блоки списка, кроме подушек (15). Один запрос, без повторов; при отказе —
     * один раз стандартная сессия 10 89 и ещё запрос (как у чтения). Адаптации и кодирование не затрагиваются.
     */
    suspend fun clearDtcs(): DtcClearAnswer {
        check(address in CLEAR_MODULES) { "стирание ошибок блока %02X не разрешено".format(address) }
        keepAlive()
        var r = clearOnce()
        if (r is DtcClearAnswer.Negative && !sessionTried) {
            sessionTried = true
            val s = request(listOf(0x10, 0x89))
            trace += "сессия 10 89 перед повтором стирания: " + (s?.joinToString(" ") { "%02X".format(it) } ?: "нет ответа")
            if (s != null && s.firstOrNull() == 0x50) r = clearOnce()
        }
        trace += "стирание 14 FF 00: " + when (r) {
            DtcClearAnswer.Ok -> "подтверждено (54)"
            is DtcClearAnswer.Negative -> "отказ %02X".format(r.code)
            is DtcClearAnswer.NoAnswer -> r.reason
        }
        return r
    }

    private suspend fun clearOnce(): DtcClearAnswer {
        val msg = request(CLEAR_DTC)
        return when {
            broken -> DtcClearAnswer.NoAnswer("ответ пришёл не целиком")
            lostFrame -> DtcClearAnswer.NoAnswer("кадр ответа потерян (помехи связи)")
            msg == null || msg.isEmpty() -> DtcClearAnswer.NoAnswer("нет ответа")
            msg[0] == 0x54 -> DtcClearAnswer.Ok
            msg[0] == 0x7F && msg.size >= 3 -> DtcClearAnswer.Negative(msg[2])
            else -> DtcClearAnswer.NoAnswer("неожиданный ответ: " + msg.joinToString(" ") { "%02X".format(it) })
        }
    }

    /** Опознание блока KWP 1A 9B (номер детали, название) — как при сканировании блоков. */
    suspend fun identify(): String? {
        keepAlive()
        val msg = request(IDENTIFY) ?: return null
        return Tp20Client.kwpText(msg)
    }

    private fun parseOrIncomplete(group: Int, msg: IntArray?): GroupRead = when {
        broken -> GroupRead.Failed(group, "ответ пришёл не целиком")
        lostFrame -> GroupRead.Failed(group, "кадр потерян (помехи связи)")
        else -> KwpGroups.parse(group, msg)
    }

    /** Последний ответ пропущен из-за потерянного кадра; канал при этом в порядке. */
    private var lostFrame = false

    /** Проверка канала A3 → A1, если с прошлой передачи прошло больше 0,5 с (иначе шлюз закроет канал). */
    private suspend fun keepAlive() {
        if (clock() - lastTx > 500) tx("A3", 1)
    }

    /**
     * Один KWP-запрос и сборка ответа с подтверждениями.
     * Ждём до [BURST] кадров: адаптер вернёт ответ раньше — через ATST (~100 мс) после последнего кадра.
     * Точное число заранее неизвестно (группа 115 DSG — 4 кадра данных, ещё бывает A3 от блока), а недобор
     * теряет кадры: пока адаптер не слушает, шина не буферизуется (журнал 24.10.2026). Блок ждёт
     * подтверждение до 1 с (T1 = CA в его A1), так что лишние 100 мс безопасны.
     */
    private fun isProbeRead(kwp: List<Int>): Boolean {
        val r = didProbe ?: return false
        return kwp.size == 3 && kwp[0] == 0x22 && ((kwp[1] shl 8) or kwp[2]) in r
    }

    private fun isExtendedSession(kwp: List<Int>): Boolean =
        allowExtendedSession && kwp == EXTENDED_SESSION

    private fun isCodingWrite(kwp: List<Int>): Boolean {
        val did = activeWriteDid ?: return false
        return kwp == EXTENDED_SESSION ||
            (kwp.size > 3 && kwp[0] == 0x2E && ((kwp[1] shl 8) or kwp[2]) == did)
    }

    private suspend fun request(kwp: List<Int>): IntArray? {
        check(allowed(kwp) || isProbeRead(kwp) || isExtendedSession(kwp) || isCodingWrite(kwp)) { "запрос не разрешён: $kwp" }
        lostFrame = false
        val stream = listOf((kwp.size shr 8) and 0xFF, kwp.size and 0xFF) + kwp
        val chunks = stream.chunked(7)
        for (i in 0 until chunks.size - 1) {
            val frame = "0%X".format(txSeq and 0x0F) + chunks[i].joinToString("") { "%02X".format(it) }
            val ackSeq = (txSeq + 1) and 0x0F
            txSeq = ackSeq
            var r = tx(frame, 1)
            var acked = false
            for (wait in 0 until 4) {
                val fs = Tp20Client.frames(r)
                if (fs.any { it.size == 1 && it[0] == 0xA8 }) {
                    ecuClosed = true
                    return null
                }
                if (fs.any { it.size == 1 && it[0] == (0xB0 or ackSeq) }) {
                    acked = true
                    break
                }
                if (fs.any { it.size == 1 && (it[0] shr 4) == 0x9 } || channelTestPending) {
                    flushChannelTest()
                    r = tx("A3", 1)
                    continue
                }
                break
            }
            if (!acked) {
                broken = true
                trace += "нет подтверждения части кадра ${i + 1}/${chunks.size}"
                return null
            }
        }
        val frame = "1%X".format(txSeq and 0x0F) + chunks.last().joinToString("") { "%02X".format(it) }
        txSeq = (txSeq + 1) and 0x0F
        // Быстрый блок: группа двигателя — 26 байт = подтверждение + 4 кадра; дальше — выученное число.
        // Длина ответа на чтение ошибок заранее неизвестна — ждём с запасом.
        val first = when {
            !fast || kwp in DTC_REQUESTS || kwp == IDENTIFY || kwp == READ_F187 || kwp == READ_F197 || kwp == READ_CODING || isProbeRead(kwp) || isExtendedSession(kwp) || isCodingWrite(kwp) -> BURST
            else -> expected[kwp] ?: if (kwp[0] == 0x21) 5 else 2
        }
        var resp = tx(frame, first)
        val data = mutableListOf<Int>()
        // Блок молчит на запрос — сколько раз уже пробовали его разбудить.
        var silentTries = 0
        // A3 блока посреди ответа уже отвечен A1 (а недостающий кадр в ответе на A1 не пришёл).
        var answeredMidTest = false
        repeat(12) {
            var needAck: Int? = null
            var last = false
            for (f in Tp20Client.frames(resp)) {
                if (f.isEmpty()) continue
                val op = f[0] shr 4
                val seq = f[0] and 0x0F
                when {
                    f[0] == 0xA8 -> { ecuClosed = true; return null }
                    op in 0x0..0x3 -> {
                        val exp = rxSeq
                        if (exp != null && seq != exp) {
                            // Номер «впереди» ожидаемого — кадр пропал (помехи BLE, журнал 24.10.2026 18:56:38).
                            // Блок повторяет только последний кадр, восстановить ответ нельзя: подтверждаем, ответ
                            // пропускаем, канал остаётся живым (иначе блок закроет его через ~2,5 с).
                            if ((seq - exp) and 0x0F in 1..7 && (op == 0x0 || op == 0x1)) {
                                rxSeq = (seq + 1) and 0x0F
                                tx("B%X".format(rxSeq), 1)
                                flushChannelTest()
                                trace += "кадр ответа на ${kwp.joinToString(" ") { "%02X".format(it) }} потерян (помехи связи) — пропущен"
                                lostFrame = true
                                return null
                            }
                            // Повтор уже принятого кадра (наше подтверждение опоздало) — пропускаем.
                            if (lastAckNoWait) disableNoWaitAck()
                            continue
                        }
                        rxSeq = (seq + 1) and 0x0F
                        data += f.drop(1)
                        if (op == 0x0 || op == 0x1) needAck = rxSeq
                        if (op == 0x1 || op == 0x3) last = true
                    }
                }
            }
            if (last) {
                needAck?.let { tx("B%X".format(it), 1, noWait = noWaitAck) }
                flushChannelTest()
                afterProactive = false
                proactiveChannelAnswer()
                val msg = Tp20Client.assemble(data)
                // Подтверждение блока + кадры данных (по 7 байт, с 2 байтами длины).
                expected[kwp] = (1 + (data.size + 6) / 7).coerceIn(1, BURST)
                // 7F xx 78 — «ответ готовится»: ждём настоящий.
                if (msg != null && msg.size >= 3 && msg[0] == 0x7F && msg[2] == 0x78) {
                    data.clear()
                    resp = tx("A3", BURST)
                    return@repeat
                }
                return msg
            }
            // Подтверждение середины сообщения, ответ A1 на A3 блока или «послушать ещё» (A3 → A1).
            // Ответ на любую из этих команд — тоже часть сообщения: недостающий кадр приходит именно в нём
            // (журнал 24.10.2026 18:17:06: «1F …» пришёл в ответ на наш A1 и раньше отбрасывался).
            resp = when {
                needAck != null -> tx("B%X".format(needAck), BURST)
                channelTestPending -> {
                    channelTestPending = false
                    answeredMidTest = true
                    log.info("TP2.0: проверка канала от блока (A3) → A1, ответ не собран — слушаем")
                    tx("A1$PARAMS", BURST)
                }
                // A3 блока занял место последнего кадра в счёте адаптера, кадр ушёл в «глухое» окно и в ответе на A1
                // не повторился (журналы 07.11.2026 23:39:19, 23:39:30, 08.11.2026 12:01:30 — 3 из ~20 случаев).
                // Блок жив (на A3 отвечает A1), но ждёт подтверждения этого кадра, а 12 × «A3 → NO DATA» кончались
                // переоткрытием (~2,4 с). Не хватает ровно одного кадра — подтверждаем его вслепую: чтение пропущено
                // (~0,3 с), канал жив. Кадр подтверждения тот же, что и всегда.
                fast && answeredMidTest && oneFrameMissing(data) -> {
                    val seq = rxSeq ?: 0
                    val ack = (seq + 1) and 0x0F
                    log.info("TP2.0: последний кадр не пришёл и после A1 — подтверждаем его вслепую (B%X)".format(ack))
                    trace += "ответ на ${kwp.joinToString(" ") { "%02X".format(it) }}: последний кадр потерян — подтверждён вслепую"
                    tx("B%X".format(ack), 1)
                    rxSeq = ack
                    flushChannelTest()
                    lostFrame = true
                    return null
                }
                data.isEmpty() -> {
                    // Блок не ответил вовсе. Чаще всего он сам послал A3, пока адаптер не слушал шину, и теперь
                    // молчит, пока не получит A1 (журнал 26.10.2026 19:29:23: 12 × «A3 → NO DATA», затем переоткрытие —
                    // пауза ~4 с в приборах; CSV 27.10.2026: такие паузы каждые 10–20 с). Отвечаем A1 сразу, потом
                    // один раз повторяем запрос; только после этого — канал заново.
                    silentTries++
                    when {
                        silentTries == 1 -> {
                            log.info("TP2.0: блок молчит — A1 на случай пропущенной проверки канала")
                            trace += "запрос ${kwp.joinToString(" ") { "%02X".format(it) }}: блок молчит — A1, повтор"
                            tx("A1$PARAMS", BURST)
                        }
                        // Повтор того же кадра с тем же номером: блок его не принимал, значит ждёт именно этот номер.
                        silentTries == 2 -> tx(frame, first)
                        // Двигатель, замолчав, к этому моменту канал уже закрыл (журнал 07.11.2026 23:38–23:40: 5 из 5) —
                        // слепое A3 у быстрого блока только задерживает переоткрытие.
                        silentTries == 3 && !fast -> tx("A3", BURST)
                        else -> {
                            broken = true
                            trace += "ответ на ${kwp.joinToString(" ") { "%02X".format(it) }} не пришёл: блок молчит"
                            return null
                        }
                    }
                }
                else -> tx("A3", BURST)
            }
        }
        broken = true
        trace += "ответ на ${kwp.joinToString(" ") { "%02X".format(it) }} не собран: принято ${data.size} байт"
        return null
    }

    /**
     * Последнее подтверждение ответа — без ожидания ATST ([com.ccwatchdog.data.Behavior.fastAck], выкл. по умолчанию): ответа на него
     * из шины нет, а ожидание — около половины цикла группы (журнал 26.10.2026 19:29: 175 мс из ~330).
     * Если после такого подтверждения блок повторил кадр (подтверждение не дошло) — до конца сеанса как раньше.
     */
    private var noWaitAck = fastAck
    private var lastAckNoWait = false

    private fun disableNoWaitAck() {
        if (!noWaitAck) return
        noWaitAck = false
        trace += "быстрое подтверждение не дошло (блок повторил кадр) — выключено до конца сеанса"
        log.info("TP2.0: быстрое подтверждение не дошло — выключено до конца сеанса")
    }

    /** Кадр в шину; с цифрой числа ответов, если адаптер её понимает. [noWait] — не ждать ответа из шины. */
    private suspend fun tx(hex: String, expect: Int, noWait: Boolean = false): AdapterResponse {
        if (!hex.startsWith("B") && !hex.startsWith("A1")) flushChannelTest()
        lastTx = clock()
        if (hex.startsWith("B")) lastAckNoWait = noWait
        var r: AdapterResponse? = null
        if (countDigit) {
            val first = cmd(hex + "%X".format(expect.coerceIn(1, 15)), noWait)
            if (first !is AdapterResponse.Error || !first.message.contains("не распознана")) {
                r = first
            } else {
                countDigit = false
                trace += "адаптер не принимает цифру числа ответов — без неё"
            }
        }
        val resp = r ?: cmd(hex, noWait)
        noteServiceFrames(resp)
        return resp
    }

    /** Сообщение TP2.0 начинается с 2 байт длины; недостаёт не больше 7 байт — значит, ровно одного кадра. */
    private fun oneFrameMissing(data: List<Int>): Boolean {
        if (data.size < 2) return false
        val missing = 2 + ((data[0] shl 8) or data[1]) - data.size
        return missing in 1..7
    }

    /** A3 блока — ответить A1; A8 блока — канал закрыт, следующий запрос через новое открытие. */
    private fun noteServiceFrames(resp: AdapterResponse) {
        val frames = Tp20Client.frames(resp)
        if (frames.any { it.size == 1 && it[0] == 0xA3 }) channelTestPending = true
        if (!ecuClosed && frames.any { it.size == 1 && it[0] == 0xA8 }) {
            ecuClosed = true
            trace += "блок закрыл канал (A8)"
            log.info("TP2.0: блок закрыл канал (A8) — откроем заново")
        }
    }

    /**
     * Упреждающий ответ на проверку канала. Двигатель шлёт A3 примерно раз в 1,1 с, а цикл группы ~0,32 с, и почти
     * половина цикла — «глухие» окна BLE (адаптер между командами не слушает шину). 1,1 с ≈ 3,5 цикла, поэтому A3
     * попадает то в одну, то в другую половину цикла и может теряться много раз подряд; через ~6 с без A1 блок
     * закрывает канал (журнал 07.11.2026 23:38:46–23:38:53: семь секунд без видимого A3, затем тишина и переоткрытие).
     * Если A3 не видно дольше [PROACTIVE_A1_MS] — шлём тот же A1, что и в ответ на A3 (кадр уже используется).
     * Только быстрый блок (двигатель); DSG с T1 = 1 с так не терял. Если блок трижды подряд закрывает канал сразу
     * после такого A1 — выключаем до конца сеанса.
     */
    private suspend fun proactiveChannelAnswer() {
        if (!fast || !proactiveA1 || ecuClosed) return
        val since = clock() - lastA1At
        if (since < PROACTIVE_A1_MS) return
        log.info("TP2.0: A3 блока не видно $since мс — A1 упреждающе")
        afterProactive = true
        tx("A1$PARAMS", 1)
        flushChannelTest()
    }

    /** Переоткрытие канала: если сразу после упреждающего A1 — считаем подряд; три раза — упреждающий A1 выключаем. */
    private fun noteReopenAfterProactive() {
        if (!afterProactive) {
            proactiveHarm = 0
            return
        }
        afterProactive = false
        proactiveHarm++
        if (proactiveHarm >= 3 && proactiveA1) {
            proactiveA1 = false
            trace += "блок трижды закрыл канал сразу после упреждающего A1 — выключен до конца сеанса"
            log.info("TP2.0: упреждающий A1 выключен (блок закрывал канал сразу после него)")
        }
    }

    /**
     * Блок сам проверяет канал: шлёт `A3` и ждёт `A1` с параметрами тестера. Без ответа он перестаёт отвечать
     * и закрывает канал — это и были потери «каждого ~17-го ответа» (журнал 24.10.2026 17:25:50, DSG).
     * Отвечаем после подтверждения данных, а не до него (журнал 18:03:07: A1 первым — подтверждение опоздало).
     * Служебный кадр транспорта TP2.0, не KWP-запрос.
     */
    private suspend fun flushChannelTest() {
        if (!channelTestPending) return
        channelTestPending = false
        log.info("TP2.0: проверка канала от блока (A3) → A1")
        lastTx = clock()
        noteServiceFrames(cmd("A1" + PARAMS))
    }

    private suspend fun cmd(c: String, noWait: Boolean = false): AdapterResponse {
        if (c.startsWith("A1")) lastA1At = clock()
        val r = if (noWait) proto.sendNoWait(c, 3000) else proto.send(c, 3000, 0)
        if (r is AdapterResponse.Disconnected) throw Disconnected()
        return r
    }

    companion object {
        /** Настройка «Быстрое подтверждение TP2.0» — ставит WatchdogApp из [com.ccwatchdog.data.BehaviorStore]. */
        @Volatile var fastAckDefault = false

        /** Двигатель шлёт A3 примерно раз в 1,1 с (журнал 07.11.2026 23:38:42–46); дольше без A1 — значит, A3 пропущен. */
        const val PROACTIVE_A1_MS = 1300L

        /** Протокол машины для возврата адаптера: ISO 15765-4 CAN 11/500 (подтверждено 22.10.2026, «A6»). */
        const val OBD_PROTOCOL = "6"

        /** Максимум кадров в одном ответе адаптера (одна шестнадцатеричная цифра). */
        private const val BURST = 15
        /** Параметры канала тестера: блок 15 кадров, T1 100 мс, T3 5 мс (для A0 и ответа A1). */
        private const val PARAMS = "0F8AFF32FF"
        private const val TEMPORARY = "блок временно не принимает канал"
        private const val NO_PARAMS = "параметры канала не подтверждены"

        /** Двигатель и коробка — согласие владельца 24.10.2026. */
        val ALLOWED_MODULES = setOf(0x01, 0x02)

        /** Чтение ошибок — все блоки списка, согласие владельца 27.10.2026 (только чтение, стирания нет). */
        val DTC_MODULES: Set<Int> get() = VagModules.ALL.mapTo(HashSet()) { it.address }

        /** Чтение ошибок KWP 18 02 FF 00 (все коды, любой статус) — разрешено владельцем 24.10.2026, без стирания (14). */
        val READ_DTC = listOf(0x18, 0x02, 0xFF, 0x00)

        /** Варианты чтения ошибок по порядку: 18 по статусу «все», 13 (все коды), 17 (статус всех групп). Разрешены 26.10.2026. */
        val DTC_REQUESTS = listOf(READ_DTC, listOf(0x18, 0x00, 0xFF, 0x00), listOf(0x13), listOf(0x17, 0xFF, 0x00))

        /** Опознание блока: KWP 1A 9B (чтение идентификации). */
        val IDENTIFY = listOf(0x1A, 0x9B)

        /** Опознание блоков, не знающих 1A 9B (поиск 17.11.2026: 1F, 20, 28, 33 — «7F 1A 11»), согласие 18.11.2026. */
        val READ_F187 = listOf(0x22, 0xF1, 0x87)
        val READ_F197 = listOf(0x22, 0xF1, 0x97)

        /** Кодирование (VW Coding Value, DID 0600) — только чтение; по TP2.0 — только у [CODING_READ_TP20]. */
        val READ_CODING = listOf(0x22, 0x06, 0x00)

        /** Центральная электроника этой машины: TP2.0 20 (поиск 18.11.2026 00:26, 3AA937087R BCM PQ47 H++). */
        const val BCM_TP20 = 0x20
        val CODING_READ_TP20 = setOf(BCM_TP20)

        /** Перебор DID (только 22, только чтение) — центральная электроника, согласие 18.11.2026. */
        val DID_PROBE_TP20 = setOf(BCM_TP20)

        /** DID центральной электроники для чтения по одному: основное кодирование и подблок RLS (0612). */
        val READABLE_BCM_DIDS = setOf(0x0600, 0x0612)
        private const val WIPER_SUBUNIT_DID = 0x0641

        /** Разрешённая запись по TP2.0 (этап 6): только BCM 20 и только проверенные DID (0600, 0612). */
        val CODING_WRITE_TP20 = setOf(BCM_TP20)
        val WRITABLE_BCM_DIDS = setOf(0x0600, 0x0612)
        val EXTENDED_SESSION = listOf(0x10, 0x03)

        /** Стирание всех ошибок: KWP 14 FF 00 — только из [clearDtcs] (блоки [CLEAR_MODULES]). */
        val CLEAR_DTC = listOf(0x14, 0xFF, 0x00)

        /** Стирание ошибок — согласие владельца 29.10.2026: все блоки списка, кроме [DtcClearer.EXCLUDED] (подушки). */
        val CLEAR_MODULES: Set<Int> get() = DTC_MODULES - DtcClearer.EXCLUDED

        /** Группы, ошибки (чтение и стирание всех), опознание (1A 9B, 22 F187/F197) и стандартная сессия. Запись, адаптации — нет. */
        fun allowed(kwp: List<Int>) =
            (kwp.size == 2 && kwp[0] == 0x21 && kwp[1] in 1..255) || kwp == listOf(0x10, 0x89) || kwp in DTC_REQUESTS || kwp == IDENTIFY ||
                kwp == READ_F187 || kwp == READ_F197 || kwp == READ_CODING || kwp == CLEAR_DTC

        /** Последний кадр сообщения (ждёт подтверждения): `1s LL LL KWP…`. */
        fun dataFrame(seq: Int, kwp: List<Int>) =
            "1%X".format(seq and 0x0F) + "%04X".format(kwp.size) + kwp.joinToString("") { "%02X".format(it) }
    }
}
