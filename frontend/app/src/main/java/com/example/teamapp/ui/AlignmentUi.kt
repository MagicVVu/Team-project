package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.StockItem
import com.example.teamapp.ui.i18n.UiStrings
import com.example.teamapp.ui.i18n.rememberUiStrings

internal fun UiStrings.tr(chinese: String, english: String) = if (this.english) english else chinese

@Composable
internal fun AlignmentCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
internal fun ContractChoice(label: String, options: List<Triple<String, String, String>>, value: String, change: (String) -> Unit) {
    val s = rememberUiStrings()
    val labels = options.map { s.tr(it.second, it.third) }
    Choice(label, labels, options.firstOrNull { it.first == value }?.let { s.tr(it.second, it.third) }.orEmpty()) { selected ->
        change(options[labels.indexOf(selected)].first)
    }
}

internal fun StockItem.locationAndDates(strings: UiStrings): String = buildList {
    add(name)
    if (specification.isNotBlank()) add(specification)
    if (location.isNotBlank()) add(location)
    if (expiry.isNotBlank()) add(strings.get(R.string.ui_expires, expiry))
    if (purchasedAt.isNotBlank()) add(strings.tr("入库 $purchasedAt", "Stocked $purchasedAt"))
}.joinToString(" · ")

internal fun stockSelectionOptions(items: List<StockItem>, strings: UiStrings): List<Pair<String, String>> {
    val labels = items.map { it.locationAndDates(strings) }
    val counts = labels.groupingBy { it }.eachCount()
    return items.mapIndexed { index, item ->
        val label = labels[index]
        item.id to if (counts.getValue(label) > 1) "${index + 1}. $label" else label
    }
}

internal fun UiStrings.stockLifecycle(status: String): String = when (status) {
    "ACTIVE" -> tr("库存中", "In stock")
    "FINISHED" -> tr("已用完", "Used up")
    "DISCARDED" -> tr("已丢弃", "Discarded")
    else -> tr("状态待核对", "Status unavailable")
}

private val opaqueReasonCode = Regex("[A-Za-z0-9]+(?:_[A-Za-z0-9]+)+")

