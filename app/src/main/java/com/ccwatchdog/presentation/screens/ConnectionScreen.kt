package com.ccwatchdog.presentation.screens

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ccwatchdog.obd.transport.BluetoothPermissions
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors

private enum class Check { OK, FAIL, PENDING }

private data class CheckRow(val title: String, val value: String, val check: Check)

private data class BtSnapshot(val hasAdapter: Boolean, val enabled: Boolean, val permissionsGranted: Boolean)

private fun readSnapshot(context: Context): BtSnapshot {
    val granted = BluetoothPermissions.required(Build.VERSION.SDK_INT).all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    // isEnabled не требует BLUETOOTH_CONNECT; на API ≤ 30 нужен BLUETOOTH, он выдаётся при установке.
    val enabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
    return BtSnapshot(adapter != null, enabled, granted)
}

@Composable
fun ConnectionScreen() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    val snap = remember(refresh) { readSnapshot(context) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }

    val rows = listOf(
        CheckRow("Bluetooth-модуль", if (snap.hasAdapter) "есть" else "не найден", if (snap.hasAdapter) Check.OK else Check.FAIL),
        CheckRow("Bluetooth включён", if (snap.enabled) "да" else "нет", if (snap.enabled) Check.OK else Check.FAIL),
        CheckRow("Разрешения", if (snap.permissionsGranted) "выданы" else "не выданы", if (snap.permissionsGranted) Check.OK else Check.FAIL),
        CheckRow("Адаптер VIECAR", "не выбран", Check.PENDING),
        CheckRow("Транспорт и адрес", "не определены", Check.PENDING),
        CheckRow("Соединение", "нет", Check.PENDING),
        CheckRow("Инициализация адаптера", "не выполнялась", Check.PENDING),
        CheckRow("Безопасная тест-команда", "не выполнялась", Check.PENDING),
        CheckRow("Протокол автомобиля", "не определён", Check.PENDING),
        CheckRow("Ответ ЭБУ", "не получен", Check.PENDING),
        CheckRow("Последняя ошибка", "нет", Check.PENDING),
    )

    BoxWithConstraints {
        val wide = maxWidth >= 840.dp
        val checklist: @Composable (Modifier) -> Unit = { m ->
            Panel(m) {
                Text("Проверка связи", style = MaterialTheme.typography.titleLarge)
                rows.forEachIndexed { i, r ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CheckLine(r)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                    if (!snap.permissionsGranted) {
                        Button(
                            onClick = { permissionLauncher.launch(BluetoothPermissions.required(Build.VERSION.SDK_INT).toTypedArray()) },
                            modifier = Modifier.heightIn(min = 56.dp),
                        ) { Text("Выдать разрешения") }
                    }
                    if (snap.hasAdapter && !snap.enabled) {
                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                            modifier = Modifier.heightIn(min = 56.dp),
                        ) { Text("Настройки Bluetooth") }
                    }
                }
            }
        }
        val log: @Composable (Modifier) -> Unit = { m ->
            Panel(m) {
                Text("Журнал обмена", style = MaterialTheme.typography.titleLarge)
                EmptyState(
                    Icons.Outlined.Terminal,
                    "Журнал пуст",
                    "Выбор адаптера и обмен командами появятся на этапе 1. До проверки на Teyes поддержка VIECAR не заявляется.",
                )
            }
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                checklist(Modifier.weight(1f))
                log(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                checklist(Modifier.fillMaxWidth())
                log(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CheckLine(row: CheckRow) {
    val c = LocalStatusColors.current
    val color: Color = when (row.check) {
        Check.OK -> c.ok
        Check.FAIL -> c.error
        Check.PENDING -> c.unsupported
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(row.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        StatusChip(row.value, color)
    }
}
