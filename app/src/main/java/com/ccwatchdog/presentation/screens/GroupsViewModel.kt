package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.CapabilityEntity
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.vag.GroupRead
import com.ccwatchdog.vag.KwpGroups
import com.ccwatchdog.vag.Tp20GroupReader
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GroupsUi(
    val address: Int = 0x02,
    val groups: String = PRESETS.getValue(0x02).first().second,
    val running: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
    val results: Map<Int, GroupRead> = emptyMap(),
    /** Для какого блока [results]. */
    val resultsAddress: Int? = null,
    val trace: List<String> = emptyList(),
    val readAt: Long? = null,
)

/** Наборы групп: подписи — по источникам из docs/research (для CDAB/0AM не сверены). */
val PRESETS: Map<Int, List<Pair<String, String>>> = mapOf(
    0x01 to listOf("Основные" to "1, 3, 14, 20, 115", "Все 1–255" to "1-255"),
    0x02 to listOf("Сцепления" to "95, 96, 97, 115, 116, 117", "Мехатроник и передача" to "11, 22", "Все 1–255" to "1-255"),
)

/** Чтение групп измерений блоков 01/02 по TP2.0 (только 21 xx). Опрос приборов на это время приостановлен. */
class GroupsViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val _ui = MutableStateFlow(GroupsUi())
    val ui: StateFlow<GroupsUi> = _ui
    private var job: Job? = null

    fun setAddress(a: Int) {
        if (_ui.value.running) return
        _ui.value = _ui.value.copy(address = a, groups = PRESETS.getValue(a).first().second)
    }

    fun setGroups(s: String) { _ui.value = _ui.value.copy(groups = s) }

    fun stop() { job?.cancel() }

    fun read() {
        val u = _ui.value
        if (u.running || wa.session.state.value.phase != Phase.READY) return
        val list = KwpGroups.parseList(u.groups)
        if (list.isEmpty()) {
            _ui.value = u.copy(error = "не указаны группы (1–255)")
            return
        }
        job = viewModelScope.launch {
            _ui.value = u.copy(running = true, progress = "открытие канала…", error = null, results = emptyMap(), resultsAddress = u.address, trace = emptyList())
            var reader: Tp20GroupReader? = null
            val res = try {
                wa.liveData.exclusive { proto ->
                    val r = Tp20GroupReader(proto, wa.exchangeLog).also { reader = it }
                    r.session(u.address) { s ->
                        list.forEachIndexed { i, g ->
                            _ui.value = _ui.value.copy(progress = "группа $g (${i + 1} из ${list.size})")
                            val read = s.read(g)
                            _ui.value = _ui.value.copy(results = _ui.value.results + (g to read))
                        }
                    }
                }
            } finally {
                _ui.value = _ui.value.copy(running = false, progress = null, trace = reader?.trace.orEmpty().toList(), readAt = System.currentTimeMillis())
            }
            val results = _ui.value.results
            val error = when {
                res == null -> "нет связи с адаптером"
                res.isFailure -> res.exceptionOrNull()?.message ?: "ошибка"
                else -> null
            }
            _ui.value = _ui.value.copy(error = error)
            saveCapability(u.address, results, error)
        }
    }

    private suspend fun saveCapability(address: Int, results: Map<Int, GroupRead>, error: String?) {
        val ok = results.values.count { it is GroupRead.Ok }
        wa.database.vag().upsertCapability(
            CapabilityEntity(
                "adapter.tp20_groups.%02X".format(address),
                "VIECAR: TP2.0 (ELM, протокол B), группы блока %02X".format(address),
                if (ok > 0) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name,
                error ?: "прочитано групп: $ok из ${results.size}",
                System.currentTimeMillis(),
            ),
        )
    }

    fun report(): Pair<String, String> {
        val u = _ui.value
        val text = buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — группы измерений, блок %02X (TP2.0, только чтение 21 xx)".format(u.resultsAddress ?: u.address))
            u.readAt?.let { appendLine("Время: " + SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date(it))) }
            appendLine("Формулы — таблица blafusel, на этой машине не сверены; рядом исходные байты (тип A B).")
            u.error?.let { appendLine("Ошибка: $it") }
            u.trace.forEach { appendLine("· $it") }
            appendLine()
            u.results.toSortedMap().forEach { (g, r) -> appendLine(lineFor(r)) }
            if (u.resultsAddress == 0x02) {
                val (k1, k2) = KwpGroups.clutchReserve(u.results)
                val (g1, g2) = KwpGroups.clutchGap(u.results)
                fun mm(v: Double?) = v?.let { "%.1f мм".format(it) } ?: "—"
                appendLine()
                appendLine("По SSP 94, не сверено: запас хода (97.2−96.3 / 117.2−116.3, > 1 мм) K1 ${mm(k1)}, K2 ${mm(k2)}; зазор (95.1−97.1 / 115.1−117.1, > 2 мм) K1 ${mm(g1)}, K2 ${mm(g2)}")
            }
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "ccwatchdog-groups-%02X-$stamp.txt".format(u.resultsAddress ?: u.address) to text
    }

    companion object {
        fun lineFor(r: GroupRead) = "%03d: ".format(r.group) + when (r) {
            is GroupRead.Ok -> r.fields.joinToString(" | ") { "${it.display} [${it.raw}]" }
            is GroupRead.Negative -> KwpGroups.negativeText(r.code)
            is GroupRead.Failed -> r.reason
        }
    }
}
