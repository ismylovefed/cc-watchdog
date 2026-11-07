package com.ccwatchdog.presentation.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection

/**
 * Рельеф маркировки (DESIGN.md → Рельеф). Свет падает сверху-слева:
 * выпуклое — блик сверху-слева и тень снизу-справа; утопленное — наоборот, и само темнее резины.
 * Рельеф — это и есть статус свежести: живое выступает, устаревшее утоплено.
 */
enum class Relief { RAISED, SUNK, FLAT }

/** Текст маркировки с рельефом. Цвет берётся из [color]; для [Relief.SUNK] — всегда цвет утопленной резины. */
@Composable
fun ReliefText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    relief: Relief = Relief.RAISED,
    color: Color = LocalStatusColors.current.live,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val r = LocalRubber.current
    // Глубина рельефа растёт с кеглем: у 68sp — 2dp, у подписей — 1dp.
    val depth = (style.fontSize.value / 34f).coerceIn(1f, 2.2f).dp
    val light = (depth / 2).coerceAtLeast(0.8.dp)
    Box(modifier) {
        when (relief) {
            Relief.RAISED -> {
                Text(text, style = style, color = r.shadow, maxLines = maxLines, overflow = overflow, modifier = Modifier.offset(depth, depth))
                Text(text, style = style, color = r.highlight, maxLines = maxLines, overflow = overflow, modifier = Modifier.offset(-light, -light))
                Text(text, style = style, color = color, maxLines = maxLines, overflow = overflow)
            }
            Relief.SUNK -> {
                Text(text, style = style, color = r.highlight, maxLines = maxLines, overflow = overflow, modifier = Modifier.offset(depth, depth))
                Text(text, style = style, color = r.shadow, maxLines = maxLines, overflow = overflow, modifier = Modifier.offset(-light, -light))
                Text(text, style = style, color = r.sunk, maxLines = maxLines, overflow = overflow)
            }
            Relief.FLAT -> Text(text, style = style, color = color, maxLines = maxLines, overflow = overflow)
        }
    }
}

/**
 * Пластина резины: заливка и кромка с бликом сверху и тенью снизу. Без размытых теней — рельеф, не парение.
 * [raised] = false — утопленная площадка (канавка): тень сверху, блик снизу.
 */
fun Modifier.plate(shape: Shape, fill: Color, raised: Boolean = true, edge: Dp = 1.dp): Modifier = this.drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    drawOutline(outline, fill)
    val e = edge.toPx()
    val hi = Color(0x24FFFFFF)
    val sh = Color(0xB3000000)
    clipPath(Path().apply { addOutline(outline) }) {
        // Верхняя кромка и нижняя кромка — две линии по краю формы.
        drawOutline(outline, if (raised) hi else sh, style = Stroke(e * 2))
        drawRect(
            if (raised) sh else hi,
            topLeft = Offset(0f, size.height - e),
            size = Size(size.width, e),
        )
        drawRect(if (raised) sh else hi, topLeft = Offset(size.width - e, 0f), size = Size(e, size.height))
        drawRect(if (raised) hi else sh, topLeft = Offset.Zero, size = Size(size.width, e))
        drawRect(if (raised) hi else sh, topLeft = Offset.Zero, size = Size(e, size.height))
    }
}

/** Канавка шкалы: утопленная дорожка; заполнение рисует вызывающий. */
fun Modifier.groove(fill: Color, radius: Dp = 7.dp): Modifier = this.drawBehind {
    val r = CornerRadius(radius.toPx())
    drawRoundRect(fill, cornerRadius = r)
    val e = 1.dp.toPx()
    drawRoundRect(Color(0xCC000000), size = Size(size.width, e * 2), cornerRadius = r)
    drawRoundRect(Color(0x1AFFFFFF), topLeft = Offset(0f, size.height - e), size = Size(size.width, e), cornerRadius = r)
}
