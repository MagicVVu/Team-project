package com.example.teamapp.ui

import com.example.teamapp.ui.i18n.rememberUiStrings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlin.math.sqrt
import com.example.teamapp.R
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.ui.theme.LocalLightDesign
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// The curtain compresses on contact, makes one ballistic hop, and absorbs the second impact.
private object AssistantLandingMotion {
    const val FallEnd = 304
    const val CompressionPeak = FallEnd + 22
    const val ReboundStart = CompressionPeak + 22
    const val ReboundHalfDuration = 64
    const val ReboundPeak = ReboundStart + ReboundHalfDuration
    const val ReboundEnd = ReboundPeak + ReboundHalfDuration
    const val SettlePeak = ReboundEnd + 14
    const val Duration = SettlePeak + 22
    const val LiftPx = 10f
    const val CompressedScale = .994f
    const val SettlingScale = .998f
    val gravity = Easing { fraction -> fraction * fraction }
    val decelerate = Easing { fraction -> 1f - (1f - fraction) * (1f - fraction) }
}

/** A full-screen curtain sits above the entire scaffold, including its navigation bar. */
@Composable
internal fun AssistantPullLayer(
    tab: Int, available: Boolean, store: InventoryStore,
    conversation: SnapshotStateList<Pair<String, Boolean>>,
    snackbar: SnackbarHostState, notify: (String) -> Unit, navigate: ((String) -> Unit)? = null,
    page: String = "home", content: @Composable (Modifier) -> Unit
) {
    val strings = rememberUiStrings()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var heightPx by remember { mutableIntStateOf(0) }
    var layerTop by remember { mutableFloatStateOf(0f) }
    var headerBottom by remember { mutableStateOf<Float?>(null) }
    val headerModifier = Modifier.zIndex(1f).shadow(14.dp, clip = false,
        ambientColor = Color.Black.copy(alpha = .65f), spotColor = Color.Black.copy(alpha = .85f))
        .testTag("app-top-bar")
        .onGloballyPositioned { headerBottom = it.boundsInWindow().bottom }
    val focus = LocalFocusManager.current
    fun dismiss() { focus.clearFocus(); expanded = false }
    val reboundReveal = 1f - AssistantLandingMotion.LiftPx.coerceAtMost(heightPx * .01f) / heightPx.coerceAtLeast(1)
    val transition = updateTransition(expanded, label = "assistant-curtain")
    val reveal = transition.animateFloat(
        transitionSpec = {
            if (targetState) keyframes {
                durationMillis = AssistantLandingMotion.Duration
                // Normalized displacement follows s = 1/2 g t² over the measured height.
                0f at 0 using AssistantLandingMotion.gravity
                1f at AssistantLandingMotion.FallEnd using LinearEasing
                1f at AssistantLandingMotion.ReboundStart using AssistantLandingMotion.decelerate
                reboundReveal at AssistantLandingMotion.ReboundPeak using AssistantLandingMotion.gravity
                1f at AssistantLandingMotion.ReboundEnd
            } else tween(380, easing = AppMotion.easing)
        },
        label = "reveal"
    ) { if (it) 1f else 0f }
    // Both resting states have full scale; opening keyframes supply the brief compression.
    @Suppress("UnusedTransitionTargetStateParameter")
    val impactScale = transition.animateFloat(transitionSpec = {
        if (targetState) keyframes {
            durationMillis = AssistantLandingMotion.Duration
            1f at AssistantLandingMotion.FallEnd using AssistantLandingMotion.decelerate
            AssistantLandingMotion.CompressedScale at AssistantLandingMotion.CompressionPeak using AssistantLandingMotion.gravity
            1f at AssistantLandingMotion.ReboundStart
            1f at AssistantLandingMotion.ReboundEnd using AssistantLandingMotion.decelerate
            AssistantLandingMotion.SettlingScale at AssistantLandingMotion.SettlePeak using FastOutSlowInEasing
            1f at AssistantLandingMotion.Duration
        } else tween(100)
    }, label = "impact-compression") { 1f }
    val visible = transition.currentState || transition.targetState || transition.isRunning
    val curtainReady = expanded && transition.currentState && !transition.isRunning
    val cordRequested = tab in 1..3 && available && !visible && headerBottom != null
    val cordState = remember { MutableTransitionState(false) }
    cordState.targetState = cordRequested
    val cordTransition = rememberTransition(cordState, label = "assistant-cord-presence")
    val cordProgress = cordTransition.animateFloat(
        transitionSpec = {
            tween(if (targetState) 360 else 240,
                easing = if (targetState) LinearOutSlowInEasing else FastOutLinearInEasing)
        }, label = "cord-slide"
    ) { if (it) 1f else 0f }
    // Keep the physical recoil alive behind the incoming curtain, even after the cat slides away.
    val retainRecoil = expanded && !transition.currentState && tab in 1..3 && available
    val cordMounted = cordState.currentState || cordState.targetState || !cordState.isIdle || retainRecoil
    LaunchedEffect(tab, available) { if (tab == 0 || !available) expanded = false }
    BackHandler(expanded) { dismiss() }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { heightPx = it.height }
        .onGloballyPositioned { layerTop = it.boundsInWindow().top }) {
        Box(Modifier.fillMaxSize().motionInput(!visible)) { content(headerModifier) }
        if (cordMounted && headerBottom != null) {
            // Anchor to the measured app bar, including its actual height and system insets.
            // Retain its spring behind the falling sheet until opening has finished.
            Box(Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(0, ((headerBottom ?: layerTop) - layerTop).coerceAtLeast(0f).roundToInt()) }
                .padding(end = if (tab == 3) 8.dp else 16.dp).testTag("assistant-cord-recoil")
                .drawWithContent {
                    // Hide the area above the app bar without clipping the spring's lower overshoot.
                    clipRect(top = 0f, bottom = size.height + AssistantMascotRestHeight.toPx()) {
                        this@drawWithContent.drawContent()
                    }
                }) {
                Box(Modifier.graphicsLayer {
                    translationY = (cordProgress.value - 1f) * size.height
                }.testTag("assistant-cord-appearance")) {
                    Box(Modifier.motionInput(cordRequested && cordState.isIdle)) {
                        AssistantPullCord({ expanded = true }, Modifier, opening = expanded,
                            idleMotion = cordRequested && cordState.isIdle)
                    }
                }
            }
        }
        if (visible) {
            // This surface also blocks touches to the lower page while the curtain is moving.
            val scrim = MaterialTheme.colorScheme.scrim
            val light = LocalLightDesign.current
            val paper = MaterialTheme.colorScheme.background
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = .14f * reveal.value.coerceIn(0f, 1f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }.background(scrim)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}.clearAndSetSemantics {})
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = (reveal.value - 1f) * heightPx }
                .drawWithCache {
                    // Draw outside the paper's Surface so its clip cannot cut off the shadow.
                    // Cache both gradients; animation only translates this complete layer.
                    val spread = 28.dp.toPx()
                    val contact = 4.dp.toPx()
                    val softShadow = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = if (light) .18f else .42f),
                        .3f to Color.Black.copy(alpha = if (light) .08f else .18f),
                        1f to Color.Transparent,
                        startY = size.height, endY = size.height + spread)
                    val edgeShadow = Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = if (light) .12f else .24f), Color.Transparent),
                        startY = size.height, endY = size.height + contact)
                    onDrawBehind {
                        // Extend the paper color below its moving edge: a small hop must not
                        // uncover a blank strip. This also backs the bottom-anchored compression.
                        drawRect(paper, size = Size(size.width, size.height + AssistantLandingMotion.LiftPx + 1f))
                        drawRect(softShadow, Offset(0f, size.height), Size(size.width, spread))
                        drawRect(edgeShadow, Offset(0f, size.height), Size(size.width, contact))
                    }
                }.testTag("assistant-curtain").semantics {
                    paneTitle = "AI 助手"
                    stateDescription = strings.get(if (curtainReady) R.string.ui_open else R.string.ui_transitioning)
                }) {
                Surface(Modifier.fillMaxSize().graphicsLayer {
                    transformOrigin = TransformOrigin(.5f, 1f)
                    scaleY = impactScale.value
                }.testTag("assistant-impact-surface"), color = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground) {
                    Box(Modifier.fillMaxSize().motionInput(curtainReady)) {
                        AssistantCurtainPage(store, conversation, notify, navigate = navigate?.let { open ->
                            { route -> dismiss(); open(route) }
                        }, page = page, curtainReady = curtainReady) { dismiss() }
                        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantPullCord(open: () -> Unit, modifier: Modifier, opening: Boolean, idleMotion: Boolean) {
    val strings = rememberUiStrings()
    val density = LocalDensity.current
    val threshold = with(density) { 72.dp.toPx() }
    val maximum = with(density) { 120.dp.toPx() }
    val velocityLimit = with(density) { 700.dp.toPx() }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val recoil = remember { Animatable(0f) }
    val velocityTracker = remember { VelocityTracker() }
    val scope = rememberCoroutineScope()
    var recoilJob by remember { mutableStateOf<Job?>(null) }
    val ready by remember(threshold) { derivedStateOf { dragging && drag >= threshold } }
    fun extension() = if (dragging) drag else recoil.value
    fun startRecoil(velocity: Float) {
        val displacement = drag
        val releaseVelocity = velocity.coerceIn(-velocityLimit, velocityLimit)
        // Displacement stores spring energy; release velocity adds kinetic energy.
        // Stronger pulls lose less energy per oscillation, so their recoil is more visible.
        val energy = sqrt((displacement / threshold) * (displacement / threshold) +
            (releaseVelocity / velocityLimit) * (releaseVelocity / velocityLimit)).coerceIn(0f, 1f)
        recoilJob?.cancel()
        recoilJob = scope.launch {
            recoil.snapTo(displacement)
            dragging = false
            drag = 0f
            recoil.animateTo(0f,
                animationSpec = spring(dampingRatio = .64f - .24f * energy,
                    stiffness = 320f + 100f * energy, visibilityThreshold = with(density) { .1.dp.toPx() }),
                initialVelocity = releaseVelocity)
        }
    }
    val latestOpen by rememberUpdatedState(open)
    Box(modifier.width(AssistantMascotWidth).layout { measurable, constraints ->
        val height = (AssistantMascotRestHeight.roundToPx() + extension().roundToInt())
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }.testTag("assistant-pull-cord")
        .semantics {
            contentDescription = strings.get(R.string.ui_pull_down_to_open_ai_assistant)
            stateDescription = if (ready) strings.get(R.string.ui_release_to_open_assistant) else strings.get(R.string.ui_pull_down)
            role = Role.Button
            onClick("展开 AI 助手") { latestOpen(); true }
        }
        .pointerInput(velocityTracker) {
            // Include the up event: holding still before release must dissipate flick velocity.
            awaitPointerEventScope {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                    if (change.changedToDownIgnoreConsumed()) velocityTracker.resetTracking()
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                }
            }
        }
        .pointerInput(threshold, maximum, velocityLimit) {
            detectVerticalDragGestures(
                onDragStart = {
                    val current = extension()
                    recoilJob?.cancel()
                    drag = current
                    dragging = true
                },
                onVerticalDrag = { change, amount ->
                    change.consume()
                    drag = (drag + amount).coerceIn(-26.dp.toPx(), maximum)
                },
                onDragEnd = {
                    val shouldOpen = drag >= threshold
                    startRecoil(velocityTracker.calculateVelocity().y)
                    if (shouldOpen) latestOpen()
                },
                onDragCancel = { startRecoil(0f) }
            )
        }, contentAlignment = Alignment.BottomCenter) {
        // Keep the smile throughout the curtain entrance and simultaneous cord recoil.
        AssistantPullMascot(dragging = dragging, smiling = ready || opening,
            idleMotion = idleMotion && !recoil.isRunning)
    }
}

@Composable
private fun AssistantCurtainPage(
    store: InventoryStore, conversation: SnapshotStateList<Pair<String, Boolean>>,
    notify: (String) -> Unit, navigate: ((String) -> Unit)?, page: String, curtainReady: Boolean, close: () -> Unit
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Chat(store, conversation, "", {}, notify, closeAssistant = close, navigate = navigate, page = page,
                curtainReady = curtainReady)
        }
    }
}
