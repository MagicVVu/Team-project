package com.example.teamapp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.ui.i18n.rememberUiStrings

@Composable
internal fun rememberAssistantToolsExpanded(scopeKey: String, lastMessageKey: String?): MutableState<Boolean> {
    val expanded = rememberSaveable(scopeKey) { mutableStateOf(false) }
    // Restored history and messages sent from another entry point also start in chat mode.
    LaunchedEffect(lastMessageKey) { if (lastMessageKey != null) expanded.value = false }
    return expanded
}

@Composable
internal fun AssistantChatHeader(expanded: Boolean, toggle: () -> Unit, showBrand: Boolean, close: (() -> Unit)? = null) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val toggleInteractions = remember { MutableInteractionSource() }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(AppMotion.Duration, easing = AppMotion.easing),
        label = "assistant-shortcuts-arrow"
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showBrand) {
            MewMascot(MewPose.Thinking, Modifier.size(32.dp).testTag("assistant-ip"), description = null)
            Text(strings.get(R.string.brand_assistant_title), Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else Spacer(Modifier.weight(1f))
        FilledTonalButton(
            onClick = toggle,
            interactionSource = toggleInteractions,
            modifier = Modifier.heightIn(min = 48.dp).springPressFeedback(toggleInteractions, .97f)
                .testTag("ai-tools-toggle").semantics {
                    stateDescription = if (expanded) strings.tr("已展开", "Expanded") else strings.tr("已折叠", "Collapsed")
                },
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = if (expanded) colors.primaryContainer else colors.surfaceContainerHigh,
                contentColor = if (expanded) colors.onPrimaryContainer else colors.onSurface
            ),
            contentPadding = PaddingValues(start = 12.dp, end = 8.dp)
        ) {
            Text(strings.tr("快捷功能", "Shortcuts"), style = MaterialTheme.typography.labelMedium)
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null,
                modifier = Modifier.size(18.dp).rotate(arrowRotation))
        }
        close?.let { onClose ->
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp).testTag("assistant-close")) {
                Text(strings.get(R.string.ui_close))
            }
        }
    }
}

@Composable
internal fun AssistantChatViewport(motion: AssistantSendMotion, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), content = content)
        AssistantSendMotionOverlay(motion, Modifier.matchParentSize())
    }
}

@Composable
internal fun AssistantMessageBubble(
    message: String,
    fromUser: Boolean,
    modifier: Modifier = Modifier,
    caption: String? = null,
    bubbleModifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val shape = if (fromUser) AssistantOutgoingBubbleShape else RoundedCornerShape(
        topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp
    )
    Box(
        modifier.fillMaxWidth().padding(
            start = if (fromUser) 44.dp else 0.dp,
            end = if (fromUser) 0.dp else 44.dp
        ),
        contentAlignment = if (fromUser) Alignment.TopEnd else Alignment.TopStart
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 480.dp).then(bubbleModifier).semantics(mergeDescendants = true) {},
            shape = shape,
            color = if (fromUser) colors.secondaryContainer else colors.primaryContainer,
            contentColor = if (fromUser) colors.onSecondaryContainer else colors.onPrimaryContainer
        ) {
            Column(Modifier.padding(horizontal = AssistantBubbleHorizontalPadding, vertical = AssistantBubbleVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!fromUser) Text("Mew", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                caption?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                Text(message, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

internal val AssistantThinkingBubbleHeight = 36.dp

@Composable
internal fun AssistantThinkingBubble() {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val description = strings.tr("助手正在思考", "Assistant is thinking")
    val transition = if (rememberMotionEnabled()) rememberInfiniteTransition(label = "assistant-thinking") else null
    Row(
        modifier = Modifier.testTag("assistant-thinking")
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            }
            .background(colors.surfaceContainerHigh, CircleShape)
            .height(AssistantThinkingBubbleHeight)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { dot ->
            val opacity = transition?.animateFloat(
                initialValue = .42f,
                targetValue = .42f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = AppMotion.Quick * 6
                        .42f at 0
                        .88f at AppMotion.Quick * 2
                        .42f at AppMotion.Quick * 4
                    },
                    initialStartOffset = StartOffset(dot * AppMotion.Quick)
                ),
                label = "thinking-dot"
            )
            Spacer(Modifier.size(6.dp)
                .graphicsLayer { alpha = opacity?.value ?: .65f }
                .background(colors.onSurfaceVariant, CircleShape))
        }
    }
}

@Composable
internal fun Modifier.keepLatestMessageOnResize(transcript: LazyListState): Modifier = then(remember(transcript) {
    var previousHeight = -1
    Modifier.layout { measurable, constraints ->
        // A forward list normally anchors its first visible row during a resize. Keep the
        // bottom row in view only if the reader was already at the end of the transcript.
        if (previousHeight >= 0 && previousHeight != constraints.maxHeight &&
            !transcript.canScrollForward && !transcript.isScrollInProgress) {
            val last = transcript.layoutInfo.totalItemsCount - 1
            if (last >= 0) transcript.requestScrollToItem(last)
        }
        previousHeight = constraints.maxHeight
        val child = measurable.measure(constraints)
        layout(child.width, child.height) { child.placeRelative(0, 0) }
    }
})

@Composable
internal fun AssistantShortcutPanel(expanded: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = expanded
    AnimatedVisibility(
        visibleState = visibility,
        modifier = Modifier.fillMaxWidth(),
        enter = expandVertically(tween(AppMotion.Duration, easing = AppMotion.easing), expandFrom = Alignment.Top) +
            fadeIn(tween(AppMotion.Quick)),
        exit = shrinkVertically(tween(AppMotion.Quick, easing = AppMotion.easing), shrinkTowards = Alignment.Top) +
            fadeOut(tween(AppMotion.Quick))
    ) {
        val colors = MaterialTheme.colorScheme
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight * .55f)
                    .motionInput(expanded).testTag("ai-tools"),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainer,
                border = BorderStroke(1.dp, colors.outlineVariant)
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
            }
        }
    }
}

@Composable
internal fun AssistantQuickActions(
    enabled: Boolean,
    send: (String) -> Unit,
    additionalActions: List<Pair<String, String>> = emptyList()
) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val actions = listOf(
        strings.label("查库存") to strings.tr("家里有什么库存？", "What do we have at home?"),
        strings.label("临期提醒") to strings.tr("哪些快过期了？", "What expires soon?"),
        strings.label("补货建议") to strings.tr("需要补什么？", "What should I buy?")
    ) + additionalActions
    // The experimental FlowRow overload is unavailable in the packaged Compose runtime.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val minimumButtonWidth = 86.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = ((maxWidth + gap) / (minimumButtonWidth + gap)).toInt().coerceIn(1, 3)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            actions.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically) {
                    row.forEach { (label, query) ->
                        val interactions = remember { MutableInteractionSource() }
                        FilledTonalButton(
                            onClick = { send(query) }, enabled = enabled,
                            interactionSource = interactions,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                .springPressFeedback(interactions, .97f, enabled),
                            shape = MaterialTheme.shapes.medium,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
