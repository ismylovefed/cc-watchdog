package com.ccwatchdog.obd.protocol

/**
 * Псевдо-PID щитка приборов (блок 17, UDS 22 xxxx, только чтение; согласие владельца 07.11.2026).
 * Номера DID найдены перебором 2000–2FFF 07.11.2026 (logs/inbox/…did17-20261107-224548.txt, 93 ответа) и сверены
 * с показаниями щитка в 23:07: наружная −0,5 °C ↔ `222A = 4F` (79/2−40) — сошлось точно; масло ≈ 90 ±2 ↔ `202F = 82`
 * (130−40 = 90) и `2270 = 83` (91); ОЖ «чуть выше 90» ↔ `2203 b1 = 86` (94). Что из 202F/2270 масло, а что ОЖ — станет
 * ясно на холодном прогреве (ОЖ растёт быстрее масла), до этого все три — «не проверено».
 * Ключ ЭБУ — [ECU]; PID = 0xD000 + номер.
 */
object ClusterPids {
    const val ECU = "UDS17"
    const val OIL = 0xD001
    const val T2270 = 0xD002
    const val COOLANT = 0xD003
    const val OUTSIDE = 0xD004

    private fun def(pid: Int, did: Int, name: String, unit: String, decimals: Int, verified: Boolean, decode: (IntArray) -> Double) =
        PidDef(pid, name, unit, 1, decimals, decode, did = did, verified = verified)

    /**
     * Байт DID → значение. Сверка со щитком 07.11.2026 23:34–23:36 (две пары, плитка 202F при формуле A−40):
     * 113 ↔ щиток 95, 116 ↔ щиток 98 → байт 0x99/0x9C, формула **A − 58** (наклон 1). Не проверено на холодной —
     * нужна третья пара утром. 2203 (B−40 = 94 при ОЖ 99 в другой программе), 2270 (A−40 = 91) и 222A (A/2−40 = наружная,
     * −0,5 сошлось) по решению владельца скрыты — константы оставлены.
     */
    val defs = listOf(
        // 07.11.2026 23:59 владелец подтвердил значения на прогретом двигателе («правильно»); на холодной ещё не сверено.
        def(OIL, 0x202F, "Масло двигателя (щиток)", "°C", 0, true) { it[0] - 58.0 },
    )

    val ALL = defs.map { it.pid }
    val BY_PID = defs.associateBy { it.pid }

    fun did(pid: Int): Int? = BY_PID[pid]?.did

    val FORMULAS = mapOf(OIL to "DID 202F: A−58 (сверено со щитком 07.11.2026 на прогретом; холодная не сверена)")
    val RANGES = mapOf(OIL to 0.0..150.0)
}
