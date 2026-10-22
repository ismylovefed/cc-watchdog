package com.ccwatchdog.can

import com.ccwatchdog.obd.protocol.CanPids

/**
 * Расшифровка сигналов шины Infotainment-CAN Passat CC (PQ46) по K-матрице VW PQ35/46 ICAN.
 * Что сверено на машине, а что нет — см. [CanPids] (поле verified). Служебные значения
 * «инициализация/ошибка» отбрасываются — значения нет, а не ноль.
 */
class CanSignals {

    /** Кадр → список (псевдо-PID, значение). Пусто, если кадр не несёт известных сигналов. */
    fun decode(f: CanFrame): List<Pair<Int, Double>> {
        if (f.extended) return emptyList()
        val d = f.data
        fun has(n: Int) = d.size > n
        val out = mutableListOf<Pair<Int, Double>>()
        when (f.id) {
            0x35B -> {
                if (has(2)) out += CanPids.RPM to (d[1] or (d[2] shl 8)) / 4.0
                if (has(3) && d[3] != 0 && d[3] != 255) out += CanPids.COOLANT to d[3] * 0.75 - 48
                if (has(4)) out += CanPids.BRAKE to if (d[4] and 0x03 != 0) 1.0 else 0.0
            }
            0x351 -> if (has(2)) {
                val raw = (d[1] or (d[2] shl 8)) shr 1 // 15 бит с b1.1, шаг 0.01
                if (raw < 32700) out += CanPids.SPEED to raw * 0.01 // 32708+ — init/пониженное напряжение/ошибка
            }
            0x359 -> if (has(7)) out += CanPids.SELECTOR to (d[7] shr 4).toDouble()
            0x571 -> if (has(0) && d[0] != 255) out += CanPids.VOLTAGE to d[0] * 0.05 + 5
            0x527 -> if (has(5) && d[5] != 255) out += CanPids.OUTSIDE to d[5] * 0.5 - 50
            0x555 -> {
                if (has(7) && d[7] !in setOf(0, 1, 255)) out += CanPids.OIL to d[7] - 60.0
                if (has(4)) out += CanPids.BOOST to d[4] * 0.02
            }
            0x621 -> if (has(3) && (d[3] and 0x7F) != 127) out += CanPids.FUEL to (d[3] and 0x7F).toDouble()
            0x65D -> if (has(3)) out += CanPids.ODOMETER to (d[1] or (d[2] shl 8) or ((d[3] and 0x0F) shl 16)).toDouble()
            0x470 -> {
                if (has(1)) out += CanPids.DOORS to (d[1] and 0x3F).toDouble()
                if (has(7)) {
                    var m = 0
                    if (d[5] and 0x01 != 0) m = m or 1
                    if (d[5] and 0x08 != 0) m = m or 2
                    if (d[5] and 0x10 != 0) m = m or 4
                    if (d[7] and 0x20 != 0) m = m or 8
                    if (d[7] and 0x40 != 0) m = m or 16
                    if (d[7] and 0x80 != 0) m = m or 32
                    out += CanPids.LIGHTS to m.toDouble()
                }
            }
            0x3C3 -> if (has(1)) {
                val mag = (d[0] or ((d[1] and 0x7F) shl 8)) * 0.04375
                out += CanPids.STEERING to if (d[1] and 0x80 != 0) -mag else mag
            }
            else -> return emptyList()
        }
        return out
    }
}
