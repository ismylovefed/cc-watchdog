package com.ccwatchdog.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import com.ccwatchdog.presentation.theme.Ignition
import com.ccwatchdog.presentation.theme.Motion
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.vector.ImageVector
import com.ccwatchdog.presentation.theme.plate
import com.ccwatchdog.presentation.theme.ReliefText
import com.ccwatchdog.presentation.components.MarkingLine
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.presentation.screens.PhaseChip
import com.ccwatchdog.presentation.screens.CodingScreen
import com.ccwatchdog.presentation.screens.ConnectionScreen
import com.ccwatchdog.presentation.screens.DiagnosticsScreen
import com.ccwatchdog.presentation.screens.DsgScreen
import com.ccwatchdog.presentation.screens.GaugesScreen
import com.ccwatchdog.presentation.screens.HomeScreen
import com.ccwatchdog.presentation.screens.SettingsScreen
import com.ccwatchdog.presentation.screens.HistoryScreen

enum class Destination(val title: String, val icon: ImageVector, val onPhoneBar: Boolean) {
    Home("Главная", Icons.Outlined.Home, true),
    Gauges("Приборы", Icons.Outlined.Speed, true),
    Diagnostics("Диагностика", Icons.Outlined.Build, true),
    Coding("Кодирование", Icons.Outlined.Tune, false),
    Dsg("DSG", Icons.Outlined.SwapVert, false),
    Trips("Поездки и логи", Icons.Outlined.Route, false),
    Connection("Подключение", Icons.Outlined.Bluetooth, true),
    Settings("Настройки", Icons.Outlined.Settings, false),
}

@Composable
fun AppScaffold(widthClass: WindowWidthSizeClass, initial: Destination = Destination.Home) {
    var current by rememberSaveable { mutableStateOf(initial) }
    // «Зажигание» приборов — при каждом переходе связи в READY.
    val app = LocalContext.current.applicationContext as WatchdogApp
    val phase = app.session.state.collectAsStateWithLifecycle().value.phase
    LaunchedEffect(phase) { if (phase == com.ccwatchdog.obd.Phase.READY) Ignition.wake() }
    val demoOn = app.demo.on.collectAsStateWithLifecycle().value
    LaunchedEffect(demoOn) { if (demoOn) Ignition.wake() }
    BackHandler(enabled = current != Destination.Home) { current = Destination.Home }
    val navigate: (Destination) -> Unit = { current = it }

    if (widthClass == WindowWidthSizeClass.Compact) {
        PhoneLayout(current, navigate)
    } else {
        WideLayout(current, navigate)
    }
}

@Composable
private fun WideLayout(current: Destination, navigate: (Destination) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Content(
            current,
            navigate,
            compact = false,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp),
        )
        WideBottomBar(current, navigate)
    }
}

/** Нижняя полоса разделов на широких экранах (Teyes и планшеты): все 8 пунктов в ряд без обрезки подписей. */
@Composable
private fun WideBottomBar(current: Destination, navigate: (Destination) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .plate(androidx.compose.ui.graphics.RectangleShape, MaterialTheme.colorScheme.surface)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Destination.entries.forEach { d ->
            BottomNavItem(d, d == current, { navigate(d) }, Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneLayout(current: Destination, navigate: (Destination) -> Unit) {
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    val barItems = Destination.entries.filter { it.onPhoneBar }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val itemColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                barItems.forEach { d ->
                    NavigationBarItem(
                        selected = d == current,
                        onClick = { navigate(d) },
                        icon = { Icon(d.icon, contentDescription = null) },
                        label = { Text(railLabel(d), maxLines = 1) },
                        colors = itemColors,
                    )
                }
                NavigationBarItem(
                    selected = current !in barItems,
                    onClick = { moreOpen = true },
                    icon = { Icon(Icons.Outlined.MoreHoriz, contentDescription = null) },
                    label = { Text("Ещё") },
                    colors = itemColors,
                )
            }
        },
    ) { inner ->
        Content(current, navigate, compact = true, modifier = Modifier.padding(inner).padding(horizontal = 16.dp).padding(top = 12.dp))
    }
    if (moreOpen) {
        ModalBottomSheet(onDismissRequest = { moreOpen = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                Destination.entries.filterNot { it.onPhoneBar }.forEach { d ->
                    ListItem(
                        headlineContent = { Text(d.title, style = MaterialTheme.typography.titleMedium) },
                        leadingContent = { Icon(d.icon, contentDescription = null) },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier
                            .heightIn(min = 64.dp)
                            .clickable { navigate(d); moreOpen = false },
                    )
                }
            }
        }
    }
}

