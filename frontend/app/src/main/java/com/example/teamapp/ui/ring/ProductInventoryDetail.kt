package com.example.teamapp.ui.ring

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.*
import com.example.teamapp.ui.tr
import com.example.teamapp.ui.i18n.rememberUiStrings

/** Every row represents one physical object with a stable identity. */
@Composable
internal fun ProductInventoryDetail(product: CloudProduct, cloudMode: Boolean = true, knowledgeAvailable: Boolean = false,
    purchasePlanned: Boolean = false, onPlanPurchase: (() -> Unit)? = null, onOpenItem: ((StockItem) -> Unit)? = null,
    action: (StockItem, String) -> Unit) {
    val s = rememberUiStrings()
    val summary = product.ringItem(s.english)
    var showEnded by remember(product.id) { mutableStateOf(false) }
    val endedCount = product.batches.size - product.count
    val records = if (showEnded) product.batches else product.activeItems
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    LazyColumn(Modifier.fillMaxSize().testTag("product-inventory-detail"),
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
            Text(summary.stockCountText, style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary)
            if (!cloudMode && product.localMinimum > 0) {
                Text(s.get(R.string.ui_minimum_stock) + (if (s.english) ": " else "：") +
                    "${product.localMinimum.display()} ${product.baseUnit}", style = MaterialTheme.typography.bodySmall)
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
                    Text((if (s.english) "Opening status: " else "开封状态：") +
                        if (batch.openedAt.isBlank()) { if (s.english) "Unopened" else "未开封" }
                        else { if (s.english) "Opened" else "已开封" })
                    if (!cloudMode && batch.openedAt.isNotBlank()) {
                        Text(s.get(R.string.ui_opened_on____quantity_unchanged_2, batch.openedAt))
                    }
                    if (batch.activeBatch) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { action(batch, "编辑物品") }) { Text(if (s.english) "Edit" else "编辑") }
                            TextButton(onClick = { action(batch, "消耗库存") }, modifier = Modifier.testTag("consume-item-${batch.id}")) { Text(if (s.english) "Use this item" else "消耗这件") }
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
