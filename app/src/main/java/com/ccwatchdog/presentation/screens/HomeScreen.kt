package com.ccwatchdog.presentation.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.lerp
import com.ccwatchdog.presentation.theme.Motion
import com.ccwatchdog.presentation.theme.pressScale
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
        v.ecus.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
    val ringColor by animateColorAsState(color, tween(Motion.VIEW, easing = Motion.Standard), label = "ring")
    // Подключение: по кольцу бежит светящийся сегмент (только пока идёт подключение).
    val angle = if (busy) {
        val spin = rememberInfiniteTransition(label = "spin")
        spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "angle").value
    } else 0f
    // Успех: кольцо замыкается по кругу, как стрелка, дошедшая до конца шкалы.
    val closed = remember { Animatable(if (ready) 1f else 0f) }
    LaunchedEffect(ready) {
        if (ready) closed.animateTo(1f, tween(Motion.SWEEP_UP + 200, easing = Motion.Arrive)) else closed.snapTo(0f)
    }
    val src = remember { MutableInteractionSource() }

    Panel(modifier) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .size(148.dp)
                    .pressScale(src, 0.94f)
                    .clip(CircleShape)
                    .background(ringColor.copy(alpha = 0.12f))
                    .clickable(interactionSource = src, indication = ripple(color = ringColor), enabled = !busy, onClick = onClick)
                    .drawBehind {
                        val w = 3.dp.toPx()
                        val inset = w / 2 + 1.dp.toPx()
                        val tl = Offset(inset, inset)
                        val sz = Size(size.width - inset * 2, size.height - inset * 2)
                        drawArc(ringColor.copy(alpha = if (ready) 0.25f else 1f), 0f, 360f, false, tl, sz, style = Stroke(w))
                        if (busy) {
                            drawArc(ringColor.copy(alpha = 0.22f), angle - 90f, 80f, false, tl, sz, style = Stroke(w * 3.2f, cap = StrokeCap.Round))
                            drawArc(ringColor, angle - 90f, 80f, false, tl, sz, style = Stroke(w * 1.6f, cap = StrokeCap.Round))
                        }
                        if (ready) {
                            drawArc(ringColor.copy(alpha = 0.2f), -90f, 360f * closed.value, false, tl, sz, style = Stroke(w * 3f, cap = StrokeCap.Round))
                            drawArc(ringColor, -90f, 360f * closed.value, false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    when {
                        ready -> Icons.Outlined.Check
                        busy -> Icons.Outlined.BluetoothSearching
                        s.phase == Phase.FAILED -> Icons.Outlined.Refresh
                        else -> Icons.Outlined.Bluetooth
                    },
                    transitionSpec = {
                        (fadeIn(tween(Motion.STATE)) + scaleIn(tween(Motion.VIEW, easing = Motion.Arrive), initialScale = 0.6f))
                            .togetherWith(fadeOut(tween(Motion.FEEDBACK)) + scaleOut(tween(Motion.FEEDBACK), targetScale = 0.8f))
                    },
                    label = "icon",
                ) { icon ->
                    Icon(icon, contentDescription = null, tint = ringColor, modifier = Modifier.size(56.dp))
                }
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
                color = ringColor,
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

/**
 * Силуэт четырёхдверного купе (линия как у Passat CC), рисуется линией по сетке 200×56; перед — слева.
 * Подключение — главный момент главной: от фары по контуру бежит свет подсветки, затем загораются фара и фонарь.
 * Связь пропала — подсветка гаснет.
 */
@Composable
private fun CarSilhouette(modifier: Modifier, active: Boolean) {
    val c = LocalStatusColors.current
    val base = MaterialTheme.colorScheme.onSurfaceVariant
    val lit = remember { Animatable(if (active) 1f else 0f) }
    val glow = remember { Animatable(if (active) 1f else 0f) }
    LaunchedEffect(active) {
        if (active) {
            lit.snapTo(0f)
            lit.animateTo(1f, tween(1100, easing = Motion.Arrive))
            glow.animateTo(1f, tween(Motion.VIEW, easing = Motion.Standard))
        } else {
            glow.animateTo(0f, tween(Motion.STATE, easing = Motion.Exit))
            lit.animateTo(0f, tween(Motion.VIEW, easing = Motion.Exit))
        }
    }
    val live = c.live
    val tail = c.error
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }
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
        val p = lit.value
        val g = glow.value
        val main = Stroke(2.2.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thin = Stroke(1.6.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(k, k, pivot = Offset.Zero) {
            translate(dx / k, 0f) {
                // Луч фары вперёд (влево) и отсвет на дороге.
                if (g > 0f) {
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, live.copy(alpha = 0.22f * g)), -dx / k, 8f),
                        topLeft = Offset(-dx / k, 30f), size = Size(dx / k + 8f, 10f),
                    )
                    drawOval(Brush.radialGradient(listOf(live.copy(alpha = 0.16f * g), Color.Transparent), Offset(100f, 56f), 90f), Offset(10f, 50f), Size(180f, 10f))
                }
                drawPath(body, Brush.verticalGradient(listOf(lerp(base, live, p).copy(alpha = 0.06f + 0.06f * p), Color.Transparent), 0f, 44f))
                drawPath(body, base.copy(alpha = 1f - 0.55f * p), style = main)
                drawPath(windows, lerp(base, live, p).copy(alpha = 0.7f), style = thin)
                for (x in listOf(44f, 160f)) {
                    drawCircle(lerp(base, live, p), radius = 11f, center = Offset(x, 44f), style = Stroke(2.2.dp.toPx() / k))
                    drawCircle(lerp(base, live, p).copy(alpha = 0.5f), radius = 4f, center = Offset(x, 44f))
                }
                // Свет бежит по контуру от фары.
                if (p > 0f) {
                    measure.setPath(body, false)
                    segment.reset()
                    measure.getSegment(0f, measure.length * p, segment, true)
                    drawPath(segment, live.copy(alpha = 0.25f), style = Stroke(6.dp.toPx() / k, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawPath(segment, live, style = main)
                }
                if (g > 0f) {
                    drawCircle(Brush.radialGradient(listOf(live.copy(alpha = 0.9f * g), Color.Transparent), Offset(8f, 33f), 9f), radius = 9f, center = Offset(8f, 33f))
                    drawCircle(Brush.radialGradient(listOf(tail.copy(alpha = 0.8f * g), Color.Transparent), Offset(194f, 30f), 6f), radius = 6f, center = Offset(194f, 30f))
                }
                drawLine(lerp(base, live, p).copy(alpha = 0.35f), Offset(0f, 55.5f), Offset(200f, 55.5f), strokeWidth = 1.dp.toPx() / k)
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

