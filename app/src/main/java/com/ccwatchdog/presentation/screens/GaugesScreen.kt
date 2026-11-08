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
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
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
import com.ccwatchdog.data.ScreenTheme
import com.ccwatchdog.data.ScreenThemes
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
    val canOpen = app.canBus.state.collectAsStateWithLifecycle().value.open
    // Вкладки — экраны владельца («Панель» со стрелками убрана по его решению 07.11.2026).
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    val idx = pager.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val page = pages.getOrNull(idx)

    // Опрашивается только видимый экран: один источник — напрямую, несколько — смешанный опрос по кругу.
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
                    val p = store.add("Экран ${pages.size + 1}", null, emptyList())
                    editId = p.id
                    scope.launch { pager.animateScrollToPage(pages.size) }
                },
                icon = { Icon(Icons.Outlined.Add, contentDescription = "Добавить экран") },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.heightIn(min = 56.dp),
            )
        }
            if (page?.gauges?.any { it.ecu == TpPids.ENGINE } == true) {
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

        // Шину CAN слушают вручную: без этого её приборы остаются пустыми.
        if (page?.gauges?.any { it.ecu == CanPids.CAN_ECU } == true && !canOpen && !demo) {
            Row(
                Modifier.fillMaxWidth().plate(PanelShape, MaterialTheme.colorScheme.surfaceContainer, raised = false).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Шина CAN не открыта", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Открыть") }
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
    // Круг смешанного опроса длиннее, а переоткрытие канала добавляет к нему 1,5–2 с.
    val staleAfter = if (com.ccwatchdog.vag.MixedLiveSource.isMixed(page.target())) com.ccwatchdog.obd.protocol.Reading.STALE_GROUP_MS else null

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
                    staleAfterMs = staleAfter,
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

            Text("Приборы", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
            Text("Порядок: удерживайте прибор на экране и перетащите.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            page.cycleSeconds()?.let { s ->
                Text(
                    "Обновление примерно раз в %.1f с. Чем меньше групп и источников, тем чаще.".format(s),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (s > 1.0) LocalStatusColors.current.unverified else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!d.done) Text("Датчики OBD появятся после подключения.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Группы — первыми: это основные датчики, у OBD и шины часть значений дублируется.
            val sources = (listOf(TpPids.ENGINE, TpPids.GEARBOX, ClusterPids.ECU) + d.ecus.keys.filter { it != "?" } + CanPids.CAN_ECU).distinct()
            val available = sources.flatMap { e ->
                when (e) {
                    CanPids.CAN_ECU -> CanPids.ALL.sorted()
                    in TpPids.ECUS -> TpPids.forEcu(e)
                    ClusterPids.ECU -> ClusterPids.ALL
                    else -> d.supported(e).filter { it in Pids.all }.sorted()
                }.map { ReadKey(e, it) }
            }
            // Уже выбранные — даже если блок сейчас не на связи, чтобы их можно было снять.
            val chosen = page.gauges.map { ReadKey(it.ecu, it.pid) }.filter { it.pid in Pids.all }
            val byTheme = (available + chosen).distinct().groupBy { ScreenThemes.of(it) }
            val own = page.theme
            own?.let { SensorList(page, byTheme[it].orEmpty(), store) }
            var showOthers by rememberSaveable(page.id) { mutableStateOf(own == null) }
            if (own != null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { showOthers = !showOthers },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Другие датчики", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Icon(if (showOthers) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (showOthers) {
                ScreenTheme.entries.filter { it != own }.forEach { t ->
                    val list = byTheme[t].orEmpty()
                    if (list.isNotEmpty()) {
                        Text(t.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                        SensorList(page, list, store)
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

/** Откуда значение: у одного показателя бывает несколько источников (обороты — группа, OBD и шина). */
private fun sourceTag(k: ReadKey) = when (k.ecu) {
    CanPids.CAN_ECU -> "шина"
    in TpPids.ECUS -> "группы"
    ClusterPids.ECU -> "щиток"
    "7E8" -> "OBD"
    else -> "блок ${k.ecu}"
}

/** Датчики с галочкой и выбором вида прибора. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SensorList(page: DashPage, sensors: List<ReadKey>, store: DashboardStore) {
    sensors.forEachIndexed { i, k ->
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
                Text(sourceTag(k), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
}
