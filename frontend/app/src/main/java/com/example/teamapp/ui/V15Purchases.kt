package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun V15PurchasePanel(cloud: CloudStore, productId: String = "") {
    val s = rememberUiStrings()
    val householdScope = cloud.scopeKey
    val assistant = cloud.assistant
    val work = rememberCoroutineScope()
    val capability = cloud.v15.flags.procurement
    var suggestions by remember(householdScope, productId) { mutableStateOf<List<V15PurchaseSuggestion>>(emptyList()) }
    var loading by remember(householdScope, productId) { mutableStateOf(false) }
    var loadError by remember(householdScope, productId) { mutableStateOf("") }
    var nextOffset by remember(householdScope, productId) { mutableStateOf<Int?>(null) }
    var loadEpoch by remember(householdScope, productId) { mutableIntStateOf(0) }
    var attempt by remember(householdScope, productId) { mutableIntStateOf(0) }
    var confirmation by rememberSaveable(householdScope, productId) { mutableStateOf<String?>(null) }
    val entries = assistant.purchaseEntries.asReversed().filter { productId.isBlank() || it.suggestionProductId == productId }
    val openEntries = entries.filter { it.state in setOf(
        AssistantStatus.PROCESSING, AssistantStatus.PENDING, AssistantStatus.UNKNOWN,
        AssistantStatus.SUBMITTING, AssistantStatus.UNSUPPORTED
    ) }
    val latestByProduct = entries.distinctBy { it.suggestionProductId }
    val recent = (openEntries + latestByProduct).distinctBy { it.requestId }

    LaunchedEffect(householdScope, productId) {
        assistant.bind()
        assistant.launch {
            purchaseEntries.filter { it.taskId.isNotBlank() &&
                it.state in setOf(AssistantStatus.UNKNOWN, AssistantStatus.PENDING, AssistantStatus.SUBMITTING) }.forEach {
                if (cloud.scopeKey == householdScope) recoverPurchase(it.requestId)
            }
        }
    }
    suspend fun load(offset: Int) {
        val epoch = ++loadEpoch
        loadError = ""
        try {
            val page = cloud.v15.recommendations(householdScope, productId, offset)
            if (epoch != loadEpoch) return
            suggestions = (if (offset == 0) page.items else suggestions + page.items).distinctBy { it.id }
            nextOffset = page.nextOffset
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            if (epoch != loadEpoch) return
            if (offset == 0) {
                suggestions = emptyList()
                nextOffset = null
            }
            loadError = s.tr("暂时无法查询采购建议，请联网后刷新。", "Purchase suggestions are unavailable. Refresh when connected.")
        } finally { if (epoch == loadEpoch) loading = false }
    }
    LaunchedEffect(householdScope, productId, capability, attempt, cloud.lastSync) {
        if (!capability) {
            loadEpoch++
            suggestions = emptyList()
            nextOffset = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        load(0)
    }
    val disabled = cloud.expired || assistant.busy
    LazyColumn(Modifier.fillMaxSize().testTag("v15-purchase-suggestions"),
        contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(s.tr("采购建议", "Purchase suggestions"), style = MaterialTheme.typography.titleMedium)
            Text(s.tr("根据已核对的库存、待购量和采购偏好计算。", "Calculated from verified stock, pending purchases and preferences."),
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !loading && !disabled && capability, onClick = { attempt++ }) {
                Text(s.tr("刷新依据", "Refresh purchase basis"))
            }
            if (loading || assistant.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!capability) Text(s.tr("当前家庭暂未开放新采购建议。", "Purchase suggestions are currently disabled for this household."))
            if (loadError.isNotBlank()) Text(loadError, color = MaterialTheme.colorScheme.error)
            if (capability && !loading && loadError.isBlank() && suggestions.isEmpty()) Text(
                s.tr("没有可展示的商品建议。请核对商品归组和采购偏好。", "No suggestions to show. Check product groups and purchase preferences.")
            )
        }
        items(recent, key = { "draft-${it.requestId}" }) { entry ->
            PurchaseDraftCard(entry, cloud, disabled, capability, confirm = { confirmation = entry.requestId }, refresh = { attempt++ })
        }
        items(suggestions, key = { "entry-${it.id}" }) { suggestion ->
            val alreadyOpen = openEntries.any { it.suggestionProductId == suggestion.id }
            AlignmentCard(suggestion.name) {
                if (suggestion.ready) {
                    Text(s.tr("建议采购", "Suggested order"), style = MaterialTheme.typography.labelMedium)
                    Text("${suggestion.suggested} ${s.unit(suggestion.orderUnit, suggestion.suggested)}",
                        style = MaterialTheme.typography.titleLarge)
                } else Text(v15SuggestionStatus(suggestion.status))
                fun amount(value: String) = if (value.isBlank()) s.tr("待核实", "Unverified")
                    else "$value ${s.unit(suggestion.stockUnit, value)}"
                Text(s.tr("登记库存 ${amount(suggestion.stock)}", "Recorded stock ${amount(suggestion.stock)}"))
                if (suggestion.usableStock.isNotBlank()) {
                    Text(s.tr("计入建议的库存 ${amount(suggestion.usableStock)}", "Stock counted for the suggestion ${amount(suggestion.usableStock)}"))
                }
                Text(s.tr("已计待购 ${amount(suggestion.pending)}", "Pending amount counted ${amount(suggestion.pending)}"))
                Text(s.tr("目标库存 ${amount(suggestion.target)}", "Target stock ${amount(suggestion.target)}"))
                if (suggestion.packSize.isNotBlank() && suggestion.orderUnit.isNotBlank()) {
                    val size = amount(suggestion.packSize)
                    val order = s.unit(suggestion.orderUnit, "1")
                    Text(s.tr("订购规格 · 每$order 含 $size", "Pack size · $size per $order"))
                }
                V15Reasons(suggestion.reasons)
                if (suggestion.checkedAt.isNotBlank()) Text(s.tr("核对时间 ${suggestion.checkedAt}", "Checked ${suggestion.checkedAt}"),
                    style = MaterialTheme.typography.labelSmall)
                if (suggestion.ready) Button(enabled = !disabled && !alreadyOpen && !loading, onClick = {
                    assistant.launch { preparePurchase(suggestion) }
                }, modifier = Modifier.testTag("v15-prepare-purchase-${suggestion.id}")) {
                    Text(s.tr("核对采购草稿", "Review purchase draft"))
                }
            }
        }
        nextOffset?.let { offset ->
            item {
                TextButton(enabled = !loading && !disabled, onClick = {
                    if (loading) return@TextButton
                    loading = true
                    work.launch { load(offset) }
                }) { Text(s.tr("加载更多建议", "Load more suggestions")) }
            }
        }
    }
    val reviewed = entries.firstOrNull { it.requestId == confirmation && it.state == AssistantStatus.PENDING }
    if (reviewed != null && !assistant.hasConfirmation(reviewed) && capability) {
        val quantity = reviewed.edits["quantity"] ?: reviewed.command.stringOrEmpty("quantity")
        val unit = reviewed.command.stringOrEmpty("unit")
        AlertDialog(onDismissRequest = { confirmation = null },
            title = { Text(s.tr("确认加入采购清单", "Confirm addition to shopping list")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${reviewed.command.stringOrEmpty("name")} · $quantity ${s.unit(unit, quantity)}")
                    Text(s.tr("确认会加入待购清单，实际购买时再登记入库。", "Confirmation adds the item to the shopping list. Record the stock when it is purchased."))
                }
            },
            confirmButton = { TextButton(enabled = !disabled, onClick = {
                confirmation = null
                assistant.launch { confirm(reviewed.requestId) }
            }, modifier = Modifier.testTag("v15-commit-purchase")) { Text(s.tr("确认加入", "Confirm addition")) } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text(s.tr("返回核对", "Back to review")) } })
    }
}

