package com.example.teamapp.ui.ring

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.ui.theme.LocalLightDesign
import com.example.teamapp.ui.theme.PageGutter
import com.example.teamapp.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

@Composable
internal fun InventoryDetailHeader(close: () -> Unit) {
    val strings = rememberUiStrings()
    Row(Modifier.fillMaxWidth().padding(start = PageGutter, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(strings.label("详情"), color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        TextButton(onClick = close, modifier = Modifier.testTag("inventory-detail-close")) {
            Text(strings.get(R.string.ui_close_2))
        }
    }
}

@Composable
internal fun InventoryProductContent(
    store: InventoryStore,
    product: CloudProduct,
    scope: CoroutineScope,
    notify: (String) -> Unit,
    actionPanelVisible: Boolean,
    notifyQuickAdd: (String) -> Unit,
    onConsumed: (StockItem?) -> Unit,
    onItemAction: (StockItem, String) -> Unit,
) {
    val strings = rememberUiStrings()
    val cloudMode = store.cloud.signedIn
    val purchaseSource = if (cloudMode) null else product.localPurchaseSource(store.purchases)
    val purchasePlanned = purchaseSource != null && store.purchases.any { it.itemId == purchaseSource.id }
    var consumingItemId by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addMessage by remember(product.id) { mutableStateOf<String?>(null) }
    val canAdd = !adding && consumingItemId == null && !actionPanelVisible &&
        !store.cloud.busy && !store.cloud.expired && store.storageError == null

    ProductInventoryDetail(
        product = product,
        cloudMode = cloudMode,
        consumingItemId = consumingItemId,
        consumeEnabled = !store.cloud.expired,
        consume = { batch, operationId ->
            if (consumingItemId == null && !adding && !store.cloud.expired) {
                consumingItemId = batch.id
                scope.launch {
                    try {
                        store.deleteItemSynced(batch, operationId)
                        val previousBatchIds = product.activeItems.mapTo(mutableSetOf()) { it.id }
                        val remaining = store.items.firstOrNull { it.id != batch.id && it.activeBatch && it.id in previousBatchIds }
                        onConsumed(remaining)
                        notify(strings.tr("已消耗 ${batch.name}", "Used ${batch.name}"))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        notify(failure.message ?: strings.get(R.string.ui_could_not_delete))
                    } finally {
                        consumingItemId = null
                    }
                }
            }
        },
        purchasePlanned = purchasePlanned,
        onPlanPurchase = purchaseSource?.let { target ->
            { onItemAction(target, if (purchasePlanned) "调整采购数量" else "加入采购清单") }
        },
        onOpenItem = if (store.cloud.expired) null else { batch ->
            if (cloudMode) onItemAction(batch, "开封")
            else runCatching { store.openLocalItem(batch.id) }
                .onFailure { notify(it.message ?: strings.tr("开封保存失败", "Could not save opening date")) }
        },
        actionPanelVisible = actionPanelVisible,
        addButton = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(
                    onClick = {
                        if (!adding && canAdd) {
                            adding = true
                            addMessage = null
                            scope.launch {
                                try {
                                    val itemId = store.addOneToProduct(product)
                                    if (cloudMode && store.cloud.products.none { group -> group.batches.any { it.id == itemId } }) {
                                        addMessage = strings.tr("已入库，刷新后可查看最新库存。", "Item added. Refresh to see the latest stock.")
                                    } else {
                                        notifyQuickAdd(strings.get(R.string.ui_added_to, product.name, "1", strings.get(R.string.ui_detail_one_item)))
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    addMessage = failure.message ?: strings.get(R.string.ui_could_not_save)
                                } finally {
                                    adding = false
                                }
                            }
                        }
                    },
                    enabled = canAdd,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("product-add-item"),
                ) {
                    Text(strings.get(if (adding) R.string.ui_saving else R.string.ui_preview_receive))
                }
                addMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        action = onItemAction,
    )
}

/** Every row represents one physical object with a stable identity. */
@Composable
internal fun ProductInventoryDetail(
    product: CloudProduct,
    cloudMode: Boolean,
    consumingItemId: String?,
    consumeEnabled: Boolean,
    consume: (StockItem, String) -> Unit,
    purchasePlanned: Boolean,
    onPlanPurchase: (() -> Unit)?,
    onOpenItem: ((StockItem) -> Unit)?,
    actionPanelVisible: Boolean,
    addButton: (@Composable () -> Unit)? = null,
    action: (StockItem, String) -> Unit
) {
    val s = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val summary = product.ringItem(s.english)
    var showEnded by remember(product.id) { mutableStateOf(product.count == 0) }
    var expandedBatchId by remember(product.id) { mutableStateOf<String?>(null) }
    val activeItems = product.activeItems
    val count = activeItems.size
    val minimum = if (cloudMode) summary.minimum else product.localMinimum
    val endedCount = product.batches.size - count
    val records = if (showEnded) product.batches else activeItems
    val listState = rememberLazyListState()
    val quantity = count.toString()
    // The open detail can remain visible even when a guest group's first item changes.
    val flip = remember { StockQuantityFlip(quantity) }
    val unit = if (cloudMode) s.get(if (count == 1) R.string.ui_detail_one_item else R.string.ui_detail_items)
        else s.unit(product.baseUnit, quantity)
    var returningFromAction by remember(product.id) { mutableStateOf(false) }
    val today = LocalDate.now()
    LaunchedEffect(activeItems, expandedBatchId) {
        if (expandedBatchId != null && activeItems.none { it.id == expandedBatchId }) expandedBatchId = null
    }
    LaunchedEffect(quantity, actionPanelVisible) {
        if (actionPanelVisible) {
            expandedBatchId = null
            returningFromAction = true
        } else {
            if (returningFromAction && flip.faces.second != quantity) listState.scrollToItem(0)
            returningFromAction = false
            flip.turnTo(quantity)
        }
    }
    BackHandler(enabled = !actionPanelVisible && activeItems.any { it.id == expandedBatchId }) {
        expandedBatchId = null
    }
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        LazyColumn(
            modifier = Modifier.fillMaxSize()
                .inventoryDetailFooterArtwork(listState)
                .testTag("product-inventory-detail"),
            state = listState,
            contentPadding = PaddingValues(horizontal = PageGutter, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "product-summary") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val category = s.label(product.category)
                    Row(
                        modifier = Modifier.inventoryDetailOutline(product.name, product.displayedSpecification, category),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RingItemIllustration(summary, Modifier.size(48.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            StockDetailTitle(product.name, product.displayedSpecification, MaterialTheme.typography.headlineMedium)
                            Text(category, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                        DetailTilePair(
                            first = { modifier ->
                                DetailInfoTile(s.tr("当前库存", "Current stock"), modifier) {
                                    StockQuantityPlate(flip, unit, Modifier.testTag("product-detail-quantity"))
                                    if (flip.faces.second.toInt() < minimum) RestockDetailLabel()
                                }
                            },
                            second = if (!cloudMode && minimum > 0) { modifier ->
                                DetailInfoTile(s.get(R.string.ui_minimum_stock), modifier.testTag("product-detail-minimum")) {
                                    DetailValue("${minimum.display()} ${product.baseUnit}")
                                }
                            } else null,
                            stacked = maxWidth < 272.dp * fontScale,
                        )
                    }
                    if (onPlanPurchase != null) {
                        FilledTonalButton(onClick = onPlanPurchase, modifier = Modifier.testTag("product-purchase-plan")) {
                            Text(s.get(if (purchasePlanned) R.string.ui_on_list___adjust else R.string.ui_add_to_list))
                        }
                    }
                    if (endedCount > 0) TextButton(
                        onClick = { showEnded = !showEnded },
                        modifier = Modifier.testTag("product-show-ended"),
                    ) {
                        Text(
                            if (showEnded) s.tr("隐藏已结束物品", "Hide ended items")
                            else s.tr("查看${endedCount}件已结束物品", "Show $endedCount ended items")
                        )
                    }
                }
            }
            if (records.isEmpty()) item(key = "product-empty") {
                Text(s.tr("当前没有在库物品。", "No items currently in stock."))
            }
            items(records, key = { it.id }) { batch ->
                val operationId = rememberSaveable(batch.id, batch.version) { UUID.randomUUID().toString() }
                ProductBatchCard(
                    batch = batch,
                    today = today,
                    expanded = expandedBatchId == batch.id,
                    setExpanded = { expanded ->
                        if (expanded) expandedBatchId = batch.id
                        else if (expandedBatchId == batch.id) expandedBatchId = null
                    },
                    consuming = consumingItemId == batch.id,
                    canConsume = consumeEnabled && consumingItemId == null,
                    edit = {
                        expandedBatchId = null
                        action(batch, "编辑物品")
                    },
                    consume = { consume(batch, operationId) },
                    openItem = onOpenItem?.let { open ->
                        {
                            expandedBatchId = null
                            open(batch)
                        }
                    },
                )
            }
            if (addButton != null) item(key = "product-add-one") { addButton() }
        }
    }
}

@Composable
private fun ProductBatchCard(
    batch: StockItem,
    today: LocalDate,
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    consuming: Boolean,
    canConsume: Boolean,
    edit: () -> Unit,
    consume: () -> Unit,
    openItem: (() -> Unit)?,
) {
    val s = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val notRecorded = s.get(R.string.ui_preview_not_recorded)
    val light = LocalLightDesign.current
    val openingContainer = if (light) colors.secondaryContainer else colors.tertiaryContainer
    val openingContent = if (light) colors.onSecondaryContainer else colors.onTertiaryContainer
    InventorySwipeCard(
        id = batch.id,
        expanded = expanded,
        setExpanded = setExpanded,
        swipeEnabled = batch.activeBatch,
        modifier = Modifier.testTag("product-batch-${batch.id}"),
        cardModifier = Modifier.testTag("product-batch-card-${batch.id}"),
        actions = { revealed ->
            InventorySwipeAction(
                s.get(R.string.ui_edit), revealed, available = !consuming,
                colors.primaryContainer, colors.onPrimaryContainer, edit,
                modifier = Modifier.testTag("edit-item-${batch.id}"),
            )
            InventorySwipeAction(
                s.get(if (batch.openedAt.isBlank()) R.string.ui_open_2 else R.string.ui_preview_already_open),
                revealed, available = openItem != null && batch.openedAt.isBlank() && !consuming,
                openingContainer, openingContent, { openItem?.invoke() },
                modifier = Modifier.testTag("open-item-${batch.id}"),
            )
            InventorySwipeAction(
                s.get(if (consuming) R.string.ui_saving else R.string.ui_preview_consume),
                revealed, available = canConsume,
                colors.errorContainer, colors.onErrorContainer, consume,
                modifier = Modifier.testTag("consume-item-${batch.id}"),
            )
        },
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StockDetailTitle(
                    name = batch.name,
                    specification = batch.specification,
                    textStyle = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    nameModifier = Modifier.testTag("product-batch-name-${batch.id}"),
                    specModifier = Modifier.testTag("product-batch-spec-${batch.id}"),
                )
                if (batch.activeBatch) {
                    IconButton(onClick = { setExpanded(!expanded) }, modifier = Modifier.size(48.dp)) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Icon(
                                if (expanded) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = s.get(if (expanded) R.string.ui_preview_hide_actions else R.string.ui_preview_show_actions),
                                tint = colors.onSurfaceVariant.copy(alpha = 0.8f),
                            )
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stackFacts = maxWidth < 248.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailTilePair(
                        first = { modifier ->
                            DetailInfoTile(s.get(R.string.ui_location_3), modifier.testTag("product-location-${batch.id}")) {
                                DetailValue(batch.location.ifBlank { notRecorded })
                            }
                        },
                        second = { modifier ->
                            DetailInfoTile(s.tr("有效期", "Expiry"), modifier.testTag("product-expiry-${batch.id}")) {
                                DetailValue(batch.expiry.ifBlank { notRecorded })
                            }
                        },
                        stacked = stackFacts,
                    )
                    DetailTilePair(
                        first = { modifier ->
                            DetailInfoTile(s.tr("入库日期", "Stocked on"), modifier.testTag("product-stocked-${batch.id}")) {
                                DetailValue(batch.purchasedAt.ifBlank { notRecorded })
                            }
                        },
                        second = { modifier ->
                            DetailInfoTile(s.tr("开封状态", "Opening status"), modifier.testTag("product-opening-status-${batch.id}")) {
                                if (batch.openedAt.isNotBlank()) {
                                    OpeningSticker(batch.openedAt, today, Modifier.testTag("product-opening-${batch.id}"))
                                    DetailValue(batch.openedAt)
                                } else {
                                    DetailValue(s.tr("未开封", "Unopened"))
                                }
                            }
                        },
                        stacked = stackFacts,
                    )
                }
            }
        }
    }
}

@Composable
private fun StockDetailTitle(
    name: String,
    specification: String,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    nameModifier: Modifier = Modifier,
    specModifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val title: @Composable (Modifier) -> Unit = { widthModifier ->
        Text(name, widthModifier.then(nameModifier).semantics { heading() },
            style = textStyle, fontWeight = FontWeight.SemiBold)
    }
    val specificationChip: @Composable (Modifier) -> Unit = { widthModifier ->
        Surface(
            modifier = widthModifier.then(specModifier),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, colors.outline),
            color = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
        ) {
            Text(specification, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge)
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (specification.isBlank()) title(Modifier)
        else if (maxWidth < 208.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                title(Modifier)
                specificationChip(Modifier)
            }
        } else {
            val chipWidth = maxWidth * .38f
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                title(Modifier.weight(1f, fill = false))
                specificationChip(Modifier.widthIn(max = chipWidth))
            }
        }
    }
}

@Composable
private fun DetailTilePair(
    first: @Composable (Modifier) -> Unit,
    second: (@Composable (Modifier) -> Unit)?,
    stacked: Boolean = false,
) {
    when {
        second == null -> first(Modifier.fillMaxWidth())
        stacked -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
        else -> Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            first(Modifier.weight(1f).fillMaxHeight())
            second(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun DetailInfoTile(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun DetailValue(value: String) {
    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
}
