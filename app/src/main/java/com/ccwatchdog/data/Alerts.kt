package com.ccwatchdog.data

import android.content.SharedPreferences
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Предупреждения: порог по умолчанию — ориентир, не норма производителя; все пороги владелец меняет сам.
 * [step] — шаг кнопок «−/+» в настройках.
 */
enum class AlertKind(val title: String, val unit: String, val default: Double, val step: Double, val above: Boolean = true) {
    COOLANT("Перегрев охлаждающей жидкости", "°C", 110.0, 1.0),
    ENGINE_OIL("Перегрев масла двигателя", "°C", 130.0, 1.0),
    GEARBOX_OIL("Перегрев масла коробки", "°C", 110.0, 1.0),
    BOOST_DEFICIT("Недобор наддува на полном газу", "мбар", 300.0, 25.0),
    KNOCK("Откат зажигания", "°", 3.0, 0.5),
    VOLTAGE_LOW("Низкое напряжение (мотор работает)", "В", 12.0, 0.1, above = false),
    VOLTAGE_HIGH("Высокое напряжение", "В", 15.0, 0.1),
}

data class AlertConfig(val enabled: Boolean = true, val thresholds: Map<AlertKind, Double> = emptyMap(), val off: Set<AlertKind> = emptySet()) {
    fun threshold(k: AlertKind) = thresholds[k] ?: k.default
    fun on(k: AlertKind) = enabled && k !in off
}

/**
 * Сработавшее правило. Держится до «Понятно», даже когда значение вернулось в норму
 * (откат длится доли секунды — без этого плашка исчезала раньше, чем на неё посмотрят).
 * [peak] — худшее значение с [peakMillis], [detail] — где (цилиндр), [ongoing] — нарушено сейчас.
 */
data class ActiveAlert(
    val kind: AlertKind,
    val value: Double,
    val sinceMillis: Long,
    val peak: Double = value,
    val peakMillis: Long = sinceMillis,
    val lastHitMillis: Long = sinceMillis,
    val ongoing: Boolean = true,
    val detail: String? = null,
)

object AlertRules {
    /** Наддув считается «полным газом», если заданное давление выше этого, мбар абс. */
    const val WOT_SPEC_MBAR = 1500.0
    /** Обороты, выше которых мотор считается работающим (для напряжения). */
    const val RUNNING_RPM = 400.0

    /** Какие правила нарушены прямо сейчас (только свежие показания). */
    fun evaluate(readings: Map<ReadKey, Reading>, now: Long, cfg: AlertConfig): Map<AlertKind, Double> {
        fun fresh(pred: (ReadKey) -> Boolean) = readings.filter { (k, r) -> pred(k) && r.isFresh(now) }.mapNotNull { it.value.value }
        fun pid(vararg p: Int) = fresh { it.pid in p }

        val coolant = pid(0x05, CanPids.COOLANT).maxOrNull()
        val engineOil = pid(0x5C, CanPids.OIL).maxOrNull()
        val gearboxOil = pid(TpPids.pid(11, 1)).maxOrNull()
        val spec = pid(TpPids.pid(115, 3)).maxOrNull()
        val deficit = pid(TpPids.pid(115, TpPids.BOOST_DEFICIT)).maxOrNull()
        val knock = pid(TpPids.pid(20, 1), TpPids.pid(20, 2), TpPids.pid(20, 3), TpPids.pid(20, 4)).maxOfOrNull { abs(it) }
        val voltage = pid(0x42, CanPids.VOLTAGE).firstOrNull()
        val rpm = pid(0x0C, CanPids.RPM, TpPids.pid(115, 1)).maxOrNull()

        val out = mutableMapOf<AlertKind, Double>()
        fun check(k: AlertKind, v: Double?, extra: Boolean = true) {
            if (v == null || !cfg.on(k) || !extra) return
            val t = cfg.threshold(k)
            if (if (k.above) v > t else v < t) out[k] = v
        }
        check(AlertKind.COOLANT, coolant)
        check(AlertKind.ENGINE_OIL, engineOil)
        check(AlertKind.GEARBOX_OIL, gearboxOil)
        check(AlertKind.BOOST_DEFICIT, deficit, spec != null && spec > WOT_SPEC_MBAR)
        check(AlertKind.KNOCK, knock)
        check(AlertKind.VOLTAGE_LOW, voltage, rpm != null && rpm > RUNNING_RPM)
        check(AlertKind.VOLTAGE_HIGH, voltage)
        return out
    }

