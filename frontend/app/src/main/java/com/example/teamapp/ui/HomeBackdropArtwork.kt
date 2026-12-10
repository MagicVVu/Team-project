package com.example.teamapp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

internal fun DrawScope.drawHomeBackdropArtwork(backdrop: HomeBackdrop, accent: Color) {
    val wash = accent.copy(alpha = .13f)
    val shape = accent.copy(alpha = .23f)
    val ink = accent.copy(alpha = .43f)
    when (backdrop) {
        HomeBackdrop.Welcome -> trailingDoodle(160f, 94f, centered = true) {
            drawCircle(wash, 33f, Offset(141f, 29f))
            drawCircle(wash, 12f, Offset(57f, 73f))
            drawCircle(ink, 3f, Offset(49f, 36f))
            drawCircle(shape, 5f, Offset(143f, 76f))
            drawRoundedTriangle(Offset(74f, 14f), 9f, -18f, shape)
            drawRoundedTriangle(Offset(151f, 65f), 7f, 21f, shape)
            val cushion = Path().apply {
                moveTo(70f, 72f)
                cubicTo(51f, 66f, 55f, 50f, 64f, 39f)
                cubicTo(71f, 30f, 80f, 25f, 89f, 27f)
                cubicTo(97f, 16f, 113f, 17f, 122f, 24f)
                cubicTo(136f, 21f, 149f, 26f, 155f, 39f)
                cubicTo(165f, 56f, 155f, 75f, 137f, 79f)
                cubicTo(114f, 84f, 84f, 80f, 70f, 72f)
                close()
            }
            drawPath(cushion, shape)
            drawPaw(Offset(35f, 47f), -19f, 1.15f, ink)
            drawPaw(Offset(59f, 24f), 14f, .74f, shape)
        }
        HomeBackdrop.Assistant -> trailingDoodle(156f, 60f) {
            drawCircle(wash, 30f, Offset(125f, 26f))
            drawCircle(shape, 8f, Offset(152f, 41f))
            drawCircle(ink, 2.5f, Offset(29f, 26f))
            drawCircle(shape, 3f, Offset(91f, 13f))
            drawRoundedTriangle(Offset(90f, 40f), 7f, 15f, shape)
            drawRoundedTriangle(Offset(139f, 8f), 6f, -18f, wash)
            val bubble = Path().apply {
                moveTo(51f, 19f)
                cubicTo(38f, 19f, 38f, 38f, 51f, 38f)
                lineTo(48f, 44f)
                lineTo(57f, 38f)
                lineTo(67f, 38f)
                cubicTo(80f, 38f, 80f, 19f, 67f, 19f)
                close()
            }
            drawPath(bubble, shape)
            for (x in listOf(51f, 59f, 67f)) drawCircle(ink, 1.45f, Offset(x, 28f))
        }
        HomeBackdrop.Photo -> trailingDoodle(55f, 48f, centered = true) {
            drawCircle(wash, 21f, Offset(49f, 43f))
            drawRoundedTriangle(Offset(40f, 17f), 8f, 16f, shape)
            drawCircle(ink, 2.6f, Offset(49f, 29f))
            drawCircle(shape, 3.6f, Offset(25f, 29f))
        }
        HomeBackdrop.Voice -> trailingDoodle(55f, 48f, centered = true) {
            drawCircle(wash, 18f, Offset(51f, 9f))
            drawCircle(shape, 7f, Offset(37f, 23f))
            drawRoundedTriangle(Offset(48f, 34f), 6f, -22f, shape)
            drawCircle(ink, 2.5f, Offset(24f, 33f))
        }
        HomeBackdrop.Stock -> {
            trailingDoodle(134f, 76f) {
                drawCircle(wash, 35f, Offset(132f, 12f))
                drawCircle(wash, 11f, Offset(79f, 8f))
                drawCircle(ink, 3.2f, Offset(58f, 17f))
                drawCircle(shape, 4.4f, Offset(122f, 55f))
                drawRoundedTriangle(Offset(44f, 33f), 7f, -18f, shape)
                translate(left = 107f, top = 20f) {
                    val leaves = Path().apply {
                        moveTo(0f, 3f)
                        quadraticTo(-12f, 4f, -14f, -7f)
                        quadraticTo(-3f, -8f, 0f, 3f)
                        close()
                        moveTo(0f, 3f)
                        quadraticTo(0f, -11f, 15f, -12f)
                        quadraticTo(13f, 0f, 0f, 3f)
                        close()
                    }
                    drawPath(leaves, ink)
                    drawLine(ink, Offset(0f, 2f), Offset(0f, 8f), 1.65f, StrokeCap.Round)
                }
            }
            drawBottomLeftAccents(wash, shape, ink)
        }
        HomeBackdrop.Reminders -> {
            trailingDoodle(138f, 91f) {
                drawCircle(wash, 35f, Offset(129f, 13f))
                drawCircle(wash, 16f, Offset(93f, 60f))
                drawCircle(ink, 3f, Offset(73f, 12f))
                drawCircle(shape, 4.5f, Offset(124f, 57f))
                drawRoundedTriangle(Offset(51f, 31f), 8f, 18f, shape)
                drawFlower(Offset(106f, 27f), 13f, shape, ink)
                drawFlower(Offset(72f, 49f), 7.5f, shape, ink)
            }
            drawBottomLeftAccents(wash, shape, ink)
        }
        HomeBackdrop.Actions -> Unit
    }
}

