package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.DashPage
import com.ccwatchdog.data.DashboardStore
import com.ccwatchdog.data.GaugeConf
import com.ccwatchdog.data.GaugeStyle
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.Discovery
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.LiveState
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.PollProfile
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.GaugeTile
import com.ccwatchdog.presentation.components.Panel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GaugesScreen(onOpenConnection: () -> Unit) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val engine = app.liveData
    val store = app.dashboards
    val pages by store.pages.collectAsStateWithLifecycle()
    val session by app.session.state.collectAsStateWithLifecycle()
    val live by engine.state.collectAsStateWithLifecycle()
    val profile by engine.profile.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    val idx = pager.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val page = pages.getOrNull(idx)

    // Опрашивается только видимый экран: один блок — напрямую, смешанный — все блоки.
    LaunchedEffect(page) { engine.setTarget(page?.target()) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScrollableTabRow(
            selectedTabIndex = idx,
            edgePadding = 0.dp,
            containerColor = Color.Transparent,
            indicator = { pos ->
                if (idx < pos.size) TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[idx]), color = MaterialTheme.colorScheme.primary)
            },
            divider = {},
        ) {
            pages.forEachIndexed { i, p ->
                Tab(
                    selected = i == idx,
                    onClick = { scope.launch { pager.animateScrollToPage(i) } },
                    text = { Text(p.title, style = MaterialTheme.typography.titleMedium) },
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.heightIn(min = 56.dp),
                )
            }
            Tab(
                selected = false,
                onClick = {
                    val d = live.discovery
                    val p = store.add("Экран ${pages.size + 1}", d.primaryEcu ?: "7E8", emptyList())
                    editId = p.id
                    scope.launch { pager.animateScrollToPage(pages.size) }
                },
                icon = { Icon(Icons.Outlined.Add, contentDescription = "Добавить экран") },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.heightIn(min = 56.dp),
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(statusLine(live, page, profile), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (page != null) {
                OutlinedButton(onClick = { editId = page.id }, modifier = Modifier.heightIn(min = 56.dp)) {
                    Icon(Icons.Outlined.Tune, contentDescription = null)
                    Text("Настроить", modifier = Modifier.padding(start = 8.dp))
                }
            }
            RecordButton()
        }
        if (session.phase != Phase.READY && session.phase != Phase.INITIALIZING) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (live.readings.isEmpty()) "Нет связи с автомобилем. Значения появятся после подключения."
                    else "Связь потеряна — показаны последние значения, они устарели.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Подключение") }
            }
        }

        HorizontalPager(pager, Modifier.weight(1f), key = { pages.getOrNull(it)?.id ?: it }) { i ->
            pages.getOrNull(i)?.let { DashboardPageView(it, live, now) { editId = it.id } }
        }
    }

    editId?.let { id ->
        pages.firstOrNull { it.id == id }?.let { p ->
            PageEditSheet(p, live.discovery, profile, pages.size > 1, store, engine, onDismiss = { editId = null })
        }
    }
}

private fun statusLine(live: LiveState, page: DashPage?, profile: PollProfile): String {
    val d = live.discovery
    return when {
        d.running -> "Определяю поддерживаемые параметры…"
        d.error != null -> "Не удалось определить параметры: ${d.error}"
        !d.done -> "Блоки ещё не опрошены"
        else -> {
            val rate = page?.gauges?.firstOrNull()?.let { g -> updateRate(live, ReadKey(g.ecu, g.pid)) }
            listOfNotNull(
                live.addressing?.let { "опрос: $it" },
                rate?.let { "≈ %.1f обн/с".format(it) },
                profile.title.lowercase() + " режим",
            ).joinToString(" · ")
        }
    }
}

/** Частота обновления параметра по последним точкам истории. */
private fun updateRate(live: LiveState, key: ReadKey): Double? {
    val h = live.history[key]?.takeLast(10) ?: return null
    if (h.size < 3) return null
    val span = h.last().t - h.first().t
    return if (span <= 0) null else (h.size - 1) * 1000.0 / span
}

