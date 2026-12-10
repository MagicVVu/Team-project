package com.example.teamapp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.CloudStore
import com.example.teamapp.data.InventoryContract
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.V15PurchaseSuggestion
import com.example.teamapp.data.activeBatch
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal
import java.math.RoundingMode

internal fun StockItem.restockAmount(): String = BigDecimal.valueOf(minimum)
    .subtract(BigDecimal.valueOf(quantity)).stripTrailingZeros().toPlainString()

internal data class StockRestockSuggestion(val source: StockItem, val amount: String)

private fun CloudStore.thresholdRestockSuggestions(legacy: List<StockItem>): List<StockRestockSuggestion> {
    val stockById = items.associateBy { it.id }
    val productByBatch = products.flatMap { product -> product.batches.map { it.id to product.id } }.toMap()
    val pendingByProduct = shopping.filterNot { it.purchased }.groupBy { entry ->
        entry.sourceProductId.ifBlank { productByBatch[entry.sourceId].orEmpty() }
    }
    val grouped = products.mapNotNull { product ->
        if (InventoryContract.category(product.category) == "medicine") return@mapNotNull null
        val active = product.activeItems
        val source = active.firstNotNullOfOrNull { stockById[it.id]?.takeIf { item -> item.activeBatch } } ?: return@mapNotNull null
        val unit = InventoryContract.unit(source.unit) ?: return@mapNotNull null
        // A count of physical records can only be compared with a threshold in the same count unit.
        if (unit in InventoryContract.measuredUnits || active.any { InventoryContract.unit(it.unit) != unit }) return@mapNotNull null
        val pending = pendingByProduct[product.id].orEmpty()
        if (pending.any { InventoryContract.unit(it.unit) != unit }) return@mapNotNull null
        val minimum = BigDecimal.valueOf(active.maxOf { it.minimum })
        val gap = minimum.subtract(BigDecimal.valueOf(active.size.toLong()))
            .subtract(pending.sumOf { BigDecimal.valueOf(it.quantity) })
        gap.takeIf { it.signum() > 0 }?.let {
            StockRestockSuggestion(source, it.setScale(0, RoundingMode.CEILING).toPlainString())
        }
    }
    return grouped + legacy.filter { it.id !in productByBatch && InventoryContract.unit(it.unit) != null }
        .map { StockRestockSuggestion(it, it.restockAmount()) }
}

@Composable
internal fun PurchaseSuggestionPicker(
    cloud: CloudStore,
    lowStock: List<StockItem>,
    selectedStock: StockItem?,
    selectStock: (StockRestockSuggestion?) -> Unit,
    review: (V15PurchaseSuggestion) -> Unit
) {
    val strings = rememberUiStrings()
    val household = cloud.scopeKey
    val token = cloud.account?.token
    val serverSuggestions = cloud.v15.flags.procurement
    var expanded by remember(household, token) { mutableStateOf(false) }
    var suggestions by remember(household, token, serverSuggestions) { mutableStateOf(emptyList<V15PurchaseSuggestion>()) }
    var nextOffset by remember(household, token, serverSuggestions) { mutableStateOf<Int?>(null) }
    var loadOffset by remember(household, token, serverSuggestions) { mutableStateOf<Int?>(null) }
    var failedOffset by remember(household, token, serverSuggestions) { mutableStateOf<Int?>(null) }
    val stockSuggestions = if (serverSuggestions) emptyList() else remember(cloud.products, cloud.items, cloud.shopping, lowStock) {
        cloud.thresholdRestockSuggestions(lowStock)
    }

    LaunchedEffect(expanded, household, token, serverSuggestions) {
        if (expanded && serverSuggestions && loadOffset == null) {
            suggestions = emptyList()
            nextOffset = null
            loadOffset = 0
        }
    }

    LaunchedEffect(cloud, household, token, serverSuggestions, loadOffset) {
        val offset = loadOffset?.takeIf { serverSuggestions } ?: return@LaunchedEffect
        failedOffset = null
        try {
            val page = cloud.v15.recommendations(household, productId = "", offset = offset)
            val previous = if (offset == 0) emptyList() else suggestions
            suggestions = (previous + page.items.filter { it.ready }).distinctBy { it.id }
            nextOffset = page.nextOffset
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failedOffset = offset
        } finally {
            loadOffset = null
        }
    }

    val label = strings.tr("采购建议", "Purchase suggestion")
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = !cloud.busy && !cloud.expired,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(selectedStock?.let { strings.get(R.string.ui_choice_value, label, it.name) } ?: label,
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, Modifier.padding(start = 8.dp).size(20.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            DropdownMenuItem(text = { Text(strings.tr("新物品", "New item")) }, onClick = {
                expanded = false
                selectStock(null)
            })
            if (serverSuggestions) {
                suggestions.forEach { suggestion ->
                    DropdownMenuItem(
                        text = { SuggestionText(suggestion.name, "${suggestion.suggested} ${strings.unit(suggestion.orderUnit, suggestion.suggested)}") },
                        trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                        onClick = { expanded = false; review(suggestion) }
                    )
                }
                val retry = failedOffset
                val more = nextOffset
                when {
                    loadOffset != null -> Text(strings.tr("正在加载采购建议…", "Loading purchase suggestions…"), Modifier.padding(16.dp))
                    retry != null -> DropdownMenuItem(text = { Text(strings.tr("加载失败，重试", "Could not load. Retry")) },
                        onClick = { loadOffset = retry })
                    more != null -> DropdownMenuItem(text = { Text(strings.tr("加载更多建议", "Load more suggestions")) },
                        onClick = { loadOffset = more })
                    suggestions.isEmpty() -> Text(strings.tr("暂无采购建议", "No purchase suggestions"), Modifier.padding(16.dp))
                }
            } else {
                stockSuggestions.forEach { suggestion ->
                    val item = suggestion.source
                    DropdownMenuItem(
                        text = { SuggestionText(item.name, "${suggestion.amount} ${strings.unit(item.unit, suggestion.amount)}") },
                        onClick = { expanded = false; selectStock(suggestion) }
                    )
                }
                if (stockSuggestions.isEmpty()) Text(strings.tr("暂无采购建议", "No purchase suggestions"), Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun SuggestionText(name: String, amount: String) {
    Column {
        Text(name)
        Text(amount, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
