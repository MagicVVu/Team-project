package com.example.teamapp.ui.ring

import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.R
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.teamapp.data.*
import com.example.teamapp.ui.DesignGlyph
import com.example.teamapp.ui.AppMotion
import com.example.teamapp.ui.AppMotionContent
import com.example.teamapp.ui.drawRoundedTriangle
import com.example.teamapp.ui.motionClickable
import com.example.teamapp.ui.tr
import com.example.teamapp.ui.theme.LocalLightDesign
import com.example.teamapp.ui.theme.PageGutter
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.*

/** Data and actions belong to the caller: this browser never writes to InventoryStore. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StockRingBrowser(
    items: List<StockItem>, reminderDays: Int,
    onOpenItem: (StockItem) -> Unit, onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    onSelectedItem: (StockItem?) -> Unit = {},
    showAddAction: Boolean = false,
    toolbarEndPadding: Dp = 18.dp,
    detailFocus: () -> Float = { 0f },
    hidePreview: Boolean = false,
    onPreviewBounds: (Rect, Boolean) -> Unit = { _, _ -> },
    onOpenSector: ((StockItem, SectorDetailOrigin) -> Unit)? = null,
    liftedSectorId: String? = null,
    arrival: RingArrival? = null,
    onArrivalFinished: (RingArrival) -> Unit = {}
) {
    val strings = rememberUiStrings()
    val light = LocalLightDesign.current
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("全部") }
    var attention by rememberSaveable { mutableStateOf(false) }
    var order by rememberSaveable { mutableStateOf(RingOrder.STATUS) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val scopeKey = listOf(query, category, attention.toString(), order.name)
    val incoming = remember(items, reminderDays, scopeKey) { ringResults(items, reminderDays, query, category, attention, order) }
    var displayed by remember { mutableStateOf(incoming) }
    var previousIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var previousScope by remember { mutableStateOf(scopeKey) }
    var interacting by remember { mutableStateOf(false) }
    val position = remember { Animatable(0f) }
    val resultAlpha = remember { Animatable(1f) }
    val selectionGlow = remember { Animatable(0f) }
    var settledSelection by remember { mutableStateOf(selectedId) }
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    var seeking by remember { mutableStateOf(false) }
    var motion by remember { mutableStateOf<Job?>(null) }
    var motionTarget by remember { mutableStateOf<Int?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val selected = displayed.firstOrNull { it.id == selectedId }
    // Position is read by drawing/placement, so each animation frame does not recompose the browser.
    val displayPosition = remember { { dragPosition ?: position.value } }
    val currentIndex by remember { derivedStateOf { RingMath.index(displayPosition(), displayed.size) } }
    val visibleIndices by remember { derivedStateOf { RingMath.visible(displayPosition(), displayed.size) } }
    val infoItem = if (interacting) displayed.getOrNull(currentIndex) else selected
    val selectedCallback by rememberUpdatedState(onSelectedItem)
    val navigationIndex = motionTarget ?: currentIndex

    LaunchedEffect(selectedId, interacting) {
        if (interacting) {
            selectionGlow.snapTo(0f)
        } else if (settledSelection != selectedId) {
            val previous = settledSelection
            settledSelection = selectedId
            if (previous != null && selectedId != null) {
                selectionGlow.snapTo(1f)
                selectionGlow.animateTo(0f, tween(420, easing = AppMotion.easing))
            } else selectionGlow.snapTo(0f)
        }
    }

    // Freeze ordering during a gesture/animation. Reconcile by ID when the motion finishes.
    LaunchedEffect(incoming, scopeKey, interacting) {
        if (interacting) {
            resultAlpha.animateTo(1f, tween(AppMotion.Quick, easing = AppMotion.easing))
        } else {
            val ids = incoming.map { it.id }
            val reordered = displayed.map { it.id } != ids
            if (reordered && displayed.isNotEmpty()) {
                resultAlpha.animateTo(0f, tween(80, easing = AppMotion.easing))
            }
            selectedId = RingMath.selection(previousIds, ids, selectedId, previousScope != scopeKey)
            displayed = incoming
            previousIds = ids
            previousScope = scopeKey
            motionTarget = null
            position.snapTo(ids.indexOf(selectedId).coerceAtLeast(0).toFloat())
            selectedCallback(incoming.firstOrNull { it.id == selectedId })
            resultAlpha.animateTo(1f, tween(AppMotion.Quick, easing = AppMotion.easing))
        }
    }

    fun settle(value: Float) {
        val start = displayPosition()
        motion?.cancel()
        if (displayed.isEmpty()) { interacting = false; dragPosition = null; seeking = false; motionTarget = null; return }
        val target = RingMath.index(value, displayed.size)
        interacting = true
        motionTarget = target
        motion = coroutineScope.launch {
            // A tap supplies the destination, not the starting frame. Preserve interrupted motion.
            position.snapTo(start)
            dragPosition = null
            seeking = false
            position.animateTo(target.toFloat(), spring(dampingRatio = .92f, stiffness = 420f))
            selectedId = displayed[target].id
            selectedCallback(displayed[target])
            motionTarget = null
            interacting = false
        }
    }

    val palette = remember(light) { RingPalette(if (light) 1f else 0f) }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showAddAction) {
            InventorySearchToolbar(query, { query = it }, onAdd, palette,
                // Match the column's 8dp gap below with 8dp above.
                Modifier.fillMaxWidth().padding(start = PageGutter, top = 8.dp, end = toolbarEndPadding))
        } else {
            Row(Modifier.fillMaxWidth().padding(start = PageGutter, end = toolbarEndPadding)
                .heightIn(min = 28.dp).testTag("ring-toolbar"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.weight(1f).heightIn(min = 28.dp)
                    .background(palette.panel, RoundedCornerShape(18.dp)).border(1.dp, palette.line, RoundedCornerShape(18.dp)).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    DesignGlyph("search", Modifier.size(15.dp), scheme.onSurfaceVariant)
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = type.bodySmall.copy(color = scheme.onSurface),
                        modifier = Modifier.weight(1f).testTag("ring-search").semantics { contentDescription = strings.get(R.string.ui_search_item_names) },
                        decorationBox = { field -> Box {
                            if (query.isEmpty()) Text(strings.get(R.string.ui_search_items), style = type.bodySmall,
                                color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            field()
                        } })
                    if (query.isNotEmpty()) Text(strings.get(R.string.ui_clear), style = type.labelMedium, color = scheme.primary,
                        modifier = Modifier.motionClickable { query = ""; focus.clearFocus() }.padding(3.dp))
                }
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().testTag("ring-viewport")) {
            // Keep the items and their indices together if a frame draws before filtering is laid out.
            val renderedItems = displayed
            val statuses = remember(renderedItems, reminderDays) { renderedItems.map { it.status(reminderDays) } }
            val viewportWidth = maxWidth
            // The scaffold has already reserved the header, cloud banner, navigation and insets.
            val viewportHeight = maxHeight
            val compactViewport = viewportHeight < 320.dp
            val narrowViewport = viewportWidth < 360.dp
            val gutter = if (narrowViewport) 16.dp else PageGutter
            val columnGap = if (narrowViewport) 12.dp else 8.dp
            val seekWidth = viewportWidth * when {
                compactViewport -> .39f
                narrowViewport -> .38f
                else -> .36f
            }
            val categoryWidth = when {
                compactViewport -> maxOf(if (narrowViewport) 144.dp else 166.dp, viewportWidth * .42f)
                narrowViewport -> seekWidth
                else -> maxOf(104.dp, viewportWidth * .27f)
            }
            val rightColumnWidth = maxOf(seekWidth, categoryWidth)
            val infoWidth = minOf(viewportWidth * if (compactViewport) .50f else .55f,
                (viewportWidth - rightColumnWidth - gutter * 2 - columnGap).coerceAtLeast(1.dp))
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = with(androidx.compose.ui.platform.LocalDensity.current) { viewportHeight.toPx() }
            val center = Offset(widthPx * 1.07f, heightPx * .46f)
            val radius = widthPx * .75f
            val thickness = widthPx * .28f
            val inner = radius - thickness / 2f
            val outer = radius + thickness / 2f
            // Each card owns its animation. Its path, badge, icon and text share this transform.
            val elevations = visibleIndices.associateWith { index ->
                key(renderedItems[index].id) { animateFloatAsState(if (index == currentIndex) 1f else 0f,
                    tween(AppMotion.Quick, easing = AppMotion.easing), label = "ring-pop-$index") }
            }
            val density = androidx.compose.ui.platform.LocalDensity.current
            val popPx = with(density) { 12.dp.toPx() }
            val orderedIndices = visibleIndices.sortedBy { it == currentIndex }
            val trackPath = remember(center, inner, outer) {
                sector(center, inner, outer, RingMath.SELECTION_ANGLE - 86f, 172f)
            }
            // Every card has identical geometry. Rotate a cached path instead of rebuilding its teeth.
            val cardPath = remember(center, inner, outer, density) {
                with(density) { sector(center, inner, outer, RingMath.SELECTION_ANGLE - RingMath.SWEEP / 2f,
                    RingMath.SWEEP, .45.dp.toPx(), 2.4.dp.toPx()) }
            }
            val shadowPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.TRANSPARENT
            } }
            var viewportOrigin by remember { mutableStateOf<Offset?>(null) }
            var previewBounds by remember { mutableStateOf(Rect.Zero) }
            var categoryBounds by remember { mutableStateOf(Rect.Zero) }
            var navigationBounds by remember { mutableStateOf(Rect.Zero) }
            val tapItem by rememberUpdatedState<(Int) -> Unit> { index ->
                val item = displayed.getOrNull(index)
                val origin = viewportOrigin
                if (item != null && !interacting && item.id == selectedId) {
                    val amount = elevations[index]?.value ?: 0f
                    val delta = (index - displayPosition()) * RingMath.STEP
                    val radians = RingMath.angle(index, displayPosition()) * PI.toFloat() / 180f
                    val outward = Offset(cos(radians), sin(radians))
                    val scale = 1f + .12f * amount
                    val pivot = center + outward * radius
                    val label = pivot + outward * (popPx * amount - widthPx * .025f * scale)
                    val status = item.status(reminderDays)
                    val snapshot = if (origin != null && onOpenSector != null) {
                        val rotation = delta * PI.toFloat() / 180f
                        val cosDelta = cos(rotation)
                        val sinDelta = sin(rotation)
                        SectorDetailOrigin.capture(cardPath, { point ->
                            val d = point - center
                            val rotated = center + Offset(d.x * cosDelta - d.y * sinDelta, d.x * sinDelta + d.y * cosDelta)
                            origin + pivot + (rotated - pivot) * scale + outward * (popPx * amount)
                        }, origin + label, Size(widthPx * .235f, widthPx * .30f), scale,
                            RingMath.SELECTION_ANGLE - 180f + delta, palette.fills[status.priority],
                            androidx.compose.ui.graphics.lerp(palette.seam, palette.edge, amount),
                            with(density) { (.5f + 3.1f * amount).dp.toPx() } * scale)
                    } else null
                    focus.clearFocus()
                    if (snapshot != null && onOpenSector != null) onOpenSector(item, snapshot) else onOpenItem(item)
                } else {
                    focus.clearFocus()
                    settle(index.toFloat())
                }
            }

            Box(Modifier.fillMaxWidth().height(viewportHeight).clip(RoundedCornerShape(0.dp))
                .onGloballyPositioned { viewportOrigin = it.positionInRoot() }
                .ringAccents(palette)
                .pointerInput(displayed.map { it.id }, widthPx, heightPx) {
                    awaitEachGesture {
                        // Inspect Initial before child clickables consume their down event, while
                        // respecting the parent motionInput blocker on an outgoing page.
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (down.isConsumed) return@awaitEachGesture
                        if (displayed.isEmpty()) return@awaitEachGesture
                        // Overlay controls own their gestures where the ring passes behind them.
                        val rootPosition = down.position + (viewportOrigin ?: return@awaitEachGesture)
                        if (previewBounds.contains(rootPosition) || categoryBounds.contains(rootPosition) ||
                            navigationBounds.contains(rootPosition)) return@awaitEachGesture
                        val distance = (down.position - center).getDistance()
                        if (distance !in (inner - popPx * 2)..(outer + popPx * 2)) return@awaitEachGesture
                        var lastAngle = atan2(down.position.y - center.y, down.position.x - center.x) * 180f / PI.toFloat()
                        var started = false
                        var released = false
                        var tapConsumed = false
                        var blocked = false
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) { blocked = true; break }
                                if (!change.pressed) {
                                    released = true
                                    if (!started) {
                                        // Let a card own its tap; the uncovered arc also accepts taps.
                                        val main = awaitPointerEvent(PointerEventPass.Main)
                                        tapConsumed = main.changes.firstOrNull { it.id == down.id }?.isConsumed == true
                                    }
                                    break
                                }
                                if (!started && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    started = true
                                    focus.clearFocus()
                                    motion?.cancel()
                                    motionTarget = null
                                    interacting = true
                                    dragPosition = displayPosition()
                                }
                                if (started) {
                                    val angle = atan2(change.position.y - center.y, change.position.x - center.x) * 180f / PI.toFloat()
                                    dragPosition = RingMath.drag(dragPosition ?: position.value, RingMath.deltaDegrees(lastAngle, angle), displayed.size)
                                    change.consume()
                                    lastAngle = angle
                                }
                            } while (true)
                        } finally {
                            if (started) {
                                if (blocked) { dragPosition = null; seeking = false; interacting = false }
                                else settle(dragPosition ?: position.value)
                            }
                        }
                        // Card labels handle taps. The background also accepts taps on the arc.
                        if (!started && released && !tapConsumed) {
                            val angle = atan2(down.position.y - center.y, down.position.x - center.x) * 180f / PI.toFloat()
                            val relative = RingMath.deltaDegrees(RingMath.SELECTION_ANGLE, angle)
                            val target = (displayPosition() + relative / RingMath.STEP).roundToInt()
                            if (abs(relative) <= 80f && target in displayed.indices) tapItem(target)
                        }
                    }
                }) {
                Canvas(Modifier.fillMaxSize().graphicsLayer {
                    alpha = resultAlpha.value
                    scaleX = 1f - .025f * detailFocus(); scaleY = scaleX
                }) {
                    val framePosition = displayPosition()
                    val frameIndex = RingMath.index(framePosition, renderedItems.size)
                    val quiet = 1f - .28f * detailFocus()
                    drawPath(trackPath, palette.track.copy(alpha = quiet))
                    val guideRadius = inner - 13.dp.toPx()
                    val guideBounds = Offset(center.x - guideRadius, center.y - guideRadius)
                    val guideSize = Size(guideRadius * 2, guideRadius * 2)
                    // A quiet continuous rail with rounded ends follows the inner contour.
                    drawArc(palette.line.copy(alpha = quiet), RingMath.SELECTION_ANGLE - 83f, 166f, false,
                        guideBounds, guideSize, style = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round))
                    if (renderedItems.isNotEmpty()) {
                        drawArc(palette.accent.copy(alpha = .10f), RingMath.SELECTION_ANGLE - 7f, 14f, false,
                            guideBounds, guideSize, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
                        drawArc(palette.accent, RingMath.SELECTION_ANGLE - 7f, 14f, false,
                            guideBounds, guideSize, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round))
                    }
                    orderedIndices.forEach { index ->
                        val item = renderedItems[index]
                        if (item.id == liftedSectorId) return@forEach
                        val delta = (index - framePosition) * RingMath.STEP
                        if (delta in RingMath.MIN_VISIBLE_DELTA..RingMath.MAX_VISIBLE_DELTA) {
                            val status = statuses[index]
                            val amount = elevations.getValue(index).value
                            val radians = RingMath.angle(index, framePosition) * PI.toFloat() / 180f
                            val pivot = center + Offset(radius * cos(radians), radius * sin(radians))
                            withTransform({
                                translate(cos(radians) * popPx * amount, sin(radians) * popPx * amount)
                                scale(1f + .12f * amount, 1f + .12f * amount, pivot)
                                rotate(delta, center)
                            }) {
                                if (amount > .01f) drawIntoCanvas { canvas ->
                                    shadowPaint.setShadowLayer(7.dp.toPx() * amount, 0f, 4.dp.toPx() * amount,
                                        android.graphics.Color.argb(((if (light) 45 else 95) * amount).toInt(), 0, 0, 0))
                                    canvas.nativeCanvas.drawPath(cardPath.asAndroidPath(), shadowPaint)
                                }
                                val cardAlpha = if (index == frameIndex) 1f else quiet
                                drawPath(cardPath, palette.fills[status.priority].copy(alpha = cardAlpha))
                                drawPath(cardPath, androidx.compose.ui.graphics.lerp(palette.seam, palette.edge, amount).copy(alpha = cardAlpha), style = Stroke((.5f + 3.1f * amount).dp.toPx()))
                                if (item.id == settledSelection && !interacting) {
                                    val glow = selectionGlow.value
                                    if (glow > 0f) {
                                        drawPath(cardPath, palette.accent.copy(alpha = .24f * glow), style = Stroke(8.dp.toPx()))
                                        drawPath(cardPath, palette.edge.copy(alpha = .86f * glow), style = Stroke(4.dp.toPx()))
                                    }
                                }
                            }
                        }
                    }
                }
                orderedIndices.forEach { index ->
                    key(renderedItems[index].id) {
                        val item = renderedItems[index]
                        val elevation = elevations.getValue(index)
                        val boxWidth = viewportWidth * .235f
                        val boxHeight = viewportWidth * .30f
                        val contentRadius = radius - widthPx * .025f
                        Column(Modifier.offset {
                            val angle = RingMath.angle(index, displayPosition()) * PI.toFloat() / 180f
                            val amount = elevation.value
                            val contentDistance = radius + (contentRadius - radius) * (1f + .12f * amount) + popPx * amount
                            val labelCenter = center + Offset(cos(angle), sin(angle)) * contentDistance
                            val focusedCenter = Offset(widthPx / 2, heightPx / 2) + (labelCenter - Offset(widthPx / 2, heightPx / 2)) * (1f - .025f * detailFocus())
                            IntOffset((focusedCenter.x - widthPx * .235f / 2f).roundToInt(), (focusedCenter.y - widthPx * .30f / 2f).roundToInt())
                        }
                            .size(boxWidth, boxHeight).testTag("ring-card-${item.id}")
                            .semantics { contentDescription = strings.get(R.string.ui_ring_item, item.name); this.selected = index == currentIndex }
                            .graphicsLayer {
                                rotationZ = RingMath.angle(index, displayPosition()) - 180f
                                scaleX = (1f + .12f * elevation.value) * (1f - .025f * detailFocus()); scaleY = scaleX
                                alpha = if (item.id == liftedSectorId) 0f else resultAlpha.value * if (index == currentIndex) 1f else (1f - .28f * detailFocus())
                            }
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { tapItem(index) },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            RingSectorLabel(item, palette)
                        }
                        val badgeRadius = radius + thickness * .34f
                        Box(Modifier.offset {
                            val angle = RingMath.angle(index, displayPosition()) * PI.toFloat() / 180f
                            val amount = elevation.value
                            val badgeDistance = radius + (badgeRadius - radius) * (1f + .12f * amount) + popPx * amount
                            val badgeCenter = center + Offset(cos(angle), sin(angle)) * badgeDistance
                            val focusedCenter = Offset(widthPx / 2, heightPx / 2) + (badgeCenter - Offset(widthPx / 2, heightPx / 2)) * (1f - .025f * detailFocus())
                            IntOffset((focusedCenter.x - with(density) { 16.dp.toPx() } / 2f).roundToInt(), (focusedCenter.y - with(density) { 48.dp.toPx() } / 2f).roundToInt())
                        }
                            .size(16.dp, 48.dp).graphicsLayer {
                                rotationZ = RingMath.angle(index, displayPosition()) - 180f
                                scaleX = (1f + .12f * elevation.value) * (1f - .025f * detailFocus()); scaleY = scaleX
                                alpha = if (item.id == liftedSectorId) 0f else resultAlpha.value * if (index == currentIndex) 1f else (1f - .28f * detailFocus())
                            }
                            .background(palette.badge, RoundedCornerShape(2.dp)).padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
                            val status = statuses[index]
                            val badgeText = when {
                                status.terminal -> if (strings.english) "E\nN\nD" else "已\n结\n束"
                                status.expired -> if (strings.english) "E\nX\nP" else "已\n过\n期"
                                status.days == 0L -> if (strings.english) "T\nO\nD" else "今\n天"
                                status.days != null && status.days < 100 -> if (strings.english) "${status.days}\nd" else "${status.days}\n天"
                                status.low -> if (strings.english) "L\nO\nW" else "需\n补"
                                else -> if (strings.english) "O\nK" else "正\n常"
                            }
                            Text(badgeText, fontSize = 8.sp, lineHeight = 11.sp, color = palette.badgeInk, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
                // The card and navigation sit in the lower empty area, as in the design reference.
                AppMotionContent(infoItem, label = "ring-selection",
                    // A fast seek updates one preview instead of composing an exit for every item.
                    contentKey = { if (interacting) "ring-preview" else it?.id },
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = gutter, bottom = 12.dp)
                        .width(infoWidth).onGloballyPositioned { previewBounds = it.boundsInRoot() }
                        .graphicsLayer { alpha = if (hidePreview) 0f else 1f }) { cardItem ->
                    if (cardItem != null) {
                        RingInfoCard(cardItem, reminderDays, !interacting && !hidePreview, { onOpenItem(cardItem) }, palette,
                            Modifier.fillMaxWidth().onGloballyPositioned { if (!interacting) onPreviewBounds(it.boundsInRoot(), compactViewport) }, compactViewport)
                    } else {
                        Column(Modifier.fillMaxWidth()
                            .background(palette.detailPanel, RoundedCornerShape(14.dp)).border(1.dp, palette.detailLine, RoundedCornerShape(14.dp)).padding(12.dp)) {
                            Text(if (items.isEmpty()) strings.get(R.string.ui_every_little_thing__remembered_2) else strings.get(R.string.ui_no_matching_items_2),
                                style = type.titleSmall, color = palette.ink)
                            Text(if (items.isEmpty()) strings.get(R.string.ui_add_your_first_item_to_start) else strings.get(R.string.ui_try_clearing_the_search_or_category),
                                style = type.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                            TextButton(onClick = { if (items.isEmpty()) onAdd() else { query = ""; category = "全部"; attention = false; focus.clearFocus() } },
                                contentPadding = PaddingValues(0.dp), modifier = Modifier.testTag("ring-empty-action")) {
                                Text(if (items.isEmpty()) strings.get(R.string.ui___add_item) else strings.get(R.string.ui_clear_search_and_filters))
                            }
                        }
                    }
                }
                Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = gutter, bottom = 12.dp)
                    .width(rightColumnWidth), horizontalAlignment = Alignment.End) {
                    val categoryAlignment = when {
                        compactViewport -> Alignment.TopEnd
                        narrowViewport -> Alignment.BottomEnd
                        else -> Alignment.CenterEnd
                    }
                    // Reserve the navigation height before measuring the filters, including at large font scales.
                    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp), contentAlignment = categoryAlignment) {
                        CategoryPanel(items, reminderDays, query, category, { category = it; focus.clearFocus() },
                            attention, { attention = it }, order, { order = it },
                            Modifier.width(categoryWidth).onGloballyPositioned { categoryBounds = it.boundsInRoot() }
                                .verticalScroll(rememberScrollState()),
                            onAdd, palette, compactViewport)
                    }
                    Column(Modifier.width(seekWidth).onGloballyPositioned { navigationBounds = it.boundsInRoot() },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            RingStepButton(true, navigationIndex > 0, "ring-previous", palette) { settle(((motionTarget ?: currentIndex) - 1).toFloat()) }
                            val number = if (currentIndex < 0) 0 else currentIndex + 1
                            val total = displayed.size
                            RingResultCount(number, total, scheme.onSurfaceVariant,
                                Modifier.weight(1f).testTag("ring-position").clearAndSetSemantics {
                                    text = AnnotatedString("$number / $total")
                                    contentDescription = strings.get(R.string.ui_position_of, number, total)
                                })
                            RingStepButton(false, navigationIndex >= 0 && navigationIndex < displayed.lastIndex, "ring-next", palette) { settle(((motionTarget ?: currentIndex) + 1).toFloat()) }
                        }
                        if (displayed.size > 1) {
                            RingSeekSlider(displayPosition, displayed.lastIndex.toFloat(), palette, onValueChange = {
                                motion?.cancel(); motionTarget = null; interacting = true; seeking = true; dragPosition = it; focus.clearFocus()
                            }, onValueChangeFinished = { settle(displayPosition()) })
                            if (!compactViewport) Text(if (seeking) strings.get(R.string.ui_go_to, displayed[currentIndex].name) else strings.get(R.string.ui_swipe_to_browse___drag_to),
                                style = type.labelSmall, textAlign = TextAlign.Center, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, color = scheme.onSurfaceVariant, modifier = Modifier.testTag("ring-seek-label"))
                        }
                    }
                }
                if (arrival != null) {
                    val radians = RingMath.SELECTION_ANGLE * PI.toFloat() / 180f
                    val landing = center + Offset(cos(radians), sin(radians)) * (inner - with(density) { 13.dp.toPx() })
                    RingArrivalEffect(arrival, Offset(widthPx * .54f, heightPx * .89f), landing, palette, onArrivalFinished)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PageGutter).padding(bottom = 3.dp)) {
            val fullLegendWidth = (if (strings.english) 270.dp else 180.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val labelsPerRow = if (maxWidth >= fullLegendWidth) 4 else 2
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("已过期", "临期", "库存不足", "正常").withIndex().chunked(labelsPerRow).forEach { labels ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically) {
                        labels.forEach { (index, label) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.size(6.dp).background(palette.fills[index], CircleShape))
                                Text(strings.label(label), style = type.labelSmall, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Keep the slider's per-frame value read out of the ring's composition. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RingSeekSlider(position: () -> Float, lastIndex: Float, palette: RingPalette,
    onValueChange: (Float) -> Unit, onValueChangeFinished: () -> Unit) {
    Slider(value = position().coerceIn(0f, lastIndex), onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished, valueRange = 0f..lastIndex,
        colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent, inactiveTrackColor = palette.track),
        thumb = { Box(Modifier.size(12.dp).background(palette.accent, androidx.compose.foundation.shape.CircleShape)
            .border(1.5.dp, palette.panel, androidx.compose.foundation.shape.CircleShape)) },
        track = { state -> SliderDefaults.Track(state, modifier = Modifier.height(3.dp)) },
        modifier = Modifier.fillMaxWidth().height(28.dp).testTag("ring-seek"))
}

internal class RingPalette(private val light: Float) {
    private fun color(dark: Long, pale: Long) = androidx.compose.ui.graphics.lerp(Color(dark), Color(pale), light)
    val fills = listOf(color(0xFF58494D, 0xFFD98F85), color(0xFF575346, 0xFFE7B580),
        color(0xFF444A3F, 0xFFC4CEAC), color(0xFF353D37, 0xFFD7DCC8))
    val panel = color(0xFF242528, 0xFFF4F2DE)
    val line = color(0xFF3D3F42, 0xFFD8DFC1)
    val detailPanel = panel.copy(alpha = .93f)
    val detailLine = line.copy(alpha = .75f)
    val track = color(0xFF2B2D2B, 0xFFE8ECD9)
    val edge = color(0xFFD2D8C6, 0xFFFFFFF3)
    val seam = color(0xFF686C60, 0xFFFFFFF3)
    val ink = color(0xFFEBEBDF, 0xFF38452E)
    val accent = color(0xFFA1AD91, 0xFF657F46)
    val leaf = accent.copy(alpha = .28f)
    val lightDot = color(0xFFB4A274, 0xFFE2C16B).copy(alpha = .5f)
    val badge = color(0xFFA4AD95, 0xFF838466)
    val badgeInk = color(0xFF30392B, 0xFFFFFFF1)
}

/** Decorative shapes sit behind the ring controls. */
private fun Modifier.ringAccents(palette: RingPalette): Modifier = drawWithCache {
    val unit = 1.dp.toPx()
    val origin = Offset(18.dp.toPx(), 10.dp.toPx())
    val sprig = Path().apply {
        moveTo(5f, 29f)
        cubicTo(12f, 23f, 14f, 16f, 18f, 7f)
        moveTo(10f, 23f)
        cubicTo(1f, 21f, 0f, 13f, 1f, 10f)
        cubicTo(8f, 12f, 12f, 17f, 10f, 23f)
        moveTo(14f, 14f)
        cubicTo(14f, 6f, 22f, 1f, 28f, 2f)
        cubicTo(26f, 9f, 20f, 14f, 14f, 14f)
    }
    val sparkle = Path().apply {
        moveTo(0f, -3.5f)
        quadraticTo(.8f, -.8f, 3.5f, 0f)
        quadraticTo(.8f, .8f, 0f, 3.5f)
        quadraticTo(-.8f, .8f, -3.5f, 0f)
        quadraticTo(-.8f, -.8f, 0f, -3.5f)
        close()
    }
    onDrawBehind {
        withTransform({ translate(origin.x, origin.y); scale(unit, unit, Offset.Zero) }) {
            drawPath(sprig, palette.leaf, style = Stroke(.9f, cap = StrokeCap.Round))
        }
        drawRingConfetti(origin + Offset(39f * unit, 13f * unit), palette)
        withTransform({ translate(23f * unit, size.height - 6f * unit); scale(unit, unit, Offset.Zero) }) {
            drawPath(sparkle, palette.lightDot)
        }
        drawCircle(palette.leaf, 1.5.dp.toPx(), Offset(17.dp.toPx(), size.height - 3.dp.toPx()))
        drawCircle(palette.lightDot, 1.8.dp.toPx(), Offset(34.dp.toPx(), size.height - 5.dp.toPx()))
        drawRoundedTriangle(Offset(47.dp.toPx(), size.height - 7.dp.toPx()), 3.6.dp.toPx(), 15f, palette.leaf)
    }
}

