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
import com.ccwatchdog.data.VehicleStore
import com.ccwatchdog.vehicle.VinDecoder
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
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
    /** Идёт непрерывная запись ([GroupsViewModel.record]). */
    val recording: Boolean = false,
    /** Готова запись для отправки: число строк. */
    val recorded: Int? = null,
    /** Итог сверки формул двигателя с OBD. */
    val check: List<com.ccwatchdog.vag.CheckRow>? = null,
    /** Ошибки блока по KWP 18: (блок, результат). */
    val dtcs: Pair<Int, com.ccwatchdog.vag.KwpDtcRead>? = null,
)

const val CLUTCH_GROUPS = "95, 96, 97, 115, 116, 117"
/** Предел одной записи: 10 минут (≈ 1500–2000 строк). */
private const val MAX_RECORD_MS = 10 * 60_000L
/** Кнопка на экране DSG: температура масла (11), селектор и передача (22), сцепления. */
const val GEARBOX_GROUPS = "11, 22, 26, $CLUTCH_GROUPS"
private const val KEY_HISTORY = "history"

/** Наборы групп: подписи — по источникам из docs/research (для CDAB/0AM не сверены). */
val PRESETS: Map<Int, List<Pair<String, String>>> = mapOf(
    0x01 to listOf("Разгон" to "3, 20, 115", "Основные" to "1, 3, 14, 20, 115", "Заслонки (142 → 15, 16)" to "15, 16", "Все 1–127" to "1-127"),
    0x02 to listOf("Сцепления" to CLUTCH_GROUPS, "Масло и передача" to "11, 22", "Условия ошибок (235–254)" to "235-254", "Все 1–127" to "1-127"),
)

/** Одна проверка сцеплений: запас хода и зазор K1/K2, мм (по SSP 94). */
data class ClutchRecord(val at: Long, val k1Reserve: Double?, val k2Reserve: Double?, val k1Gap: Double?, val k2Gap: Double?, val carId: String? = null) {
    companion object {
        private fun org.json.JSONObject.num(k: String) = if (isNull(k) || !has(k)) null else getDouble(k)

        fun toJson(list: List<ClutchRecord>): String = org.json.JSONArray().apply {
            list.forEach { r ->
                put(
                    org.json.JSONObject().put("at", r.at)
                        .put("k1r", r.k1Reserve ?: org.json.JSONObject.NULL).put("k2r", r.k2Reserve ?: org.json.JSONObject.NULL)
                        .put("k1g", r.k1Gap ?: org.json.JSONObject.NULL).put("k2g", r.k2Gap ?: org.json.JSONObject.NULL)
                        .put("carId", r.carId ?: org.json.JSONObject.NULL),
                )
            }
        }.toString()

        fun fromJson(s: String?): List<ClutchRecord> = runCatching {
            val a = org.json.JSONArray(s ?: return emptyList())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                ClutchRecord(
                    o.getLong("at"), o.num("k1r"), o.num("k2r"), o.num("k1g"), o.num("k2g"),
                    o.optString("carId").takeIf { !o.isNull("carId") && it.isNotBlank() },
                )
            }
        }.getOrDefault(emptyList())
    }
}

