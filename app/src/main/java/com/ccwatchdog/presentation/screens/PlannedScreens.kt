package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import com.ccwatchdog.presentation.theme.pressScale
import com.ccwatchdog.presentation.theme.riseIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ccwatchdog.domain.SupportStatus
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.components.SupportStatusChip
import com.ccwatchdog.presentation.theme.LocalStatusColors

private val codingSections = listOf(
    "Свет и наружное освещение",
    "Центральный замок",
    "Комфортное открытие и закрытие окон",
    "Зеркала",
    "Комбинация приборов и предупреждения",
    "Комфорт и прочее",
    "Сервисные функции",
)

/**
 * Кодирование, шаг 1: только чтение и резервные копии (блоки 08 и 17, UDS 22 0600).
 * Изменение кодирования — отдельным этапом, по каждому изменению с подтверждением владельца.
 */
@Composable
fun CodingScreen() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ccwatchdog.WatchdogApp
    val session by app.session.state.collectAsStateWithLifecycle()
    val backups by app.coding.list.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var errors by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<String>>(emptyList()) }
    val c = LocalStatusColors.current
    val fmt = androidx.compose.runtime.remember { java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()) }
    val modules = com.ccwatchdog.vag.VagModules.ALL.filter { it.address in com.ccwatchdog.vag.CodingReader.ALLOWED }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Panel(Modifier.fillMaxWidth()) {
            Text("Кодирование блоков — только чтение", style = MaterialTheme.typography.titleLarge)
            Text(
                "Читается текущее кодирование климата (08) и приборной панели (17) и сохраняется резервной копией с датой. " +
                    "В блоки ничего не записывается. Изменение кодирования — следующим этапом и только с вашим подтверждением каждого изменения.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.material3.Button(
                onClick = {
                    busy = true
                    errors = emptyList()
                    scope.launch {
                        val errs = mutableListOf<String>()
                        app.liveData.exclusive { proto ->
                            modules.forEach { m ->
                                com.ccwatchdog.vag.CodingReader(proto).read(m)
                                    .onSuccess { app.coding.add(com.ccwatchdog.vag.CodingBackup(m.address, System.currentTimeMillis(), it)) }
                                    .onFailure { e -> errs += "${m.label}: ${e.message}" }
                            }
                        } ?: errs.add("нет связи с адаптером")
                        errors = errs
                        busy = false
                    }
                },
                enabled = !busy && session.phase == com.ccwatchdog.obd.Phase.READY,
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text(if (busy) "Чтение…" else "Прочитать кодирование 08 и 17") }
            errors.forEach { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
        }
        modules.forEach { m ->
            val list = backups.filter { it.address == m.address }
            Panel(Modifier.fillMaxWidth()) {
                Text(m.label, style = MaterialTheme.typography.titleLarge)
                val last = list.firstOrNull()
                if (last == null) {
                    Text("Ещё не читалось.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Текущее (${fmt.format(java.util.Date(last.at))}), ${last.bytes.size} байт:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(last.hex, fontFamily = com.ccwatchdog.presentation.theme.GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.live)
                    // Побитно — чтобы сравнить с описаниями в инструкциях (Long Coding Helper в VAG-COM).
                    last.bytes.forEachIndexed { i, b ->
                        Text(
                            "байт %2d: %02X = %s".format(i, b, (7 downTo 0).joinToString(" ") { bit -> if (b and (1 shl bit) != 0) "1" else "0" }),
                            fontFamily = com.ccwatchdog.presentation.theme.GaugeFont,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (list.size > 1) {
                        Text("Резервные копии: ${list.size}", style = MaterialTheme.typography.titleSmall)
                        list.drop(1).take(5).forEach { b ->
                            Text("${fmt.format(java.util.Date(b.at))}: ${b.hex}" + if (b.bytes != last.bytes) " — отличается" else "", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen() {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ThemePanel()
        BehaviorPanel()
        AlertSettingsPanel()
        OtherSettings()
    }
}

/** Подсветка: четыре цветовые темы, у каждой — живой образец прибора в её цветах. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ThemePanel() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ccwatchdog.WatchdogApp
    val current by app.theme.palette.collectAsStateWithLifecycle()
    Panel(Modifier.fillMaxWidth()) {
        Text("Подсветка", style = MaterialTheme.typography.titleLarge)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            maxItemsInEachRow = 4,
        ) {
            com.ccwatchdog.presentation.theme.Palettes.ALL.forEachIndexed { i, p ->
                ThemeSwatch(p, p.id == current.id, Modifier.weight(1f).widthIn(min = 150.dp).riseIn(i)) { app.theme.set(p) }
            }
        }
    }
}

@Composable
private fun ThemeSwatch(p: com.ccwatchdog.presentation.theme.Palette, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val border by androidx.compose.animation.animateColorAsState(
        if (selected) p.primary else p.outline, androidx.compose.animation.core.tween(com.ccwatchdog.presentation.theme.Motion.STATE), label = "swatch",
    )
    // Образец рисуется в цветах самой темы — видно, как она выглядит, до выбора.
    Column(
        modifier
            .pressScale(src)
            .clip(com.ccwatchdog.presentation.components.PanelShape)
            .background(p.background)
            .border(if (selected) 2.dp else 1.dp, border, com.ccwatchdog.presentation.components.PanelShape)
            .clickable(interactionSource = src, indication = androidx.compose.material3.ripple(color = p.primary), onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val stroke = 7.dp.toPx()
            val r = minOf(size.width / 2f - stroke, (size.height - stroke) / 1.5f)
            val c = androidx.compose.ui.geometry.Offset(size.width / 2f, stroke / 2f + r)
            val tl = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r)
            val s = androidx.compose.ui.geometry.Size(r * 2, r * 2)
            val st = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawArc(p.containerHighest, 150f, 240f, false, tl, s, style = st)
            drawArc(p.live.copy(alpha = 0.18f), 150f, 160f, false, tl, s, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 2.2f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            drawArc(p.live, 150f, 160f, false, tl, s, style = st)
            drawCircle(p.primary, radius = stroke * 0.55f, center = androidx.compose.ui.geometry.Offset(size.width - stroke, size.height - stroke))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(p.title, style = MaterialTheme.typography.titleMedium, color = if (selected) p.primary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            androidx.compose.animation.AnimatedVisibility(selected, enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.CheckCircle, contentDescription = "выбрано", tint = p.primary)
            }
        }
        Text(p.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 2, maxLines = 2)
    }
}

@Composable
private fun BehaviorPanel() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ccwatchdog.WatchdogApp
    val b by app.behavior.behavior.collectAsStateWithLifecycle()
    Panel(Modifier.fillMaxWidth()) {
        Text("Автоматически", style = MaterialTheme.typography.titleLarge)
        ToggleRow("Подключаться при запуске", "К последнему адаптеру, как только открыто приложение", b.autoConnect, app.behavior::setAutoConnect)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow(
            "Записывать поездку",
            "Старт — едем быстрее 5 км/ч 10 с; стоп — стоим 5 минут. Ручную запись не останавливает.",
            b.autoRecord, app.behavior::setAutoRecord,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow(
            "Быстрое подтверждение TP2.0 (опыт)",
            "Группы двигателя и коробки обновляются чаще. Если блок не принял подтверждение — само выключится до переподключения.",
            b.fastAck, app.behavior::setFastAck,
        )
    }
}

@Composable
private fun ToggleRow(title: String, hint: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onChange(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(value, onChange, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun OtherSettings() {
    Panel(Modifier.fillMaxWidth()) {
        val rows = listOf(
            "Единицы измерения" to "метрические",
            "Профиль опроса" to "консервативный",
            "Не гасить экран" to "выключено",
            "Журнал обмена" to "в памяти",
        )
        rows.forEachIndexed { i, (k, v) ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(v, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        StatusChip("Изменение настроек — в следующих этапах", LocalStatusColors.current.unverified)
    }
}