private fun DrawScope.drawRingConfetti(center: Offset, palette: RingPalette) {
    val unit = 1.dp.toPx()
    drawCircle(palette.leaf, 1.8f * unit, center + Offset(-8f * unit, 1.5f * unit))
    drawRoundedTriangle(center, 4.2f * unit, -12f, palette.leaf)
    drawCircle(palette.lightDot.copy(alpha = .38f), 2.5f * unit, center + Offset(8f * unit, -3f * unit))
}

private fun Modifier.categoryAccents(palette: RingPalette): Modifier = drawWithCache {
    val minWidth = (104.dp * fontScale.coerceAtLeast(1f)).toPx()
    val center = Offset(size.width - 22.dp.toPx(), 15.dp.toPx())
    onDrawBehind {
        if (size.width >= minWidth) drawRingConfetti(center, palette)
    }
}

@Composable
private fun RingStepButton(previous: Boolean, enabled: Boolean, tag: String, palette: RingPalette, action: () -> Unit) {
    val strings = rememberUiStrings()
    TextButton(onClick = action, enabled = enabled, contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(30.dp).testTag(tag),
        colors = ButtonDefaults.textButtonColors(containerColor = palette.panel, contentColor = palette.accent, disabledContainerColor = palette.panel.copy(alpha = .65f)),
        shape = CircleShape) {
        Icon(if (previous) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            if (previous) strings.tr("上一件", "Previous item") else strings.tr("下一件", "Next item"), Modifier.size(20.dp))
    }
}

