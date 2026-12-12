package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.obd.protocol.PollProfile
import com.ccwatchdog.presentation.components.Panel

@Composable
fun SettingsScreen() {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BehaviorPanel()
        PollProfilePanel()
        AlertSettingsPanel()
        AppInfoPanel()
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun BehaviorPanel() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val b by app.behavior.behavior.collectAsStateWithLifecycle()
    Panel(Modifier.fillMaxWidth()) {
        Text("Поведение", style = MaterialTheme.typography.titleLarge)
        ToggleRow(
            "Подключаться сам",
            "К последнему адаптеру при запуске; если связь оборвалась — снова через 3, 5, 10, 20, затем каждые 30 с",
            b.autoConnect, app.behavior::setAutoConnect,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow(
            "Записывать поездку",
            "Старт — едем быстрее 5 км/ч 10 с; стоп — стоим 5 минут. Ручную запись не останавливает.",
            b.autoRecord, app.behavior::setAutoRecord,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow(
            "Не гасить экран",
            "Держать подсветку включённой, пока открыто приложение (удобно в дороге на телефоне)",
            b.keepScreenOn, app.behavior::setKeepScreenOn,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow(
            "Быстрое подтверждение TP2.0 (опыт)",
            "Группы двигателя и коробки обновляются чаще. Если блок не принял подтверждение — само выключится до переподключения.",
            b.fastAck, app.behavior::setFastAck,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PollProfilePanel() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val profile by app.liveData.profile.collectAsStateWithLifecycle()
    Panel(Modifier.fillMaxWidth()) {
        Text("Частота опроса OBD-II", style = MaterialTheme.typography.titleLarge)
        Text(
            "Пауза между полными кругами опроса стандартных PID (500 / 150 / 0 мс). Настраивается здесь и в окне приборов.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            PollProfile.entries.forEachIndexed { i, p ->
                SegmentedButton(
                    selected = p == profile,
                    onClick = { app.liveData.setProfile(p) },
                    shape = SegmentedButtonDefaults.itemShape(i, PollProfile.entries.size),
                    modifier = Modifier.heightIn(min = 52.dp),
                ) { Text(p.title) }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, hint: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onChange(!value) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange, colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun AppInfoPanel() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val logEntries by app.exchangeLog.entries.collectAsStateWithLifecycle()
    val profiles by app.vehicle.profiles.collectAsStateWithLifecycle()
    Panel(Modifier.fillMaxWidth()) {
        Text("О приложении", style = MaterialTheme.typography.titleLarge)
        val rows = listOf(
            "Версия" to BuildConfig.VERSION_NAME,
            "Единицы измерения" to "метрические (°C, км/ч, мбар, л/100 км)",
            "Сохранённых машин" to "${profiles.size.coerceAtLeast(1)}",
            "Журнал обмена" to "${logEntries.size} записей в памяти",
        )
        rows.forEachIndexed { i, (k, v) ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(v, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
