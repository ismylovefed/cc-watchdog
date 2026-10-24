package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.protocol.Mode01Parser
import com.ccwatchdog.obd.protocol.Pids
import kotlin.math.abs

/** Пара «поле группы двигателя — стандартный PID OBD-II» для сверки формулы типа поля. */
data class CheckPair(val name: String, val group: Int, val field: Int, val pid: Int, val tolerance: Double, val relative: Boolean)

/** Итог сверки одной пары. [obd] — среднее до и после чтения групп. */
data class CheckRow(val pair: CheckPair, val group: Double?, val obd: Double?, val raw: String?) {
    val ok: Boolean? get() {
        val g = group ?: return null
        val o = obd ?: return null
        val diff = abs(g - o)
        return if (pair.relative) diff <= abs(o) * pair.tolerance else diff <= pair.tolerance
    }
}

/**
 * Сверка формул групп двигателя с OBD-II: OBD → группы TP2.0 → OBD, на ХХ значения стоят — сравнение честное.
 * Пары — по дампам этой машины 24.10.2026 (группа 1: ОЖ; 3: обороты, MAF, угол; 4: напряжение, впуск).
 * Только чтение: сервис 01 и KWP 21.
 */
class FormulaCheck(private val proto: AdapterProtocol, private val log: ExchangeLog) {

    suspend fun run(supported: Set<Int>): Result<List<CheckRow>> {
        val pairs = PAIRS.filter { it.pid in supported }
        val before = readObd(pairs.map { it.pid }.distinct())
        val groups = pairs.map { it.group }.distinct().sorted()
        val reads = Tp20GroupReader(proto, log).session(0x01) { s -> groups.associateWith { s.read(it) } }
        val tp = reads.getOrElse { return Result.failure(it) }
        // Канал TP2.0 закрыт, адаптер вернулся в обычный режим; заголовки — снова 7DF.
        proto.send("ATSH7DF", 2000, 1)
        val after = readObd(pairs.map { it.pid }.distinct())
        return Result.success(
            pairs.map { p ->
                val f = (tp[p.group] as? GroupRead.Ok)?.fields?.getOrNull(p.field - 1)
                val obd = listOfNotNull(before[p.pid], after[p.pid]).takeIf { it.isNotEmpty() }?.average()
                CheckRow(p, f?.number, obd, f?.raw)
            },
        )
    }

    private suspend fun readObd(pids: List<Int>): Map<Int, Double> {
        proto.send("ATH1", 2000, 1)
        val out = mutableMapOf<Int, Double>()
        for (pid in pids) {
            val r = proto.send("01%02X".format(pid), 2000, 0) as? AdapterResponse.Lines ?: continue
            val f = Mode01Parser.parse(r.lines, pid).let { fs -> fs.firstOrNull { it.ecu == "7E8" } ?: fs.firstOrNull() } ?: continue
            Pids.decode(Pids.all.getValue(pid), f.data)?.let { out[pid] = it }
        }
        return out
    }

    companion object {
        val PAIRS = listOf(
            CheckPair("Обороты", 3, 1, 0x0C, 0.05, relative = true),
            CheckPair("Расход воздуха", 3, 2, 0x10, 0.15, relative = true),
            CheckPair("Угол зажигания", 3, 4, 0x0E, 2.0, relative = false),
            CheckPair("Охлаждающая жидкость", 1, 2, 0x05, 2.0, relative = false),
            CheckPair("Напряжение", 4, 2, 0x42, 0.4, relative = false),
            CheckPair("Впускной воздух", 4, 4, 0x0F, 3.0, relative = false),
        )
    }
}
