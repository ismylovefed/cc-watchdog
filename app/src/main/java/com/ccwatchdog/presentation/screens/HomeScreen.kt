package com.ccwatchdog.presentation.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.VehicleInfo
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.obd.SessionState
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import androidx.compose.ui.platform.LocalContext

@Composable
fun HomeScreen(onOpenConnection: () -> Unit, conn: ConnectionViewModel = viewModel()) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val vehicle by app.vehicle.info.collectAsStateWithLifecycle()
    val session by conn.session.collectAsStateWithLifecycle()
    BoxWithConstraints {
        val wide = maxWidth >= 720.dp
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    VehicleHero(vehicle, session, Modifier.weight(1.5f))
                    ConnectCard(conn, session, onOpenConnection, Modifier.weight(1f))
                }
            } else {
                VehicleHero(vehicle, session, Modifier.fillMaxWidth())
                ConnectCard(conn, session, onOpenConnection, Modifier.fillMaxWidth())
            }
            RecentEvents()
        }
    }
}

/** Автомобиль — только то, что прочитано из блоков (VIN, тип коробки). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleHero(v: VehicleInfo, s: SessionState, modifier: Modifier) {
    val c = LocalStatusColors.current
    val d = v.decoded
    Panel(modifier) {
        CarSilhouette(Modifier.fillMaxWidth().aspectRatio(4.2f).padding(horizontal = 8.dp), active = s.phase == Phase.READY)
        Text(
            if (d != null) listOfNotNull(d.make, d.model).joinToString(" ").ifEmpty { "Автомобиль" } else "Автомобиль не определён",
            style = MaterialTheme.typography.headlineSmall,
        )
        if (d == null) {
            Text(
                "Определится по ответам блоков: VIN читается из блока двигателя (Диагностика → Группы измерений → 01).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            d?.modelYear?.let { Tag("$it модельный год") }
            d?.plant?.let { Tag("завод $it") }
            v.gearbox?.let { Tag(it) }
            s.protocol?.takeIf { s.phase == Phase.READY }?.let { Tag(it.substringBefore(" (")) }
        }
        d?.let {
            Text(it.vin, fontFamily = GaugeFont, style = MaterialTheme.typography.titleMedium, color = c.live)
            v.vinSource?.let { src -> Text("VIN: $src", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun Tag(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** Подключение одной кнопкой к запомненному адаптеру; состояние — цветом и подписью. */
@Composable
private fun ConnectCard(conn: ConnectionViewModel, s: SessionState, onOpenConnection: () -> Unit, modifier: Modifier) {
    val c = LocalStatusColors.current
    val remembered by conn.rememberedDevice.collectAsStateWithLifecycle()
    val busy = s.phase == Phase.CONNECTING || s.phase == Phase.INITIALIZING
    val ready = s.phase == Phase.READY
    val color = when {
        ready -> c.ok
        s.phase == Phase.FAILED || s.phase == Phase.NO_ECU -> c.error
        else -> c.live
    }
    val onClick: () -> Unit = when {
        busy -> ({})
        ready -> ({ conn.disconnect() })
        else -> ({ if (!conn.connectRemembered()) onOpenConnection() })
    }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val glow by pulse.animateFloat(0.15f, 0.35f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "glow")

    Panel(modifier) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .size(148.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = if (busy) glow else 0.14f))
                    .border(3.dp, color, CircleShape)
                    .clickable(enabled = !busy, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(148.dp), color = color, strokeWidth = 3.dp)
                Icon(
                    when {
                        ready -> Icons.Outlined.Check
                        busy -> Icons.Outlined.BluetoothSearching
                        s.phase == Phase.FAILED -> Icons.Outlined.Refresh
                        else -> Icons.Outlined.Bluetooth
                    },
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(56.dp),
                )
            }
            Text(
                when {
                    ready -> "Подключено"
                    busy -> "Подключение…"
                    s.phase == Phase.NO_ECU -> "Адаптер есть, машина молчит"
                    s.phase == Phase.FAILED -> "Не удалось — ещё раз"
                    remembered == null -> "Выбрать адаптер"
                    else -> "Подключиться"
                },
                style = MaterialTheme.typography.titleLarge,
                color = color,
                textAlign = TextAlign.Center,
            )
            Text(
                listOfNotNull(
                    (s.device ?: remembered)?.name ?: remembered?.let { "адаптер без имени" },
                    s.voltage?.takeIf { ready },
                ).joinToString(" · ").ifEmpty { "Адаптер ещё не выбран" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            when {
                ready -> Text("Нажмите кружок, чтобы отключиться", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.phase == Phase.NO_ECU -> Text("Включите зажигание и подключитесь снова", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.phase == Phase.FAILED -> s.lastError?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.error, textAlign = TextAlign.Center, maxLines = 2) }
                else -> Unit
            }
            TextButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 48.dp)) { Text("Другой адаптер и настройки связи") }
        }
    }
}

