package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.vag.MileageCheck
import com.ccwatchdog.vag.MileageCheckRunner
import com.ccwatchdog.vag.MileageReport
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MileageUi(
    val running: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
    /** Пробег со щитка, вписанный руками. */
    val manual: String = "",
    val report: MileageReport? = null,
    val trace: List<String> = emptyList(),
) {
    val manualKm: Int? get() = manual.toIntOrNull()?.takeIf { it > 0 }
}

/** Проверка пробега (только чтение). Результат не хранится: машины могут быть разные. */
class MileageViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val _ui = MutableStateFlow(MileageUi())
    val ui: StateFlow<MileageUi> = _ui
    private var job: Job? = null

    fun setManual(s: String) { _ui.value = _ui.value.copy(manual = s.filter { it in '0'..'9' }.take(7)) }

    fun run() {
        if (_ui.value.running || wa.session.state.value.phase != Phase.READY) return
        job = viewModelScope.launch {
            _ui.value = _ui.value.copy(running = true, progress = "подготовка…", error = null)
            var runner: MileageCheckRunner? = null
            try {
                val can = wa.liveData.state.value.readings[ReadKey(CanPids.CAN_ECU, CanPids.ODOMETER)]
                    ?.takeIf { it.isFresh(System.currentTimeMillis(), 60_000) }?.value?.toInt()
                val report = wa.liveData.exclusive { proto ->
                    MileageCheckRunner(proto, wa.exchangeLog).also { runner = it }.run(can) { p -> _ui.value = _ui.value.copy(progress = p) }
                }
                _ui.value = if (report == null) _ui.value.copy(error = "нет связи с адаптером") else _ui.value.copy(report = report)
            } finally {
                _ui.value = _ui.value.copy(running = false, progress = null, trace = runner?.trace.orEmpty().toList())
            }
        }
    }

    fun stop() { job?.cancel() }

    /** (имя файла, текст) последней проверки. */
    fun report(): Pair<String, String>? {
        val u = _ui.value
        val r = u.report ?: return null
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(r.at))
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val text = MileageCheck.text(r, u.manualKm, BuildConfig.VERSION_NAME) { fmt.format(Date(it)) } +
            u.trace.takeIf { it.isNotEmpty() }?.let { t -> "\nКанал:\n" + t.joinToString("\n") { "· $it" } + "\n" }.orEmpty()
        return "ccwatchdog-mileage-$stamp.txt" to text
    }
}