/** Чтение групп измерений блоков 01/02 по TP2.0 (только 21 xx). Опрос приборов на это время приостановлен. */
class GroupsViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val _ui = kotlinx.coroutines.flow.MutableStateFlow(GroupsUi())
    val ui: kotlinx.coroutines.flow.StateFlow<GroupsUi> = _ui
    private var job: Job? = null

    fun setAddress(a: Int) {
        if (_ui.value.running) return
        _ui.value = _ui.value.copy(address = a, groups = PRESETS.getValue(a).first().second)
    }

    fun setGroups(s: String) { _ui.value = _ui.value.copy(groups = s) }

    fun stop() { job?.cancel() }

    private val prefs = app.getSharedPreferences("clutch", android.content.Context.MODE_PRIVATE)
    private val allHistory = kotlinx.coroutines.flow.MutableStateFlow(ClutchRecord.fromJson(prefs.getString(KEY_HISTORY, null)))
    /** Прошлые проверки сцеплений текущего автомобиля, новые первыми. */
    val history: kotlinx.coroutines.flow.StateFlow<List<ClutchRecord>> = combine(allHistory, wa.vehicle.activeCarId) { list, _ ->
        list.filter { wa.vehicle.belongsToActive(it.carId) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, allHistory.value.filter { wa.vehicle.belongsToActive(it.carId) })

    /** Проверка коробки: блок 02, группы 11, 22, 95–97 и 115–117. */
    fun readClutch() {
        if (_ui.value.running) return
        _ui.value = _ui.value.copy(address = 0x02, groups = GEARBOX_GROUPS)
        read()
    }

    /** Условия двух последних ошибок DSG (SSP 94, группы 235–254, только 21 xx). */
    fun readFaultConditions() {
        if (_ui.value.running) return
        _ui.value = _ui.value.copy(address = 0x02, groups = "235-254")
        read()
    }

    private fun saveClutch(carId: String, results: Map<Int, GroupRead>) {
        val (k1, k2) = KwpGroups.clutchReserve(results)
        val (g1, g2) = KwpGroups.clutchGap(results)
        if (k1 == null && k2 == null && g1 == null && g2 == null) return
        val list = (listOf(ClutchRecord(System.currentTimeMillis(), k1, k2, g1, g2, carId)) + allHistory.value).take(60)
        allHistory.value = list
        prefs.edit().putString(KEY_HISTORY, ClutchRecord.toJson(list)).apply()
    }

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
                            learnVehicle(u.address, read)
                            if (u.address == 0x02 && g == 11) {
                                wa.dsgOilCollector.onGroup11((read as? GroupRead.Ok)?.fields?.firstOrNull())
                            }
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
            saveCapability(wa.vehicle.activeCarId.value, u.address, results, error)
            if (u.address == 0x02) saveClutch(wa.vehicle.activeCarId.value, results)
        }
    }

    private var recording: Pair<String, String>? = null

    /**
     * Непрерывная запись: группы читаются по кругу, пока не нажата «Стоп» (не дольше [MAX_RECORD_MS]).
     * Каждое чтение — строка CSV со временем от начала. Только 21 xx, как и [read].
     */
    fun record() {
        val u = _ui.value
        if (u.running || wa.session.state.value.phase != Phase.READY) return
        val list = KwpGroups.parseList(u.groups)
        if (list.isEmpty() || list.size > 6) {
            _ui.value = u.copy(error = "для записи укажите от 1 до 6 групп — иначе обновление будет слишком редким")
            return
        }
        val rows = mutableListOf<String>()
        val start = System.currentTimeMillis()
        job = viewModelScope.launch {
            _ui.value = u.copy(running = true, recording = true, recorded = null, progress = "открытие канала…", error = null, results = emptyMap(), resultsAddress = u.address, trace = emptyList())
            var reader: Tp20GroupReader? = null
            try {
                val res = wa.liveData.exclusive { proto ->
                    val r = Tp20GroupReader(proto, wa.exchangeLog).also { reader = it }
                    r.session(u.address) { s ->
                        while (System.currentTimeMillis() - start < MAX_RECORD_MS) {
                            for (g in list) {
                                val read = s.read(g)
                                learnVehicle(u.address, read)
                                if (u.address == 0x02 && g == 11) {
                                    wa.dsgOilCollector.onGroup11((read as? GroupRead.Ok)?.fields?.firstOrNull())
                                }
                                val t = System.currentTimeMillis() - start
                                rows += csvRow(t, read)
                                _ui.value = _ui.value.copy(
                                    results = _ui.value.results + (g to read),
                                    progress = "запись %d:%02d · строк %d".format(t / 60000, t / 1000 % 60, rows.size),
                                )
                            }
                        }
                    }
                }
                _ui.value = _ui.value.copy(error = if (res == null) "нет связи с адаптером" else res.exceptionOrNull()?.message)
            } finally {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(start))
                recording = "ccwatchdog-record-%02X-$stamp.csv".format(u.address) to buildString {
                    appendLine("# CC Watchdog ${BuildConfig.VERSION_NAME}, блок %02X, группы ${list.joinToString(" ")}, начало ${SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date(start))}".format(u.address))
                    appendLine("# Формулы не сверены на этой машине; raw — исходные байты (тип A B).")
                    appendLine("t_s;group;f1;f2;f3;f4;f5;f6;f7;f8;raw")
                    rows.forEach { appendLine(it) }
                }
                _ui.value = _ui.value.copy(running = false, recording = false, progress = null, recorded = rows.size, trace = reader?.trace.orEmpty().toList(), readAt = System.currentTimeMillis())
            }
        }
    }

    /** Ошибки выбранного блока (KWP 18 по TP2.0) — только чтение, стирания нет. */
    fun readDtcs() {
        val u = _ui.value
        if (u.running || wa.session.state.value.phase != Phase.READY) return
        job = viewModelScope.launch {
            _ui.value = u.copy(running = true, progress = "чтение ошибок блока %02X…".format(u.address), error = null, dtcs = null)
            try {
                val res = wa.liveData.exclusive { proto -> Tp20GroupReader(proto, wa.exchangeLog).session(u.address) { it.readDtcs() } }
                _ui.value = when {
                    res == null -> _ui.value.copy(error = "нет связи с адаптером")
                    res.isFailure -> _ui.value.copy(error = res.exceptionOrNull()?.message)
                    else -> _ui.value.copy(dtcs = u.address to res.getOrThrow())
                }
            } finally {
                _ui.value = _ui.value.copy(running = false, progress = null)
            }
        }
    }

    /** Сверка формул групп двигателя со стандартными PID OBD (на холостом ходу). */
    fun checkFormulas() {
        val u = _ui.value
        if (u.running || wa.session.state.value.phase != Phase.READY) return
        val supported = wa.liveData.state.value.discovery.supported("7E8")
        job = viewModelScope.launch {
            _ui.value = u.copy(running = true, progress = "сверка: OBD → группы → OBD…", error = null, check = null)
            try {
                val res = wa.liveData.exclusive { com.ccwatchdog.vag.FormulaCheck(it, wa.exchangeLog).run(supported) }
                _ui.value = when {
                    res == null -> _ui.value.copy(error = "нет связи с адаптером")
                    res.isFailure -> _ui.value.copy(error = res.exceptionOrNull()?.message)
                    else -> _ui.value.copy(check = res.getOrNull())
                }
            } finally {
                _ui.value = _ui.value.copy(running = false, progress = null)
            }
        }
    }

    fun checkReport(): Pair<String, String>? {
        val rows = _ui.value.check ?: return null
        val text = buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — сверка формул групп двигателя с OBD-II (ХХ)")
            rows.forEach { r ->
                appendLine("%s: группа %d.%d = %s [%s] · OBD PID %02X = %s → %s".format(
                    r.pair.name, r.pair.group, r.pair.field, r.group?.let { "%.2f".format(it) } ?: "—", r.raw ?: "", r.pair.pid,
                    r.obd?.let { "%.2f".format(it) } ?: "—",
                    when (r.ok) { true -> "совпадает"; false -> "РАСХОДИТСЯ"; null -> "нет данных" },
                ))
            }
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "ccwatchdog-check-$stamp.txt" to text
    }

    /** Тексты из групп → данные об автомобиле: VIN (двигатель, гр. 81), тип коробки (DSG, гр. 41). */
    private fun learnVehicle(address: Int, r: GroupRead) {
        val texts = (r as? GroupRead.Ok)?.fields?.mapNotNull { it.text } ?: return
        for (t in texts) {
            VinDecoder.find(t)?.let { wa.vehicle.setVin(it, "блок %02X, группа %d".format(address, r.group)) }
            if (address == 0x02) VehicleStore.gearboxFromText(t)?.let(wa.vehicle::setGearbox)
        }
    }

    /** Последняя запись (имя файла, CSV) — для «Отправить запись…». */
    fun recordingFile(): Pair<String, String>? = recording

    private fun csvRow(tMs: Long, r: GroupRead): String {
        val values = when (r) {
            is GroupRead.Ok -> r.fields.map { it.display.replace(';', ',') }
            is GroupRead.Negative -> listOf(KwpGroups.negativeText(r.code))
            is GroupRead.Failed -> listOf(r.reason)
        }
        val raw = (r as? GroupRead.Ok)?.fields?.joinToString(" ") { it.raw }.orEmpty()
        return "%.2f;%d;".format(Locale.US, tMs / 1000.0, r.group) + (values + List((8 - values.size).coerceAtLeast(0)) { "" }).take(8).joinToString(";") + ";" + raw
    }

    private suspend fun saveCapability(carId: String, address: Int, results: Map<Int, GroupRead>, error: String?) {
        val ok = results.values.count { it is GroupRead.Ok }
        wa.database.vag().upsertCapability(
            CapabilityEntity(
                "adapter.tp20_groups.%02X".format(address),
                "VIECAR: TP2.0 (ELM, протокол B), группы блока %02X".format(address),
                if (ok > 0) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name,
                error ?: "прочитано групп: $ok из ${results.size}",
                System.currentTimeMillis(),
                carId,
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
            u.results.toSortedMap().forEach { (_, r) -> appendLine(lineFor(r, u.resultsAddress ?: u.address)) }
            if (u.resultsAddress == 0x02) {
                val (k1, k2) = KwpGroups.clutchReserve(u.results)
                val (g1, g2) = KwpGroups.clutchGap(u.results)
                fun mm(v: Double?) = v?.let { "%.1f мм".format(it) } ?: "—"
                if (listOf(k1, k2, g1, g2).all { it == null }) return@buildString
                appendLine()
                appendLine("По SSP 94, не сверено: запас хода (97.2−96.3 / 117.2−116.3, > 1 мм) K1 ${mm(k1)}, K2 ${mm(k2)}; зазор (95.1−97.1 / 115.1−117.1, > 2 мм) K1 ${mm(g1)}, K2 ${mm(g2)}")
            }
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "ccwatchdog-groups-%02X-$stamp.txt".format(u.resultsAddress ?: u.address) to text
    }

    companion object {
        fun lineFor(r: GroupRead, address: Int = 0) = "%03d: ".format(r.group) + when (r) {
            is GroupRead.Ok -> r.fields.mapIndexed { idx, f -> "${KwpGroups.fieldDisplay(address, r.group, idx + 1, f)} [${f.raw}]" }.joinToString(" | ")
            is GroupRead.Negative -> KwpGroups.negativeText(r.code)
            is GroupRead.Failed -> r.reason
        }
    }
}