@Composable
internal fun RingInfoCard(item: StockItem, days: Int, enabled: Boolean, open: () -> Unit, palette: RingPalette, modifier: Modifier, compactViewport: Boolean = false) {
    val strings = rememberUiStrings()
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val factStyle = if (compactViewport) type.labelSmall else type.bodySmall
    val factLines = if (compactViewport) 1 else 2
    val status = item.status(days)
    val statusText = buildString {
        append(if (status.expired) strings.get(R.string.ui_expired_3) else strings.label(status.label))
        when { status.expired -> append(" " + strings.days(-(status.days ?: 0))); status.soon -> append(strings.get(R.string.ui___day_s__left, if (strings.english) strings.days(status.days ?: 0) else status.days)) }
        if (status.low) append(strings.get(R.string.ui___short, (item.minimum - item.quantity).display(), item.unit))
    }
    Card(
        modifier = modifier.testTag("ring-selected-info").semantics { contentDescription = strings.get(R.string.ui_selected_item, item.name) }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = open), shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, palette.detailLine), colors = CardDefaults.cardColors(
            containerColor = palette.detailPanel, contentColor = palette.ink,
            disabledContainerColor = palette.detailPanel, disabledContentColor = palette.ink)) {
        BoxWithConstraints {
            val narrowCard = maxWidth < 168.dp
            val horizontalPadding = when {
                compactViewport -> 8.dp
                narrowCard -> 10.dp
                else -> 12.dp
            }
            val iconSize = when {
                compactViewport -> 30.dp
                narrowCard -> 32.dp
                else -> 40.dp
            }
            Column(Modifier.padding(horizontal = horizontalPadding, vertical = if (compactViewport) 8.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(if (compactViewport) 2.dp else 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.name, Modifier.testTag("ring-info-name"),
                            style = if (compactViewport) type.titleSmall else type.titleMedium,
                            color = palette.ink, maxLines = factLines, overflow = TextOverflow.Ellipsis)
                        Text("${strings.label(item.category)} · ${item.location}", style = factStyle,
                            color = scheme.onSurfaceVariant, maxLines = factLines, overflow = TextOverflow.Ellipsis)
                    }
                    RingItemIllustration(item, Modifier.size(iconSize).testTag("ring-info-icon"))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.stockCountText, Modifier.widthIn(max = 84.dp).alignByBaseline(),
                        style = (if (compactViewport) type.titleSmall else type.titleMedium).copy(fontFeatureSettings = "tnum"),
                        color = palette.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(statusText, Modifier.weight(1f).alignByBaseline(), style = factStyle, textAlign = TextAlign.End,
                        color = palette.accent, maxLines = factLines, overflow = TextOverflow.Ellipsis)
                }
                Column {
                    Text(strings.get(R.string.ui_expires, item.expiry.ifBlank { strings.get(R.string.ui_not_set) }),
                        style = factStyle, color = scheme.onSurfaceVariant, maxLines = factLines, overflow = TextOverflow.Ellipsis)
                    if (item.minimum > 0) Text(strings.get(R.string.ui_minimum, item.minimum.display(), item.unit),
                        style = factStyle, color = scheme.onSurfaceVariant, maxLines = factLines, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun RingSectorLabel(item: StockItem, palette: RingPalette) {
    val type = MaterialTheme.typography
    RingItemIllustration(item, Modifier.size(32.dp))
    Text(item.name, style = type.labelMedium, color = palette.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    Text(item.stockCountText, style = type.labelSmall.copy(fontFeatureSettings = "tnum"), color = palette.ink, maxLines = 1)
}

private fun sector(center: Offset, inner: Float, outer: Float, start: Float, sweep: Float, tooth: Float = 0f, pitch: Float = 1f): Path {
    val radians = start * PI.toFloat() / 180f
    return Path().apply {
        fun edge(from: Float, to: Float, angle: Float) {
            val direction = Offset(cos(angle), sin(angle))
            val normal = Offset(-sin(angle), cos(angle))
            val steps = (abs(to - from) / pitch).roundToInt().coerceAtLeast(2)
            for (step in 1..steps) {
                val distance = from + (to - from) * step / steps
                val notch = if (step == steps) 0f else if (step % 2 == 0) tooth else -tooth
                val point = center + direction * distance + normal * notch
                lineTo(point.x, point.y)
            }
        }
        moveTo(center.x + outer * cos(radians), center.y + outer * sin(radians))
        arcTo(androidx.compose.ui.geometry.Rect(center - Offset(outer, outer), Size(outer * 2, outer * 2)), start, sweep, false)
        val end = (start + sweep) * PI.toFloat() / 180f
        if (tooth > 0f) edge(outer, inner, end) else lineTo(center.x + inner * cos(end), center.y + inner * sin(end))
        arcTo(androidx.compose.ui.geometry.Rect(center - Offset(inner, inner), Size(inner * 2, inner * 2)), start + sweep, -sweep, false)
        if (tooth > 0f) edge(inner, outer, radians)
        close()
    }
}

@Composable
private fun CategoryPanel(items: List<StockItem>, days: Int, query: String, category: String, select: (String) -> Unit,
    attention: Boolean, toggle: (Boolean) -> Unit, order: RingOrder, sort: (RingOrder) -> Unit, modifier: Modifier, add: () -> Unit, palette: RingPalette,
    compactViewport: Boolean = false) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val labelStyle = if (compactViewport) type.labelSmall.copy(lineHeight = 14.sp) else type.labelMedium
    val countStyle = labelStyle.copy(fontFeatureSettings = "tnum")
    val labelLines = if (compactViewport) 1 else 2
    val entryInset = if (compactViewport) 4.dp else 8.dp
    val controlInset = if (compactViewport) 1.dp else entryInset
    var expanded by remember { mutableStateOf(false) }
    val searched = remember(items, query) { items.filter { it.name.contains(query.trim(), true) } }
    Column(modifier.testTag("ring-categories").animateContentSize(tween(AppMotion.Duration, easing = AppMotion.easing))
        .background(palette.panel, RoundedCornerShape(15.dp)).border(1.dp, palette.line, RoundedCornerShape(15.dp))
        .categoryAccents(palette)
        .padding(if (compactViewport) 4.dp else 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (compactViewport) 2.dp else 4.dp)) {
        Text(strings.get(R.string.ui_categories), style = if (compactViewport) labelStyle else type.labelLarge,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = if (compactViewport) 0.dp else 3.dp))
        @Composable fun CategoryEntry(label: String, entryModifier: Modifier = Modifier) {
            val count = searched.count { (label == "全部" || it.category == label) && (!attention || it.status(days).attention) }
            val background by animateColorAsState(if (category == label) palette.accent else palette.panel,
                tween(AppMotion.Quick, easing = AppMotion.easing), label = "ring-category-background")
            val border by animateColorAsState(if (category == label) palette.accent else palette.line,
                tween(AppMotion.Quick, easing = AppMotion.easing), label = "ring-category-border")
            val foreground by animateColorAsState(if (category == label) colors.onPrimary else colors.onSurface,
                tween(AppMotion.Quick, easing = AppMotion.easing), label = "ring-category-foreground")
            Row(entryModifier.fillMaxWidth().heightIn(min = if (compactViewport) 24.dp else 27.dp).clip(RoundedCornerShape(7.dp))
                .background(background)
                .border(1.dp, border, RoundedCornerShape(7.dp))
                .testTag("ring-category-$label").semantics { selected = category == label; contentDescription = strings.get(R.string.ui___items, strings.label(label), count) }
                .motionClickable { select(label) }.padding(horizontal = entryInset, vertical = if (compactViewport) 1.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(strings.label(label), style = labelStyle, color = foreground,
                    modifier = Modifier.weight(1f), maxLines = labelLines, overflow = TextOverflow.Ellipsis)
                Text(count.toString(), style = countStyle, color = foreground)
            }
        }
        if (compactViewport) listOf(listOf("全部", "食品", "药品"), listOf("日用品", "其他")).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { row.forEach { CategoryEntry(it, Modifier.weight(1f)) } }
        } else listOf("全部", "食品", "日用品", "药品", "其他").forEach { CategoryEntry(it) }
        HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(vertical = if (compactViewport) 1.dp else 2.dp))
        @Composable fun AttentionEntry(entryModifier: Modifier = Modifier) {
            Row(entryModifier.heightIn(min = if (compactViewport) 24.dp else 28.dp).testTag("ring-attention").semantics {
                toggleableState = if (attention) androidx.compose.ui.state.ToggleableState.On else androidx.compose.ui.state.ToggleableState.Off
                contentDescription = strings.get(R.string.ui_needs_attention)
            }.motionClickable { toggle(!attention) }.padding(horizontal = controlInset, vertical = if (compactViewport) 1.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.size(14.dp).border(1.dp, colors.primary, RoundedCornerShape(2.dp)),
                    contentAlignment = Alignment.Center) {
                    if (attention) Icon(Icons.Default.Check, contentDescription = null,
                        modifier = Modifier.size(12.dp), tint = colors.primary)
                }
                Text(strings.get(R.string.ui_needs_attention), style = labelStyle,
                    modifier = Modifier.weight(1f), maxLines = labelLines, overflow = TextOverflow.Ellipsis)
                Text(searched.count { (category == "全部" || it.category == category) && it.status(days).attention }.toString(),
                    style = countStyle, color = colors.onSurfaceVariant)
            }
        }
        @Composable fun OrderEntry(entryModifier: Modifier = Modifier) {
            Box(entryModifier) {
                Row(Modifier.fillMaxWidth().heightIn(min = if (compactViewport) 24.dp else 28.dp)
                    .testTag("ring-order").motionClickable { expanded = true }
                    .padding(horizontal = controlInset, vertical = if (compactViewport) 1.dp else 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.label(order.title), Modifier.weight(1f, fill = false), style = labelStyle,
                        maxLines = labelLines, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null,
                        modifier = Modifier.size(if (compactViewport) 12.dp else 16.dp), tint = colors.onSurfaceVariant)
                }
                DropdownMenu(expanded, { expanded = false }) { RingOrder.entries.forEach { option -> DropdownMenuItem(text = { Text(strings.label(option.title)) }, onClick = { sort(option); expanded = false }) } }
            }
        }
        if (compactViewport) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AttentionEntry(Modifier.weight(1f))
            OrderEntry(Modifier.weight(1f))
        } else {
            AttentionEntry(Modifier.fillMaxWidth()); OrderEntry()
        }
        if (items.isEmpty()) Text(strings.get(R.string.ui___add_item), style = labelStyle, color = colors.primary,
            modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp).testTag("ring-add-inside").motionClickable(onClick = add).padding(top = 4.dp))
    }
}
