package com.ccwatchdog.obd.protocol

/**
 * Приоритеты опроса датчиков по скорости их физического изменения:
 *  - [Tier.FAST] — быстрые величины (откаты 20, обороты/наддув 115, УОЗ/MAF 3, передача/селектор 22, OBD обороты/скорость/дроссель/нагрузка):
 *    опрашиваются на каждом шаге;
 *  - [Tier.MEDIUM] — умеренные (скважность N75 в группе 114): через шаг, если на экране есть [Tier.FAST];
 *  - [Tier.SLOW] — инертные температуры, уровень топлива, счётчики пропусков и DID щитка: на первом проходе сразу,
 *    затем раз в [SLOW_INTERVAL_MS] (или не реже чем раз в [MAX_SLOW_SKIP_TICKS] быстрых циклов).
 *
 * Если на экране нет быстрых параметров (например, экран только из температур), пропусков нет — всё читается подряд.
 */
object PollPriority {
    enum class Tier { FAST, MEDIUM, SLOW }

    const val SLOW_INTERVAL_MS = 3_500L
    const val MAX_SLOW_SKIP_TICKS = 6

    /** Инертные PID стандартного OBD-II (температуры, уровень топлива, пробеги/время, напряжение, барометр). */
    val SLOW_OBD_PIDS = setOf(
        0x03, 0x05, 0x0F, 0x1F, 0x21, 0x2F, 0x31, 0x33, 0x3C, 0x42, 0x46, 0x5C,
    )

    /** Группы TP2.0 со средней частотой обновления. */
    private val MEDIUM_TP_GROUPS = mapOf(
        TpPids.ENGINE to setOf(114),
    )

    /** Инертные группы TP2.0: счётчики пропусков двигателя (14–16), масло и температуры сцеплений DSG (11, 26). */
    private val SLOW_TP_GROUPS = mapOf(
        TpPids.ENGINE to setOf(14, 15, 16),
        TpPids.GEARBOX to setOf(11, 26),
    )

    fun tierOfGroup(ecu: String, group: Int): Tier = when {
        group in SLOW_TP_GROUPS[ecu].orEmpty() -> Tier.SLOW
        group in MEDIUM_TP_GROUPS[ecu].orEmpty() -> Tier.MEDIUM
        else -> Tier.FAST
    }

    fun tierOfKey(key: ReadKey): Tier = when (key.ecu) {
        CanPids.CAN_ECU -> Tier.FAST
        ClusterPids.ECU -> Tier.SLOW
        in TpPids.ECUS -> TpPids.group(key.pid)?.let { tierOfGroup(key.ecu, it) } ?: Tier.FAST
        else -> if (key.pid in SLOW_OBD_PIDS) Tier.SLOW else Tier.FAST
    }

    fun isSlowPid(pid: Int): Boolean {
        if (pid in SLOW_OBD_PIDS) return true
        if (ClusterPids.did(pid) != null) return true
        val ecu = TpPids.ecuOf(pid) ?: return false
        val g = TpPids.group(pid) ?: return false
        return tierOfGroup(ecu, g) == Tier.SLOW
    }

    /** Планировщик одного активного цикла опроса экрана. */
    class Schedule(tiers: Collection<Tier>) {
        private val fastest: Tier = tiers.minByOrNull { it.ordinal } ?: Tier.SLOW
        private var tick = 0
        private var lastSlowAt = 0L
        private var ticksSinceSlow = 0

        /** Какие уровни нужно опрашивать на текущем шаге (и продвигает счётчик шага). */
        fun nextDue(now: Long): Set<Tier> {
            if (tick == 0) {
                tick = 1
                lastSlowAt = now
                ticksSinceSlow = 0
                return setOf(Tier.FAST, Tier.MEDIUM, Tier.SLOW)
            }
            val cur = tick++
            // Если на экране только медленные датчики — читаем их на каждом шаге.
            if (fastest == Tier.SLOW) {
                lastSlowAt = now
                ticksSinceSlow = 0
                return setOf(Tier.SLOW)
            }
            val out = mutableSetOf(fastest)
            if (fastest == Tier.FAST && cur % 2 == 0) out += Tier.MEDIUM
            ticksSinceSlow++
            if (now - lastSlowAt >= SLOW_INTERVAL_MS || ticksSinceSlow >= MAX_SLOW_SKIP_TICKS) {
                out += Tier.SLOW
                lastSlowAt = now
                ticksSinceSlow = 0
            }
            return out
        }
    }
}
