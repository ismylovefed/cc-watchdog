package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Usb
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.can.IdStats
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors

/** Раздел «Шина CAN (USB)»: пассивное чтение через Robotell, таблица ID, запись дампа. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CanBusSection() {
    val context = LocalContext.current
    val app = context.applicationContext as WatchdogApp
    val bus = app.canBus
    val st by bus.state.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    val devices = remember(refresh, st.open) { bus.devices() }
    val c = LocalStatusColors.current

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("USB-CAN адаптер (Robotell)", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                StatusChip(if (st.open) "Чтение" else "Закрыт", if (st.open) c.ok else c.unsupported)
            }
            Text(
                "Только приём: приложение ничего не отправляет в адаптер и шину — ни настроек, ни кадров. " +
                    "Скорость шины — та, что уже выставил VAGLauncher. Пока здесь открыт адаптер, VAGLauncher его использовать не сможет.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (devices.isEmpty()) {
                EmptyState(Icons.Outlined.Usb, "USB-устройств нет", "Подключите Robotell к USB магнитолы.")
            }
            devices.forEach { d ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(d.label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "VID:PID %04X:%04X".format(d.vid, d.pid) + if (d.knownDriver) " · последовательный порт" else " · драйвер не опознан (попробуем CDC)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        st.open -> Unit
                        !d.hasPermission -> OutlinedButton(onClick = { bus.requestPermission(d.name) { refresh++ } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Разрешить") }
                        else -> Button(onClick = { bus.open(d.name) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Слушать") }
                    }
                }
            }
            st.error?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
            if (st.open) {
                Text(
                    "${st.device} · байт получено: ${st.bytesIn} · кадров: ${st.frames} · ID: ${st.ids.size}" + if (st.badChecksum > 0) " · битых: ${st.badChecksum}" else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                val nowMs = System.currentTimeMillis()
                val stalledFor = st.lastByteAtMillis?.let { nowMs - it }
                when {
                    stalledFor != null && stalledFor > com.ccwatchdog.can.CanBusMonitor.STALL_MS ->
                        Text(
                            "Поток прекратился ${stalledFor / 1000} с назад. Скорее всего, адаптер забрало другое приложение (VAGLauncher): " +
                                "отключите в нём USB-адаптер, затем «Отключить» и «Слушать».",
                            color = c.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    st.bytesIn == 0L -> Text("Из адаптера пока не пришло ни одного байта.", color = c.unverified, style = MaterialTheme.typography.bodyMedium)
                    st.frames == 0L -> Text("Байты идут, но кадры Robotell не распознаны — формат другой. Запишите дамп: в нём будут сырые байты.", color = c.unverified, style = MaterialTheme.typography.bodyMedium)
                }
                st.rawPreview?.let { Text(it, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { bus.startCapture(30) }, enabled = !st.capturing, modifier = Modifier.heightIn(min = 56.dp)) {
                        Text(if (st.capturing) "Запись… ${st.captureFrames}" else "Записать 30 с")
                    }
                    OutlinedButton(onClick = { bus.close() }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Отключить") }
                    st.lastCapture?.let { f ->
                        OutlinedButton(
                            onClick = {
                                val text = f.readText()
                                runCatching { context.startActivity(ReportExporter.shareIntent(context, f.name, text, "text/csv", "Отправить дамп CAN")) }
                                    .onFailure {
                                        val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, f.name, text, "text/csv") }.getOrElse { e -> "Ошибка: ${e.message}" }
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                            },
                            modifier = Modifier.heightIn(min = 56.dp),
                        ) { Text("Отправить дамп (${st.captureFrames})") }
                    }
                }
            }
        }

        if (st.ids.isNotEmpty()) {
            Panel(Modifier.fillMaxWidth()) {
                Text("Кадры на шине", style = MaterialTheme.typography.titleLarge)
                Text("Светлым подсвечены байты, менявшиеся за последние 2 с.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                st.ids.forEach { IdRow(it) }
            }
        }
    }
}

@Composable
private fun IdRow(s: IdStats) {
    val c = LocalStatusColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(s.id, fontFamily = FontFamily.Monospace, fontSize = 15.sp, modifier = Modifier.width(96.dp), color = MaterialTheme.colorScheme.onSurface)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            s.lastData.forEachIndexed { i, b ->
                val changed = s.changedMask and (1 shl i) != 0
                Box(
                    Modifier.clip(RoundedCornerShape(4.dp)).background(if (changed) c.live.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 4.dp),
                ) {
                    Text("%02X".format(b), fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = if (changed) c.live else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Text("%.0f/с".format(s.ratePerSec), fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
