package com.ccwatchdog.vag

import com.ccwatchdog.obd.protocol.DtcDescriptions

/**
 * Ошибка из сохранённого скана блоков (VagModuleEntity.dtcs, записи через «;»):
 * UDS — «B10A9 00|статус», TP2.0 — «K:номер|статус» (номер VAG; P-код — только у 01/02).
 */
data class StoredDtc(val code: String, val description: DtcDescriptions.Entry?, val statusText: String) {
    companion object {
        fun parse(address: Int, entry: String): StoredDtc {
            val head = entry.substringBefore("|")
            val status = entry.substringAfter("|", "0").toIntOrNull() ?: 0
            if (head.startsWith("K:")) {
                val d = KwpDtc(head.removePrefix("K:").toIntOrNull() ?: 0, status)
                return StoredDtc(listOfNotNull(d.number, d.pCodeFor(address)).joinToString(" · "), d.descriptionFor(address), "статус %02X".format(status))
            }
            return StoredDtc(head, DtcDescriptions.lookup(head.substringBefore(" ")), UdsDtc(head, 0, status).statusText)
        }

        /** Записи для хранения: UDS — «код FTB|статус», TP2.0 — «K:номер|статус». */
        fun entries(uds: List<UdsDtc>?, kwp: List<KwpDtc>?): List<String> =
            uds.orEmpty().map { "${it.display}|${it.status}" } + kwp.orEmpty().map { "K:${it.vag}|${it.status}" }
    }
}
