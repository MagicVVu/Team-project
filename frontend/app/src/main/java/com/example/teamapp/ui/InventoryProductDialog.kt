package com.example.teamapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.teamapp.ui.ring.RingPalette
import com.example.teamapp.ui.theme.appearanceFade
import kotlin.math.roundToInt

@Composable
internal fun InventoryProductDialog(
    origin: Rect?,
    title: String,
    palette: RingPalette,
    onClosed: () -> Unit,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val horizontalMargin = 16.dp
    val verticalMargin = 12.dp
    val motion = origin != null && rememberMotionEnabled()
    var closing by remember { mutableStateOf(false) }
    val close: () -> Unit = { if (motion) closing = true else onClosed() }
    val semantics = Modifier.testTag("inventory-detail-card").semantics { paneTitle = title }
    val properties = DialogProperties(usePlatformDefaultWidth = false)
    val shape = RoundedCornerShape(24.dp)
    val border = BorderStroke(1.dp, palette.line)
    LaunchedEffect(closing, motion) { if (closing && !motion) onClosed() }

    Dialog(onDismissRequest = close, properties = properties) {
        if (origin == null || !motion) {
            val entrance = if (origin == null) Modifier.appearanceFade() else Modifier
            Surface(Modifier.fillMaxSize().padding(horizontalMargin, verticalMargin).then(entrance).then(semantics),
                shape = shape, color = palette.panel, border = border, shadowElevation = 5.dp) {
                Column { content(close) }
            }
        } else {
            var screenPosition by remember { mutableStateOf<Offset?>(null) }
            val progress = remember { Animatable(0f) }
            val laidOut = screenPosition != null
            LaunchedEffect(closing, laidOut) {
                if (laidOut && (!closing || progress.value > 0f)) {
                    val duration = if (closing) AppMotion.Duration else AppMotion.Page
                    progress.animateTo(if (closing) 0f else 1f, tween(duration, easing = AppMotion.easing))
                }
                if (closing) onClosed()
            }
            val settled by remember { derivedStateOf { progress.value == 1f } }
            BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { coordinates ->
                screenPosition = coordinates.positionOnScreen().takeIf { it.isSpecified } ?: Offset.Zero
            }) {
                val width = (maxWidth - horizontalMargin * 2).coerceAtLeast(1.dp)
                val height = (maxHeight - verticalMargin * 2).coerceAtLeast(1.dp)
                val target = with(LocalDensity.current) {
                    Rect(horizontalMargin.toPx(), verticalMargin.toPx(),
                        (horizontalMargin + width).toPx(), (verticalMargin + height).toPx())
                }
                val start = if (origin.isEmpty) {
                    Rect(target.center - Offset(target.width * .275f, target.height * .275f), target.size * .55f)
                } else origin.translate(-(screenPosition ?: Offset.Zero))

                Surface(
                    modifier = Modifier.layout { measurable, constraints ->
                        val frame = lerp(start, target, progress.value)
                        val panel = measurable.measure(Constraints.fixed(
                            frame.width.roundToInt().coerceAtLeast(1), frame.height.roundToInt().coerceAtLeast(1)))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            panel.place(frame.left.roundToInt(), frame.top.roundToInt())
                        }
                    }.graphicsLayer { alpha = (progress.value / .18f).coerceIn(0f, 1f) }.then(semantics),
                    shape = shape, color = palette.panel, border = border, shadowElevation = 5.dp,
                ) {
                    // Keep detail text at its final width while the card grows around it.
                    Column(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(width, height)
                        .graphicsLayer { alpha = ((progress.value - .38f) / .42f).coerceIn(0f, 1f) }
                        .motionInput(settled && !closing)) { content(close) }
                }
            }
        }
    }
}
