package com.ccwatchdog.data

import com.ccwatchdog.obd.AdapterSession
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Демо-режим: «поездка по кругу» без машины — для проверки интерфейса. Значения — расчёт, не измерения:
 * у каждого raw = [RAW] («DEMO»); в запись поездок не попадают ([Recorder]), при выключении стираются
 * ([LiveDataEngine.dropByRaw]). Подключение к настоящей машине выключает демо само.
 * Круг [CYCLE_S] с: холостые в P → D → разгон по передачам → трасса → кикдаун (один откат цил. 3 −3,8°,
 * чтобы увидеть плашку) → торможение → стоянка → P. ОЖ прогревается за первый круг.
 */
class DemoDrive(
    private val scope: CoroutineScope,
    private val engine: LiveDataEngine,
    private val session: AdapterSession,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    private var job: Job? = null

    fun start() {
        if (job != null || session.state.value.phase == Phase.READY) return
        _on.value = true
        val t0 = clock()
        job = scope.launch {
            var odo = 187_450.0
            var fuel = 46.0
            var last = t0
            while (isActive) {
                // Настоящая связь — демо уступает место данным машины.
                if (session.state.value.phase == Phase.READY) { stop(); break }
                val now = clock()
                val s = sample((now - t0) / 1000.0)
                val dt = (now - last) / 3_600_000.0
                last = now
                odo += s.speed * dt
                fuel = max(8.0, fuel - (0.6 + s.load * 0.08) * dt * 10)
                publish(s, odo, fuel, now)
                delay(TICK_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _on.value = false
        engine.dropByRaw(RAW)
    }

    fun toggle() = if (_on.value) stop() else start()

    /** Мгновенное состояние «машины» на секунде [t] от старта. */
    data class Sample(
        val rpm: Double, val speed: Double, val selector: Int, val gear: Int, val brake: Boolean,
        val load: Double, val throttle: Double, val boostTarget: Double, val boostActual: Double,
        val coolant: Double, val oil: Double, val dsgOil: Double, val knock3: Double, val timing: Double,
    )

    private fun publish(s: Sample, odo: Double, fuel: Double, at: Long) {
        values(s, odo, fuel, at).forEach { (k, v) -> engine.external(k, v, at, RAW) }
    }

    companion object {
        const val RAW = "DEMO"
        const val CYCLE_S = 100.0
        private const val TICK_MS = 100L
        /** Верх передачи по скорости (км/ч) и обороты на 1 км/ч — по передаточным числам DQ200, приблизительно. */
        private val GEAR_TOP = listOf(18.0, 34.0, 52.0, 72.0, 92.0, 112.0)
        private val RATIO = listOf(118.0, 70.0, 47.0, 35.0, 28.0, 23.0, 19.5)

        /** Состояние «машины» на секунде [t] от старта демо. */
        fun sample(t: Double): Sample {
            val c = t % CYCLE_S
            val warm = min(1.0, t / CYCLE_S)
            val coolant = 62 + 28 * warm + sin(t / 9) * 0.8
            val oil = 55 + 40 * warm
            val dsgOil = 30 + 38 * warm
            val wob = sin(t * 7.3) * 12 + sin(t * 2.1) * 6
            // Скорость по фазам круга, км/ч.
            val speed = when {
                c < 12 -> 0.0
                c < 36 -> 112 * ease((c - 12) / 24)
                c < 58 -> 112 + sin((c - 36) / 22 * PI) * 6
                c < 64 -> 112 + 23 * ease((c - 58) / 6)
                c < 84 -> 135 * (1 - ease((c - 64) / 20))
                else -> 0.0
            }
            val selector = when {
                c < 9 || c >= 96 -> 8      // P
                c < 10 -> 7                // R (проезжаем к D)
                c < 11 -> 6                // N
                else -> 5                  // D
            }
            val accel = (c in 12.0..36.0) || (c in 58.0..64.0)
            val kick = c in 58.0..64.0
            val gear = if (speed < 1) (if (selector == 5) 1 else 0) else GEAR_TOP.indexOfFirst { speed <= it }.let { if (it < 0) 7 else it + 1 }
            val rpm = if (speed < 1) 760.0 + wob else {
                val base = speed * RATIO[gear - 1]
                max(1150.0, if (kick) base * 1.0 + 900 else base) + wob
            }
            val load = when { kick -> 92.0; accel -> 64.0 + wob / 4; speed > 1 && c < 84 && c > 64 -> 6.0; speed > 1 -> 34.0; else -> 21.0 }
            val boostTarget = if (load > 60) 1950.0 else 1020 + load * 6
            val boostActual = boostTarget - (if (kick && rpm > 4700) 260.0 else 20.0) + wob
            val knock3 = if (c in 61.0..61.8) -3.8 else 0.0
            return Sample(
                rpm, speed, selector, gear, brake = c in 64.0..84.0 || c < 11, load, throttle = if (accel) 70.0 + wob / 2 else if (speed > 1) 18.0 else 0.0,
                boostTarget, boostActual, coolant, oil, dsgOil, knock3, timing = if (load > 60) 4.5 else 14.0 + wob / 6,
            )
        }

        private fun ease(x: Double): Double { val k = x.coerceIn(0.0, 1.0); return 1 - (1 - k) * (1 - k) }

        /** Все демо-значения одного мгновения: шина CAN, OBD двигателя, группы TP2.0 двигателя и коробки. */
        fun values(s: Sample, odo: Double, fuel: Double, at: Long): List<Pair<ReadKey, Double>> = buildList {
        fun put(ecu: String, pid: Int, v: Double) { add(ReadKey(ecu, pid) to v) }
        val can = CanPids.CAN_ECU
        put(can, CanPids.RPM, s.rpm)
        put(can, CanPids.SPEED, s.speed)
        put(can, CanPids.SELECTOR, s.selector.toDouble())
        put(can, CanPids.BRAKE, if (s.brake) 1.0 else 0.0)
        put(can, CanPids.COOLANT, s.coolant)
        put(can, CanPids.VOLTAGE, 14.1 + sin(at / 4000.0) * 0.08)
        put(can, CanPids.OUTSIDE, 4.5)
        put(can, CanPids.OIL, s.oil)
        put(can, CanPids.BOOST, s.boostActual / 1000)
        put(can, CanPids.FUEL, fuel)
        put(can, CanPids.ODOMETER, odo)
        put(can, CanPids.DOORS, 0.0)
        put(can, CanPids.STEERING, sin(at / 3000.0) * 12)
        val obd = "7E8"
        put(obd, 0x0C, s.rpm)
        put(obd, 0x0D, s.speed)
        put(obd, 0x05, s.coolant)
        put(obd, 0x04, s.load)
        put(obd, 0x11, s.throttle)
        put(obd, 0x0F, 18.0)
        put(obd, 0x0E, s.timing)
        put(obd, 0x0B, s.boostActual / 10)
        put(obd, 0x10, s.rpm / 760 * 2.1 * (0.4 + s.load / 100))
        put(obd, 0x42, 14.1)
        val e = TpPids.ENGINE
        put(e, TpPids.pid(115, 1), s.rpm)
        put(e, TpPids.pid(115, 3), s.boostTarget)
        put(e, TpPids.pid(115, 4), s.boostActual)
        for (cyl in 1..4) put(e, TpPids.pid(20, cyl), if (cyl == 3) s.knock3 else 0.0)
        val g = TpPids.GEARBOX
        put(g, TpPids.pid(11, 1), s.dsgOil)
        put(g, TpPids.pid(22, 1), CanPids.selectorText(s.selector.toDouble()).first().code.toDouble())
        if (s.gear > 0) put(g, TpPids.pid(22, 2), ('0' + s.gear).code.toDouble())
        }
    }
}
