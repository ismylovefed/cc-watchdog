package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.AlertKind
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.PanelShape
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors

private fun fmt(k: AlertKind, v: Double) = (if (k.step < 1.0) "%.1f" else "%.0f").format(v) + " " + k.unit

/** Плашка сработавших предупреждений поверх любого экрана. */
@Composable
fun AlertBanner() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val active by app.alerts.active.collectAsStateWithLifecycle()
    val cfg by app.alertStore.config.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current
    if (active.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        active.forEach { a ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(PanelShape)
                    .background(c.error.copy(alpha = 0.18f))
                    .border(2.dp, c.error, PanelShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Outlined.Warning, contentDescription = null, tint = c.error, modifier = Modifier.size(32.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.kind.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    val where = a.detail?.let { ", $it" } ?: ""
                    val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(a.peakMillis))
                    val now = if (a.ongoing) "сейчас ${fmt(a.kind, a.value)}" else "сейчас в норме"
                    Text(
                        "пик ${fmt(a.kind, a.peak)}$where в $time · $now · порог ${if (a.kind.above) ">" else "<"} ${fmt(a.kind, cfg.threshold(a.kind))}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(onClick = { app.alerts.acknowledge(a.kind) }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Понятно") }
            }
        }
    }
}

/** Настройка предупреждений: общий выключатель, по каждому — вкл/выкл и порог кнопками «−/+». */
@Composable
fun AlertSettingsPanel() {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val store = app.alertStore
    val cfg by store.config.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current
    Panel(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { store.setEnabled(!cfg.enabled) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Предупреждения", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Красная плашка и звуковой сигнал. Плашка держится до «Понятно» — тишина на 5 минут. Пороги — ориентиры, меняйте под себя.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(cfg.enabled, store::setEnabled, colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary))
        }
        AlertKind.entries.forEach { k ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(cfg.on(k), { store.setOn(k, it) }, enabled = cfg.enabled, colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary))
                Text(k.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(start = 8.dp))
                OutlinedButton(onClick = { store.setThreshold(k, cfg.threshold(k) - k.step) }, enabled = cfg.on(k), modifier = Modifier.size(56.dp)) { Text("−") }
                Text(
                    (if (k.above) "> " else "< ") + fmt(k, cfg.threshold(k)),
                    fontFamily = GaugeFont,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (cfg.on(k)) c.live else MaterialTheme.colorScheme.outline,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(120.dp),
                )
                OutlinedButton(onClick = { store.setThreshold(k, cfg.threshold(k) + k.step) }, enabled = cfg.on(k), modifier = Modifier.size(56.dp)) { Text("+") }
            }
        }
    }
}
