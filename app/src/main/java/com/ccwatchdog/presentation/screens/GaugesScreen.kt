package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import com.ccwatchdog.presentation.components.GaugeIcons
import com.ccwatchdog.presentation.components.PanelShape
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
import androidx.compose.material.icons.outlined.RestartAlt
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
import com.ccwatchdog.presentation.theme.plate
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
import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.Discovery
import com.ccwatchdog.obd.protocol.LiveDataEngine
import com.ccwatchdog.obd.protocol.LiveState
import com.ccwatchdog.obd.protocol.Pids
import com.ccwatchdog.obd.protocol.PollProfile
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.data.Peak
import com.ccwatchdog.obd.protocol.TpPids
import com.ccwatchdog.presentation.theme.LocalStatusColors
import androidx.compose.runtime.DisposableEffect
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
    val peaks by app.peaks.peaks.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    val demo by app.demo.on.collectAsStateWithLifecycle()
    // Вкладки — экраны владельца («Панель» со стрелками убрана по его решению 07.11.2026).
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    val idx = pager.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val page = pages.getOrNull(idx)

    // Опрашивается только видимый экран: один блок — напрямую, смешанный — все блоки; «Панель» — двигатель по OBD.
    LaunchedEffect(page, idx) {
        engine.setTarget(page?.target())
    }
    // Ушли с «Приборов» — цель снимается: канал TP2.0 (экраны групп) закрывается, адаптер свободен.
    DisposableEffect(Unit) { onDispose { engine.setTarget(null) } }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ScrollableTabRow(
            selectedTabIndex = idx,
            edgePadding = 0.dp,
            containerColor = Color.Transparent,
            indicator = { pos ->
                if (idx < pos.size) TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[idx]), color = MaterialTheme.colorScheme.primary)
            },
            divider = {},
            modifier = Modifier.weight(1f),
        ) {
            pages.forEachIndexed { i, p ->
                Tab(
                    selected = i == idx,
                    onClick = { scope.launch { pager.animateScrollToPage(i) } },
                    text = { Text(p.title.uppercase(), style = tabStyle()) },
                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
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
            if (page?.ecu == TpPids.ENGINE) {
                FilledTonalIconButton(onClick = app.peaks::reset, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Outlined.RestartAlt, contentDescription = "Сбросить мин/макс")
                }
            }
            if (page != null) {
                FilledTonalIconButton(onClick = { editId = page.id }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Outlined.Tune, contentDescription = "Настроить экран")
                }
            }
            RecordButton()
        }
        if (session.phase != Phase.READY && session.phase != Phase.INITIALIZING) {
            Row(
                Modifier.fillMaxWidth().plate(PanelShape, MaterialTheme.colorScheme.surfaceContainer, raised = false).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        demo -> "Демо-режим: поездка по кругу, значения — расчёт, не машина"
                        live.readings.isEmpty() -> "Нет связи с автомобилем"
                        else -> "Связь потеряна — значения устарели"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (demo) LocalStatusColors.current.unverified else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = app.demo::toggle, modifier = Modifier.heightIn(min = 56.dp)) { Text(if (demo) "Выключить демо" else "Демо") }
                if (!demo) TextButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Подключить") }
            }
        }

        HorizontalPager(pager, Modifier.weight(1f), key = { pages.getOrNull(it)?.id ?: it }) { i ->
            pages.getOrNull(i)?.let { p ->
                DashboardPageView(p, live, now, peaks, onReorder = { order -> store.update(p.copy(gauges = order + p.gauges.filterNot { it in order })) }) { editId = p.id }
            }
        }
    }

    editId?.let { id ->
        pages.firstOrNull { it.id == id }?.let { p ->
            PageEditSheet(p, live.discovery, profile, pages.size > 1, store, engine, onDismiss = { editId = null })
        }
    }
}

private fun gaugeKey(g: GaugeConf) = "${g.ecu}-${g.pid}"

/** Вкладки экранов — маркировкой, как надписи на боковине. */
@Composable
private fun tabStyle() = MaterialTheme.typography.labelLarge.copy(fontFamily = com.ccwatchdog.presentation.theme.GaugeFont, letterSpacing = androidx.compose.ui.unit.TextUnit(1.5f, androidx.compose.ui.unit.TextUnitType.Sp))

