package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Приборы из групп TP2.0: пока на экране «Приборы» открыт экран блока [TpPids.ENGINE] / [TpPids.GEARBOX],
 * держит канал TP2.0 и по кругу читает нужные группы (только 21 xx). Значения идут в те же показания,
 * что и OBD. Экран сменился — канал закрывается, адаптер возвращается к OBD.
 */
class GroupLiveSource(
    private val scope: CoroutineScope,
    private val engine: LiveDataEngine,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun start() {
        scope.launch {
            engine.target.map { t -> t?.takeIf { it.ecu in TpPids.ECUS } }.distinctUntilChanged().collectLatest { t ->
                if (t == null) return@collectLatest
                val ecu = t.ecu!!
                val label = if (ecu == TpPids.GEARBOX) "коробка 02" else "двигатель 01"
                val groups = t.keys.mapNotNull { TpPids.group(it.pid) }.distinct().sorted()
                if (groups.isEmpty()) return@collectLatest
                var lastErr: String? = null
                while (coroutineContext.isActive) {
                    val loggedGroups = mutableSetOf<Int>()
                    val res = engine.exclusive { proto ->
                        // Атмосферное давление для избыточного наддува — один раз перед каналом (OBD 0133, только чтение).
                        if (t.keys.any { it.pid == TpPids.pid(115, TpPids.BOOST_GAUGE) }) ambient = readAmbient(proto)
                        Tp20GroupReader(proto, log).session(TpPids.address(ecu)) { s ->
                            lastErr = null
                            engine.setSourceError(null)
                            val schedule = com.ccwatchdog.obd.protocol.PollPriority.Schedule(
                                groups.map { com.ccwatchdog.obd.protocol.PollPriority.tierOfGroup(ecu, it) },
                            )
                            while (coroutineContext.isActive) {
                                val due = schedule.nextDue(clock())
                                for (g in groups) {
                                    if (com.ccwatchdog.obd.protocol.PollPriority.tierOfGroup(ecu, g) in due) {
                                        GroupPublisher.publish(engine, ecu, t.keys, s.read(g), ambient, clock(), log, loggedGroups)
                                    }
                                }
                            }
                        }
                    }
                    if (res != null && res.isFailure) {
                        val err = res.exceptionOrNull()
                        if (err !is Tp20GroupReader.Disconnected) {
                            val msg = "TP2.0 ($label): ${err?.message ?: "канал не открылся"}"
                            if (msg != lastErr) {
                                lastErr = msg
                                log.error(msg)
                            }
                            engine.setSourceError(msg)
                        }
                    }
                    // Нет связи или канал не открылся — подождать и попробовать снова, пока экран открыт.
                    if (res == null || res.isFailure) delay(2000)
                }
            }
        }
    }

    /** Атмосферное давление, мбар (OBD 0133 в кПа). */
    private var ambient: Double? = null

    private suspend fun readAmbient(proto: com.ccwatchdog.obd.elm.AdapterProtocol): Double? {
        val r = proto.send("0133", 2000, 0) as? com.ccwatchdog.obd.elm.AdapterResponse.Lines ?: return ambient
        val f = com.ccwatchdog.obd.protocol.Mode01Parser.parse(r.lines, 0x33).firstOrNull() ?: return ambient
        return f.data.firstOrNull()?.let { it * 10.0 } ?: ambient
    }

}

/** Значения группы → показания движка (прямые поля и расчётные, например избыточный наддув по [ambient]). */
internal object GroupPublisher {
    fun publish(
        engine: LiveDataEngine,
        ecu: String,
        keys: Set<ReadKey>,
        r: GroupRead,
        ambient: Double?,
        now: Long,
        log: ExchangeLog? = null,
        loggedGroups: MutableSet<Int>? = null,
    ) {
        val addr = TpPids.address(ecu)
        val ok = when (r) {
            is GroupRead.Ok -> r
            is GroupRead.Negative -> {
                if (loggedGroups?.add(r.group) != false) {
                    log?.info("TP2.0 %02X группа %03d: отказ %02X (%s)".format(addr, r.group, r.code, KwpGroups.negativeText(r.code)))
                }
                return
            }
            is GroupRead.Failed -> {
                if (loggedGroups?.add(r.group) != false) {
                    log?.info("TP2.0 %02X группа %03d: %s".format(addr, r.group, r.reason))
                }
                return
            }
        }
        keys.filter { it.ecu == ecu && TpPids.group(it.pid) == r.group }.forEach { k ->
            if (TpPids.isDerived(k.pid)) {
                TpPids.derived(k.pid, ok.fields, ambient)?.let { engine.external(ReadKey(ecu, k.pid), it, now, "расчёт") }
                return@forEach
            }
            val fieldIdx = TpPids.field(k.pid)
            val f = ok.fields.getOrNull(fieldIdx - 1) ?: return@forEach
            val v = TpPids.value(k.pid, f)
            if (v != null) {
                engine.external(ReadKey(ecu, k.pid), v, now, f.raw)
            } else if (loggedGroups?.add(r.group) != false) {
                log?.info("TP2.0 %02X группа %03d.%d: не разобрано [${f.raw}]".format(addr, r.group, fieldIdx))
            }
        }
    }
}
