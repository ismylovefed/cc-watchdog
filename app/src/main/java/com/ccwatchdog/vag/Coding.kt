package com.ccwatchdog.vag

import android.content.SharedPreferences
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Резервная копия кодирования блока или подблока: байты из UDS 22, как прочитаны. */
data class CodingBackup(
    val address: Int,
    val at: Long,
    val bytes: List<Int>,
    val carId: String? = null,
    val partNumber: String? = null,
) {
    val hex: String get() = bytes.joinToString(" ") { "%02X".format(it) }
}

/**
 * Этап 6, шаг 1 — ТОЛЬКО ЧТЕНИЕ кодирования (разрешено владельцем 24.10.2026): блоки 08 (климат) и 17 (приборы),
 * которые отвечают по UDS. DID 0x0600 — «VW Coding Value». Запись (2E) здесь отсутствует.
 */
class CodingReader(private val proto: AdapterProtocol) {
    suspend fun read(m: VagModule): Result<List<Int>> {
        require(m.address in ALLOWED) { "блок %02X не разрешён".format(m.address) }
        val uds = UdsClient(proto)
        if (!uds.open(m)) return Result.failure(IllegalStateException("адаптер не принял настройки UDS"))
        return try {
            when (val r = uds.readDid(DID)) {
                is UdsResult.Ok -> if (r.payload.size > 3) Result.success(r.payload.drop(3)) else Result.failure(IllegalStateException("пустой ответ"))
                is UdsResult.Negative -> Result.failure(IllegalStateException(UdsClient.nrcText(r.nrc)))
                is UdsResult.NoAnswer -> Result.failure(IllegalStateException(r.reason))
                UdsResult.Disconnected -> Result.failure(IllegalStateException("связь потеряна"))
            }
        } finally {
            uds.close()
        }
    }

    companion object {
        const val DID = 0x0600
        val ALLOWED = setOf(0x08, 0x17)
    }
}

/**
 * Центральная электроника этой машины — по TP2.0 20 (не UDS по CAN): номер детали и кодирование, только чтение.
 * Копия хранится под номером блока ВАСИ/VCDS [VCDS_ADDRESS] (09), чтобы совпадать с инструкциями.
 */
class BcmCodingReader(private val proto: AdapterProtocol, private val log: ExchangeLog) {
    data class Result2(val partNumber: String?, val bytes: List<Int>)

    suspend fun read(): Result<Result2> {
        val r = Tp20GroupReader(proto, log).readCodingAt(Tp20GroupReader.BCM_TP20).getOrElse { return Result.failure(it) }
        val part = parsePart(r.f187)
        val c = r.coding ?: return Result.failure(IllegalStateException("кодирование: нет ответа"))
        return parseDidResponse(c, 0x0600).map { Result2(part, it) }
    }

    /** Чтение подблока датчика дождя и света (DID 0612) на центральной электронике TP2.0 20. Только чтение. */
    suspend fun readRls(): Result<Result2> {
        val r = Tp20GroupReader(proto, log).readBcmDidAt(Tp20GroupReader.BCM_TP20, RlsCoding.DID).getOrElse { return Result.failure(it) }
        val part = parsePart(r.f187)
        val c = r.coding ?: return Result.failure(IllegalStateException("датчик дождя (0612): нет ответа"))
        return parseDidResponse(c, RlsCoding.DID, r.diagnosticNote).map { Result2(part, it) }
    }

    companion object {
        const val VCDS_ADDRESS = 0x09
        /** Условный адрес хранения копий подблока RLS (DID 0612) в [CodingStore]. */
        const val RLS_STORAGE_ADDRESS = 0x0912
        /** Номер детали, найденный 18.11.2026; другой — значит, блок не тот, что исследовали. */
        const val EXPECTED_PART = "3AA937087R"

        internal fun parsePart(f187: IntArray?): String? =
            f187?.takeIf { it.size > 3 && it[0] == 0x62 }?.drop(3)
                ?.map { if (it in 0x20..0x7E) it.toChar() else ' ' }?.joinToString("")?.trim()?.ifEmpty { null }

        internal fun parseDidResponse(c: IntArray, did: Int, diagnosticNote: String? = null): Result<List<Int>> {
            val hi = did shr 8
            val lo = did and 0xFF
            val suffix = diagnosticNote?.let { " ($it)" }.orEmpty()
            return when {
                c.size > 3 && c[0] == 0x62 && c[1] == hi && c[2] == lo -> Result.success(c.drop(3))
                c.firstOrNull() == 0x7F -> Result.failure(IllegalStateException("блок отказал — " + UdsClient.nrcText(c.getOrElse(2) { 0 }) + suffix))
                else -> Result.failure(IllegalStateException("неожиданный ответ " + c.joinToString(" ") { "%02X".format(it) } + suffix))
            }
        }
    }
}

