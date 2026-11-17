package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Блок, ответивший на открытие канала TP2.0 по адресу [address].
 * [answer] — байт ответа (D0 — канал дан, D7/D8 — занят). [identification] — текст 1A 9B, [raw] — его байты.
 */
data class FoundModule(
    val address: Int,
    val answer: Int,
    val identification: String? = null,
    val raw: String? = null,
    val note: String? = null,
) {
    /** Номер детали — первое слово опознания (у этой машины: «06J906027D», «5N1909144P», «3AA614109AQ»). */
    val partNumber: String? get() = identification?.split(' ')?.firstOrNull()?.takeIf { it.length >= 9 }

    val component: ModuleIdentity.Component? get() = ModuleIdentity.component(identification)
}

/**
 * Что за блок — по обозначению в опознании (J-номера VW: J104 ABS, J500 усилитель руля…). Только для подписи
 * и предупреждения; разрешения на запись по этой таблице не выдаются.
 */
object ModuleIdentity {
    data class Component(val code: String, val name: String, val critical: Boolean)

    private val TABLE = listOf(
        Component("J104", "ABS/ESP", true),
        Component("J234", "Подушки безопасности", true),
        Component("J500", "Усилитель руля", true),
        Component("J540", "Стояночный тормоз", true),
        Component("J362", "Иммобилайзер", true),
        Component("IMMO", "Иммобилайзер", true),
        Component("J519", "Центральная электроника (блок бортовой сети)", false),
        Component("BCM", "Центральная электроника (блок бортовой сети)", false),
        Component("J533", "Шлюз", false),
        Component("GATEWAY", "Шлюз", false),
        // 21 у этой машины: «3AA959433B 0638 KSG PQ47 ELV 043» — Komfortsteuergerät (поиск 17.11.2026).
        Component("KSG", "Центральный блок комфорта", false),
        Component("J285", "Комбинация приборов", false),
        Component("J255", "Климат", false),
        Component("J393", "Центральный блок комфорта", false),
        Component("J527", "Электроника рулевой колонки", false),
        Component("J386", "Дверь водителя", false),
        Component("J387", "Дверь пассажира", false),
        Component("J446", "Помощь при парковке", false),
        Component("J250", "Демпферы (DCC)", false),
    )

    /** Обозначение в тексте опознания: «J500__APA-BS» → J500, «… IMMO 043» → IMMO. */
    fun component(identification: String?): Component? {
        val t = identification?.uppercase() ?: return null
        return TABLE.firstOrNull { c -> Regex("(^|[^A-Z0-9])${c.code}([^0-9]|$)").containsMatchIn(t) }
    }

    /** Опознание говорит о другом блоке, чем подпись адреса в списке (сканирование 08.11.2026: «09» = J500). */
    fun mismatch(moduleName: String, identification: String?): Component? {
        val c = component(identification) ?: return null
        return c.takeIf { !moduleName.contains(it.name, ignoreCase = true) && !it.name.contains(moduleName, ignoreCase = true) }
    }

    fun toJson(list: List<FoundModule>): String = JSONArray().apply {
        list.forEach { f ->
            put(
                JSONObject().put("a", f.address).put("ans", f.answer).put("id", f.identification ?: JSONObject.NULL)
                    .put("raw", f.raw ?: JSONObject.NULL).put("note", f.note ?: JSONObject.NULL),
            )
        }
    }.toString()

    fun fromJson(s: String?): List<FoundModule> = runCatching {
        val a = JSONArray(s ?: return emptyList())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            fun str(k: String) = if (o.isNull(k)) null else o.getString(k)
            FoundModule(o.getInt("a"), o.getInt("ans"), str("id"), str("raw"), str("note"))
        }
    }.getOrDefault(emptyList())
}

