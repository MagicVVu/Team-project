package com.example.teamapp.ui.ring

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.ui.tr
import java.time.LocalDate
import java.util.UUID

/** Every row represents one physical object with a stable identity. */
@Composable
internal fun ProductInventoryDetail(
    product: CloudProduct,
    cloudMode: Boolean,
    knowledgeAvailable: Boolean,
    consumingItemId: String?,
    consumeEnabled: Boolean,
    consume: (StockItem, String) -> Unit,
    purchasePlanned: Boolean,
    onPlanPurchase: (() -> Unit)?,
    onOpenItem: ((StockItem) -> Unit)?,
    actionPanelVisible: Boolean,
    action: (StockItem, String) -> Unit
) {
    val s = rememberUiStrings()
    val summary = product.ringItem(s.english)
    var showEnded by remember(product.id) { mutableStateOf(false) }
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
    LaunchedEffect(quantity, actionPanelVisible) {
        if (actionPanelVisible) {
            returningFromAction = true
        } else {
            if (returningFromAction && flip.faces.second != quantity) listState.scrollToItem(0)
            returningFromAction = false
            flip.turnTo(quantity)
        }
    }
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    LazyColumn(Modifier.fillMaxSize().testTag("product-inventory-detail"),
        state = listState,
        contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RingItemIllustration(summary, Modifier.size(44.dp))
                Column(Modifier.weight(1f)) {
                    Text(product.name, style = MaterialTheme.typography.headlineSmall)
                    if (product.specification.isNotBlank()) Text(product.specification)
                    Text(s.label(product.category), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                StockQuantityPlate(flip, unit, Modifier.testTag("product-detail-quantity"))
                if (flip.faces.second.toInt() < minimum) RestockDetailLabel()
            }
            if (!cloudMode && minimum > 0) {
                Text(s.get(R.string.ui_minimum_stock) + (if (s.english) ": " else "：") +
                    "${minimum.display()} ${product.baseUnit}", style = MaterialTheme.typography.bodySmall)
            }
            if (onPlanPurchase != null) {
                FilledTonalButton(onClick = onPlanPurchase, modifier = Modifier.testTag("product-purchase-plan")) {
                    Text(s.get(if (purchasePlanned) R.string.ui_on_list___adjust else R.string.ui_add_to_list))
                }
            }
            Text(if (s.english) "Each row is one item. Open, edit or use each item separately." else "每行代表一件物品，可分别编辑、开封或消耗。",
                style = MaterialTheme.typography.bodySmall)
            if (endedCount > 0) TextButton(onClick = { showEnded = !showEnded }, modifier = Modifier.testTag("product-show-ended")) {
                Text(if (showEnded) { if (s.english) "Hide ended items" else "隐藏已结束物品" }
                    else { if (s.english) "Show $endedCount ended items" else "查看${endedCount}件已结束物品" })
            }
        }
        if (records.isEmpty()) item {
            Text(if (s.english) "No items currently in stock." else "当前没有在库物品。")
        }
        items(records, key = { it.id }) { batch ->
            OutlinedCard(Modifier.fillMaxWidth().testTag("product-batch-${batch.id}")) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(batch.name, style = MaterialTheme.typography.titleMedium)
                    if (batch.specification.isNotBlank()) Text(batch.specification, color = MaterialTheme.colorScheme.primary)
                    Text((if (s.english) "Location: " else "位置：") + batch.location)
                    Text((if (s.english) "Expiry: " else "有效期：") + batch.expiry.ifBlank { if (s.english) "Not recorded" else "未登记" })
                    Text((if (s.english) "Stocked on: " else "入库日期：") + batch.purchasedAt.ifBlank { if (s.english) "Not recorded" else "未登记" })
                    if (batch.openedAt.isBlank()) {
                        Text(s.tr("开封状态：未开封", "Opening status: Unopened"))
                    } else {
                        OpeningSticker(batch.openedAt, today, Modifier.testTag("product-opening-${batch.id}"))
                        Text(s.get(R.string.ui_preview_opened, batch.openedAt),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (batch.activeBatch) {
                        val operationId = rememberSaveable(batch.id, batch.version) { UUID.randomUUID().toString() }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { action(batch, "编辑物品") }) { Text(if (s.english) "Edit" else "编辑") }
                            TextButton(onClick = { consume(batch, operationId) },
                                enabled = consumeEnabled && consumingItemId == null,
                                modifier = Modifier.testTag("consume-item-${batch.id}")) {
                                Text(if (consumingItemId == batch.id) s.get(R.string.ui_saving) else s.get(R.string.ui_preview_consume))
                            }
                            if (cloudMode) TextButton(onClick = { action(batch, "批次操作") }) { Text(if (s.english) "More" else "更多") }
                            if (onOpenItem != null && batch.openedAt.isBlank()) {
                                TextButton(onClick = { onOpenItem(batch) }, modifier = Modifier.testTag("open-item-${batch.id}")) {
                                    Text(s.get(R.string.ui_open_2))
                                }
                            }
                        }
                    }
                    if (knowledgeAvailable) TextButton(onClick = { action(batch, "知识依据") }) {
                        Text(s.tr("查看知识依据", "Review knowledge sources"))
                    }
                }
            }
        }
    }
    }
}
