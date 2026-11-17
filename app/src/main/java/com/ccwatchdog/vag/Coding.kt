package com.ccwatchdog.vag

import android.content.SharedPreferences
import com.ccwatchdog.obd.elm.AdapterProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Резервная копия кодирования блока: байты из UDS 22 0600, как прочитаны. */
data class CodingBackup(val address: Int, val at: Long, val bytes: List<Int>) {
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
class BcmCodingReader(private val proto: AdapterProtocol, private val log: com.ccwatchdog.logging.ExchangeLog) {
    data class Result2(val partNumber: String?, val bytes: List<Int>)

    suspend fun read(): Result<Result2> {
        val r = Tp20GroupReader(proto, log).readCodingAt(Tp20GroupReader.BCM_TP20).getOrElse { return Result.failure(it) }
        val part = r.f187?.takeIf { it.size > 3 && it[0] == 0x62 }?.drop(3)?.map { if (it in 0x20..0x7E) it.toChar() else ' ' }?.joinToString("")?.trim()
        val c = r.coding ?: return Result.failure(IllegalStateException("кодирование: нет ответа"))
        return when {
            c.size > 3 && c[0] == 0x62 && c[1] == 0x06 && c[2] == 0x00 -> Result.success(Result2(part, c.drop(3)))
            c.firstOrNull() == 0x7F -> Result.failure(IllegalStateException("кодирование: блок отказал — " + UdsClient.nrcText(c.getOrElse(2) { 0 })))
            else -> Result.failure(IllegalStateException("кодирование: неожиданный ответ " + c.joinToString(" ") { "%02X".format(it) }))
        }
    }

    companion object {
        const val VCDS_ADDRESS = 0x09
        /** Номер детали, найденный 18.11.2026; другой — значит, блок не тот, что исследовали. */
        const val EXPECTED_PART = "3AA937087R"
    }
}

/**
 * Поиск кодирования подблока датчика дождя (RLS) у центральной электроники: перебор DID сервисом 22 по TP2.0 20
 * (согласие владельца 18.11.2026 00:49). Только чтение. Какой DID — RLS, решается по содержимому и сверкой.
 */
class BcmDidProbe(
    private val proto: AdapterProtocol,
    private val log: com.ccwatchdog.logging.ExchangeLog,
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

/** Резервные копии кодирования (новые первыми), SharedPreferences. Одинаковое подряд не дублируется. */
class CodingStore(private val prefs: SharedPreferences) {
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<CodingBackup>> = _list

    fun add(b: CodingBackup) {
        val last = _list.value.firstOrNull { it.address == b.address }
        if (last?.bytes == b.bytes) {
            save(listOf(b) + (_list.value - last))
        } else {
            save(listOf(b) + _list.value)
        }
    }

    private fun save(l: List<CodingBackup>) {
        _list.value = l
        prefs.edit().putString("backups", JSONArray().apply {
            l.forEach { b -> put(JSONObject().put("a", b.address).put("t", b.at).put("hex", b.hex)) }
        }.toString()).apply()
    }

    private fun load(): List<CodingBackup> = runCatching {
        val a = JSONArray(prefs.getString("backups", null) ?: return emptyList())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            CodingBackup(o.getInt("a"), o.getLong("t"), o.getString("hex").split(" ").filter { it.isNotBlank() }.map { it.toInt(16) })
        }
    }.getOrDefault(emptyList())
}
