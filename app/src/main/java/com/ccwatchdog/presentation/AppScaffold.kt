package com.ccwatchdog.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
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
    Row(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Destination.entries.forEach { d ->
                    NavigationRailItem(
                        selected = d == current,
                        onClick = { navigate(d) },
                        icon = { Icon(d.icon, contentDescription = null) },
                        label = { Text(railLabel(d)) },
                        modifier = Modifier.heightIn(min = 64.dp),
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                            indicatorColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
            }
        }
        Content(current, navigate, compact = false, modifier = Modifier.weight(1f).padding(start = 8.dp, end = 24.dp, top = 16.dp))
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
                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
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

private fun railLabel(d: Destination) = when (d) {
    Destination.Trips -> "Поездки"
    Destination.Diagnostics -> "Диагн."
    Destination.Coding -> "Кодир."
    Destination.Connection -> "Связь"
    else -> d.title
}

@Composable
private fun Content(current: Destination, navigate: (Destination) -> Unit, compact: Boolean, modifier: Modifier) {
    Column(modifier.fillMaxSize()) {
        com.ccwatchdog.presentation.screens.AlertBanner()
        // Приборам — вся высота: заголовок раздела там не нужен, вкладки экранов сами служат заголовком.
        if (current != Destination.Gauges) Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                current.title,
                style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            val app = LocalContext.current.applicationContext as WatchdogApp
            val session by app.session.state.collectAsStateWithLifecycle()
            PhaseChip(session.phase, compact)
        }
        Crossfade(targetState = current, animationSpec = tween(150), label = "screen") { d ->
            Box(Modifier.fillMaxSize()) {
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
}