    /** Цилиндр с самым большим откатом сейчас — «цил. N». */
    fun knockDetail(readings: Map<ReadKey, Reading>, now: Long): String? = (1..4)
        .mapNotNull { c -> readings.entries.firstOrNull { (k, r) -> k.pid == TpPids.pid(20, c) && r.isFresh(now) }?.value?.value?.let { c to abs(it) } }
        .filter { it.second > 0 }
        .maxByOrNull { it.second }
        ?.let { "цил. ${it.first}" }
}

/** Настройки предупреждений — SharedPreferences. */
class AlertStore(private val prefs: SharedPreferences) {
    private val _cfg = MutableStateFlow(load())
    val config: StateFlow<AlertConfig> = _cfg

    fun setEnabled(v: Boolean) = save(_cfg.value.copy(enabled = v))
    fun setOn(k: AlertKind, v: Boolean) = save(_cfg.value.copy(off = if (v) _cfg.value.off - k else _cfg.value.off + k))
    fun setThreshold(k: AlertKind, v: Double) = save(_cfg.value.copy(thresholds = _cfg.value.thresholds + (k to v)))

    private fun save(c: AlertConfig) {
        _cfg.value = c
        prefs.edit().apply {
            putBoolean("enabled", c.enabled)
            putStringSet("off", c.off.map { it.name }.toSet())
            AlertKind.entries.forEach { k -> c.thresholds[k]?.let { putFloat("t_${k.name}", it.toFloat()) } }
        }.apply()
    }

    private fun load() = AlertConfig(
        enabled = prefs.getBoolean("enabled", true),
        thresholds = AlertKind.entries.mapNotNull { k -> if (prefs.contains("t_${k.name}")) k to prefs.getFloat("t_${k.name}", 0f).toDouble() else null }.toMap(),
        off = prefs.getStringSet("off", emptySet()).orEmpty().mapNotNull { runCatching { AlertKind.valueOf(it) }.getOrNull() }.toSet(),
    )
}

/**
 * Следит за показаниями: правило срабатывает, если нарушено в 2 проверках подряд (~1 с), — защита от одиночного выброса.
 * Новое срабатывание — сигнал [beep]; плашка остаётся до «Понятно», которое глушит правило на [MUTE_MS].
 */
class AlertMonitor(
    private val scope: CoroutineScope,
    private val readings: StateFlow<Map<ReadKey, Reading>>,
    private val store: AlertStore,
    private val beep: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _active = MutableStateFlow<List<ActiveAlert>>(emptyList())
    val active: StateFlow<List<ActiveAlert>> = _active
    private val pending = mutableMapOf<AlertKind, Int>()
    private val mutedUntil = mutableMapOf<AlertKind, Long>()

    fun start() {
        scope.launch {
            while (true) {
                tick()
                kotlinx.coroutines.delay(500)
            }
        }
    }

    fun acknowledge(k: AlertKind) {
        mutedUntil[k] = clock() + MUTE_MS
        _active.value = _active.value.filterNot { it.kind == k }
    }

    internal fun tick() {
        val now = clock()
        val cfg = store.config.value
        val current = readings.value
        val hit = AlertRules.evaluate(current, now, cfg)
        AlertKind.entries.forEach { k -> if (k in hit) pending[k] = (pending[k] ?: 0) + 1 else pending.remove(k) }
        val latched = _active.value.filter { cfg.on(it.kind) }.associateBy { it.kind }.toMutableMap()
        latched.replaceAll { _, a -> a.copy(ongoing = false) }
        var sound = false
        hit.forEach { (k, v) ->
            if ((pending[k] ?: 0) < 2 || (mutedUntil[k] ?: 0) > now) return@forEach
            val prev = latched[k]
            val worse = prev == null || (if (k.above) v > prev.peak else v < prev.peak)
            // Сигнал — на новое срабатывание и на повтор после [REPEAT_MS] тишины, не на каждую проверку.
            if (prev == null || now - prev.lastHitMillis > REPEAT_MS) sound = true
            val detail = if (k == AlertKind.KNOCK) AlertRules.knockDetail(current, now) else null
            latched[k] = if (prev == null) {
                ActiveAlert(k, v, now, detail = detail)
            } else {
                prev.copy(
                    value = v,
                    peak = if (worse) v else prev.peak,
                    peakMillis = if (worse) now else prev.peakMillis,
                    detail = if (worse) detail else prev.detail,
                    lastHitMillis = now,
                    ongoing = true,
                )
            }
        }
        if (sound) beep()
        _active.value = AlertKind.entries.mapNotNull { latched[it] }
    }

    companion object {
        const val MUTE_MS = 5 * 60_000L
        const val REPEAT_MS = 30_000L
    }
}