/** Сетка приборов одного экрана — без собственного состояния (удобно для проверки скриншотом). */
@Composable
fun DashboardPageView(page: DashPage, live: LiveState, now: Long, onEdit: () -> Unit) {
    val d = live.discovery
    // До обнаружения показываем всё настроенное; после — только то, что блок поддерживает.
    val gauges = page.gauges.filter { g ->
        g.pid in Pids.all && (g.ecu == CanPids.CAN_ECU || !d.done || d.ecus.isEmpty() || g.pid in d.supported(g.ecu))
    }
    if (gauges.isEmpty()) {
        Panel(Modifier.fillMaxWidth()) {
            EmptyState(Icons.Outlined.Speed, "На экране нет приборов", "Нажмите «Настроить» и выберите параметры и вид отображения.")
            TextButton(onClick = onEdit, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) { Text("Настроить") }
        }
        return
    }
    BoxWithConstraints {
        val compact = maxWidth < 600.dp
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (compact) 160.dp else 230.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(gauges, key = { "${it.ecu}-${it.pid}" }) { g ->
                val key = ReadKey(g.ecu, g.pid)
                GaugeTile(
                    def = Pids.all.getValue(g.pid),
                    style = g.style,
                    r = live.readings[key],
                    history = live.history[key].orEmpty(),
                    now = now,
                    compact = compact,
                    ecuLabel = g.ecu,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PageEditSheet(
    page: DashPage,
    d: Discovery,
    profile: PollProfile,
    canDelete: Boolean,
    store: DashboardStore,
    engine: LiveDataEngine,
    onDismiss: () -> Unit,
) {
    var title by remember(page.id) { mutableStateOf(page.title) }
    ModalBottomSheet(onDismissRequest = { if (title.isNotBlank() && title != page.title) store.update(page.copy(title = title.trim())); onDismiss() }, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(title, { title = it }, label = { Text("Название экрана") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("Блок", style = MaterialTheme.typography.titleLarge)
            val ecus = (d.ecus.keys.filter { it != "?" }.ifEmpty { listOfNotNull(page.ecu) } + CanPids.CAN_ECU).distinct()
            (ecus.map { it as String? } + listOf(null)).forEach { e ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { store.update(remap(page, e, d)) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(page.ecu == e, { store.update(remap(page, e, d)) }, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                e == null -> "Несколько блоков"
                                e == CanPids.CAN_ECU -> "Шина CAN (Robotell)"
                                else -> "Блок $e" + if (DashboardStore.titleFor(e, d.supported(e)) == "Двигатель") " — по признакам двигатель" else ""
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            when {
                                e == null -> "Запрос всем блокам сразу — медленнее"
                                e == CanPids.CAN_ECU -> "Пассивно, без запросов; нужно «Слушать» в «Связь → Шина CAN»"
                                else -> "Запрос напрямую этому блоку — быстрее"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text("Приборы", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
            if (!d.done) Text("Список появится после подключения и опроса блоков.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val candidates = (if (page.ecu != null) listOf(page.ecu) else ecus)
                .flatMap { e ->
                    (if (e == CanPids.CAN_ECU) CanPids.ALL else d.supported(e)).filter { it in Pids.all }.sorted().map { ReadKey(e, it) }
                }
            candidates.forEachIndexed { i, k ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val conf = page.gauges.firstOrNull { it.ecu == k.ecu && it.pid == k.pid }
                val def = Pids.all.getValue(k.pid)
                Column(Modifier.padding(vertical = 4.dp)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { store.update(toggle(page, k, conf)) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(conf != null, { store.update(toggle(page, k, conf)) }, colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary))
                        Text(def.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text((if (page.ecu == null) "${k.ecu} · " else "") + "PID ${def.hex}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (conf != null) {
                        FlowRow(Modifier.padding(start = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GaugeStyle.entries.forEach { st ->
                                val allowed = st == GaugeStyle.NUMBER || st == GaugeStyle.TREND || k.pid in Pids.RANGES
                                FilterChip(
                                    selected = conf.style == st,
                                    enabled = allowed,
                                    onClick = { store.update(page.copy(gauges = page.gauges.map { if (it == conf) it.copy(style = st) else it })) },
                                    label = { Text(st.title) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }
                    }
                }
            }

            Text("Частота опроса", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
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
            Text(
                "Чем больше приборов на экране, тем реже обновляется каждый. Запросы идут по одному через адаптер.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (canDelete) {
                TextButton(onClick = { store.remove(page.id); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Удалить экран", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private fun toggle(page: DashPage, k: ReadKey, conf: GaugeConf?) = page.copy(
    gauges = if (conf != null) page.gauges - conf else page.gauges + GaugeConf(k.ecu, k.pid, DashboardStore.styleFor(k.pid)),
)

/** Смена блока экрана: приборы переносятся на новый блок, если он поддерживает тот же PID. */
private fun remap(page: DashPage, ecu: String?, d: Discovery): DashPage {
    if (ecu == null) return page.copy(ecu = null)
    val moved = page.gauges.mapNotNull { g -> if (g.pid in d.supported(ecu) || !d.done) g.copy(ecu = ecu) else null }.distinctBy { it.pid }
    return page.copy(ecu = ecu, gauges = moved)
}
