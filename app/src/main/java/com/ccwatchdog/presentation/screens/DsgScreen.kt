package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.EventType
import com.ccwatchdog.data.UserEvent
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.LineChart
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.PanelShape
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.components.SupportStatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val evFmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault())

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DsgScreen(vm: EventsViewModel = viewModel(), vag: VagViewModel = viewModel()) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    val capture by vm.capture.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val modules by vag.modules.collectAsStateWithLifecycle()
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    val c = LocalStatusColors.current

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            Button(
                onClick = { vm.capture(EventType.JERK) },
                enabled = !capture.active,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
            ) { Text(if (capture.active) "Идёт фиксация…" else "Зафиксировать рывок", style = MaterialTheme.typography.headlineSmall) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(EventType.NOISE, EventType.WARNING, EventType.OTHER).forEach { t ->
                    OutlinedButton(onClick = { vm.capture(t) }, enabled = !capture.active, modifier = Modifier.heightIn(min = 56.dp)) { Text(t.title) }
                }
            }
            if (capture.active) {
                var left by remember { mutableLongStateOf(10L) }
                LaunchedEffect(capture.startedAtMillis) {
                    while (true) {
                        left = (10 - (System.currentTimeMillis() - (capture.startedAtMillis ?: 0)) / 1000).coerceAtLeast(0)
                        delay(500)
                    }
                }
                Text("Сохранено значение в момент нажатия. Сбор данных после события: $left с", color = c.live, style = MaterialTheme.typography.bodyLarge)
                capture.eventId?.let { id -> CommentField(id, vm) }
            } else {
                Text(
                    when (session.phase) {
                        Phase.READY -> "Сохраняются значения за 10 с до и после нажатия (то, что опрашивается на экране «Приборы»), коды ошибок, ваш комментарий."
                        else -> "Нет связи с автомобилем: событие сохранится с отметкой «нет данных»."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SelectorPanel(app)

        val tcu = modules.firstOrNull { it.address == 0x02 }
        Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Коробка DQ200", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                SupportStatusChip(if (tcu?.status == SupportStatus.SUPPORTED.name) SupportStatus.SUPPORTED else SupportStatus.UNVERIFIED)
            }
            Text(
                "По протоколу VW блок 02 через VIECAR недоступен (UDS и TP2.0 не отвечают, проверено 22.10.2026). " +
                    "Доступно: стандартный OBD-II блока 7E9 на экране «Приборы» и коды OBD-II в «Диагностике». " +
                    "Передача, температура масла и сцепления не показываются — нет источника.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Panel(Modifier.fillMaxWidth()) {
            Text("Журнал событий", style = MaterialTheme.typography.titleLarge)
            if (events.isEmpty()) {
                EmptyState(Icons.Outlined.EventNote, "Событий пока нет", "Нажмите «Зафиксировать рывок» в момент, когда почувствуете рывок.")
            }
            events.forEach { e -> EventRow(e) { openId = e.id } }
        }
    }
    openId?.let { id -> EventSheet(id, vm) { openId = null } }
}

@Composable
private fun CommentField(id: Long, vm: EventsViewModel) {
    var text by remember(id) { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(text, { text = it }, label = { Text("Комментарий, например «1→2»") }, singleLine = true, modifier = Modifier.weight(1f))
        TextButton(onClick = { vm.setComment(id, text) }, modifier = Modifier.heightIn(min = 56.dp)) { Text("Сохранить") }
    }
}

