package com.ccwatchdog.presentation.screens

import android.app.Application
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.vag.FoundModule
import com.ccwatchdog.vag.ModuleIdentity
import com.ccwatchdog.vag.Tp20AddressProbe
import com.ccwatchdog.vag.VagModules
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AddressSearchUi(
    val running: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
    val found: List<FoundModule> = emptyList(),
    val at: Long? = null,
)

/** Поиск блоков по адресам TP2.0: открытие и закрытие канала, у ответивших — опознание. Итог хранится. */
class AddressSearchViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val prefs = app.getSharedPreferences("tp20_addresses", Context.MODE_PRIVATE)
    private val _ui = MutableStateFlow(loadForCar(wa.vehicle.activeCarId.value))
    val ui: StateFlow<AddressSearchUi> = _ui
    private var job: Job? = null

    init {
        viewModelScope.launch {
            wa.vehicle.activeCarId.collect { carId ->
                if (!_ui.value.running) _ui.value = loadForCar(carId)
            }
        }
    }

    private fun loadForCar(carId: String): AddressSearchUi {
        val byCar = prefs.getString("found_$carId", null)
        if (byCar != null) {
            return AddressSearchUi(found = ModuleIdentity.fromJson(byCar), at = prefs.getLong("at_$carId", 0L).takeIf { it > 0 })
        }
        if (wa.vehicle.isLegacyCar(carId)) {
            return AddressSearchUi(found = ModuleIdentity.fromJson(prefs.getString("found", null)), at = prefs.getLong("at", 0L).takeIf { it > 0 })
        }
        return AddressSearchUi()
    }

    fun run() {
        val u = _ui.value
        if (u.running || wa.session.state.value.phase != Phase.READY) return
        val carId = wa.vehicle.activeCarId.value
        job = viewModelScope.launch {
            _ui.value = u.copy(running = true, progress = "подготовка…", error = null)
            try {
                val res = wa.liveData.exclusive { proto ->
                    Tp20AddressProbe(proto, wa.exchangeLog).sweep { p -> _ui.value = _ui.value.copy(progress = p) }
                }
                when {
                    res == null -> _ui.value = _ui.value.copy(error = "нет связи с адаптером")
                    res.isFailure -> _ui.value = _ui.value.copy(error = res.exceptionOrNull()?.message ?: "ошибка")
                    else -> {
                        val found = res.getOrThrow()
                        val now = System.currentTimeMillis()
                        prefs.edit().putString("found_$carId", ModuleIdentity.toJson(found)).putLong("at_$carId", now).apply()
                        _ui.value = _ui.value.copy(found = found, at = now)
                        wa.exchangeLog.info("поиск TP2.0 [$carId]: найдено ${found.size} — " + found.joinToString(", ") { "%02X".format(it.address) })
                    }
                }
            } finally {
                _ui.value = _ui.value.copy(running = false, progress = null)
            }
        }
    }

    fun stop() { job?.cancel() }

    fun report(): Pair<String, String> {
        val u = _ui.value
        val at = u.at ?: System.currentTimeMillis()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(at))
        return "ccwatchdog-tp20-addresses-$stamp.txt" to buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — поиск блоков по адресам TP2.0")
            appendLine("Время: ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(at))}")
            appendLine("Адреса %02X–%02X: только открытие канала (C0) и закрытие (A8); у ответивших — опознание KWP 1A 9B.".format(Tp20AddressProbe.RANGE.first, Tp20AddressProbe.RANGE.last))
            appendLine("Найдено: ${u.found.size}")
            u.found.forEach { f ->
                appendLine()
                appendLine("%02X — ответ %02X".format(f.address, f.answer) + (f.component?.let { " — ${it.name} (${it.code})" } ?: ""))
                f.identification?.let { appendLine("  опознание: $it") }
                f.raw?.let { appendLine("  байты: $it") }
                f.note?.let { appendLine("  $it") }
                VagModules.ALL.firstOrNull { it.address == f.address }?.let { appendLine("  в нашем списке как: ${it.name}") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddressSearchPanel(ready: Boolean, vm: AddressSearchViewModel = viewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current
    Panel(Modifier.fillMaxWidth()) {
        Text("Поиск блоков по адресам", style = MaterialTheme.typography.titleLarge)
        Text(
            "Адрес TP2.0 не всегда равен номеру блока в ВАСЕ: на этой машине «09» ответил как усилитель руля. " +
                "Поиск стучится в каждый адрес %02X–%02X: открывает канал и сразу закрывает, у ответивших спрашивает номер детали. Ничего не пишет. Около 2–3 минут, приборы на паузе."
                    .format(Tp20AddressProbe.RANGE.first, Tp20AddressProbe.RANGE.last),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.running) {
                OutlinedButton(onClick = vm::stop, modifier = Modifier.heightIn(min = 56.dp)) { Text("Стоп") }
            } else {
                Button(onClick = vm::run, enabled = ready, modifier = Modifier.heightIn(min = 56.dp)) { Text("Искать блоки") }
            }
            if (ui.found.isNotEmpty() && !ui.running) {
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report()
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить итог поиска")) }
                            .onFailure {
                                val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { e -> "Ошибка: ${e.message}" }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить итог…") }
            }
        }
        ui.progress?.let { StatusChip(it, c.unverified, pulse = true) }
        ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }
        if (ui.found.isNotEmpty()) {
            ui.at?.let {
                Text("Найдено ${ui.found.size} · ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(it))}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ui.found.forEachIndexed { i, f ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FoundRow(f)
            }
        }
    }
}

@Composable
private fun FoundRow(f: FoundModule) {
    val c = LocalStatusColors.current
    val listed = VagModules.ALL.firstOrNull { it.address == f.address }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("%02X".format(f.address), fontFamily = GaugeFont, style = MaterialTheme.typography.headlineSmall, color = c.live)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.component?.let { "${it.name} (${it.code})" } ?: f.identification ?: "блок ответил %02X".format(f.answer), style = MaterialTheme.typography.bodyLarge)
            f.identification?.takeIf { f.component != null }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            listed?.let { Text("в нашем списке: ${it.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            f.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.unverified) }
        }
        if (f.component?.critical == true) StatusChip("Критический", c.error)
    }
}