/**
 * Этап 6, шаг 2: безопасная запись в центральную электронику 3AA937087R (TP2.0 20) — только DID 0600 и 0612.
 * Последовательность: проверка номера детали → чтение «до» → расширенная сессия 10 03 → одна запись 2E без повторов → перечитывание.
 */
class BcmCodingWriter(private val proto: AdapterProtocol, private val log: ExchangeLog) {
    suspend fun write(did: Int, expectedBefore: List<Int>?, targetBytes: List<Int>): Tp20GroupReader.WriteOutcome {
        log.info("BCM 09 (TP2.0 20): запрос записи DID %04X → %s".format(did, targetBytes.joinToString(" ") { "%02X".format(it) }))
        return Tp20GroupReader(proto, log).writeBcmDidAt(
            address = Tp20GroupReader.BCM_TP20,
            did = did,
            expectedPart = BcmCodingReader.EXPECTED_PART,
            expectedBefore = expectedBefore,
            data = targetBytes,
        )
    }
}

/**
 * Кодирование подблока датчика дождя и света (BCM TP2.0 20, DID 0612).
 * По отчёту 18.11.2026 с этой машины: `02 28 DD` (3 байта).
 * Направление влияния последнего байта (DD = 221) на чувствительность для 7N0 RLFS в открытых источниках
 * не документировано — подбирается пошагово на стоянке, байты 0 и 1 не меняются.
 */
object RlsCoding {
    const val DID = 0x0612
    const val EXPECTED_LENGTH = 3
    val DEFAULT_CC = listOf(0x02, 0x28, 0xDD)

    fun rainByte(bytes: List<Int>): Int? = bytes.takeIf { it.size == EXPECTED_LENGTH }?.get(2)

    fun withRainByte(bytes: List<Int>, nextRain: Int): List<Int>? =
        bytes.takeIf { it.size == EXPECTED_LENGTH }?.let { listOf(it[0], it[1], nextRain.coerceIn(0, 255)) }

    fun describe(bytes: List<Int>): String =
        if (bytes.size != EXPECTED_LENGTH) bytes.joinToString(" ") { "%02X".format(it) }
        else "опции %02X · свет %02X (%d) · дождь %02X (%d)".format(bytes[0], bytes[1], bytes[1], bytes[2], bytes[2])
}

/**
 * Флаги кодирования BCM 3AA937087R (0600), сверенные владельцем с оснащением машины 18.11.2026.
 * Байт 16 («комфортное мигание») НЕ совпал — исключён сознательно.
 */
data class BcmBitOption(
    val id: String,
    val title: String,
    val hint: String,
    val byteIndex: Int,
    val bit: Int,
    val editable: Boolean,
) {
    fun isSet(bytes: List<Int>): Boolean? = bytes.getOrNull(byteIndex)?.let { (it and (1 shl bit)) != 0 }

    fun toggled(bytes: List<Int>, enable: Boolean): List<Int>? {
        val cur = bytes.getOrNull(byteIndex) ?: return null
        val mask = 1 shl bit
        val next = if (enable) cur or mask else cur and mask.inv()
        return bytes.toMutableList().also { it[byteIndex] = next }
    }
}

object BcmVerifiedBits {
    val ALL = listOf(
        BcmBitOption("ch", "Coming Home", "Провожающий свет фар после выкл. зажигания (B17.5)", 17, 5, editable = true),
        BcmBitOption("lh", "Leaving Home", "Приветственный свет фар при открытии машины (B17.6)", 17, 6, editable = true),
        BcmBitOption("hlw", "Омыватели фар", "Омывание фар вместе со стеклом (B20.5)", 20, 5, editable = true),
        BcmBitOption("rls", "Датчик дождя и света", "Подблок RLS прописан в BCM (B21.5)", 21, 5, editable = false),
        BcmBitOption("fog", "Противотуманные фары", "Наличие ПТФ (B14.0)", 14, 0, editable = false),
        BcmBitOption("bixenon", "Би-ксенон со шторкой", "Заводской ксенон (B14.3)", 14, 3, editable = false),
        BcmBitOption("afs", "Адаптивный свет (AFS)", "Поворотные фары (B17.0)", 17, 0, editable = false),
        BcmBitOption("heated_ws", "Обогрев лобового стекла", "Нитевый обогрев стекла (B22.1)", 22, 1, editable = false),
    )
}

