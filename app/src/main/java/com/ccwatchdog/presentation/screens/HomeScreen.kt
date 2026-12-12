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
import androidx.compose.foundation.layout.Spacer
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
import com.ccwatchdog.presentation.theme.plate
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
import com.ccwatchdog.presentation.components.CarSilhouette
import com.ccwatchdog.presentation.components.EmptyState
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.PanelShape
import com.ccwatchdog.vehicle.CarModel
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import androidx.compose.ui.platform.LocalContext

@Composable
fun HomeScreen(onOpenConnection: () -> Unit, conn: ConnectionViewModel = viewModel()) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val vehicle by app.vehicle.info.collectAsStateWithLifecycle()
    val profiles by app.vehicle.profiles.collectAsStateWithLifecycle()
    val session by conn.session.collectAsStateWithLifecycle()
    val demo by app.demo.on.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    var pickingProfile by rememberSaveable { mutableStateOf(false) }
    if (picking) ModelPicker(vehicle, onPick = { app.vehicle.chooseModel(it); picking = false }, onDismiss = { picking = false })
    if (pickingProfile) CarProfilePicker(profiles, vehicle.carId, onPick = { app.vehicle.selectCar(it); pickingProfile = false }, onDismiss = { pickingProfile = false })
    BoxWithConstraints {
        val wide = maxWidth >= 720.dp
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    VehicleHero(vehicle, session, demo, profiles.size, { picking = true }, { pickingProfile = true }, Modifier.weight(1.5f))
                    ConnectCard(conn, session, demo, app.demo::toggle, onOpenConnection, Modifier.weight(1f))
                }
            } else {
                VehicleHero(vehicle, session, demo, profiles.size, { picking = true }, { pickingProfile = true }, Modifier.fillMaxWidth())
                ConnectCard(conn, session, demo, app.demo::toggle, onOpenConnection, Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Автомобиль — данные только из блоков (VIN, коробка); силуэт — по VIN или выбору владельца. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleHero(
    v: VehicleInfo,
    s: SessionState,
    demo: Boolean,
    profileCount: Int,
    onPickModel: () -> Unit,
    onPickProfile: () -> Unit,
    modifier: Modifier,
) {
    val c = LocalStatusColors.current
    val d = v.decoded
    val model = v.model
    val offline = s.phase == Phase.IDLE || s.phase == Phase.FAILED
    Panel(modifier) {
        CarSilhouette(
            model,
            active = s.phase == Phase.READY || demo,
            modifier = Modifier.fillMaxWidth().aspectRatio(3.2f).padding(horizontal = 4.dp).clickable(onClickLabel = "Выбрать модель", onClick = onPickModel),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.ccwatchdog.presentation.theme.ReliefText(
                when {
                    v.chosenModel != null || d != null -> model.title
                    else -> "Автомобиль не определён"
                }.uppercase(),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                relief = if (v.chosenModel != null || d != null) com.ccwatchdog.presentation.theme.Relief.RAISED else com.ccwatchdog.presentation.theme.Relief.SUNK,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            if (offline && profileCount > 1) {
                TextButton(onClick = onPickProfile, modifier = Modifier.heightIn(min = 48.dp)) { Text("Авто ($profileCount)") }
            }
            TextButton(onClick = onPickModel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Модель") }
        }
        Text(
            "Платформа ${model.platform}" + when {
                v.chosenModel != null -> " · выбрано вручную"
                CarModel.fromVin(v.vin) != null -> " · по VIN" + (if (d?.model?.contains("/") == true) ", можно уточнить" else "")
                else -> " · силуэт по умолчанию"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (d == null) {
            Text(
                "Определится при подключении: VIN и калибровки читаются по OBD 09, тип коробки — при опросе DSG.",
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
            com.ccwatchdog.presentation.theme.ReliefText(it.vin, MaterialTheme.typography.titleMedium.copy(fontFamily = GaugeFont, letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp)))
            v.vinSource?.let { src -> Text("VIN: $src", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        v.ecus.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Выбор силуэта: модели по платформам, у каждой — свой образец. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPicker(v: VehicleInfo, onPick: (CarModel?) -> Unit, onDismiss: () -> Unit) {
    val c = LocalStatusColors.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Модель для силуэта", style = MaterialTheme.typography.titleLarge)
            CarModel.fromVin(v.vin)?.let { auto ->
                TextButton(onClick = { onPick(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Как по VIN: ${auto.title}") }
            }
            CarModel.entries.groupBy { it.platform }.toSortedMap(compareByDescending { it }).forEach { (platform, list) ->
                Text(platform, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BoxWithConstraints {
                    val cols = if (maxWidth > 700.dp) 4 else if (maxWidth > 420.dp) 3 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.chunked(cols).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { m ->
                                    val sel = m == v.model
                                    Column(
                                        Modifier.weight(1f).clip(PanelShape)
                                            .background(if (sel) c.live.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                                            .then(if (sel) Modifier.border(2.dp, c.live, PanelShape) else Modifier)
                                            .clickable { onPick(m) }.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        CarSilhouette(m, active = sel, modifier = Modifier.fillMaxWidth().aspectRatio(3.6f), animate = false)
                                        Text(m.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, minLines = 2)
                                    }
                                }
                                repeat(cols - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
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
            .plate(RoundedCornerShape(6.dp), MaterialTheme.colorScheme.background, raised = false)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** Подключение одной кнопкой к запомненному адаптеру; состояние — цветом и подписью. */
@Composable
private fun ConnectCard(conn: ConnectionViewModel, s: SessionState, demo: Boolean, onDemo: () -> Unit, onOpenConnection: () -> Unit, modifier: Modifier) {
    val c = LocalStatusColors.current
    val remembered by conn.rememberedDevice.collectAsStateWithLifecycle()
    val busy = s.phase == Phase.CONNECTING || s.phase == Phase.INITIALIZING
    val reconnecting = busy && s.reconnectAttempt > 0
    val ready = s.phase == Phase.READY
    val color = when {
        ready -> c.ok
        s.phase == Phase.FAILED || s.phase == Phase.NO_ECU -> c.error
        else -> c.live
    }
    val onClick: () -> Unit = when {
        reconnecting -> ({ conn.disconnect() })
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
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .padding(top = 4.dp)
                    .size(116.dp)
                    .pressScale(src, 0.94f)
                    .clip(CircleShape)
                    .plate(CircleShape, MaterialTheme.colorScheme.surfaceContainerHighest, edge = 2.dp)
                    .clickable(interactionSource = src, indication = ripple(color = ringColor), enabled = !busy || reconnecting, onClick = onClick)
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
                    Icon(icon, contentDescription = null, tint = ringColor, modifier = Modifier.size(44.dp))
                }
            }
            Text(
                when {
                    ready -> "Подключено"
                    reconnecting -> "Переподключение…"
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
                reconnecting -> Text(
                    "Связь оборвалась — попытка ${s.reconnectAttempt}. Кружок — перестать",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
                s.phase == Phase.NO_ECU -> Text("Включите зажигание и подключитесь снова", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.phase == Phase.FAILED -> s.lastError?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.error, textAlign = TextAlign.Center, maxLines = 2) }
                else -> Unit
            }
            if (!ready && !busy) {
                OutlinedButton(onClick = onDemo, modifier = Modifier.heightIn(min = 56.dp)) {
                    Text(if (demo) "Выключить демо" else "Демо без машины")
                }
                if (demo) Text("Данные демо — расчёт, не машина. В запись не попадают.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            TextButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 48.dp)) { Text("Другой адаптер и настройки связи") }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CarProfilePicker(
    profiles: List<VehicleInfo>,
    activeId: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = LocalStatusColors.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Сохранённые автомобили", style = MaterialTheme.typography.titleLarge)
            Text(
                "История здоровья, блоки VAG, копии кодирования и калибровка масла DSG хранятся раздельно по машинам. При подключении профиль выберется сам по VIN.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            profiles.forEach { p ->
                val sel = p.carId == activeId
                Row(
                    Modifier.fillMaxWidth().clip(PanelShape)
                        .background(if (sel) c.live.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .then(if (sel) Modifier.border(2.dp, c.live, PanelShape) else Modifier)
                        .clickable { onPick(p.carId) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(p.displayTitle, style = MaterialTheme.typography.titleMedium)
                        p.gearbox?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (sel) Text("Активен", style = MaterialTheme.typography.labelLarge, color = c.ok)
                }
            }
        }
    }
}

