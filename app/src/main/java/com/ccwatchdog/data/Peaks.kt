package com.ccwatchdog.data

import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Минимум и максимум прибора с момента [sinceMillis] (сброс кнопкой на экране). */
data class Peak(val min: Double, val max: Double)

/**
 * Мин/макс приборов блока двигателя по группам (наддув, откаты, воздух и угол):
 * короткие выбросы видны, даже если их не застали глазами.
 */
class PeakTracker(private val clock: () -> Long = System::currentTimeMillis) {
    private val _peaks = MutableStateFlow<Map<ReadKey, Peak>>(emptyMap())
    val peaks: StateFlow<Map<ReadKey, Peak>> = _peaks
    private val _since = MutableStateFlow(clock())
    val since: StateFlow<Long> = _since

    fun update(readings: Map<ReadKey, Reading>) {
        val now = clock()
        var out: MutableMap<ReadKey, Peak>? = null
        readings.forEach { (k, r) ->
            if (!tracked(k)) return@forEach
            val v = r.value ?: return@forEach
            if (!r.isFresh(now) || (r.valueAtMillis ?: now) < _since.value) return@forEach
            val p = (out ?: _peaks.value)[k]
            if (p != null && v >= p.min && v <= p.max) return@forEach
            val m = out ?: _peaks.value.toMutableMap().also { out = it }
            m[k] = if (p == null) Peak(v, v) else Peak(minOf(p.min, v), maxOf(p.max, v))
        }
        out?.let { _peaks.value = it }
    }

    fun reset() {
        _since.value = clock()
        _peaks.value = emptyMap()
    }

    companion object {
        fun tracked(k: ReadKey) = k.ecu == TpPids.ENGINE
    }
}