/**
 * Поиск блоков по адресам TP2.0 (согласие владельца 17.11.2026): в каждый адрес — только открытие канала
 * (`<адрес> C0 00 10 00 03 01`), ответивший канал сразу закрывается (A8). Потом у найденных — опознание 1A 9B
 * через обычный сеанс ([Tp20GroupReader.identifyAt]). Ничего не пишется.
 * Зачем: на этой машине адрес TP2.0 не всегда равен номеру блока VCDS (08.11.2026: «09» ответил как J500 —
 * усилитель руля, «14» — иммобилайзер), а центральная электроника (J519) не нашлась.
 */
class Tp20AddressProbe(private val proto: AdapterProtocol, private val log: ExchangeLog) {

    suspend fun sweep(range: IntRange = RANGE, onProgress: (String) -> Unit = {}): Result<List<FoundModule>> {
        val found = mutableListOf<FoundModule>()
        val saved = (proto.send("ATDPN", 2000, 1) as? AdapterResponse.Lines)?.lines?.firstOrNull()?.trim()?.removePrefix("A")
            ?.takeIf { it.matches(Regex("[0-9AC]")) } ?: Tp20GroupReader.OBD_PROTOCOL
        try {
            for (c in SETUP) {
                val r = cmd(c) ?: return Result.failure(Tp20GroupReader.Disconnected())
                if (r !is AdapterResponse.Lines) return Result.failure(IllegalStateException("адаптер не принял $c (${Tp20Client.rawText(r)})"))
            }
            var digit = true
            for (a in range) {
                onProgress("адрес %02X (%d из %d), найдено %d".format(a, a - range.first + 1, range.count(), found.size))
                cmd("ATCRA%03X".format(0x200 + a)) ?: return Result.failure(Tp20GroupReader.Disconnected())
                val frame = "%02XC00010000301".format(a)
                var r = cmd(if (digit) frame + "1" else frame) ?: return Result.failure(Tp20GroupReader.Disconnected())
                if (digit && r is AdapterResponse.Error && r.message.contains("не распознана")) {
                    digit = false
                    r = cmd(frame) ?: return Result.failure(Tp20GroupReader.Disconnected())
                }
                for ((who, f) in setupAnswers(r, range, a)) {
                    if (found.any { it.address == who }) continue
                    log.info("поиск TP2.0: адрес %02X ответил %02X".format(who, f[1]) + if (who != a) " (поздно, при опросе %02X)".format(a) else "")
                    found += FoundModule(who, f[1], note = if (who != a) "ответил поздно" else null)
                    // Канал дан — сразу закрываем, блок не должен ждать тестер.
                    Tp20Client.parseSetup(f)?.let { (tx, _) ->
                        cmd("ATSH%03X".format(tx)) ?: return Result.failure(Tp20GroupReader.Disconnected())
                        cmd("A8") ?: return Result.failure(Tp20GroupReader.Disconnected())
                        cmd("ATSH200") ?: return Result.failure(Tp20GroupReader.Disconnected())
                    }
                }
            }
        } finally {
            withContext(NonCancellable) { restore(saved) }
        }
        // Опознание найденных — обычным сеансом (полная настройка канала, подтверждения, закрытие, возврат адаптера).
        val out = found.sortedBy { it.address }.mapIndexed { i, f ->
            onProgress("опознание %02X (%d из %d)".format(f.address, i + 1, found.size))
            val res = Tp20GroupReader(proto, log).identifyAt(f.address)
            when {
                res.exceptionOrNull() is Tp20GroupReader.Disconnected -> return Result.failure(res.exceptionOrNull()!!)
                res.isFailure -> f.copy(note = res.exceptionOrNull()?.message)
                else -> describe(f, res.getOrThrow())
            }
        }
        return Result.success(out)
    }