/** Силуэт четырёхдверного купе (линия как у Passat CC), рисуется линией по сетке 200×56. */
@Composable
private fun CarSilhouette(modifier: Modifier, active: Boolean) {
    val c = LocalStatusColors.current
    val line = if (active) c.live else MaterialTheme.colorScheme.onSurfaceVariant
    val fill = line.copy(alpha = 0.10f)
    Canvas(modifier) {
        val sx = size.width / 200f
        val sy = size.height / 56f
        val k = minOf(sx, sy)
        val dx = (size.width - 200f * k) / 2f
        val body = Path().apply {
            moveTo(6f, 44f)
            lineTo(6f, 37f)
            quadraticTo(8f, 31f, 22f, 29f)
            lineTo(58f, 25f)
            quadraticTo(78f, 10f, 102f, 8f)
            lineTo(126f, 8f)
            quadraticTo(150f, 10f, 172f, 24f)
            lineTo(190f, 27f)
            quadraticTo(196f, 29f, 196f, 36f)
            lineTo(196f, 44f)
            lineTo(176f, 44f)
            arcTo(androidx.compose.ui.geometry.Rect(146f, 30f, 174f, 58f), 0f, -180f, false)
            lineTo(60f, 44f)
            arcTo(androidx.compose.ui.geometry.Rect(30f, 30f, 58f, 58f), 0f, -180f, false)
            close()
        }
        val windows = Path().apply {
            moveTo(66f, 25f)
            quadraticTo(82f, 14f, 102f, 12f)
            lineTo(124f, 12f)
            quadraticTo(142f, 14f, 158f, 24f)
            close()
            moveTo(110f, 12f)
            lineTo(108f, 25f)
        }
        scale(k, k, pivot = Offset.Zero) {
            translate(dx / k, 0f) {
                drawPath(body, Brush.verticalGradient(listOf(fill, Color.Transparent), 0f, 44f))
                drawPath(body, line, style = Stroke(2.2.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(windows, line.copy(alpha = 0.7f), style = Stroke(1.6.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round))
                for (x in listOf(44f, 160f)) {
                    drawCircle(line, radius = 11f, center = Offset(x, 44f), style = Stroke(2.2.dp.toPx() / k))
                    drawCircle(line.copy(alpha = 0.5f), radius = 4f, center = Offset(x, 44f))
                }
                drawLine(line.copy(alpha = 0.35f), Offset(0f, 55.5f), Offset(200f, 55.5f), strokeWidth = 1.dp.toPx() / k)
            }
        }
    }
}

@Composable
internal fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
        Text(value, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(0.6f))
    }
}

@Composable
private fun RecentEvents(vm: EventsViewModel = viewModel()) {
    val events by vm.events.collectAsStateWithLifecycle()
    val fmt = remember { java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()) }
    Panel(Modifier.fillMaxWidth()) {
        Text("Последние события", style = MaterialTheme.typography.titleLarge)
        if (events.isEmpty()) {
            EmptyState(
                Icons.Outlined.EventNote,
                "Событий пока нет",
                "Здесь появятся отмеченные вами эпизоды: рывок DSG, звук, предупреждение (экран «DSG»).",
            )
        } else {
            events.take(3).forEach { e ->
                InfoLine(
                    "${EventsViewModel.typeTitle(e.type)}, ${fmt.format(java.util.Date(e.timestamp))}",
                    e.comment ?: e.moment?.let(EventsViewModel::momentText) ?: "без данных",
                )
            }
        }
    }
}