/**
 * Поиск кодирования датчика дождя: перебор DID центральной электроники (TP2.0 20, 22 — только чтение, согласие 18.11.2026).
 * Пока идёт — не уходить с экрана (перебор привязан к нему).
 */
class BcmDidProbe(
    private val proto: AdapterProtocol,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun probe(from: Int, to: Int, onProgress: (did: Int, hits: Int) -> Unit = { _, _ -> }): DidProbeReport {
        val started = clock()
        log.info("исследование DID центральной электроники (TP2.0 20): %04X–%04X, 22 — только чтение".format(from, to))
        val r = Tp20GroupReader(proto, log).probeDidsAt(Tp20GroupReader.BCM_TP20, from, to, onProgress)
        val (hits, asked) = r.getOrNull() ?: (emptyList<DidHit>() to 0)
        return DidProbeReport(MODULE, from, to, hits, asked, r.exceptionOrNull() is Tp20GroupReader.Disconnected, started, clock())
            .also { r.exceptionOrNull()?.let { e -> log.error("исследование DID 09: ${e.message}") } }
    }

    companion object {
        /** Кодирование и смежные DID VW (0600 — кодирование самого блока). Не проверено, что подблоки здесь. */
        const val DEFAULT_FROM = 0x0600
        const val DEFAULT_TO = 0x06FF
        val MODULE = VagModule(0x09, "Центральная электроника (TP2.0 20)", VagModules.NO_UDS, VagModules.NO_UDS)

        fun report(r: DidProbeReport): String = buildString {
            appendLine("CC Watchdog — DID центральной электроники 3AA937087R (TP2.0 20, сервис 22, только чтение)")
            appendLine("Диапазон %04X–%04X, опрошено ${r.asked}, положительных ответов ${r.hits.size}".format(r.from, r.to))
            val f = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", java.util.Locale.ROOT)
            appendLine("Начало ${f.format(java.util.Date(r.startedAt))}, конец ${f.format(java.util.Date(r.finishedAt))}" + if (r.disconnected) " — СВЯЗЬ ПОТЕРЯНА, список неполный" else "")
            appendLine()
            r.hits.forEach { h ->
                val text = h.data.map { if (it in 0x20..0x7E) it.toChar() else '.' }.joinToString("")
                appendLine("%04X  (%d байт)  %s  |%s|".format(h.did, h.data.size, h.hex, text))
            }
        }
    }
}

/** Резервные копии кодирования (новые первыми), SharedPreferences. Одинаковое подряд на одной машине не дублируется. */
class CodingStore(private val prefs: SharedPreferences) {
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<CodingBackup>> = _list

    fun add(b: CodingBackup) {
        val last = _list.value.firstOrNull { it.address == b.address && it.carId == b.carId }
        if (last?.bytes == b.bytes) {
            save(listOf(b) + (_list.value - last))
        } else {
            save(listOf(b) + _list.value)
        }
    }

    fun forCar(belongsToActive: (String?) -> Boolean): List<CodingBackup> = _list.value.filter { belongsToActive(it.carId) }

    private fun save(l: List<CodingBackup>) {
        _list.value = l
        prefs.edit().putString("backups", JSONArray().apply {
            l.forEach { b ->
                put(
                    JSONObject().put("a", b.address).put("t", b.at).put("hex", b.hex)
                        .put("carId", b.carId ?: JSONObject.NULL).put("part", b.partNumber ?: JSONObject.NULL),
                )
            }
        }.toString()).apply()
    }

    private fun load(): List<CodingBackup> = runCatching {
        val a = JSONArray(prefs.getString("backups", null) ?: return emptyList())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            CodingBackup(
                o.getInt("a"),
                o.getLong("t"),
                o.getString("hex").split(" ").filter { it.isNotBlank() }.map { it.toInt(16) },
                o.optString("carId").takeIf { !o.isNull("carId") && it.isNotBlank() },
                o.optString("part").takeIf { !o.isNull("part") && it.isNotBlank() },
            )
        }
    }.getOrDefault(emptyList())
}