    /**
     * Ответы на открытие канала: адрес — по CAN ID (0x200 + адрес), не по тому, кого сейчас спрашивали.
     * Поиск 17.11.2026 без проверки ID принял запоздавший ответ предыдущего блока за ответ следующего адреса
     * (03→04, 09→0A, 1F→20 …), а 18.11 с проверкой потерял медленный ABS (03): его ответ приходит уже при опросе 04.
     * Поэтому берём и поздние ответы — от уже опрошенных адресов (≤ [current]).
     */
    private fun setupAnswers(r: AdapterResponse, range: IntRange, current: Int): List<Pair<Int, IntArray>> =
        (r as? AdapterResponse.Lines)?.lines.orEmpty().mapNotNull { line ->
            val t = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (t.size < 3 || t[0].length != 3) return@mapNotNull null
            val id = t[0].toIntOrNull(16) ?: return@mapNotNull null
            val who = id - 0x200
            if (who !in range || who > current) return@mapNotNull null
            val f = t.drop(1).map { it.toIntOrNull(16) ?: return@mapNotNull null }.toIntArray()
            if (f.size >= 2 && f[1] in 0xD0..0xDF) who to f else null
        }

    private fun describe(f: FoundModule, id: Tp20GroupReader.Ident): FoundModule {
        fun hex(m: IntArray?) = m?.joinToString(" ") { "%02X".format(it) }
        fun ascii(m: IntArray?) = m?.takeIf { it.size > 3 && it[0] == 0x62 }?.drop(3)
            ?.map { if (it in 0x20..0x7E) it.toChar() else ' ' }?.joinToString("")?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }
        fun why(m: IntArray?) = when {
            m == null -> "нет ответа"
            m.firstOrNull() == 0x7F -> "отказ %02X".format(m.getOrElse(2) { 0 })
            else -> "ответ ${hex(m)}"
        }
        val kwp = id.kwp9b
        if (kwp != null && kwp.firstOrNull() == 0x5A) return f.copy(identification = Tp20Client.kwpText(kwp), raw = hex(kwp))
        // Ответ без заголовка 5A 9B (первый кадр потерян; 18.11.2026 подушки на 05: «J234__50L VW10 HI») — это всё же текст опознания.
        if (kwp != null && kwp.isNotEmpty() && kwp[0] != 0x7F) {
            val text = kwp.map { if (it in 0x20..0x7E) it.toChar() else ' ' }.joinToString("").replace(Regex("\\s+"), " ").trim().ifEmpty { null }
            return f.copy(identification = text, raw = hex(kwp), note = listOfNotNull(f.note, "ответ на 1A 9B без начала (кадр потерян)").joinToString("; "))
        }
        val part = ascii(id.f187)
        val system = ascii(id.f197)
        val raw = listOfNotNull(hex(kwp)?.let { "1A 9B: $it" }, hex(id.f187)?.let { "F187: $it" }, hex(id.f197)?.let { "F197: $it" })
        return f.copy(
            identification = listOfNotNull(part, system).joinToString(" ").ifEmpty { null },
            raw = raw.joinToString("; ").ifEmpty { null },
            note = if (part == null && system == null) "опознание: 1A 9B — ${why(kwp)}; 22 F187 — ${why(id.f187)}; 22 F197 — ${why(id.f197)}" else null,
        )
    }

    /** null — связь потеряна. */
    private suspend fun cmd(c: String): AdapterResponse? {
        val r = proto.send(c, 3000, 0)
        return if (r is AdapterResponse.Disconnected) null else r
    }

    private suspend fun restore(saved: String) {
        for (c in listOf("ATCAF1", "ATCFC1", "ATAT1", "ATST32", "ATAR", "ATSP$saved")) {
            for (attempt in 0 until 4) {
                val r = runCatching { proto.send(c, 2000, 1) }.getOrNull()
                if (r is AdapterResponse.Disconnected) return
                if ((r as? AdapterResponse.Lines)?.lines?.any { it.contains("OK") } == true) break
                delay(150)
            }
        }
    }

    companion object {
        /** Ответ приходит на 0x200 + адрес; 00 и FF не трогаем. */
        val RANGE = 0x01..0xFE
        /** ATST32 — 200 мс на ответ (у сеанса 100 мс): медленным блокам вроде ABS не хватало (поиск 18.11.2026). */
        private val SETUP = listOf("ATH1", "ATPBC001", "ATSPB", "ATCAF0", "ATCFC0", "ATAT0", "ATST32", "ATSH200")
    }
}
