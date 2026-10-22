package com.ccwatchdog.can

import com.ccwatchdog.obd.protocol.CanPids

/**
 * Расшифровка ПОДТВЕРЖДЁННЫХ сигналов шины комфорта Passat CC (PQ46) — только для этой машины.
 * Подтверждено 2026-10-23: сверка с OBD-II (обороты, скорость) и записи с пометками владельца
 * (тормоз; селектор P→R→N→D→N→P). Неподтверждённые кандидаты (ОЖ и др.) сюда не входят.
 *  - 35B: б1–2 (LE) ÷ 4 = обороты; б4 биты 0–1 = тормоз; б6 бит 2 = «нет передачи» (P/N).
 *  - 351: б1–2 (LE) ÷ 200 = скорость, км/ч; б0 бит 1 = задняя передача.
 *  - 2C1: б4 бит 7 = селектор не в P.
 */
class CanSignals {
    private var notInP: Boolean? = null
    private var reverse: Boolean? = null
    private var noDrive: Boolean? = null

    /** Кадр → список (псевдо-PID, значение). Пусто, если кадр не несёт подтверждённых сигналов. */
    fun decode(f: CanFrame): List<Pair<Int, Double>> {
        if (f.extended) return emptyList()
        val d = f.data
        val out = mutableListOf<Pair<Int, Double>>()
        when (f.id) {
            0x35B -> {
                if (d.size >= 3) out += CanPids.RPM to (d[1] or (d[2] shl 8)) / 4.0
                if (d.size >= 5) out += CanPids.BRAKE to if (d[4] and 0x03 != 0) 1.0 else 0.0
                if (d.size >= 7) noDrive = d[6] and 0x04 != 0
            }
            0x351 -> {
                if (d.size >= 3) out += CanPids.SPEED to (d[1] or (d[2] shl 8)) / 200.0
                if (d.isNotEmpty()) reverse = d[0] and 0x02 != 0
            }
            0x2C1 -> if (d.size >= 5) notInP = d[4] and 0x80 != 0
            else -> return emptyList()
        }
        selector()?.let { out += CanPids.SELECTOR to it }
        return out
    }

    /** P, если не «вышли из P»; R по биту задней; иначе N/D по признаку «нет передачи». */
    private fun selector(): Double? {
        val p = notInP ?: return null
        if (!p) return 0.0
        if (reverse == true) return 1.0
        val n = noDrive ?: return null
        return if (n) 2.0 else 3.0
    }
}
