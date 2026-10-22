package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.Discovery
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.PidDef
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.PollProfile
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.PanelShape
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors
import kotlinx.coroutines.delay

@Composable
fun GaugesScreen(onOpenConnection: () -> Unit) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val engine = app.liveData
    val session by app.session.state.collectAsStateWithLifecycle()
    val live by engine.state.collectAsStateWithLifecycle()
    val selected by engine.selected.collectAsStateWithLifecycle()
    val profile by engine.profile.collectAsStateWithLifecycle()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(500)
        }
    }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val d = live.discovery

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            d.running -> Hint("Определяю поддерживаемые параметры…")
            d.error != null -> Hint("Не удалось определить параметры: ${d.error}")
            d.done && d.primaryEcu != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "ЭБУ ${d.primaryEcu} · поддерживает ${d.supported.size} PID · ${profile.title.lowercase()} опрос",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = { sheet = true }, modifier = Modifier.heightIn(min = 56.dp)) {
                    Icon(Icons.Outlined.Tune, contentDescription = null)
                    Text("Параметры", modifier = Modifier.padding(start = 8.dp))
                }
                RecordButton(Modifier.padding(start = 12.dp))
            }
        }
        if (session.phase != Phase.READY && session.phase != Phase.INITIALIZING) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Hint(
                    if (live.readings.isEmpty()) "Нет связи с автомобилем. Значения появятся после подключения."
                    else "Связь потеряна — показаны последние значения, они устарели.",
                    Modifier.weight(1f),
                )
                Button(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Подключение") }
            }
        }

        val defs = visibleDefs(d, selected, live.readings)
        if (defs.isEmpty() && d.done && d.error == null) {
            Panel(Modifier.fillMaxWidth()) {
                EmptyState(Icons.Outlined.Speed, "Параметры не выбраны", "Нажмите «Параметры» и отметьте нужные.")
            }
        } else {
            BoxWithConstraints {
                val compact = maxWidth < 600.dp
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = if (compact) 160.dp else 240.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(defs, key = { it.pid }) { def -> GaugeTile(def, live.readings[def.pid], now, compact) }
                }
            }
        }
    }

    if (sheet) ParamsSheet(d, selected, profile, engine) { sheet = false }
}

/** До обнаружения — заготовки по умолчанию (без значений); после — только поддерживаемые и выбранные. */
private fun visibleDefs(d: Discovery, selected: Set<Int>, readings: Map<Int, Reading>): List<PidDef> {
    val ids = when {
        d.done && d.primaryEcu != null -> selected intersect d.supported
        readings.isNotEmpty() -> readings.keys
        else -> selected
    }
    return ids.mapNotNull { Pids.all[it] }.sortedBy { Pids.DEFAULT_SELECTION.indexOf(it.pid).let { i -> if (i < 0) 100 + it.pid else i } }
}

@Composable
private fun GaugeTile(def: PidDef, r: Reading?, now: Long, compact: Boolean) {
    val c = LocalStatusColors.current
    val fresh = r?.isFresh(now) == true
    val valueColor = when {
        r?.value == null -> MaterialTheme.colorScheme.outline
        fresh -> c.live
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }
    val (chipText, chipColor) = when {
        r == null -> "Нет данных" to c.unsupported
        fresh -> "Свежее" to c.ok
        r.status == ReadingStatus.OK || r.status == ReadingStatus.TIMEOUT && r.value != null ->
            "Устарело · ${((now - (r.valueAtMillis ?: now)) / 1000).coerceAtLeast(0)} с" to c.unsupported
        r.status == ReadingStatus.NO_DATA -> "Нет ответа" to c.unverified
        r.status == ReadingStatus.TIMEOUT -> "Тайм-аут" to c.unverified
        r.status == ReadingStatus.DECODE_ERROR -> "Ошибка разбора" to c.error
        else -> "Ошибка" to c.error
    }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 150.dp else 176.dp)
            .clip(PanelShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(if (compact) 14.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(def.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // «—» вместо нуля: значения нет (ТЗ §6 — не подменять нулём).
            Text(
                r?.value?.let { def.format(it) } ?: "—",
                style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
                color = valueColor,
                maxLines = 1,
            )
            if (def.unit.isNotEmpty()) {
                Text(def.unit, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
            }
        }
        StatusChip(chipText, chipColor)
        Text(
            "OBD-II · PID ${def.hex}" + (r?.ecu?.let { " · ЭБУ $it" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParamsSheet(d: Discovery, selected: Set<Int>, profile: PollProfile, engine: LiveDataEngine, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Частота опроса", style = MaterialTheme.typography.titleLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                PollProfile.entries.forEachIndexed { i, p ->
                    SegmentedButton(
                        selected = p == profile,
                        onClick = { engine.setProfile(p) },
                        shape = SegmentedButtonDefaults.itemShape(i, PollProfile.entries.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(p.title) }
                }
            }
            Hint("Чем больше параметров, тем реже обновляется каждый. Все запросы идут по одному через адаптер.")

            Text("Параметры ЭБУ ${d.primaryEcu ?: ""}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
            val known = d.supported.mapNotNull { Pids.all[it] }.sortedBy { it.pid }
            known.forEachIndexed { i, def ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val on = def.pid in selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { engine.setSelected(if (on) selected - def.pid else selected + def.pid) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = on,
                        onCheckedChange = { engine.setSelected(if (on) selected - def.pid else selected + def.pid) },
                        colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
                    )
                    Text(def.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("PID ${def.hex}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val unknown = d.supported.filter { it !in Pids.all }.sorted()
            if (unknown.isNotEmpty()) {
                Hint("Поддерживаются, но формула ещё не добавлена: " + unknown.joinToString(", ") { "%02X".format(it) })
            }
            d.ecus.filterKeys { it != d.primaryEcu }.forEach { (ecu, pids) ->
                Hint("ЭБУ $ecu тоже отвечает: " + pids.filterNot { Pids.isSupportMask(it) }.sorted().joinToString(" ") { "%02X".format(it) })
            }
        }
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
