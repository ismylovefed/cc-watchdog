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
