package com.ccwatchdog.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Итоги поездки по записанным точкам. Метод каждого числа виден в интерфейсе. */
data class TripStats(
    /** Интеграл скорости по времени, км (участки с пропуском > [TripMath.MAX_GAP_MS] не считаются). */
    val distanceKm: Double?,
    /** Пропуски в данных скорости, с — насколько расстояние может быть занижено. */
    val gapSeconds: Long,
    /** Разница показаний одометра с шины (шаг 1 км). */
    val odometerKm: Double?,
    val avgSpeedKmh: Double?,
    val maxSpeedKmh: Double?,
)

object TripMath {
    const val MAX_GAP_MS = 5_000L

    /** [speed] — (время, км/ч) по возрастанию времени, только успешные значения. */
    fun stats(speed: List<Pair<Long, Double>>, odometer: List<Double>, durationMs: Long?): TripStats {
        var km = 0.0
        var gaps = 0L
        var movingMs = 0L
        speed.zipWithNext { (t1, v1), (t2, v2) ->
            val dt = t2 - t1
            if (dt in 1..MAX_GAP_MS) {
                km += (v1 + v2) / 2.0 * dt / 3_600_000.0
                movingMs += dt
            } else if (dt > MAX_GAP_MS) gaps += dt / 1000
        }
        val distance = if (speed.size >= 2) km else null
        val odo = if (odometer.size >= 2) odometer.last() - odometer.first() else null
        val dur = durationMs ?: movingMs.takeIf { it > 0 }
        return TripStats(
            distanceKm = distance,
            gapSeconds = gaps,
            odometerKm = odo,
            avgSpeedKmh = if (distance != null && dur != null && dur > 0) distance / (dur / 3_600_000.0) else null,
            maxSpeedKmh = speed.maxOfOrNull { it.second },
        )
    }
}

/** Разгоны в записи (группы 115/20 двигателя по TP2.0): чем сравнивать записи между собой — «до/после». */
data class PullSummary(
    /** Сколько отрезков полного газа (заданный наддув > 1500 мбар). */
    val count: Int,
    val maxActualMbar: Double?,
    val maxDeficitMbar: Double?,
    val maxKnockDeg: Double?,
    val maxRpm: Double?,
)

object PullMath {
    /** Точки (время, значение) по псевдо-PID групп; отрезок разгона — подряд идущие точки с заданным > 1500. */
    fun summary(spec: List<Pair<Long, Double>>, actual: List<Pair<Long, Double>>, deficit: List<Double>, knock: List<Double>, rpm: List<Double>): PullSummary? {
        if (spec.isEmpty()) return null
        var count = 0
        var inPull = false
        spec.forEach { (_, v) ->
            val wot = v > AlertRules.WOT_SPEC_MBAR
            if (wot && !inPull) count++
            inPull = wot
        }
        return PullSummary(
            count = count,
            maxActualMbar = actual.maxOfOrNull { it.second },
            maxDeficitMbar = deficit.maxOrNull()?.takeIf { count > 0 },
            maxKnockDeg = knock.maxOfOrNull { kotlin.math.abs(it) },
            maxRpm = rpm.maxOrNull(),
        )
    }
}

/** Заправка, внесённая вручную. [odometerKm] — с шины в момент записи или вписан владельцем. */
data class Refuel(val at: Long, val liters: Double, val pricePerLiter: Double, val odometerKm: Double?, val full: Boolean) {
    val cost get() = liters * pricePerLiter
}

/** Расход «от полного до полного»: литры заправки / пробег с прошлой полной заправки. */
data class FuelSummary(
    val totalLiters: Double,
    val totalCost: Double,
    /** л/100 км по парам полных заправок с пробегом; null — пар ещё нет. */
    val litersPer100: Double?,
    /** ₽/км по тем же парам. */
    val costPerKm: Double?,
    val distanceKm: Double?,
)

object FuelMath {
    fun summary(list: List<Refuel>): FuelSummary {
        val total = list.sumOf { it.liters }
        val cost = list.sumOf { it.cost }
        // Пары соседних полных заправок с пробегом: вся заправленная между ними (включая неполные) — расход участка.
        val full = list.filter { it.full && it.odometerKm != null }.sortedBy { it.odometerKm }
        if (full.size < 2) return FuelSummary(total, cost, null, null, null)
        val first = full.first()
        val last = full.last()
        val dist = last.odometerKm!! - first.odometerKm!!
        if (dist <= 0) return FuelSummary(total, cost, null, null, null)
        val inside = list.filter { it.odometerKm != null && it.odometerKm > first.odometerKm && it.odometerKm <= last.odometerKm }
        val liters = inside.sumOf { it.liters }
        val money = inside.sumOf { it.cost }
        return FuelSummary(total, cost, liters / dist * 100.0, money / dist, dist)
    }
}

class RefuelStore(private val prefs: SharedPreferences) {
    private val _list = MutableStateFlow(load())
    /** Новые первыми. */
    val list: StateFlow<List<Refuel>> = _list

    fun add(r: Refuel) = save((listOf(r) + _list.value).sortedByDescending { it.at })
    fun remove(r: Refuel) = save(_list.value - r)

    private fun save(l: List<Refuel>) {
        _list.value = l
        prefs.edit().putString("refuels", JSONArray().apply {
            l.forEach { r ->
                put(JSONObject().put("at", r.at).put("l", r.liters).put("p", r.pricePerLiter).put("odo", r.odometerKm ?: JSONObject.NULL).put("full", r.full))
            }
        }.toString()).apply()
    }

    private fun load(): List<Refuel> = runCatching {
        val a = JSONArray(prefs.getString("refuels", null) ?: return emptyList())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Refuel(o.getLong("at"), o.getDouble("l"), o.getDouble("p"), if (o.isNull("odo")) null else o.getDouble("odo"), o.getBoolean("full"))
        }
    }.getOrDefault(emptyList())
}
