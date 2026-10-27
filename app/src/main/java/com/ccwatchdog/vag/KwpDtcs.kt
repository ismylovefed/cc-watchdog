package com.ccwatchdog.vag

/**
 * Код ошибки KWP2000 блока VW: 2 байта — номер VAG (как в VAG-COM, 5 цифр), [status] — байт статуса.
 * Два вида номеров: старые 16384 + 1024·N + xxx = PNxxx (16684 = P0300, 17978 = P1570, 18884 = P2452);
 * у новых блоков (MED17, DQ200) номер < 16384 — это P-код в шестнадцатеричном виде (768 = 0x0300 = P0300,
 * 5488 = 0x1570 = P1570; так показывает VAG-COM: 005489 = P1571). Для остальных P-код не выводится.
 */
data class KwpDtc(val vag: Int, val status: Int) {
    val number: String get() = "%05d".format(vag)
    val pCode: String? get() = when {
        vag in 16384 until 16384 + 4 * 1024 && (vag - 16384) % 1024 < 1000 -> "P%d%03d".format((vag - 16384) / 1024, (vag - 16384) % 1024)
        vag in 1 until 16384 -> "P%04X".format(vag)
        else -> null
    }

    /** Описание: по P-коду; для старых номеров (≥ 16384) ещё и по номеру VAG-COM. */
    val description: com.ccwatchdog.obd.protocol.DtcDescriptions.Entry?
        get() = pCode?.let { com.ccwatchdog.obd.protocol.DtcDescriptions.lookup(it) }
            ?: if (vag >= 16384) com.ccwatchdog.obd.protocol.DtcDescriptions.lookupVag(vag) else null

    /** P-код — только у двигателя и коробки; у остальных блоков номер — это код VAG-COM (00287, 01316…). */
    fun pCodeFor(address: Int): String? = if (address in PCODE_MODULES) pCode else null

    fun descriptionFor(address: Int): com.ccwatchdog.obd.protocol.DtcDescriptions.Entry? =
        if (address in PCODE_MODULES) description else com.ccwatchdog.obd.protocol.DtcDescriptions.lookupVag(vag)

    companion object {
        private val PCODE_MODULES = setOf(0x01, 0x02)
    }
    val raw: String get() = "%02X %02X %02X".format(vag shr 8, vag and 0xFF, status)
}

sealed interface KwpDtcRead {
    data class Ok(val codes: List<KwpDtc>) : KwpDtcRead
    data class Negative(val code: Int) : KwpDtcRead
    data class Failed(val reason: String) : KwpDtcRead
}

object KwpDtcs {
    /**
     * `58|57 <число> (hi lo статус)×число` (ответы на 18 и 17); `53 <число> (hi lo)×число` (ответ на 13, без статуса);
     * `7F xx код` — отказ.
     */
    fun parse(msg: IntArray?): KwpDtcRead = when {
        msg == null || msg.isEmpty() -> KwpDtcRead.Failed("нет ответа")
        msg[0] == 0x7F && msg.size >= 3 -> KwpDtcRead.Negative(msg[2])
        (msg[0] == 0x58 || msg[0] == 0x57) && msg.size >= 2 -> KwpDtcRead.Ok(
            msg.drop(2).chunked(3).filter { it.size == 3 && !(it[0] == 0 && it[1] == 0) }.map { KwpDtc((it[0] shl 8) or it[1], it[2]) },
        )
        msg[0] == 0x53 && msg.size >= 2 -> KwpDtcRead.Ok(
            msg.drop(2).chunked(2).filter { it.size == 2 && !(it[0] == 0 && it[1] == 0) }.map { KwpDtc((it[0] shl 8) or it[1], 0) },
        )
        else -> KwpDtcRead.Failed("неожиданный ответ: " + msg.joinToString(" ") { "%02X".format(it) })
    }
}
