package com.example.teamapp.ui.ring

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.ui.AppMotion
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlin.math.roundToInt

/** A reveal menu that leaves vertical scrolling to the parent list. */
@Composable
internal fun InventorySwipeCard(
    id: String,
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    swipeEnabled: Boolean,
    modifier: Modifier = Modifier,
    cardModifier: Modifier = Modifier,
    removing: Boolean = false,
    actions: @Composable RowScope.(Boolean) -> Unit,
    content: @Composable () -> Unit
) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val menuExpanded = swipeEnabled && expanded
    val canSwipe = swipeEnabled && !removing

    BoxWithConstraints(modifier.fillMaxWidth().semantics {
        stateDescription = strings.get(when {
            removing -> R.string.ui_preview_removing
            menuExpanded -> R.string.ui_preview_menu_open
            else -> R.string.ui_preview_menu_closed
        })
        if (canSwipe) customActions = listOf(CustomAccessibilityAction(
            strings.get(if (menuExpanded) R.string.ui_preview_hide_actions else R.string.ui_preview_show_actions)
        ) {
            setExpanded(!menuExpanded)
            true
        })
    }) {
        val density = LocalDensity.current
        val menuWidth = minOf(216.dp, (maxWidth - 48.dp).coerceAtLeast(144.dp))
        val menuPx = with(density) { menuWidth.toPx() }
        val velocityThreshold = with(density) { 650.dp.toPx() }
        val position = remember(id) { Animatable(0f) }
        var dragging by remember(id) { mutableStateOf(false) }
        var dragX by remember(id) { mutableFloatStateOf(0f) }
        val offset = when {
            !swipeEnabled -> 0f
            dragging -> dragX
            else -> position.value
        }
        val fullyOpen = menuExpanded && !dragging && !removing && offset <= -menuPx + 1f

        LaunchedEffect(menuExpanded, dragging, menuPx, removing) {
            if (!dragging && !removing) {
                position.animateTo(if (menuExpanded) -menuPx else 0f, spring(dampingRatio = 1f, stiffness = 550f))
            }
        }
        val dragState = rememberDraggableState { delta -> dragX = (dragX + delta).coerceIn(-menuPx, 0f) }

        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)) {
            if (swipeEnabled && (menuExpanded || offset < 0f)) {
                Box(
                    Modifier.matchParentSize().graphicsLayer {
                        val revealProgress = (-offset / menuPx).coerceIn(0f, 1f)
                        alpha = AppMotion.easing.transform(revealProgress)
                    }
                        .then(if (fullyOpen) Modifier else Modifier.clearAndSetSemantics {}),
                    contentAlignment = AbsoluteAlignment.CenterRight
                ) {
                    Row(
                        Modifier.width(menuWidth).fillMaxHeight().padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) { actions(fullyOpen) }
                }
            }
            Surface(
                Modifier.fillMaxWidth().absoluteOffset { IntOffset(offset.roundToInt(), 0) }
                    .then(cardModifier)
                    .then(if (swipeEnabled) Modifier.draggable(
                        dragState, Orientation.Horizontal, enabled = canSwipe,
                        onDragStarted = {
                            position.stop()
                            dragX = position.value
                            dragging = true
                            setExpanded(true)
                        },
                        onDragStopped = { velocity ->
                            position.snapTo(dragX)
                            val open = when {
                                velocity < -velocityThreshold -> true
                                velocity > velocityThreshold -> false
                                else -> dragX < -menuPx * .45f
                            }
                            dragging = false
                            setExpanded(open)
                        }
                    ) else Modifier)
                    .then(if (menuExpanded && canSwipe) Modifier.clickable { setExpanded(false) } else Modifier),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainerLow,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .6f)),
                content = content
            )
        }
    }
}

@Composable
internal fun RowScope.InventorySwipeAction(
    label: String,
    revealed: Boolean,
    available: Boolean,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = revealed && available,
        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).then(modifier),
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            // Keep available actions in the same colors while the swipe still blocks clicks.
            disabledContainerColor = if (available) containerColor else containerColor.copy(alpha = containerColor.alpha * .65f),
            disabledContentColor = if (available) contentColor else contentColor.copy(alpha = contentColor.alpha * .60f),
        ),
        contentPadding = PaddingValues(4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}