@Composable
private fun EventRow(e: UserEvent, onClick: () -> Unit) {
    val c = LocalStatusColors.current
    Column(
        Modifier.fillMaxWidth().clip(PanelShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(EventsViewModel.typeTitle(e.type), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(evFmt.format(Date(e.timestamp)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(e.moment?.let(EventsViewModel::momentText) ?: "свежих значений не было", style = MaterialTheme.typography.bodyMedium)
        e.comment?.let { Text("«$it»", style = MaterialTheme.typography.bodyMedium, color = c.live) }
        StatusChip(if (e.dataJson == null) "сбор данных…" else if (e.connectionPhase == Phase.READY.name) "данные есть" else "без связи", if (e.connectionPhase == Phase.READY.name) c.ok else c.unverified)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventSheet(id: Long, vm: EventsViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val events by vm.events.collectAsStateWithLifecycle()
    val ev = events.firstOrNull { it.id == id }
    var refresh by remember { mutableLongStateOf(0L) }
    val detail by produceState<EventDetail?>(null, id, ev?.dataJson, ev?.comment, refresh) { value = vm.detail(id) }
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        val d = detail
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (d == null) {
                Text("Загрузка…")
                return@Column
            }
            val e = d.event
            Text("${EventsViewModel.typeTitle(e.type)} · ${evFmt.format(Date(e.timestamp))}", style = MaterialTheme.typography.titleLarge)
            CommentField(e.id, vm)
            e.comment?.let { Text("Комментарий: $it", style = MaterialTheme.typography.bodyMedium) }
            InfoLine("В момент нажатия", e.moment?.let(EventsViewModel::momentText) ?: "свежих значений нет")
            InfoLine("Коды ошибок", e.dtcs ?: "не прочитаны")
            Text(e.completeness, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            d.window.forEach { (k, pts) ->
                val def = Pids.all[k.pid]
                Text("${def?.name ?: "PID %02X".format(k.pid)} · ${k.ecu}", style = MaterialTheme.typography.titleSmall)
                LineChart(pts, e.timestamp - 10_000, { v -> (def?.format(v) ?: "%.1f".format(v)) + " " + def?.unit.orEmpty() }, height = 140.dp, markerT = e.timestamp)
            }
            Text(
                "Событий этого типа всего: ${d.sameType}." +
                    if (d.sharedDtcEvents > 0) " Те же коды ошибок встречались ещё в ${d.sharedDtcEvents} событиях — совпадение, не причина." else "",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report(d)
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить событие")) }
                            .onFailure {
                                val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { x -> "Ошибка: ${x.message}" }
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить…") }
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text("Удалить", color = LocalStatusColors.current.error)
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Удалить событие?") },
            text = { Text("Запись события будет удалена с устройства.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(id); onDismiss() }) { Text("Удалить", color = LocalStatusColors.current.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
        )
    }
    LaunchedEffect(Unit) { refresh++ }
}

/** Селектор и тормоз с шины CAN (подтверждены записями владельца 23.10.2026). */
@Composable
private fun SelectorPanel(app: WatchdogApp) {
    val live by app.liveData.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    val c = LocalStatusColors.current
    val sel = live.readings[com.ccwatchdog.obd.protocol.ReadKey(com.ccwatchdog.obd.protocol.CanPids.CAN_ECU, com.ccwatchdog.obd.protocol.CanPids.SELECTOR)]
    val brake = live.readings[com.ccwatchdog.obd.protocol.ReadKey(com.ccwatchdog.obd.protocol.CanPids.CAN_ECU, com.ccwatchdog.obd.protocol.CanPids.BRAKE)]
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Селектор", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    sel?.takeIf { it.isFresh(now) }?.value?.let { com.ccwatchdog.obd.protocol.CanPids.selectorText(it) } ?: "—",
                    style = MaterialTheme.typography.displayMedium,
                    color = if (sel?.isFresh(now) == true) c.live else MaterialTheme.colorScheme.outline,
                )
            }
            Column(Modifier.weight(1f)) {
                Text("Тормоз", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    brake?.takeIf { it.isFresh(now) }?.value?.let { if (it > 0) "нажат" else "отпущен" } ?: "—",
                    style = MaterialTheme.typography.headlineMedium,
                    color = if (brake?.isFresh(now) == true) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                )
            }
        }
        Text(
            if (sel?.isFresh(now) == true) "Источник: шина CAN (Robotell) · D и S не различаются"
            else "Нет данных с шины CAN: «Связь» → «Шина CAN (USB)» → «Слушать».",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
