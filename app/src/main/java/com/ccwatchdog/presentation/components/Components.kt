package com.ccwatchdog.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.presentation.theme.LocalRubber
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.presentation.theme.Motion
import com.ccwatchdog.presentation.theme.Relief
import com.ccwatchdog.presentation.theme.ReliefText
import com.ccwatchdog.presentation.theme.plate

/** Пластины резины — скругление небольшое, как у литого края. */
val PanelShape = RoundedCornerShape(8.dp)

/**
 * Точка балансировки: выпуклая цветная метка, как на боковине шины. Белая — проверено, жёлтая — не проверено,
 * красная — ошибка, серая — не поддерживается. [pulse] — «дышит», пока идёт процесс, и только тогда.
 */
@Composable
fun BalanceDot(color: Color, modifier: Modifier = Modifier, size: Dp = 10.dp, pulse: Boolean = false) {
    val r = LocalRubber.current
    val a = if (pulse) {
        rememberInfiniteTransition(label = "dot").animateFloat(0.35f, 1f, infiniteRepeatable(tween(700, easing = Motion.Standard), RepeatMode.Reverse), label = "a").value
    } else 1f
    Box(
        modifier.size(size).graphicsLayer { alpha = a }.drawBehind {
            val rad = this.size.minDimension / 2
            val c = center
            drawCircle(r.shadow, rad, c + Offset(rad * 0.18f, rad * 0.22f))
            drawCircle(color, rad, c)
            drawCircle(Color.White.copy(alpha = 0.35f), rad * 0.45f, c - Offset(rad * 0.3f, rad * 0.35f))
        },
    )
}

/** Метка достоверности: точка балансировки + маркировка капителью. Смена статуса — плавный перелив. */
@Composable
fun StatusChip(text: String, color: Color, modifier: Modifier = Modifier, pulse: Boolean = false) {
    val col by animateColorAsState(color, tween(Motion.VIEW, easing = Motion.Standard), label = "chip")
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        BalanceDot(col, pulse = pulse)
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SupportStatusChip(status: SupportStatus, modifier: Modifier = Modifier) {
    val c = LocalStatusColors.current
    val (text, color) = when (status) {
        SupportStatus.SUPPORTED -> "Проверено" to c.ok
        SupportStatus.UNVERIFIED -> "Не проверено" to c.unverified
        SupportStatus.UNSUPPORTED -> "Не поддерживается" to c.unsupported
        SupportStatus.ERROR -> "Ошибка" to c.error
    }
    StatusChip(text, color, modifier)
}

/** Пластина: литая площадка резины с кромкой. Глубина — кромкой, не тенью. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .plate(PanelShape, MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Заголовок раздела — выпуклая маркировка капителью. */
@Composable
fun ScreenTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReliefText(title.uppercase(), MaterialTheme.typography.headlineMedium, relief = Relief.RAISED, color = MaterialTheme.colorScheme.onSurface)
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Строка кода, как на боковине: «OBD-II · 7E8 · ISO 15765-4 · ПРОВЕРЕНО 12/14». Подпись тусклая, значение — маркировкой. */
@Composable
fun MarkingLine(parts: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
        parts.forEach { (label, value) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (label.isNotEmpty()) Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                ReliefText(value.uppercase(), MaterialTheme.typography.labelLarge.copy(fontFamily = com.ccwatchdog.presentation.theme.GaugeFont), color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** Пустое/недоступное состояние: честно говорит, чего нет и почему. */
@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
        ReliefText(title.uppercase(), MaterialTheme.typography.headlineSmall, relief = Relief.SUNK)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 520.dp),
            textAlign = TextAlign.Center,
        )
    }
}
