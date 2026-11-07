package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** Один DID, на который блок ответил положительно: сырые байты данных (после 62 xx xx). */
data class DidHit(val did: Int, val data: IntArray) {
    val hex: String get() = data.joinToString(" ") { "%02X".format(it) }
}

data class DidProbeReport(
    val module: VagModule,
    val from: Int,
    val to: Int,
    val hits: List<DidHit>,
    /** Сколько DID опрошено (до остановки или обрыва). */
    val asked: Int,
    val disconnected: Boolean,
    val startedAt: Long,
    val finishedAt: Long,
)

/**
 * Исследование блока по UDS: перебор DID диапазона сервисом 22 (ReadDataByIdentifier) — только чтение.
 * Нужно, чтобы найти, где щиток (блок 17) отдаёт температуру масла: датчик G266 подключён к щитку, а не к ЭБУ,
 * группы 134 у двигателя CDAB нет, PID 5C по OBD не поддерживается (маска 0140 = FE D0 04 00), а публичного
 * списка DID для щитка 3C8 920 880 M нет. Владелец разрешил чтение блока 17 — 07.11.2026.
 *
 * Отчёт — все положительные ответы с сырыми байтами и подсказками-формулами; какой DID — масло, решается сверкой
 * с показанием щитка (значение помечается «не проверено», пока не сверено).
 */
class DidProbe(
    private val proto: AdapterProtocol,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun probe(module: VagModule, from: Int, to: Int, onProgress: (did: Int, hits: Int) -> Unit = { _, _ -> }): DidProbeReport {
        require(module.address in ALLOWED) { "исследование блока %02X не разрешено".format(module.address) }
        require(module.udsRequest != VagModules.NO_UDS) { "у блока ${module.label} нет адреса UDS" }
        require(from in 0..0xFFFF && to in from..0xFFFF) { "неверный диапазон" }
        val started = clock()
        val uds = UdsClient(proto)
        val hits = mutableListOf<DidHit>()
        var asked = 0
        var disconnected = false
        log.info("исследование DID ${module.label}: %04X–%04X (UDS 22, только чтение)".format(from, to))
        try {
            if (!uds.open(module)) return DidProbeReport(module, from, to, hits, 0, false, started, clock())
            // Неизвестный DID многие блоки не подтверждают вовсе: короткое ожидание, чтобы перебор не занял час.
            proto.send("ATST32", 2000, 1)
            var did = from
            while (did <= to && currentCoroutineContext().isActive) {
                when (val r = uds.readDid(did)) {
                    is UdsResult.Ok -> {
                        // 62 <DID hi> <DID lo> <данные…>
                        val data = r.payload.drop(3).toIntArray()
                        hits += DidHit(did, data)
                        log.info("DID %04X: %s".format(did, data.joinToString(" ") { "%02X".format(it) }))
                    }
                    UdsResult.Disconnected -> { disconnected = true; break }
                    is UdsResult.Negative, is UdsResult.NoAnswer -> Unit
                }
                asked++
                if (asked % 16 == 0) onProgress(did, hits.size)
                did++
            }
        } finally {
            withContext(NonCancellable) { runCatching { uds.close() } }
        }
        return DidProbeReport(module, from, to, hits, asked, disconnected, started, clock())
    }

    companion object {
        /** Разрешено владельцем 07.11.2026: щиток приборов (17). Только чтение сервисом 22. */
        val ALLOWED = setOf(0x17)

        /** Диапазон по умолчанию: измеряемые величины в UDS-блоках VAG обычно лежат здесь (не проверено на щитке). */
        const val DEFAULT_FROM = 0x2000
        const val DEFAULT_TO = 0x2FFF

        /**
         * Подсказки по байтам: какие формулы дали бы правдоподобную температуру 20…150 °C.
         * Ничего не утверждается — это только то, на что смотреть при сверке с щитком.
         */
        fun temperatureHints(data: IntArray): List<String> {
            val out = mutableListOf<String>()
            data.forEachIndexed { i, b ->
                if (b in 20..150) out += "b$i=$b"
                if (b - 40 in 20..150) out += "b$i−40=${b - 40}"
                if (b / 2.0 - 40 in 20.0..150.0) out += "b$i/2−40=${b / 2.0 - 40}"
            }
            for (i in 0 until data.size - 1) {
                val w = data[i] * 256 + data[i + 1]
                if (w / 10.0 in 20.0..150.0) out += "w$i/10=${w / 10.0}"
            }
            return out
        }

        fun report(r: DidProbeReport): String = buildString {
            appendLine("CC Watchdog — исследование DID блока ${r.module.label} (UDS 22, только чтение)")
            appendLine("Диапазон %04X–%04X, опрошено ${r.asked}, положительных ответов ${r.hits.size}".format(r.from, r.to))
            appendLine("Начало ${fmt(r.startedAt)}, конец ${fmt(r.finishedAt)}" + if (r.disconnected) " — СВЯЗЬ ПОТЕРЯНА, список неполный" else "")
            appendLine("Подсказки — только формулы, дающие 20…150 °C; масло определяется сверкой с показанием щитка.")
            appendLine()
            r.hits.forEach { h ->
                val hints = temperatureHints(h.data)
                appendLine("%04X  %s".format(h.did, h.hex) + if (hints.isEmpty()) "" else "    [" + hints.joinToString(", ") + "]")
            }
        }

        private fun fmt(t: Long) = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(t))

        /** «2000», «0x2000», «2000–2FFF» → пара; null — не разобрано. */
        fun parseRange(text: String): Pair<Int, Int>? {
            val parts = text.replace("0x", "", ignoreCase = true).split('-', '–', '—', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            val a = parts.getOrNull(0)?.toIntOrNull(16) ?: return null
            val b = parts.getOrNull(1)?.toIntOrNull(16) ?: a
            return if (a in 0..0xFFFF && b in a..0xFFFF) a to b else null
        }
    }
}
