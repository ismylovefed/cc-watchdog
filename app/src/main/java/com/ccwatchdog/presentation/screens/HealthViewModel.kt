package com.ccwatchdog.presentation.screens

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.vag.HealthCheck
import com.ccwatchdog.vag.HealthCheckRunner
import com.ccwatchdog.vag.HealthReport
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HealthUi(
    val running: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
    /** Показанная проверка: свежая или выбранная из истории. */
    val shown: HealthReport? = null,
    val trace: List<String> = emptyList(),
)

/** Проверка здоровья двигателя и коробки (только чтение). История — последние [KEEP] проверок. */
class HealthViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val prefs = app.getSharedPreferences("health", Context.MODE_PRIVATE)
    private val allReports = MutableStateFlow(HealthCheck.fromJson(prefs.getString(KEY, null)).sortedByDescending { it.at })
    /** Прошлые проверки текущего автомобиля, новые первыми. */
    val history: StateFlow<List<HealthReport>> = combine(allReports, wa.vehicle.activeCarId) { list, _ ->
        list.filter { wa.vehicle.belongsToActive(it.carId) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, allReports.value.filter { wa.vehicle.belongsToActive(it.carId) })

    private val _ui = MutableStateFlow(HealthUi(shown = history.value.firstOrNull()))
    val ui: StateFlow<HealthUi> = _ui
    private var job: Job? = null

    init {
        viewModelScope.launch {
            wa.vehicle.activeCarId.collect {
                val filtered = allReports.value.filter { wa.vehicle.belongsToActive(it.carId) }
                val shown = _ui.value.shown?.takeIf { wa.vehicle.belongsToActive(it.carId) } ?: filtered.firstOrNull()
                _ui.value = _ui.value.copy(shown = shown)
            }
        }
    }

    fun run() {
        val u = _ui.value
        if (u.running || wa.session.state.value.phase != Phase.READY) return
        val carId = wa.vehicle.activeCarId.value
        val carTitle = wa.vehicle.info.value.displayTitle
        job = viewModelScope.launch {
            _ui.value = u.copy(running = true, progress = "подготовка…", error = null)
            var runner: HealthCheckRunner? = null
            try {
                val raw = wa.liveData.exclusive { proto ->
                    HealthCheckRunner(proto, wa.exchangeLog).also { runner = it }.run { p -> _ui.value = _ui.value.copy(progress = p) }
                }
                val report = raw?.copy(carId = carId, carTitle = carTitle)
                if (report == null) {
                    _ui.value = _ui.value.copy(error = "нет связи с адаптером")
                } else {
                    // Проверка на холодной после стоянки — заодно точка калибровки масла DSG только для этой машины.
                    HealthCheck.oilPoint(report)?.let { wa.dsgOil.add(it, carId) }
                    val list = (listOf(report) + allReports.value).take(KEEP)
                    allReports.value = list
                    prefs.edit().putString(KEY, HealthCheck.toJson(list)).apply()
                    _ui.value = _ui.value.copy(shown = report)
                }
            } finally {
                _ui.value = _ui.value.copy(running = false, progress = null, trace = runner?.trace.orEmpty().toList())
            }
        }
    }

    fun stop() { job?.cancel() }

    fun show(r: HealthReport) { if (!_ui.value.running) _ui.value = _ui.value.copy(shown = r) }

    /** С чем сравнивать показанную проверку (только внутри той же машины). */
    fun previousOf(r: HealthReport): HealthReport? = HealthCheck.previousFor(r, history.value)

    /** (имя файла, текст) показанной проверки. */
    fun report(): Pair<String, String>? {
        val r = _ui.value.shown ?: return null
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(r.at))
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val carLine = (r.carTitle ?: wa.vehicle.info.value.displayTitle).let { "Автомобиль: $it\n" }
        val text = HealthCheck.text(r, previousOf(r), BuildConfig.VERSION_NAME) { fmt.format(Date(it)) } +
            carLine +
            _ui.value.trace.takeIf { it.isNotEmpty() && history.value.firstOrNull() == r }?.let { t -> "\nКанал:\n" + t.joinToString("\n") { "· $it" } + "\n" }.orEmpty()
        return "ccwatchdog-health-$stamp.txt" to text
    }

    private companion object {
        const val KEY = "reports"
        const val KEEP = 80
    }
}
