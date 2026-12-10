package com.example.teamapp.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.example.teamapp.ui.theme.LocalLightDesign

@Composable
internal fun Modifier.purchaseNotePaper(): Modifier {
    val light = LocalLightDesign.current
    val colors = MaterialTheme.colorScheme
    val paper = if (light) colors.surface else colors.surfaceContainerHigh
    val paperTint = if (light) colors.secondaryContainer else colors.tertiaryContainer
    val edge = colors.onSurfaceVariant.copy(alpha = if (light) .26f else .35f)
    val rule = colors.onSurfaceVariant
    val tapeLight = if (light) Color(0xFFE0B76A) else Color(0xFFBC965B)
    val tapeDark = if (light) Color(0xFFC8943E) else Color(0xFF977041)

    return drawWithCache {
        val top = 14.dp.toPx()
        val bottom = size.height - 2.dp.toPx()
        val right = size.width - 3.dp.toPx()
        val left = 3.dp.toPx()
        val step = 28.dp.toPx()
        val holeSize = 9.dp.toPx()
        val holes = generateSequence(top + 19.dp.toPx()) { it + step }
            .takeWhile { it + holeSize < bottom - 8.dp.toPx() }
            .toList()

        val sheet = Path().apply {
            fillType = PathFillType.EvenOdd
            moveTo(left + 2.dp.toPx(), top)
            lineTo(right - 2.dp.toPx(), top + 3.dp.toPx())
            quadraticTo(right, top + 3.dp.toPx(), right, top + 5.dp.toPx())
            lineTo(right - 3.dp.toPx(), bottom - 2.dp.toPx())
            quadraticTo(right - 3.dp.toPx(), bottom, right - 5.dp.toPx(), bottom)
            lineTo(size.width * .57f, bottom - 1.dp.toPx())
            lineTo(left + 2.dp.toPx(), bottom - 3.dp.toPx())
            for (y in holes.asReversed()) {
                lineTo(left, y + holeSize + 4.dp.toPx())
                lineTo(left + 2.dp.toPx(), y + holeSize + 1.dp.toPx())
                lineTo(left, y + holeSize - 2.dp.toPx())
            }
            close()

            for (y in holes) {
                val x = left + 4.dp.toPx()
                addRoundRect(RoundRect(Rect(x, y, x + holeSize, y + holeSize), CornerRadius(1.dp.toPx())))
            }
        }
        val paperColor = Brush.verticalGradient(listOf(paper, lerp(paper, paperTint, .46f)))
        val rules = Brush.horizontalGradient(
            0f to rule.copy(alpha = .23f),
            .16f to rule.copy(alpha = .13f),
            .88f to rule.copy(alpha = .13f),
            1f to rule.copy(alpha = .24f),
            startX = 21.dp.toPx(),
            endX = right - 8.dp.toPx()
        )

        val tapeTop = 4.dp.toPx()
        val tapeBottom = 30.dp.toPx()
        val centerX = size.width / 2
        val tapeLeft = centerX - 49.dp.toPx()
        val tapeRight = centerX + 49.dp.toPx()
        val tape = Path().apply {
            moveTo(tapeLeft, tapeTop)
            lineTo(tapeRight, tapeTop)
            lineTo(tapeRight - 1.5.dp.toPx(), 13.dp.toPx())
            lineTo(tapeRight, 20.dp.toPx())
            lineTo(tapeRight - 1.dp.toPx(), tapeBottom)
            lineTo(tapeLeft - 1.dp.toPx(), tapeBottom)
            lineTo(tapeLeft + 1.dp.toPx(), 21.dp.toPx())
            lineTo(tapeLeft - 1.dp.toPx(), 14.dp.toPx())
            close()
        }
        val tapeColor = Brush.verticalGradient(listOf(tapeLight, tapeDark), tapeTop, tapeBottom)

        onDrawBehind {
            drawPath(sheet, paperColor)
            clipPath(sheet) {
                var y = top + 66.dp.toPx()
                while (y < bottom - 10.dp.toPx()) {
                    drawLine(rules, Offset(21.dp.toPx(), y), Offset(right - 8.dp.toPx(), y + 1.5.dp.toPx()), .75.dp.toPx())
                    y += 23.dp.toPx()
                }
            }
            drawPath(sheet, edge, style = Stroke(.65.dp.toPx()))
            rotate(-3f, pivot = Offset(centerX, (tapeTop + tapeBottom) / 2)) {
                drawPath(tape, tapeColor)
                drawPath(tape, tapeDark.copy(alpha = .46f), style = Stroke(.6.dp.toPx()))
            }
        }
    }.padding(top = 16.dp)
}
