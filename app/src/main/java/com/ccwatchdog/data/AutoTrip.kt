package com.ccwatchdog.data

import android.content.SharedPreferences
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Поведение приложения: автоподключение и автозапись поездки (включены по просьбе владельца 24.10.2026);
 * быстрое подтверждение TP2.0 — опыт, выключено (28.10.2026, на машине не проверено).
 */
data class Behavior(
    val autoConnect: Boolean = true,
    val autoRecord: Boolean = true,
    val fastAck: Boolean = false,
    val keepScreenOn: Boolean = false,
)

class BehaviorStore(private val prefs: SharedPreferences) {
    private val _b = MutableStateFlow(
        Behavior(
            prefs.getBoolean("auto_connect", true),
            prefs.getBoolean("auto_record", true),
            prefs.getBoolean("tp20_fast_ack", false),
            prefs.getBoolean("keep_screen_on", false),
        ),
    )
    val behavior: StateFlow<Behavior> = _b

    fun setAutoConnect(v: Boolean) = save(_b.value.copy(autoConnect = v))
    fun setAutoRecord(v: Boolean) = save(_b.value.copy(autoRecord = v))
    fun setFastAck(v: Boolean) = save(_b.value.copy(fastAck = v))
    fun setKeepScreenOn(v: Boolean) = save(_b.value.copy(keepScreenOn = v))

    private fun save(b: Behavior) {
        _b.value = b
        prefs.edit().putBoolean("auto_connect", b.autoConnect).putBoolean("auto_record", b.autoRecord)
            .putBoolean("tp20_fast_ack", b.fastAck).putBoolean("keep_screen_on", b.keepScreenOn).apply()
    }
}

/**
 * Автозапись поездки: старт — скорость > [START_KMH] держится [START_MS]; стоп — стоим ([STOP_KMH]) [STOP_MS]
 * или связь потеряна (тогда запись останавливает сам Recorder). Скорость — с шины CAN или OBD 0D, только свежая.
 * Ручную запись не трогает: останавливает только ту, что начала сама.
 */
class AutoTripLogic(private val clock: () -> Long = System::currentTimeMillis) {
    private var movingSince: Long? = null
    private var stoppedSince: Long? = null
    var startedByAuto = false
        private set

    enum class Action { NONE, START, STOP }

    fun step(phase: Phase, readings: Map<ReadKey, Reading>, recording: Boolean, enabled: Boolean): Action {
        val now = clock()
        val speed = readings.filter { (k, r) -> (k.pid == CanPids.SPEED || k.pid == 0x0D) && r.isFresh(now) }.values.mapNotNull { it.value }.maxOrNull()
        if (!recording) startedByAuto = false
        if (!enabled || phase != Phase.READY || speed == null) {
            movingSince = null
            return Action.NONE
        }
        if (speed > START_KMH) {
            stoppedSince = null
            if (movingSince == null) movingSince = now
            if (!recording && now - movingSince!! >= START_MS) {
                startedByAuto = true
                return Action.START
            }
        } else {
            movingSince = null
            if (speed <= STOP_KMH) {
                if (stoppedSince == null) stoppedSince = now
                if (recording && startedByAuto && now - stoppedSince!! >= STOP_MS) {
                    startedByAuto = false
                    return Action.STOP
                }
            }
        }
        return Action.NONE
    }

    companion object {
        const val START_KMH = 5.0
        const val START_MS = 10_000L
        const val STOP_KMH = 1.0
        const val STOP_MS = 5 * 60_000L
    }
}
