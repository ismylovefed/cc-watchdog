package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.ReadKey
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
 * Приборы щитка 17 по UDS (22 xxxx, только чтение): пока на «Приборах» открыт экран [ClusterPids.ECU], адаптер настроен на
 * щиток и выбранные DID читаются по кругу. Значения идут в те же показания, что OBD/CAN/TP2.0. Экран сменился —
 * адаптер возвращается к OBD ([UdsClient.close]). Согласие владельца на чтение блока 17 — 07.11.2026.
 */
class ClusterLiveSource(
    private val scope: CoroutineScope,
    private val engine: LiveDataEngine,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun start() {
        scope.launch {
            engine.target.map { t -> t?.takeIf { it.ecu == ClusterPids.ECU } }.distinctUntilChanged().collectLatest { t ->
                if (t == null) return@collectLatest
                val keys = t.keys.filter { it.ecu == ClusterPids.ECU && ClusterPids.did(it.pid) != null }
                if (keys.isEmpty()) return@collectLatest
                while (coroutineContext.isActive) {
                    val res = engine.exclusive { proto -> poll(proto, keys, clock) { k, v, at, raw -> engine.external(k, v, at, raw) } }
                    if (res != true) delay(2000)
                }
            }
        }
    }

    companion object {
    /** true — цикл закончился по отмене (экран сменился); false — адаптер не принял настройки или связь потеряна. */
    internal suspend fun poll(proto: AdapterProtocol, keys: List<ReadKey>, clock: () -> Long, publish: (ReadKey, Double, Long, String) -> Unit): Boolean {
        val module = VagModules.ALL.first { it.address == 0x17 }
        val uds = UdsClient(proto)
        try {
            if (!uds.open(module)) return false
            // Щиток отвечает быстро; на молчание — короткое ожидание, чтобы не стоять по секунде.
            proto.send("ATST32", 2000, 1)
            while (coroutineContext.isActive) {
                for (k in keys) {
                    val def = ClusterPids.BY_PID[k.pid] ?: continue
                    when (val r = uds.readDid(def.did!!)) {
                        is UdsResult.Ok -> {
                            val data = r.payload.drop(3).toIntArray()
                            if (data.isNotEmpty()) {
                                publish(k, def.decode(data), clock(), data.joinToString(" ") { "%02X".format(it) })
                            }
                        }
                        UdsResult.Disconnected -> return false
                        is UdsResult.Negative, is UdsResult.NoAnswer -> Unit
                    }
                }
            }
            return true
        } finally {
            withContext(NonCancellable) { runCatching { uds.close() } }
        }
    }
    }
}