internal fun alignmentReason(code: String, english: Boolean): String {
    val planning = mapOf(
        "PRODUCT_USABLE_QUANTITY_UNKNOWN" to ("可用量尚未核实" to "Usable quantity is unknown"),
        "PRODUCT_COVERAGE_UNKNOWN" to ("商品缺少完整消费记录范围" to "Product consumption coverage is unknown"),
        "PRODUCT_PREFERENCES_NOT_AGGREGATED" to ("各批次补货偏好尚未汇总" to "Batch restock preferences are not aggregated"),
        "PRODUCT_PREFERENCES_CONFLICT" to ("各批次补货偏好不一致，请核对目标及包装" to "Batch preferences differ. Check the target and packaging"),
        "PRODUCT_MEMBERSHIP_REQUIRES_REVIEW" to ("请核对商品归组" to "Review the product grouping"),
        "PRODUCT_TARGET_REQUIRED" to ("请登记商品目标库存" to "Set a target stock level"),
        "PRODUCT_FACTS_REQUIRED" to ("缺少已核实的商品库存记录" to "Verified product records are missing"),
        "PRODUCT_STOCK_UNIT_MISMATCH" to ("商品与库存记录的单位不一致" to "Product and stock units differ"),
        "PRODUCT_STOCK_UNIT_UNSUPPORTED" to ("当前算法只支持有可靠逐件记录的包装单位" to "A recorded countable stock unit is required"),
        "RISK_FACTS_REQUIRE_REVIEW" to ("请先核对库存标签和保存条件" to "Verify stock label and storage facts"),
        "STOCK_RISK_REQUIRES_REVIEW" to ("部分在库物品风险待核对" to "Some stock risks require review"),
        "RISK_POLICY_NOT_APPLICABLE" to ("当前品类暂无适用采购规则" to "No purchasing rule covers this category"),
        "LABEL_DATE_REQUIRES_REVIEW" to ("请核对包装有效日期及适用条件" to "Review the package date and its applicable conditions"),
        "PURCHASE_RULE_REVIEW_REQUIRED" to ("缺少人工审核的采购规则" to "Reviewed purchasing rules are missing"),
        "ORDER_PACKAGE_UNSUPPORTED" to ("订货包装规格需要核对" to "Verify the order package size"),
        "PURCHASE_QUANTITY_OUT_OF_RANGE" to ("建议数量超出可提交范围" to "The suggestion exceeds the permitted quantity"),
        "PENDING_UNIT_MISMATCH" to ("部分待购单位与商品不一致" to "Some pending purchase units do not match the product"),
        "TARGET_SHORTFALL" to ("库存及已确认待购低于目标" to "Stock and linked pending purchases are below target"),
        "TARGET_COVERED" to ("库存与已确认待购覆盖目标" to "Stock and linked pending purchases cover the target"),
        "PRIORITY_LABEL_DATE" to ("登记有效日期临近" to "The recorded label date is close"),
        "PRODUCT_KIND_UNVERIFIED" to ("请核对具体产品类型" to "Verify the product type"),
        "CATEGORY_NOT_COVERED" to ("当前品类暂无适用资料" to "Available sources do not cover this category"),
        "NO_APPLICABLE_SOURCE" to ("当前没有适用的来源" to "No source applies to this item"),
        "KNOWLEDGE_UNAVAILABLE" to ("知识服务暂不可用" to "The knowledge service is unavailable"),
        "KNOWLEDGE_CATALOG_UNAVAILABLE" to ("知识索引暂不可用" to "The knowledge index is unavailable"),
        "KNOWLEDGE_REFRESH_REQUIRED" to ("来源有待重新核对" to "Sources need to be refreshed"),
        "KNOWLEDGE_APPLICABILITY_UNCERTAIN" to ("来源适用性待核对" to "Source applicability needs review"),
        "PURCHASE_ADVICE_UNAVAILABLE" to ("采购建议暂不可用" to "The purchase suggestion is unavailable"),
        "PURCHASE_ADVICE_INVALID" to ("采购依据未能核实" to "Purchase evidence could not be verified"),
        "PURCHASE_APPLICABILITY_UNCERTAIN" to ("采购建议适用性待核对" to "Purchase applicability needs review"),
        "label_date_type" to ("包装日期类型" to "Package date type"),
        "label_context_valid" to ("包装标示适用条件" to "Package label conditions"),
        "label_expiry" to ("包装标示日期" to "Package label date"),
        "storage_condition" to ("实际保存条件" to "Actual storage conditions"),
        "label_storage_condition" to ("包装标示保存条件" to "Package storage instructions"),
        "applicable_reviewed_rule" to ("适用的核对规则" to "Applicable reviewed rule"),
        "category" to ("物品类别" to "Item category"),
        "is_opened" to ("开封状态" to "Opening status"),
        "opened_at" to ("开封日期" to "Opening date"),
        "NO_APPLICABLE_RULE" to ("缺少适合该物品的核对规则" to "No reviewed rule applies to this item"),
        "INFORMATION_INCOMPLETE" to ("缺少判断所需的资料" to "Information needed to assess this item is missing"),
        "PRODUCT_UNIT_CONFLICT" to ("批次单位不能可靠换算，总量未知" to "Batch units conflict; total quantity is unknown"),
        "PRODUCT_EXPIRY_UNKNOWN" to ("部分批次缺少到期日期" to "Some batch expiry dates are unknown"),
        "PRODUCT_EXPIRED_BATCH_PRESENT" to ("包含已过标示日期的批次" to "Some batches are past their label dates"),
        "PRODUCT_TERMINAL_BATCH_PRESENT" to ("包含已用完或已丢弃等非活动批次" to "Some batches are no longer active"),
        "PENDING_ASSOCIATION_UNKNOWN" to ("待购来源不完整，待购量不能当成零" to "Pending sources are incomplete; quantity is not zero"),
        "PROCUREMENT_SOURCE_REQUIRED" to ("请先明确采购对应的真实批次" to "Select a real procurement source batch"),
        "HUMAN_RULE_REVIEW_REQUIRED" to ("缺少已审核的规划规则" to "Reviewed planning rules are missing"),
        "RISK_RULE_REVIEW_REQUIRED" to ("风险规则尚需人工审核" to "Risk rules require review"),
        "AUTOMATIC_PLANNING_NOT_APPROVED" to ("自动补货提交尚未开放" to "Automatic restock submission is unavailable"),
        "CONSUMPTION_COVERAGE_UNKNOWN" to ("消费记录覆盖范围未知" to "Consumption coverage is unknown"),
        "STOCK_VERIFICATION_REQUIRED" to ("请先核对实际库存" to "Verify actual stock first"),
        "STOCK_VERIFICATION_STALE" to ("库存核对已过期，请重新盘点" to "Stock verification expired; count again"),
        "HISTORY_TRANSPORT_INCOMPLETE" to ("历史记录未读取完整" to "History was not fully read"),
        "EVENT_UNIT_CONFLICT" to ("消费记录单位不兼容" to "Consumption event units are incompatible"),
        "PENDING_UNIT_CONFLICT" to ("待购数量单位不兼容" to "Pending quantity units are incompatible"),
        "inventory_versions" to ("库存数量或状态已有变化" to "Stock quantity or status changed"),
        "facts_versions" to ("物品资料已有更新" to "Item facts changed"),
        "product_versions" to ("商品关联已有更新" to "Product links changed"),
        "event_watermark" to ("消费等流水记录已有更新" to "Inventory ledger events changed"),
        "shopping_version" to ("待购清单已有变化" to "Pending purchases changed"),
        "risk_rules" to ("计算使用的规则已有变化" to "Calculation rules changed"),
        "snapshot_id" to ("计算时的数据已更新" to "The calculation snapshot changed"),
        "BASIS_MISSING_OR_UNSUPPORTED" to ("缺少可核对的原建议依据" to "Original suggestion basis is unavailable"),
        "PROCUREMENT_SOURCE_INVALID_OR_CHANGED" to ("原采购来源已变化，请重新选择" to "Procurement source changed; select it again"),
        "PRODUCT_IDENTITY_REQUIRED" to ("请先明确商品与批次关联" to "Confirm product and batch links first"),
        "CONSUMPTION_COVERAGE_INCOMPLETE" to ("消费记录的观察范围尚不完整" to "Consumption observation coverage is incomplete")
    )
    planning[code]?.let { return if (english) it.second else it.first }
    val fallback = if (opaqueReasonCode.matches(code)) {
        if (english) "Review the related item information" else "请核对相关物品资料"
    } else code
    if (!english) return com.example.teamapp.data.ChatMessages.reason(code, fallback)
    return when(code) {
        "STOCK_COUNT_MISMATCH" -> "The count differs from current stock. Correct stock, refresh, then explicitly verify again."
        "PLANNING_FACTS_VERSION_CONFLICT", "INVENTORY_VERSION_CONFLICT" -> "This record changed. Read the latest version and review your entries before saving again."
        "COVERAGE_DAY_OUT_OF_RANGE" -> "Only completed household calendar dates can be recorded; today and future dates are excluded."
        "COVERAGE_LIMIT_EXCEEDED" -> "Record at most 366 dates per request and 3660 dates in total."
        "LABEL_DATE_REQUIRED" -> "Set the package date before confirming the label context."
        "OPENED_STATE_CONFLICT" -> "This batch is already opened. Its recorded opening cannot be denied."
        "HOUSEHOLD_TIMEZONE_MISMATCH" -> "The household timezone changed. Refresh dates before submitting."
        "OPERATION_ID_CONFLICT" -> "The original operation has different content. Keep the original request and verify its result."
        else -> fallback
    }
}
