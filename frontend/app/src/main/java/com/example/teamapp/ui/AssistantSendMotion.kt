package com.example.teamapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

internal val AssistantBubbleHorizontalPadding = 14.dp
internal val AssistantBubbleVerticalPadding = 10.dp
internal val AssistantOutgoingBubbleShape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)

internal class AssistantSendMotion {
    var composerTextBounds: Rect? = null
    internal var enabled = false
    internal var flight by mutableStateOf<AssistantSendFlight?>(null)
        private set

    fun start(id: String, text: String) {
        val source = composerTextBounds
        flight = if (enabled && source != null && source.isFinite && !source.isEmpty) {
            AssistantSendFlight(id, text, source)
        } else null
    }

    fun finish(id: String) {
        if (flight?.id == id) flight = null
    }

    fun bubbleModifier(id: String): Modifier = Modifier.onGloballyPositioned { coordinates ->
        val active = flight?.takeIf { it.id == id } ?: return@onGloballyPositioned
        val position = coordinates.positionInRoot()
        val measured = coordinates.size
        active.destination = Rect(
            position.x, position.y, position.x + measured.width, position.y + measured.height
        )
    }.graphicsLayer {
        val active = flight
        alpha = if (active?.id == id && active.destination != null && active.overlayOrigin != null) 0f else 1f
    }
}

internal class AssistantSendFlight(val id: String, val text: String, val source: Rect) {
    var destination by mutableStateOf<Rect?>(null)
    var overlayOrigin by mutableStateOf<Offset?>(null)
}

@Composable
internal fun rememberAssistantSendMotion(): AssistantSendMotion {
    val motion = remember { AssistantSendMotion() }
    val enabled = rememberMotionEnabled()
    SideEffect {
        motion.enabled = enabled
        if (!enabled) motion.flight?.let { motion.finish(it.id) }
    }
    return motion
}

@Composable
internal fun AssistantSendMotionOverlay(motion: AssistantSendMotion, modifier: Modifier = Modifier) {
    val flight = motion.flight ?: return
    val progress = remember(flight) { Animatable(0f) }
    LaunchedEffect(flight) {
        // Finish on time even if the destination has scrolled out of the lazy list.
        progress.animateTo(1f, tween(AppMotion.Page, easing = LinearEasing))
        motion.finish(flight.id)
    }

    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    val textMeasurer = rememberTextMeasurer()
    Canvas(
        modifier.onGloballyPositioned { flight.overlayOrigin = it.positionInRoot() }
            .testTag("assistant-send-flight")
    ) {
        val origin = flight.overlayOrigin ?: return@Canvas
        val destination = flight.destination ?: return@Canvas
        if (!destination.isFinite || destination.isEmpty) return@Canvas

        val elapsed = progress.value
        // Text moves toward the right edge before the bubble lifts to its final row.
        val slide = AppMotion.easing.transform((elapsed / .73f).coerceIn(0f, 1f))
        val lift = if (elapsed < .85f) {
            1.035f * AppMotion.easing.transform(((elapsed - .12f) / .73f).coerceIn(0f, 1f))
        } else {
            lerp(1.035f, 1f, (elapsed - .85f) / .15f)
        }
        val opacity = ((elapsed - .08f) / .67f).coerceIn(0f, 1f)
        val source = flight.source
        val horizontalPadding = AssistantBubbleHorizontalPadding.roundToPx()
        val verticalPadding = AssistantBubbleVerticalPadding.roundToPx()
        val left = lerp(source.left - horizontalPadding, destination.left, slide) - origin.x
        val top = lerp(source.top, destination.top, lift) - origin.y
        val width = lerp(source.width + horizontalPadding, destination.width, slide)
        val height = lerp(source.height, destination.height, lift)
        val corner = lerpDp(20.dp, 6.dp, slide)
        val shape = RoundedCornerShape(20.dp, 20.dp, corner, 20.dp)
        val outline = shape.createOutline(Size(width, height), layoutDirection, this)

        val textWidth = (destination.width.roundToInt() - 2 * horizontalPadding).coerceAtLeast(1)
        val textLayout = textMeasurer.measure(flight.text, style, constraints = Constraints(maxWidth = textWidth))
        val sourceTextInset = ((source.height - textLayout.size.height) / 2f).coerceAtLeast(0f)
        clipRect {
            translate(left, top) { drawOutline(outline, colors.secondaryContainer, alpha = opacity) }
            clipRect(left, top, left + width, top + height) {
                drawText(
                    textLayout,
                    color = lerpColor(colors.onSurface, colors.onSecondaryContainer, opacity),
                    topLeft = Offset(left + horizontalPadding, top + lerp(sourceTextInset, verticalPadding.toFloat(), lift))
                )
            }
        }
    }
}
