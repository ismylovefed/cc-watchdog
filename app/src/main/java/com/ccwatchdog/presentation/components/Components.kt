package com.ccwatchdog.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import com.ccwatchdog.presentation.theme.Motion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.presentation.theme.LocalStatusColors

val PanelShape = RoundedCornerShape(12.dp)

/**
 * Метка достоверности: цветная точка + короткий текст. Смена статуса — плавный перелив цвета;
 * [pulse] — точка «дышит», пока идёт процесс (подключение), и только тогда.
 */
@Composable
fun StatusChip(text: String, color: Color, modifier: Modifier = Modifier, pulse: Boolean = false) {
    val col by animateColorAsState(color, tween(Motion.VIEW, easing = Motion.Standard), label = "chip")
    val dot = if (pulse) {
        rememberInfiniteTransition(label = "dot").animateFloat(0.35f, 1f, infiniteRepeatable(tween(700, easing = Motion.Standard), RepeatMode.Reverse), label = "a").value
    } else 1f
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(col.copy(alpha = 0.12f))
            .animateContentSize(tween(Motion.STATE, easing = Motion.Standard))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).graphicsLayer { alpha = dot }.clip(CircleShape).background(col))
        Text(text, style = MaterialTheme.typography.labelMedium, color = col, maxLines = 1)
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

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .clip(PanelShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 520.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
