package com.ccwatchdog.vag

import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol

data class ModuleScan(
    val module: VagModule,
    /** «UDS», «TP2.0» или null — блок не ответил. */
    val protocol: String?,
    val status: SupportStatus,
    val partNumber: String? = null,
    val swVersion: String? = null,
    val systemName: String? = null,
    /** Идентификация TP2.0 (KWP 1A 9B) одной строкой. */
    val identification: String? = null,
    /** null — ошибки не читались или блок не ответил на 19 02. */
    val dtcs: List<UdsDtc>? = null,
    /** Ошибки по TP2.0 (KWP 18/13/17); null — не читались или блок отказал. */
    val kwpDtcs: List<KwpDtc>? = null,
    val notes: List<String> = emptyList(),
    val checkedAtMillis: Long,
)

/** [rawCan] — итог самопроверки сырого режима; [monitor] — итог пассивного прослушивания TP2.0 (null — не проверялись). */
data class ScanReport(
    val results: List<ModuleScan>,
    val disconnected: Boolean,
    val rawCan: Pair<Boolean, String>? = null,
    val monitor: String? = null,
)

/**
 * Обход согласованного списка блоков: сначала UDS (22 F187/F189/F197, при разрешении 19 02),
 * для не ответивших и для тех, чьи ошибки по UDS не прочитались, — TP2.0 (KWP 1A 9B, при разрешении — ошибки KWP 18;
 * согласие владельца 27.10.2026). Только чтение.
 * Молчание блока — статус UNVERIFIED («не ответил»), а не «блока нет».
 */
class ModuleScanner(
    private val proto: AdapterProtocol,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun scan(modules: List<VagModule>, readDtc: Boolean, tp20: Boolean, onProgress: (VagModule, String) -> Unit = { _, _ -> }): ScanReport {
        val out = mutableListOf<ModuleScan>()
        for (m in modules) {
            onProgress(m, "UDS")
            log.info("сканирование ${m.label}: UDS %03X→%03X".format(m.udsRequest, m.udsResponse))
            val r = scanUds(m, readDtc)
            if (r == null) return ScanReport(out, disconnected = true)
            if (tp20 && (r.protocol == null || (readDtc && r.dtcs == null))) {
                onProgress(m, "TP2.0")
                log.info("сканирование ${m.label}: TP2.0")
                // Рабочий способ (протокол B, переменная длина кадра — сверено на машине 24.10.2026), опознание 1A 9B.
                val reader = Tp20GroupReader(proto, log, clock)
                val res = reader.session(m.address) { s -> s.identify() to (if (readDtc) s.readDtcs() else null) }
                out += when {
                    res.exceptionOrNull() is Tp20GroupReader.Disconnected -> return ScanReport(out + r, disconnected = true)
                    res.isSuccess -> {
                        val (id, d) = res.getOrThrow()
                        r.copy(
                            protocol = r.protocol?.let { "$it+TP2.0" } ?: "TP2.0",
                            status = SupportStatus.SUPPORTED,
                            identification = id,
                            kwpDtcs = (d as? KwpDtcRead.Ok)?.codes,
                            notes = r.notes + listOfNotNull(
                                if (id == null) "TP2.0: канал открыт, опознание не получено" else null,
                                when (d) {
                                    is KwpDtcRead.Negative -> "ошибки TP2.0: отказ %02X".format(d.code)
                                    is KwpDtcRead.Failed -> "ошибки TP2.0: ${d.reason}"
                                    else -> null
                                },
                            ),
                        )
                    }
                    else -> r.copy(notes = r.notes + "TP2.0: ${res.exceptionOrNull()?.message}")
                }
            } else {
                out += r
            }
        }
        return ScanReport(out, disconnected = false)
    }

    /** null — связь потеряна. */
    private suspend fun scanUds(m: VagModule, readDtc: Boolean): ModuleScan? {
        val now = clock()
        if (m.udsRequest == VagModules.NO_UDS) {
            return ModuleScan(m, null, SupportStatus.UNVERIFIED, notes = listOf("UDS: CAN-адрес блока неизвестен, не опрашивался"), checkedAtMillis = now)
        }
        val uds = UdsClient(proto)
        try {
            if (!uds.open(m)) {
                return ModuleScan(m, null, SupportStatus.ERROR, notes = listOf("адаптер не принял команды адресации UDS"), checkedAtMillis = now)
            }
            val part = uds.readDid(UdsDid.SPARE_PART)
            if (part is UdsResult.Disconnected) return null
            if (part is UdsResult.NoAnswer) {
                return ModuleScan(m, null, SupportStatus.UNVERIFIED, notes = listOf("UDS: ${part.reason}"), checkedAtMillis = now)
            }
            val notes = mutableListOf<String>()
            fun text(r: UdsResult, what: String): String? = when (r) {
                is UdsResult.Ok -> UdsClient.didText(r.payload)
                is UdsResult.Negative -> null.also { notes += "$what: ${UdsClient.nrcText(r.nrc)}" }
                is UdsResult.NoAnswer -> null.also { notes += "$what: ${r.reason}" }
                UdsResult.Disconnected -> null
            }
            val partNo = text(part, "номер детали")
            val sw = uds.readDid(UdsDid.SW_VERSION).also { if (it is UdsResult.Disconnected) return null }.let { text(it, "версия ПО") }
            val name = uds.readDid(UdsDid.SYSTEM_NAME).also { if (it is UdsResult.Disconnected) return null }.let { text(it, "имя системы") }
            var dtcs: List<UdsDtc>? = null
            if (readDtc) {
                val (res, list) = uds.readDtcs()
                when (res) {
                    is UdsResult.Ok -> dtcs = list
                    is UdsResult.Negative -> notes += "ошибки: ${UdsClient.nrcText(res.nrc)}"
                    is UdsResult.NoAnswer -> notes += "ошибки: ${res.reason}"
                    UdsResult.Disconnected -> return null
                }
            }
            return ModuleScan(m, "UDS", SupportStatus.SUPPORTED, partNo, sw, name, dtcs = dtcs, notes = notes, checkedAtMillis = now)
        } finally {
            uds.close()
        }
    }
}