private fun DrawScope.drawBottomLeftAccents(wash: Color, shape: Color, ink: Color) {
    translate(left = 7.dp.toPx(), top = size.height - 38.dp.toPx()) {
        scale(1.2.dp.toPx(), pivot = Offset.Zero) {
            drawCircle(wash, 8.5f, Offset(18f, 16.5f))
            drawCircle(shape, 4.2f, Offset(34f, 14f))
            drawCircle(ink, 2.4f, Offset(57f, 9f))
            drawRoundedTriangle(Offset(48f, 20.5f), 6.4f, 18f, shape)
            drawRoundedTriangle(Offset(69f, 19f), 3.8f, -17f, wash)
        }
    }
}

private fun DrawScope.trailingDoodle(
    width: Float,
    height: Float,
    centered: Boolean = false,
    draw: DrawScope.() -> Unit
) {
    val factor = minOf(1.dp.toPx(), size.width / width, size.height / height)
    if (factor <= 0f) return
    val top = if (centered) (size.height - height * factor) / 2f else 0f
    translate(left = size.width - width * factor, top = top) {
        scale(factor, pivot = Offset.Zero) { draw() }
    }
}

internal fun DrawScope.drawRoundedTriangle(center: Offset, radius: Float, angle: Float, color: Color) {
    val triangle = Path().apply {
        moveTo(0f, -radius)
        quadraticTo(radius * .13f, -radius, radius * .27f, radius * -.73f)
        lineTo(radius * .87f, radius * .46f)
        quadraticTo(radius, radius * .72f, radius * .72f, radius * .72f)
        lineTo(radius * -.72f, radius * .72f)
        quadraticTo(-radius, radius * .72f, radius * -.87f, radius * .46f)
        lineTo(radius * -.27f, radius * -.73f)
        quadraticTo(radius * -.13f, -radius, 0f, -radius)
        close()
    }
    translate(center.x, center.y) {
        rotate(angle, pivot = Offset.Zero) { drawPath(triangle, color) }
    }
}

private fun DrawScope.drawPaw(center: Offset, angle: Float, factor: Float, color: Color) {
    translate(center.x, center.y) {
        rotate(angle, pivot = Offset.Zero) {
            scale(factor, pivot = Offset.Zero) {
                drawOval(color, topLeft = Offset(-6f, 0f), size = Size(12f, 9f))
                drawCircle(color, 2.5f, Offset(-7.8f, -2.8f))
                drawCircle(color, 2.7f, Offset(-2.9f, -7f))
                drawCircle(color, 2.7f, Offset(2.9f, -7f))
                drawCircle(color, 2.5f, Offset(7.8f, -2.8f))
            }
        }
    }
}

private fun DrawScope.drawFlower(center: Offset, radius: Float, petals: Color, ink: Color) {
    val reach = radius * .68f
    for (direction in listOf(Offset(0f, -reach), Offset(reach, 0f), Offset(0f, reach), Offset(-reach, 0f))) {
        drawCircle(petals, radius * .56f, center + direction)
    }
    drawCircle(ink, radius * .26f, center)
}
