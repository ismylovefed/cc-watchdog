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
     * Открытие с повтором: ответ D7/D8 — «временно недоступно / нет ресурсов» (двигатель 24.10.2026 ответил D7).
     * Пауза даёт блоку завершить предыдущий диагностический обмен (опрос OBD до паузы приборов).
     */
    private suspend fun openWithRetry(): String? {
        var err = open(address)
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
    private suspend fun open(address: Int): String? {
        txSeq = 0
        rxSeq = null
        sessionTried = false
        channelTestPending = false
        val setup = listOf("ATH1", "ATPBC001", "ATSPB", "ATCAF0", "ATCFC0", "ATAT0", "ATST19", "ATSH200", "ATCRA%03X".format(0x200 + address))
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
            ?: return "параметры канала не подтверждены (${Tp20Client.rawText(params)})"
        a1.getOrNull(2)?.let { t1 ->
            val unitUs = intArrayOf(100, 1_000, 10_000, 100_000)[t1 shr 6]
            ecuT1Ms = (t1 and 0x3F) * unitUs / 1000
        }
        if (fast) {
            trace += "блок ждёт подтверждение $ecuT1Ms мс — точный счёт кадров"
            // Короче ожидание адаптера: ответы с точным числом кадров возвращаются сразу, а «пустое» ожидание после
            // нашего подтверждения (ответа на него нет) — 64 мс вместо 100 (запись 26.10.2026: ~1 обновление/с на 3 группы).
            cmd("ATST10")
        }
        return null
    }

    /** Чтение одной группы; при отказе — один раз стандартная сессия 10 89 и повтор. */
    suspend fun read(group: Int): GroupRead {
        check(address in ALLOWED_MODULES) { "группы блока %02X не разрешены".format(address) }
        val r = readOnce(group)
        if (!broken) return r
        // Примерно каждый 17-й ответ теряется (дампы 24.10.2026) — канал заново и та же группа ещё раз.
        trace += "группа $group: повтор после переоткрытия канала"
        return readOnce(group)
    }

    private suspend fun readOnce(group: Int): GroupRead {
        if (broken) {
            trace += "перед группой $group: канал открыт заново после потери кадров"
            proto.send("A8", 2000, 0).also { if (it is AdapterResponse.Disconnected) throw Disconnected() }
            openWithRetry()?.let { return GroupRead.Failed(group, "канал не открылся заново: $it") }
            broken = false
        }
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
    private suspend fun request(kwp: List<Int>): IntArray? {
        check(allowed(kwp)) { "запрос не разрешён: $kwp" }
        lostFrame = false
        val frame = dataFrame(txSeq, kwp)
        txSeq = (txSeq + 1) and 0x0F
        // Быстрый блок: группа двигателя — 26 байт = подтверждение + 4 кадра; дальше — выученное число.
        // Длина ответа на чтение ошибок заранее неизвестна — ждём с запасом.
        val first = when {
            !fast || kwp in DTC_REQUESTS || kwp == IDENTIFY -> BURST
            else -> expected[kwp] ?: if (kwp[0] == 0x21) 5 else 2
        }
        var resp = tx(frame, first)
        val data = mutableListOf<Int>()
        // Блок молчит на запрос — сколько раз уже пробовали его разбудить.
        var silentTries = 0
        repeat(12) {
            var needAck: Int? = null
            var last = false
            for (f in Tp20Client.frames(resp)) {
                if (f.isEmpty()) continue
                val op = f[0] shr 4
                val seq = f[0] and 0x0F
                when {
                    f[0] == 0xA8 -> { trace += "блок закрыл канал"; return null }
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
                    log.info("TP2.0: проверка канала от блока (A3) → A1, ответ не собран — слушаем")
                    tx("A1$PARAMS", BURST)
                }
                data.isEmpty() -> {
                    // Блок не ответил вовсе. Чаще всего он сам послал A3, пока адаптер не слушал шину, и теперь
                    // молчит, пока не получит A1 (журнал 26.10.2026 19:29:23: 12 × «A3 → NO DATA», затем переоткрытие —
                    // пауза ~4 с в приборах; CSV 27.10.2026: такие паузы каждые 10–20 с). Отвечаем A1 сразу, потом
                    // один раз повторяем запрос; только после этого — канал заново.
                    silentTries++
                    when (silentTries) {
                        1 -> {
                            log.info("TP2.0: блок молчит — A1 на случай пропущенной проверки канала")
                            trace += "запрос ${kwp.joinToString(" ") { "%02X".format(it) }}: блок молчит — A1, повтор"
                            tx("A1$PARAMS", BURST)
                        }
                        // Повтор того же кадра с тем же номером: блок его не принимал, значит ждёт именно этот номер.
                        2 -> tx(frame, first)
                        3 -> tx("A3", BURST)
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
        if (Tp20Client.frames(resp).any { it.size == 1 && it[0] == 0xA3 }) channelTestPending = true
        return resp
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
        cmd("A1" + PARAMS)
    }

    private suspend fun cmd(c: String, noWait: Boolean = false): AdapterResponse {
        val r = if (noWait) proto.sendNoWait(c, 3000) else proto.send(c, 3000, 0)
        if (r is AdapterResponse.Disconnected) throw Disconnected()
        return r
    }

    companion object {
        /** Настройка «Быстрое подтверждение TP2.0» — ставит WatchdogApp из [com.ccwatchdog.data.BehaviorStore]. */
        @Volatile var fastAckDefault = false

        /** Протокол машины для возврата адаптера: ISO 15765-4 CAN 11/500 (подтверждено 22.10.2026, «A6»). */
        const val OBD_PROTOCOL = "6"

        /** Максимум кадров в одном ответе адаптера (одна шестнадцатеричная цифра). */
        private const val BURST = 15
        /** Параметры канала тестера: блок 15 кадров, T1 100 мс, T3 5 мс (для A0 и ответа A1). */
        private const val PARAMS = "0F8AFF32FF"
        private const val TEMPORARY = "блок временно не принимает канал"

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

        /** Стирание всех ошибок: KWP 14 FF 00 — только из [clearDtcs] (блоки [CLEAR_MODULES]). */
        val CLEAR_DTC = listOf(0x14, 0xFF, 0x00)

        /** Стирание ошибок — согласие владельца 29.10.2026: все блоки списка, кроме [DtcClearer.EXCLUDED] (подушки). */
        val CLEAR_MODULES: Set<Int> get() = DTC_MODULES - DtcClearer.EXCLUDED

        /** Группы, ошибки (чтение и стирание всех), опознание и стандартная сессия. Запись, адаптации — нет. */
        fun allowed(kwp: List<Int>) =
            (kwp.size == 2 && kwp[0] == 0x21 && kwp[1] in 1..255) || kwp == listOf(0x10, 0x89) || kwp in DTC_REQUESTS || kwp == IDENTIFY || kwp == CLEAR_DTC

        /** Последний кадр сообщения (ждёт подтверждения): `1s LL LL KWP…`. */
        fun dataFrame(seq: Int, kwp: List<Int>) =
            "1%X".format(seq and 0x0F) + "%04X".format(kwp.size) + kwp.joinToString("") { "%02X".format(it) }
    }
}