/**
 * Сетка приборов одного экрана. Долгое нажатие на прибор и перетаскивание — смена порядка;
 * новый порядок отдаётся в [onReorder] при отпускании.
 */
@Composable
fun DashboardPageView(
    page: DashPage,
    live: LiveState,
    now: Long,
    peaks: Map<ReadKey, Peak> = emptyMap(),
    onReorder: (List<GaugeConf>) -> Unit = {},
    onEdit: () -> Unit,
) {
    val d = live.discovery
    // До обнаружения показываем всё настроенное; после — только то, что блок поддерживает.
    val gauges = page.gauges.filter { g ->
        g.pid in Pids.all && (g.ecu == CanPids.CAN_ECU || g.ecu in TpPids.ECUS || g.ecu == ClusterPids.ECU || !d.done || d.ecus.isEmpty() || g.pid in d.supported(g.ecu))
    }
    if (gauges.isEmpty()) {
        Panel(Modifier.fillMaxWidth()) {
            EmptyState(Icons.Outlined.Speed, "На экране нет приборов", "Нажмите «Настроить» и выберите параметры и вид отображения.")
            TextButton(onClick = onEdit, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) { Text("Настроить") }
        }
        return
    }
    val grid = rememberLazyGridState()
    val haptic = LocalHapticFeedback.current
    val reorder by rememberUpdatedState(onReorder)
    var order by remember(gauges) { mutableStateOf(gauges) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints {
        val compact = maxWidth < 600.dp
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (compact) 160.dp else 230.dp),
            state = grid,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.pointerInput(gauges) {
                fun itemAt(p: Offset) = grid.layoutInfo.visibleItemsInfo.firstOrNull {
                    p.x >= it.offset.x && p.x < it.offset.x + it.size.width && p.y >= it.offset.y && p.y < it.offset.y + it.size.height
                }
                detectDragGesturesAfterLongPress(
                    onDragStart = { p ->
                        itemAt(p)?.let {
                            dragKey = it.key as String
                            dragOffset = Offset.Zero
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDrag = { change, amount ->
                        val key = dragKey ?: return@detectDragGesturesAfterLongPress
                        change.consume()
                        dragOffset += amount
                        val info = grid.layoutInfo
                        val cur = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return@detectDragGesturesAfterLongPress
                        val center = Offset(cur.offset.x + dragOffset.x + cur.size.width / 2f, cur.offset.y + dragOffset.y + cur.size.height / 2f)
                        val target = itemAt(center)
                        if (target != null && target.key != key) {
                            val from = order.indexOfFirst { gaugeKey(it) == key }
                            val to = order.indexOfFirst { gaugeKey(it) == target.key }
                            if (from >= 0 && to >= 0) {
                                order = order.toMutableList().apply { add(to, removeAt(from)) }
                                // Плитки одного размера: перетаскиваемая встаёт на место цели — сдвигаем смещение, чтобы она осталась под пальцем.
                                dragOffset += Offset((cur.offset.x - target.offset.x).toFloat(), (cur.offset.y - target.offset.y).toFloat())
                            }
                        }
                        // Автопрокрутка у краёв.
                        val edge = 64.dp.toPx()
                        val delta = when {
                            center.y > info.viewportEndOffset - edge -> 14f
                            center.y < info.viewportStartOffset + edge -> -14f
                            else -> 0f
                        }
                        if (delta != 0f) dragOffset += Offset(0f, grid.dispatchRawDelta(delta))
                    },
                    onDragEnd = {
                        if (dragKey != null && order != gauges) reorder(order)
                        dragKey = null
                        dragOffset = Offset.Zero
                    },
                    onDragCancel = {
                        order = gauges
                        dragKey = null
                        dragOffset = Offset.Zero
                    },
                )
            },
        ) {
            items(order, key = ::gaugeKey) { g ->
                val key = ReadKey(g.ecu, g.pid)
                val dragging = gaugeKey(g) == dragKey
                GaugeTile(
                    sweepKey = "${page.id}:${gaugeKey(g)}",
                    def = Pids.all.getValue(g.pid),
                    style = g.style,
                    r = live.readings[key],
                    history = live.history[key].orEmpty(),
                    now = now,
                    compact = compact,
                    dragging = dragging,
                    peak = peaks[key],
                    modifier = if (dragging) {
                        Modifier.zIndex(1f).graphicsLayer {
                            translationX = dragOffset.x
                            translationY = dragOffset.y
                            scaleX = 1.04f
                            scaleY = 1.04f
                        }
                    } else {
                        Modifier.animateItem()
                    },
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
            val ecus = (d.ecus.keys.filter { it != "?" }.ifEmpty { listOfNotNull(page.ecu) } + CanPids.CAN_ECU + TpPids.ENGINE + TpPids.GEARBOX + ClusterPids.ECU).distinct()
            (ecus.map { it as String? } + listOf(null)).forEach { e ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { store.update(remap(page, e, d)) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(page.ecu == e, { store.update(remap(page, e, d)) }, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                e == null -> "Все источники (смешанный экран)"
                                e == CanPids.CAN_ECU -> "Шина CAN (Robotell)"
                                e == TpPids.ENGINE -> "Двигатель — группы (как VAG-COM)"
                                e == TpPids.GEARBOX -> "Коробка — группы (как VAG-COM)"
                                e == ClusterPids.ECU -> "Щиток приборов — DID (UDS)"
                                else -> "Блок $e" + if (DashboardStore.titleFor(e, d.supported(e)) == "Двигатель") " — по признакам двигатель" else ""
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            when {
                                e == null -> "OBD, группы TP2.0 и щиток на одном экране: канал TP2.0 держится открытым, OBD и щиток читаются в нём по кругу (~2 с на круг). Не проверено на машине 08.11."
                                e == CanPids.CAN_ECU -> "Пассивно, без запросов; нужно «Слушать» в «Связь → Шина CAN»"
                                e in TpPids.ECUS -> "Через VIECAR по TP2.0, только чтение; пока экран открыт, приборы OBD не опрашиваются"
                                e == ClusterPids.ECU -> "Через VIECAR по UDS 22, только чтение; DID найдены перебором 07.11, масло/ОЖ не сверены; пока экран открыт, приборы OBD не опрашиваются"
                                else -> "Запрос напрямую этому блоку — быстрее"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text("Приборы", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
            Text("Порядок: удерживайте прибор на экране и перетащите.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (page.ecu in TpPids.ECUS) {
                // Одна группа читается ~0,33 с (записи 24–26.10.2026).
                val groups = page.gauges.mapNotNull { TpPids.group(it.pid) }.distinct().size
                Text(
                    "Групп на экране: $groups — каждое значение обновляется примерно раз в %.1f с. Чем меньше групп, тем чаще.".format(groups.coerceAtLeast(1) * 0.33),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (groups > 1) LocalStatusColors.current.unverified else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!d.done) Text("Список появится после подключения и опроса блоков.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val candidates = (if (page.ecu != null) listOf(page.ecu) else ecus)
                .flatMap { e ->
                    when (e) {
                        CanPids.CAN_ECU -> CanPids.ALL.sorted()
                        in TpPids.ECUS -> TpPids.forEcu(e)
                        ClusterPids.ECU -> ClusterPids.ALL
                        else -> d.supported(e).filter { it in Pids.all }.sorted()
                    }.map { ReadKey(e, it) }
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
                        Icon(GaugeIcons.forPid(k.pid), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp).size(22.dp))
                        Text(def.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (page.ecu == null) {
                            Text(if (k.ecu == CanPids.CAN_ECU) "шина" else if (k.ecu in TpPids.ECUS) "группы" else if (k.ecu == ClusterPids.ECU) "щиток" else "блок ${k.ecu}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
    if (ecu in TpPids.ECUS || ecu == CanPids.CAN_ECU || ecu == ClusterPids.ECU) return page.copy(ecu = ecu, gauges = page.gauges.filter { it.ecu == ecu })
    val moved = page.gauges.mapNotNull { g -> if (g.pid in d.supported(ecu) || !d.done) g.copy(ecu = ecu) else null }.distinctBy { it.pid }
    return page.copy(ecu = ecu, gauges = moved)
}
