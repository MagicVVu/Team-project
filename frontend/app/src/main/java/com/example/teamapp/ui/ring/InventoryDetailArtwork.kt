package com.example.teamapp.ui.ring

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.example.teamapp.ui.drawRoundedTriangle
import com.example.teamapp.ui.theme.LocalLightDesign

@Composable
internal fun Modifier.inventoryDetailOutline(name: String, specification: String, category: String): Modifier {
    val sage = inventoryDetailSage()
    val type = MaterialTheme.typography
    val measurer = rememberTextMeasurer()
    return drawWithCache {
        val nameStyle = type.headlineMedium.copy(fontWeight = FontWeight.SemiBold)
        val nameWidth = measurer.measure(name, nameStyle).size.width
        val specWidth = if (specification.isBlank()) 0f else {
            measurer.measure(specification, type.labelLarge).size.width + 24.dp.toPx()
        }
        val categoryWidth = measurer.measure(category, type.bodyMedium).size.width.toFloat()
        val headingWidth = 60.dp.toPx() + maxOf(nameWidth + specWidth, categoryWidth)
        val endInset = 6.dp.toPx()
        val topInset = 2.dp.toPx()
        val aspectRatio = MewOutlineWidth / MewOutlineHeight
        val width = minOf(
            74.dp.toPx(),
            size.width - headingWidth - 12.dp.toPx() - endInset,
            (size.height - topInset * 2f) * aspectRatio,
        )
        // Faint strokes following the silhouette feather out from the main outline.
        val strokes = listOf(7f to .028f, 5f to .04f, 3.5f to .06f, 1.8f to .64f).map { (weight, alpha) ->
            Stroke(width = weight, join = StrokeJoin.Round) to sage.copy(alpha = alpha)
        }
        val lidStroke = Stroke(width = 1.45f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val lidColor = sage.copy(alpha = .59f)
        onDrawBehind {
            if (width < 42.dp.toPx()) return@onDrawBehind
            translate(size.width - endInset - width, topInset) {
                scale(width / MewOutlineWidth, pivot = Offset.Zero) {
                    strokes.forEach { (stroke, color) -> drawPath(MewLowStockOutline, color, style = stroke) }
                    drawPath(MewBoxLidAndOpening, lidColor, style = lidStroke)
                }
            }
        }
    }
}

@Composable
internal fun Modifier.inventoryDetailFooterArtwork(listState: LazyListState): Modifier {
    val sage = inventoryDetailSage()
    val oat = if (LocalLightDesign.current) Color(0xFFC3AE74) else Color(0xFFCBBB86)
    return drawWithCache {
        val sidePadding = 24.dp.toPx()
        val contentGap = 8.dp.toPx()
        val minimumHeight = 40.dp.toPx()
        val artworkWidth = 236f
        val artworkHeight = 54f

        onDrawBehind {
            val layout = listState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull() ?: return@onDrawBehind
            if (last.index != layout.totalItemsCount - 1) return@onDrawBehind

            val footerBottom = (layout.viewportEndOffset - layout.viewportStartOffset).toFloat()
                .coerceAtMost(size.height) - layout.afterContentPadding
            val contentBottom = (last.offset + last.size - layout.viewportStartOffset).toFloat()
            val available = footerBottom - contentBottom
            if (available < minimumHeight) return@onDrawBehind

            val artScale = minOf(
                1.dp.toPx(),
                (size.width - sidePadding * 2f) / artworkWidth,
                (available - contentGap) / artworkHeight,
            )
            if (artScale <= 0f) return@onDrawBehind

            val artworkTop = contentBottom + contentGap + (available - contentGap - artworkHeight * artScale) * .62f
            translate((size.width - artworkWidth * artScale) * .5f, artworkTop) {
                scale(artScale, pivot = Offset.Zero) {
                    drawCircle(sage.copy(alpha = .17f), 13f, Offset(39f, 34f))
                    drawRoundedTriangle(Offset(64f, 20f), 8f, -15f, oat.copy(alpha = .31f))
                    drawCircle(sage.copy(alpha = .29f), 3.5f, Offset(82f, 38f))
                    drawRoundedTriangle(Offset(153f, 32f), 9f, 15f, sage.copy(alpha = .25f))
                    drawCircle(oat.copy(alpha = .20f), 15f, Offset(186f, 31f))
                    drawCircle(sage.copy(alpha = .34f), 4f, Offset(211f, 18f))
                }
            }
        }
    }
}

@Composable
private fun inventoryDetailSage(): Color =
    if (LocalLightDesign.current) Color(0xFF718C61) else Color(0xFFADC59C)

private const val MewOutlineWidth = 108f
private const val MewOutlineHeight = 77f

// Outer edge of the connected silhouette in mew_low_stock.png.
private val MewLowStockOutline = PathParser().parsePathString(
    """
    M20.8,11 C22.5,8.3 24.5,4.3 27,4 C30.1,3.6 33.8,8.2 36.2,11.3
    C41.8,11.5 47.2,12 52.5,12.7 C56,9.1 59.5,6.5 62.3,7.1 C65,7.4 66.4,11.8 67.3,15.8
    C70.1,16.3 72.8,16.5 72.3,19.8 L68.4,36.2 C70.5,41.4 71.7,48 71.8,54.1
    Q73,52.4 72.9,50.8 Q73,49.4 74.3,49.9 Q74.6,48.2 73.7,45.9 Q73.3,44.5 75.4,44.6
    Q74.6,41.7 72.2,40.7 Q70.7,39.3 71.6,37.5 Q71.9,36.8 73,36.8
    Q71.5,34.2 72.2,31.7 Q72.7,29.9 74.8,30.5 Q75.4,27.3 76.9,26.6 Q78.3,25.9 80.2,28.4
    Q82.4,25.5 83.8,27.5 Q84.6,28.4 85,30.8 Q87.1,29.4 87.5,31.5 Q88,33.5 87.2,37.3
    Q89.3,37 88.9,39.9 Q88.6,43.7 86.4,46.6 Q88,47.2 86.9,50.1
    C84.2,56.3 80.3,61.4 75.1,63.7 C78.1,63.4 81.2,62.6 82.4,60.8 Q83.2,58 85.2,58.9
    Q86,54 88.3,54.4 Q87.2,50.6 88.3,47 Q88.6,45.7 89.7,45.5 Q89.5,42.8 90.8,40.3
    Q91.6,38.8 93.4,39.9 Q94.8,36.4 96.5,37.1 Q97.9,37.6 99,40.8 Q101.1,38.8 102.2,41.2
    Q103,42.5 103,44.7 Q104.6,44.1 104,46.3 C104,49.7 102.6,53.1 100.4,56.1
    Q102.9,56.4 100.9,59.1 L99.1,60.8 Q100.6,62.2 97.6,62.4 Q98.7,64 96.3,65.8
    Q93.6,68.2 90.6,68.7 Q91.9,70.4 88.8,71 Q85.7,71.8 82.7,71.5 Q83.6,73.5 80.9,73
    C77.1,72.2 73.1,70.8 70.7,69.3 Q66.8,73.6 61.4,70.7 C45.6,74.3 28.8,74.2 14.6,69.8
    C10.9,72.5 5.5,70.6 4.3,66.3 Q3.1,62.1 6.2,59.2 C6.7,53.5 8.1,47.8 10.2,42.4
    Q6.9,41 9.3,37.6 L17.2,29.2 L15.2,14.8 Q14.7,10.7 20.8,11 Z
    """.trimIndent(),
).toPath()

private val MewBoxLidAndOpening = PathParser().parsePathString(
    """
    M20.8,11 Q28,10.8 36.2,11.3
    M52.5,12.7 Q60,13.7 67.3,15.8
    M17.2,29.2 C33,28.4 52,30.7 66.5,32.5 Q68.6,32.8 68.4,36.2
    M10.2,42.4 C25.5,42.7 43.1,44 60.4,44.9 Q62.5,45.1 64.1,42.7 L68.4,36.2
    """.trimIndent(),
).toPath()
