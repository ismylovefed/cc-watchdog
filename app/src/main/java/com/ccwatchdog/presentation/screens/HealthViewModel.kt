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
import kotlinx.coroutines.flow.StateFlow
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
    private val _history = MutableStateFlow(HealthCheck.fromJson(prefs.getString(KEY, null)).sortedByDescending { it.at })
    /** Прошлые проверки, новые первыми. */
    val history: StateFlow<List<HealthReport>> = _history
    private val _ui = MutableStateFlow(HealthUi(shown = _history.value.firstOrNull()))
    val ui: StateFlow<HealthUi> = _ui
    private var job: Job? = null

    fun run() {
        val u = _ui.value
        if (u.running || wa.session.state.value.phase != Phase.READY) return
        job = viewModelScope.launch {
            _ui.value = u.copy(running = true, progress = "подготовка…", error = null)
            var runner: HealthCheckRunner? = null
            try {
                val report = wa.liveData.exclusive { proto ->
                    HealthCheckRunner(proto, wa.exchangeLog).also { runner = it }.run { p -> _ui.value = _ui.value.copy(progress = p) }
                }
                if (report == null) {
                    _ui.value = _ui.value.copy(error = "нет связи с адаптером")
                } else {
                    // Проверка на холодной после стоянки — заодно точка калибровки масла DSG.
                    HealthCheck.oilPoint(report)?.let { wa.dsgOil.add(it) }
                    val list = (listOf(report) + _history.value).take(KEEP)
                    _history.value = list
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

    /** С чем сравнивать показанную проверку. */
    fun previousOf(r: HealthReport): HealthReport? = HealthCheck.previousFor(r, _history.value)

    /** (имя файла, текст) показанной проверки. */
    fun report(): Pair<String, String>? {
        val r = _ui.value.shown ?: return null
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(r.at))
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val text = HealthCheck.text(r, previousOf(r), BuildConfig.VERSION_NAME) { fmt.format(Date(it)) } +
            _ui.value.trace.takeIf { it.isNotEmpty() && _history.value.firstOrNull() == r }?.let { t -> "\nКанал:\n" + t.joinToString("\n") { "· $it" } + "\n" }.orEmpty()
        return "ccwatchdog-health-$stamp.txt" to text
    }

    private companion object {
        const val KEY = "reports"
        const val KEEP = 40
    }
}
