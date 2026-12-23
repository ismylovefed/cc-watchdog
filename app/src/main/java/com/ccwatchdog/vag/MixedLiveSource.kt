package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.Mode01Parser
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.PollTarget
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Смешанный экран («все источники», `DashPage.ecu == null` с приборами TP2.0 или щитка): один адаптер, источники
 * по кругу. Пока открыт канал TP2.0 к блоку, OBD-запросы и DID щитка уходят в нём же сырыми кадрами
 * ([Tp20GroupReader.aside], [RawCan]) — канал не закрывается, цикл ≈ 0,33 с на группу + 0,1 с на PID/DID + 0,2 с
 * на каждое переключение заголовка. Два блока TP2.0 на одном экране — сеансы по очереди (медленно: открытие/закрытие
 * канала ≈ 2 с). Без TP2.0 — UDS щитка и OBD чередуются в обычном режиме адаптера.
 * Не проверено на машине (08.11.2026): отвечает ли двигатель по OBD при открытом к нему канале TP2.0.
 */
class MixedLiveSource(
    private val scope: CoroutineScope,
    private val engine: LiveDataEngine,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun start() {
        scope.launch {
            engine.target.map { t -> t?.takeIf { isMixed(it) } }.distinctUntilChanged().collectLatest { t ->
                if (t == null) return@collectLatest
                while (coroutineContext.isActive) {
                    val res = engine.exclusive { proto -> cycle(proto, t) }
                    if (res == null || res.isFailure) delay(2000)
                }
            }
        }
    }

    private fun obdKeys(t: PollTarget): List<ReadKey> {
        val d = engine.state.value.discovery
        return t.keys.filter {
            it.ecu !in TpPids.ECUS && it.ecu != ClusterPids.ECU && it.pid in Pids.all &&
                (!d.done || d.ecus.isEmpty() || it.pid in d.supported(it.ecu))
        }
    }

    private fun didKeys(t: PollTarget) = t.keys.filter { it.ecu == ClusterPids.ECU && ClusterPids.did(it.pid) != null }

    /** Один проход всех источников экрана (для TP2.0 — до смены экрана); ошибка — канал/настройка не открылись или связь потеряна. */
    internal suspend fun cycle(proto: AdapterProtocol, t: PollTarget): Result<Unit> {
        val tpEcus = t.keys.map { it.ecu }.filter { it in TpPids.ECUS }.distinct()
        val obd = obdKeys(t)
        val dids = didKeys(t)
        if (tpEcus.isEmpty()) {
            engine.setSourceError(null)
            return clusterAndObd(proto, obd, dids, maxDurationMs = null)
        }
        for (ecu in tpEcus) {
            val groups = t.keys.filter { it.ecu == ecu }.mapNotNull { TpPids.group(it.pid) }.distinct().sorted()
            val allTiers = groups.map { com.ccwatchdog.obd.protocol.PollPriority.tierOfGroup(ecu, it) } +
                obd.map(com.ccwatchdog.obd.protocol.PollPriority::tierOfKey) +
                dids.map(com.ccwatchdog.obd.protocol.PollPriority::tierOfKey)
            val schedule = com.ccwatchdog.obd.protocol.PollPriority.Schedule(allTiers)
            var ambient: Double? = null
            val loggedGroups = mutableSetOf<Int>()
            val r = Tp20GroupReader(proto, log).session(TpPids.address(ecu)) { s ->
                engine.setSourceError(null)
                // Атмосферное давление для избыточного наддува — один раз, сырым OBD-кадром внутри канала.
                if (t.keys.any { it.pid == TpPids.pid(115, TpPids.BOOST_GAUGE) }) {
                    ambient = s.aside(0x7E0, 0x7E8) { p -> (RawCan.obd(p, 0x33) as? AdapterResponse.Lines)?.let { Mode01Parser.parse(it.lines, 0x33).firstOrNull()?.data?.firstOrNull()?.times(10.0) } }
                }
                do {
                    val due = schedule.nextDue(clock())
                    for (g in groups) {
                        if (com.ccwatchdog.obd.protocol.PollPriority.tierOfGroup(ecu, g) in due) {
                            GroupPublisher.publish(engine, ecu, t.keys, s.read(g), ambient, clock(), log, loggedGroups)
                        }
                    }
                    val dueObd = obd.filter { com.ccwatchdog.obd.protocol.PollPriority.tierOfKey(it) in due }
                    dueObd.groupBy { it.ecu }.forEach { (ecuId, keys) ->
                        val req = LiveDataEngine.requestId(ecuId)?.toInt(16) ?: return@forEach
                        s.aside(req, ecuId.toInt(16)) { p -> for (k in keys) engine.recordObd(k.pid, RawCan.obd(p, k.pid), listOf(k)) }
                    }
                    val dueDids = dids.filter { com.ccwatchdog.obd.protocol.PollPriority.tierOfKey(it) in due }
                    if (dueDids.isNotEmpty()) {
                        val m = VagModules.ALL.first { it.address == 0x17 }
                        s.aside(m.udsRequest, m.udsResponse) { p ->
                            for (k in dueDids) {
                                val def = ClusterPids.BY_PID.getValue(k.pid)
                                RawCan.uds22(p, def.did!!)?.takeIf { it.isNotEmpty() }?.let { d -> engine.external(k, def.decode(d), clock(), d.joinToString(" ") { "%02X".format(it) }) }
                            }
                        }
                    }
                } while (tpEcus.size == 1 && coroutineContext.isActive)
            }
            if (r.isFailure) {
                val err = r.exceptionOrNull()!!
                if (err is Tp20GroupReader.Disconnected) return Result.failure(err)
                val label = if (ecu == TpPids.GEARBOX) "коробка 02" else "двигатель 01"
                val msg = "TP2.0 ($label): ${err.message ?: "канал не открылся"}"
                log.error(msg)
                engine.setSourceError(msg)
                // На машине без TP2.0 (или при временном отказе) опрашиваем OBD/щиток, но периодически повторяем TP2.0.
                if (tpEcus.size == 1 && (obd.isNotEmpty() || dids.isNotEmpty())) {
                    return clusterAndObd(proto, obd, dids, maxDurationMs = FALLBACK_MS)
                }
                return Result.failure(err)
            }
        }
        return Result.success(Unit)
    }

    /** Без TP2.0: UDS щитка в обычном режиме адаптера, OBD — переключением заголовка на блок. */
    private suspend fun clusterAndObd(proto: AdapterProtocol, obd: List<ReadKey>, dids: List<ReadKey>, maxDurationMs: Long? = null): Result<Unit> {
        val m = VagModules.ALL.first { it.address == 0x17 }
        val uds = UdsClient(proto)
        if (!uds.open(m)) return Result.failure(IllegalStateException("адаптер не принял настройки UDS"))
        proto.send("ATST32", 2000, 1)
        val startedAt = clock()
        try {
            while (coroutineContext.isActive) {
                for (k in dids) {
                    val def = ClusterPids.BY_PID.getValue(k.pid)
                    when (val r = uds.readDid(def.did!!)) {
                        is UdsResult.Ok -> r.payload.drop(3).toIntArray().takeIf { it.isNotEmpty() }?.let { d -> engine.external(k, def.decode(d), clock(), d.joinToString(" ") { "%02X".format(it) }) }
                        UdsResult.Disconnected -> return Result.failure(Tp20GroupReader.Disconnected())
                        else -> Unit
                    }
                }
                obd.groupBy { it.ecu }.forEach { (ecuId, keys) ->
                    val req = LiveDataEngine.requestId(ecuId) ?: return@forEach
                    proto.send("ATSH$req", 2000, 1); proto.send("ATCRA$ecuId", 2000, 1)
                    for (k in keys) {
                        val r = proto.send("01%02X1".format(k.pid), 1500, 0)
                        if (r is AdapterResponse.Disconnected) return Result.failure(Tp20GroupReader.Disconnected())
                        engine.recordObd(k.pid, r, listOf(k))
                    }
                    proto.send("ATSH%03X".format(m.udsRequest), 2000, 1); proto.send("ATCRA%03X".format(m.udsResponse), 2000, 1)
                }
                if (dids.isEmpty() && obd.isEmpty()) delay(500)
                if (maxDurationMs != null && clock() - startedAt >= maxDurationMs) break
            }
            return Result.success(Unit)
        } finally {
            withContext(NonCancellable) { runCatching { uds.close() } }
        }
    }

    companion object {
        const val FALLBACK_MS = 15_000L

        /** Экран «все источники» с приборами TP2.0 или щитка — иначе им занимаются движок OBD и GroupLiveSource/ClusterLiveSource. */
        fun isMixed(t: PollTarget) = t.ecu == null && t.keys.any { it.ecu in TpPids.ECUS || it.ecu == ClusterPids.ECU }
    }
}
