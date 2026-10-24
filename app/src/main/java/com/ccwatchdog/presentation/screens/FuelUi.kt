package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.FuelMath
import com.ccwatchdog.data.Refuel
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Заправки (ручной ввод) и расход «от полного бака до полного». */
@Composable
fun FuelPanel() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val list by app.refuels.list.collectAsStateWithLifecycle()
    val live by app.liveData.state.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current
    var addOpen by remember { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<Refuel?>(null) }
    val fmt = remember { SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()) }
    val sum = FuelMath.summary(list)

    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Заправки и расход", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Button(onClick = { addOpen = true }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Добавить заправку") }
        }
        if (list.isEmpty()) {
            Text(
                "Вносите заправки: литры, цена и пробег (подставится с шины CAN, если она слушается). " +
                    "Расход считается между двумя заправками «до полного».",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Stat("Расход", sum.litersPer100?.let { "%.1f л/100 км".format(it) } ?: "—", Modifier.weight(1f))
                Stat("Стоимость км", sum.costPerKm?.let { "%.2f ₽".format(it) } ?: "—", Modifier.weight(1f))
                Stat("Всего", "%.0f л · %.0f ₽".format(sum.totalLiters, sum.totalCost), Modifier.weight(1.3f))
            }
            if (sum.litersPer100 == null) {
                Text("Для расхода нужны две заправки «до полного» с пробегом.", style = MaterialTheme.typography.bodySmall, color = c.unverified)
            } else {
                Text("По %.0f км между полными заправками.".format(sum.distanceKm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            list.take(5).forEach { r ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { removeTarget = r }, verticalAlignment = Alignment.CenterVertically) {
                    Text(fmt.format(Date(r.at)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(
                        "%.1f л × %.2f ₽".format(r.liters, r.pricePerLiter) + (r.odometerKm?.let { " · %.0f км".format(it) } ?: "") + if (r.full) " · полный" else "",
                        fontFamily = GaugeFont,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }

    if (addOpen) {
        val canOdo = live.readings[ReadKey(CanPids.CAN_ECU, CanPids.ODOMETER)]?.takeIf { it.isFresh(System.currentTimeMillis(), 60_000) }?.value
        var liters by remember { mutableStateOf("") }
        var price by remember { mutableStateOf(list.firstOrNull()?.pricePerLiter?.let { "%.2f".format(Locale.US, it) } ?: "") }
        var odo by remember { mutableStateOf(canOdo?.let { "%.0f".format(it) } ?: "") }
        var full by remember { mutableStateOf(true) }
        fun num(s: String) = s.replace(',', '.').trim().toDoubleOrNull()
        AlertDialog(
            onDismissRequest = { addOpen = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Заправка") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(liters, { liters = it }, label = { Text("Литры") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(price, { price = it }, label = { Text("Цена за литр, ₽") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(
                        odo, { odo = it },
                        label = { Text(if (canOdo != null) "Пробег, км (с шины)" else "Пробег, км") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Row(Modifier.clickable { full = !full }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(full, { full = it }, colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary))
                        Text("До полного бака")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        app.refuels.add(Refuel(System.currentTimeMillis(), num(liters)!!, num(price)!!, num(odo), full))
                        addOpen = false
                    },
                    enabled = (num(liters) ?: 0.0) > 0 && (num(price) ?: -1.0) >= 0,
                ) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { addOpen = false }) { Text("Отмена") } },
        )
    }

    removeTarget?.let { r ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Удалить заправку?") },
            text = { Text("%s · %.1f л × %.2f ₽".format(fmt.format(Date(r.at)), r.liters, r.pricePerLiter)) },
            confirmButton = { TextButton(onClick = { app.refuels.remove(r); removeTarget = null }) { Text("Удалить", color = c.error) } },
            dismissButton = { TextButton(onClick = { removeTarget = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun Stat(title: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontFamily = GaugeFont, style = MaterialTheme.typography.titleLarge, color = LocalStatusColors.current.live)
    }
}