/** Пункт нижней полосы: без жёсткой высоты, чтобы подпись не обрезалась при крупном шрифте системы. */
@Composable
private fun BottomNavItem(d: Destination, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .heightIn(min = 60.dp)
            .drawBehind {
                if (selected) {
                    drawRect(
                        chalk,
                        topLeft = Offset(12.dp.toPx(), 0f),
                        size = Size((size.width - 24.dp.toPx()).coerceAtLeast(0f), 3.dp.toPx()),
                    )
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) {
            RailGlyph(d.icon, selected)
            Text(
                railLabel(d).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Пиктограмма раздела: утопленная площадка, у выбранного — выпуклая. */
@Composable
private fun RailGlyph(icon: ImageVector, selected: Boolean) {
    val fill = if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.background
    Box(
        Modifier.size(32.dp).plate(androidx.compose.foundation.shape.RoundedCornerShape(7.dp), fill, raised = selected),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

private val chalk = androidx.compose.ui.graphics.Color(0xFF3FA9F5)

private fun railLabel(d: Destination) = when (d) {
    Destination.Trips -> "Поездки"
    Destination.Diagnostics -> "Диагн."
    Destination.Coding -> "Кодир."
    Destination.Connection -> "Связь"
    Destination.Settings -> "Настр."
    else -> d.title
}

@Composable
private fun Content(current: Destination, navigate: (Destination) -> Unit, compact: Boolean, modifier: Modifier) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    val demo by app.demo.on.collectAsStateWithLifecycle()
    Column(modifier.fillMaxSize()) {
        com.ccwatchdog.presentation.screens.AlertBanner()
        // Приборам — вся высота: заголовок раздела там не нужен, вкладки экранов сами служат заголовком.
        if (current != Destination.Gauges) Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReliefText(
                current.title.uppercase(),
                style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            // Демо всегда помечено: значения на экранах — расчёт, не машина.
            if (demo) com.ccwatchdog.presentation.components.StatusChip("ДЕМО", com.ccwatchdog.presentation.theme.LocalStatusColors.current.unverified, Modifier.padding(end = 8.dp))
            PhaseChip(session.phase, compact, reconnecting = session.reconnectAttempt > 0)
        }
        // Смена раздела: новый поднимается на 3 % высоты с проявлением, старый быстро гаснет (Material fade-through).
        AnimatedContent(
            targetState = current,
            transitionSpec = {
                (fadeIn(tween(Motion.VIEW - 100, delayMillis = 60, easing = Motion.Standard)) +
                    slideInVertically(tween(Motion.VIEW, easing = Motion.Arrive)) { it / 32 } +
                    scaleIn(tween(Motion.VIEW, easing = Motion.Arrive), initialScale = 0.985f))
                    .togetherWith(fadeOut(tween(Motion.FEEDBACK, easing = Motion.Exit)))
            },
            label = "screen",
            modifier = Modifier.weight(1f),
        ) { d ->
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(com.ccwatchdog.presentation.theme.LocalDemoMode provides demo) {
                when (d) {
                    Destination.Home -> HomeScreen(onOpenConnection = { navigate(Destination.Connection) })
                    Destination.Gauges -> GaugesScreen(onOpenConnection = { navigate(Destination.Connection) })
                    Destination.Diagnostics -> DiagnosticsScreen(onOpenConnection = { navigate(Destination.Connection) })
                    Destination.Coding -> CodingScreen()
                    Destination.Dsg -> DsgScreen()
                    Destination.Trips -> HistoryScreen()
                    Destination.Connection -> ConnectionScreen()
                    Destination.Settings -> SettingsScreen()
                }
                }
            }
        }
        // Строка кода внизу листа, как на боковине: адаптер · протокол · напряжение · проверено. Только на широких
        // экранах; «Приборам» — вся высота, там строки нет.
        if (!compact && current != Destination.Gauges) {
            val s = session
            // Движок опроса создаётся только при живой связи — без адаптера счётчика нет.
            val live = if (s.isLinkUp) app.liveData.state.collectAsStateWithLifecycle().value else com.ccwatchdog.obd.protocol.LiveState()
            val parts = buildList {
                add("Адаптер" to (s.adapterId?.substringBefore(' ')?.takeIf { it.isNotBlank() } ?: s.device?.name ?: "нет"))
                add("" to when (s.phase) {
                    com.ccwatchdog.obd.Phase.READY -> "готово"
                    com.ccwatchdog.obd.Phase.NO_ECU -> "нет ЭБУ"
                    com.ccwatchdog.obd.Phase.CONNECTING, com.ccwatchdog.obd.Phase.INITIALIZING -> "связь…"
                    com.ccwatchdog.obd.Phase.FAILED -> "ошибка"
                    com.ccwatchdog.obd.Phase.IDLE -> "откл."
                })
                s.protocol?.let { add("Протокол" to it.substringAfter(',').trim().ifBlank { it }) }
                s.voltage?.let { add("U" to it) }
                // Проверено N/M: сколько опрашиваемых значений получено с подтверждённой расшифровкой.
                if (live.readings.isNotEmpty()) {
                    val ok = live.readings.values.count { it.value != null && it.status == com.ccwatchdog.obd.protocol.ReadingStatus.OK && (com.ccwatchdog.obd.protocol.Pids.all[it.pid]?.verified ?: true) }
                    add("Проверено" to "$ok/${live.readings.size}")
                    live.readings.values.mapNotNull { it.valueAtMillis }.maxOrNull()?.let {
                        add("Ответ" to java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(it)))
                    }
                }
            }
            MarkingLine(parts, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp))
        }
    }
}