@Composable
private fun PurchaseDraftCard(
    entry: AssistantEntry, cloud: CloudStore, disabled: Boolean, allowed: Boolean, confirm: () -> Unit, refresh: () -> Unit
) {
    val s = rememberUiStrings()
    val assistant = cloud.assistant
    val name = entry.command.stringOrEmpty("name").ifBlank { ChatMessages.displayText(entry.reply) }
    val original = entry.command.stringOrEmpty("quantity")
    val amount = entry.edits["quantity"] ?: original
    val unit = entry.command.stringOrEmpty("unit")
    val committable = !disabled && allowed && !assistant.hasConfirmation(entry) &&
        entry.state == AssistantStatus.PENDING && entry.action == "PLAN_ADD"
    AlignmentCard(name.ifBlank { s.tr("采购草稿", "Purchase draft") }) {
        if (entry.state != AssistantStatus.ANSWERED) Text(s.label(entry.state.label), modifier = Modifier.testTag("v15-draft-state-${entry.requestId}"))
        if (entry.state == AssistantStatus.PENDING) {
            Text(s.tr("原建议 $original ${s.unit(unit, original)}", "Original suggestion $original ${s.unit(unit, original)}"))
            if ("quantity" in entry.editableFields) OutlinedTextField(
                amount, { assistant.edit(entry.requestId, "quantity", it) },
                label = { Text(s.tr("最终订购数量（${s.unit(unit, amount)}）", "Final order quantity (${s.unit(unit, amount)})")) },
                enabled = committable, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().testTag("v15-edit-purchase-quantity")
            )
            val quantityValid = InventoryContract.amount(amount, 3, true)?.stripTrailingZeros()?.scale()?.let { it <= 0 } == true
            if (!quantityValid) Text(s.tr("请输入正整数订购数量。", "Enter a positive whole number."),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (committable) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = confirm, enabled = quantityValid, modifier = Modifier.testTag("v15-review-purchase")) {
                    Text(s.tr("核对并确认", "Review and confirm"))
                }
                TextButton(onClick = { assistant.launch { cancel(entry.requestId) } }) { Text(s.tr("取消草稿", "Cancel draft")) }
            }
        }
        if (entry.state == AssistantStatus.UNSUPPORTED && entry.draftId.isNotBlank() && !assistant.hasConfirmation(entry)) {
            TextButton(enabled = !disabled, onClick = { assistant.launch { cancel(entry.requestId) } }) {
                Text(s.tr("取消草稿", "Cancel draft"))
            }
        }
        if (entry.receipt.isNotBlank()) {
            val result = JSONObject(entry.receipt).getJSONObject("result")
            val shopping = result.optJSONObject("shopping_item")
            if (shopping != null) {
                val savedQuantity = shopping.stringOrEmpty("quantity")
                Text(s.tr("已加入待购 $savedQuantity ${s.unit(shopping.stringOrEmpty("unit"), savedQuantity)}",
                    "Added to shopping list: $savedQuantity ${s.unit(shopping.stringOrEmpty("unit"), savedQuantity)}"))
            }
            result.optJSONObject("purchase_suggestion")?.let { details ->
                val ordered = details.stringOrEmpty("final_order_quantity").ifBlank { details.stringOrEmpty("final_quantity") }
                val orderUnit = details.stringOrEmpty("order_unit")
                if (ordered.isNotBlank() && orderUnit.isNotBlank()) {
                    Text(s.tr("最终订购 $ordered ${s.unit(orderUnit, ordered)}", "Final order $ordered ${s.unit(orderUnit, ordered)}"))
                }
            }
        }
        if (entry.state in setOf(AssistantStatus.CONFLICT, AssistantStatus.EXPIRED, AssistantStatus.FAILED)) {
            val message = when (entry.state) {
                AssistantStatus.CONFLICT -> s.tr("原建议已变化，请重新核对。", "The original suggestion changed. Review the latest basis.")
                AssistantStatus.EXPIRED -> s.tr("草稿已过期，请刷新建议。", "The draft expired. Refresh suggestions.")
                else -> s.tr("草稿操作未完成，请核对最新建议。", "The draft operation was not completed. Check the latest suggestions.")
            }
            Text(message, style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !disabled && allowed, onClick = refresh) { Text(s.tr("刷新建议", "Refresh suggestions")) }
        }
        if (entry.state in setOf(AssistantStatus.UNKNOWN, AssistantStatus.PROCESSING, AssistantStatus.SUBMITTING) || entry.refreshNeeded) {
            TextButton(enabled = !disabled && (entry.taskId.isNotBlank() || allowed),
                onClick = { assistant.launch { recoverPurchase(entry.requestId) } }) {
                Text(s.tr("核实原请求", "Check the original request"))
            }
            if (entry.state == AssistantStatus.UNKNOWN && entry.operationId.isNotBlank()) TextButton(
                enabled = !disabled && allowed, onClick = { assistant.launch { retryCommit(entry.requestId) } }
            ) { Text(s.tr("重试同一确认", "Retry the same confirmation")) }
        }
    }
}
