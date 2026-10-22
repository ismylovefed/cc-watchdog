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
 * для не ответивших — исследование TP2.0 (KWP 1A 9B). Только чтение.
 * Молчание блока — статус UNVERIFIED («не ответил»), а не «блока нет».
 */
class ModuleScanner(
    private val proto: AdapterProtocol,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun scan(modules: List<VagModule>, readDtc: Boolean, tp20: Boolean, onProgress: (VagModule, String) -> Unit = { _, _ -> }): ScanReport {
        val out = mutableListOf<ModuleScan>()
        var raw: Pair<Boolean, String>? = null
        if (tp20) {
            onProgress(modules.first(), "самопроверка сырого режима")
            raw = Tp20Client(proto, log).rawSelfTest()
            log.info("самопроверка сырого режима: ${raw.second}")
        }
        for (m in modules) {
            onProgress(m, "UDS")
            log.info("сканирование ${m.label}: UDS %03X→%03X".format(m.udsRequest, m.udsResponse))
            val r = scanUds(m, readDtc)
            if (r == null) return ScanReport(out, disconnected = true, rawCan = raw)
            if (r.protocol == null && tp20) {
                onProgress(m, "TP2.0")
                log.info("сканирование ${m.label}: TP2.0")
                when (val t = Tp20Client(proto, log).identify(m)) {
                    Tp20Result.Disconnected -> return ScanReport(out + r, disconnected = true, rawCan = raw)
                    is Tp20Result.Opened -> out += r.copy(
                        protocol = "TP2.0",
                        status = SupportStatus.SUPPORTED,
                        identification = t.identification,
                        notes = r.notes + listOfNotNull("TP2.0: канал tx=%03X rx=%03X".format(t.txId, t.rxId), t.note),
                    )
                    is Tp20Result.Failed -> out += r.copy(notes = r.notes + "TP2.0 (${t.stage}): ${t.reason}")
                }
            } else {
                out += r
            }
        }
        var monitor: String? = null
        if (tp20 && out.none { it.protocol == "TP2.0" }) {
            onProgress(modules.first(), "прослушивание шины (TP2.0)")
            monitor = Tp20Client(proto, log).monitorProbe(0x01)
            log.info("прослушивание шины: $monitor")
        }
        return ScanReport(out, disconnected = false, rawCan = raw, monitor = monitor)
    }

    /** null — связь потеряна. */
    private suspend fun scanUds(m: VagModule, readDtc: Boolean): ModuleScan? {
        val now = clock()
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
            return ModuleScan(m, "UDS", SupportStatus.SUPPORTED, partNo, sw, name, null, dtcs, notes, now)
        } finally {
            uds.close()
        }
    }
}
