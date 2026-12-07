package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Values are server facts, never estimates derived from reply text or missing values. */
@Composable
internal fun AgentResultCards(result: JSONObject, facts: (String, String) -> Unit, events: (String) -> Unit,
    purchase: ((String) -> Unit)? = null, navigate: ((String) -> Unit)? = null) {
    val s = rememberUiStrings()
    fun rows(key: String) = result.optJSONArray(key)?.objects().orEmpty()
    fun missing(value: String) = value.ifBlank { s.tr("未知 / 尚不足以判断", "Unknown / insufficient data") }
    fun status(value: String) = when(value) {
        "available", "complete" -> s.tr("资料可用", "Available")
        "partial" -> s.tr("部分可用", "Partially available")
        "unavailable" -> s.tr("暂不可用", "Unavailable")
        "estimated" -> s.tr("有条件的参考估计", "Conditional estimate")
        "suggested" -> s.tr("建议待复核", "Suggestion for review")
        "covered" -> s.tr("已覆盖目标", "Target covered")
        "current_zero" -> s.tr("登记库存为零", "Recorded stock is zero")
        "no_recorded_consumption" -> s.tr("缺少已记录消费", "No recorded consumption")
        "needs_review", "insufficient_data", "unknown" -> s.tr("资料不足，需核对", "Insufficient data; review required")
        else -> s.tr("状态待核对", "Status needs checking")
    }
    fun sectionFor(fields: List<String>): String {
        val names = fields.joinToString(" ").lowercase()
        return when {
            "stock_verification" in names || "stock_count" in names -> "stock_verification"
            "coverage" in names || "record" in names || "observ" in names -> "coverage"
            listOf("minimum", "preference", "pack_size", "lead_days", "order_unit").any { it in names } -> "preferences"
            else -> "risk_facts"
        }
    }
    @Composable fun reasons(row: JSONObject) {
        val codes = row.optJSONArray("reason_codes")
        if (codes != null && codes.length() > 0) Text(s.tr("原因：", "Reasons: ") + (0 until codes.length()).map { alignmentReason(codes.getString(it), s.english) }.distinct().joinToString(), style = MaterialTheme.typography.bodySmall)
    }
    Column(Modifier.fillMaxWidth().testTag("ai-structured-results"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        result.optJSONObject("household_overview")?.let { overview ->
            AlignmentCard(s.tr("家里的情况", "Your household")) {
                Text(s.tr("${overview.getInt("total_count")} 件在库 · ${overview.getInt("pending_count")} 项待购",
                    "${overview.getInt("total_count")} items · ${overview.getInt("pending_count")} pending purchases"))
                val checkedAt = overview.getString("checked_at")
                val checkedLabel = runCatching { OffsetDateTime.parse(checkedAt).atZoneSameInstant(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) }.getOrDefault(checkedAt)
                Text(s.tr("核对时间：", "Checked: ") + checkedLabel, style = MaterialTheme.typography.bodySmall)
                navigate?.let { open ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { open("inventory") }, modifier = Modifier.weight(1f)) { Text(s.tr("查看库存", "Inventory")) }
                        TextButton(onClick = { open("shopping") }, modifier = Modifier.weight(1f)) { Text(s.tr("打开清单", "Shopping list")) }
                        TextButton(onClick = { open("reminders") }, modifier = Modifier.weight(1f)) { Text(s.tr("查看提醒", "Reminders")) }
                    }
                }
            }
        }
        result.optJSONObject("v15_advice")?.let { V15AdviceCards(it, facts, purchase) }
        result.optJSONObject("inventory_summary")?.let { summary ->
            val groups = summary.getJSONArray("groups").objects()
            val total = summary.getInt("total_count")
            val units = summary.getJSONObject("units")
            fun quantities(values: JSONObject) = values.keys().asSequence().sorted().joinToString(" + ") { key ->
                val count = values.getInt(key)
                "$count ${s.unit(key, count.toString())}"
            }
            val displayTotal = if (units.length() == 1) quantities(units)
                else "$total ${s.unit("件", total.toString())}"
            var expanded by rememberSaveable(summary.getString("checked_at")) { mutableStateOf(false) }
            AlignmentCard(summary.getString("query") + " · " + s.tr("在库总数", "Total in stock")) {
                Text(displayTotal, style = MaterialTheme.typography.titleLarge)
                (if (expanded) groups else emptyList()).forEach { group ->
                    val name = group.stringOrEmpty("name").ifBlank { s.tr("其他同名物品", "Other matching items") }
                    val label = if (group.optString("match_scope") == "matching_members")
                        s.tr("组内匹配 ", "matching items ") else ""
                    Text("$name · $label${quantities(group.getJSONObject("units"))}")
                }
                if (groups.isNotEmpty()) TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) s.tr("收起", "Show less")
                        else s.tr("查看数量明细", "View count details"))
                }
            }
        }
        val groupedBatches = rows("product_planning").flatMap { it.optJSONObject("product")?.optJSONArray("batches")?.objects().orEmpty() }
            .map { it.stringOrEmpty("batch_id") }.toSet()
        val objectFacts = rows("facts").filter { it.stringOrEmpty("id") !in groupedBatches }
        var objectDetails by rememberSaveable(result.toString()) { mutableStateOf(false) }
        if (objectFacts.isNotEmpty()) TextButton(onClick = { objectDetails = !objectDetails }) {
            Text(if (objectDetails) s.tr("收起物品详情", "Hide item details") else s.tr("查看物品详情（${objectFacts.size}）", "View item details (${objectFacts.size})"))
        }
        if (objectDetails) objectFacts.forEach { row ->
            AlignmentCard(s.tr("物品详情 · ", "Item · ") + row.stringOrEmpty("name")) {
                Text(s.tr("登记数量：", "Recorded quantity: ") + missing(row.stringOrEmpty("quantity")) + " " + s.unit(row.stringOrEmpty("unit"), row.stringOrEmpty("quantity")))
                Text(s.tr("存放位置：", "Location: ") + missing(row.stringOrEmpty("location").ifBlank { row.stringOrEmpty("storage_location") }))
                Text(s.tr("标示到期日：", "Label expiry: ") + missing(row.stringOrEmpty("label_expiry")))
                Text(s.tr("开封日期：", "Opened: ") + missing(row.stringOrEmpty("opened_at")))
            }
        }
        rows("product_planning").forEach { row ->
            val product = row.optJSONObject("product") ?: JSONObject()
            AlignmentCard(s.tr("商品汇总 · ", "Product · ") + product.stringOrEmpty("name")) {
                product.stringOrEmpty("specification").takeIf { it.isNotBlank() }?.let { Text(it) }
                Text(s.tr("登记总量：", "Total recorded: ") + missing(product.stringOrEmpty("total_quantity")) + " " + s.unit(product.stringOrEmpty("base_unit")))
                Text(s.tr("未过标示日期的活动量：", "Active quantity within label date: ") + missing(product.stringOrEmpty("nonexpired_active_quantity")))
                Text(s.tr("可用量：", "Usable quantity: ") + missing(product.stringOrEmpty("usable_quantity")))
                Text(s.tr("这不是可安全食用的保证；商品汇总与批次数量不可重复相加。", "This does not establish food safety. Do not add the product aggregate to its batches."), style = MaterialTheme.typography.bodySmall)
                Text(s.tr("已登记消费小计：", "Recorded consumption subtotal: ") + missing(row.stringOrEmpty("recorded_consumption_quantity")) + " " + s.unit(product.stringOrEmpty("base_unit")))
                Text(s.tr("统计范围：", "Recorded window: ") + "${missing(row.stringOrEmpty("window_start"))} → ${missing(row.stringOrEmpty("window_end_exclusive"))} " + s.tr("（不含结束日）", "(end exclusive)"))
                Text(s.tr("记录小计不代表完整实际消费，没有记录不能解释为零消费。", "Recorded events do not establish complete consumption; no records does not mean zero consumption."), style = MaterialTheme.typography.bodySmall)
                Text(s.tr("关联待购量：", "Linked pending quantity: ") + missing(row.stringOrEmpty("pending_quantity")))
                Text(s.tr("预计还能用：", "Reference days remaining: ") + missing(row.stringOrEmpty("remaining_days")))
                Text(s.tr("建议补货量：", "Suggested quantity: ") + missing(row.stringOrEmpty("suggested_quantity")))
                reasons(row)
                var productItemsExpanded by rememberSaveable(product.stringOrEmpty("product_id"), row.stringOrEmpty("as_of")) { mutableStateOf(false) }
                val productItems = product.optJSONArray("batches")?.objects().orEmpty()
                if (productItems.isNotEmpty()) TextButton(onClick = { productItemsExpanded = !productItemsExpanded }) {
                    Text(if (productItemsExpanded) s.tr("收起逐件依据", "Hide item evidence") else s.tr("查看逐件依据", "View item evidence"))
                }
                if (productItemsExpanded) productItems.forEach { batch ->
                    HorizontalDivider()
                    val batchState = s.stockLifecycle(batch.stringOrEmpty("status"))
                    Text("${missing(batch.stringOrEmpty("quantity"))} ${s.unit(batch.stringOrEmpty("unit"), batch.stringOrEmpty("quantity"))} · ${missing(batch.stringOrEmpty("location"))} · $batchState")
                    Text(s.tr("标示到期日：", "Label expiry: ") + missing(batch.stringOrEmpty("label_expiry")) +
                        if (batch.optBoolean("expired")) s.tr("（已过标示日期）", " (past label date)") else "")
                    TextButton(onClick = { facts(batch.stringOrEmpty("batch_id"), "coverage") }) { Text(s.tr("核对这批资料", "Review batch facts")) }
                }
            }
        }
        val showPurchaseContext = result.stringOrEmpty("intent").let { it.isBlank() || it in setOf("SUGGEST_PURCHASE", "QUERY_OVERVIEW") }
        if (showPurchaseContext) result.optJSONObject("planning_context")?.let { context -> AlignmentCard(s.tr("待购与资料状态", "Pending purchases & facts")) {
            Text(when (context.stringOrEmpty("pending_state")) {
                "none" -> s.tr("没有登记的待购条目", "No recorded pending items")
                "linked_complete" -> s.tr("待购来源已完整关联", "Pending sources are fully linked")
                "shopping_list_missing" -> s.tr("缺少采购清单，待购量未知", "Shopping list missing; pending quantity unknown")
                else -> s.tr("待购来源尚未核对完整，不能当成零待购", "Pending sources are incomplete; do not assume zero")
            })
            Text(s.tr("待购条目数：", "Pending entries: ") + missing(context.stringOrEmpty("pending_count")))
            Text(s.tr("自动补货提交尚未开放，请核对后手动添加采购。", "Automatic restock submission is unavailable; review and add purchases manually."), style = MaterialTheme.typography.bodySmall)
        } }
        result.optJSONObject("planning_review")?.let { review -> AlignmentCard(s.tr("建议依据核对", "Suggestion review")) {
            Text(if (review.stringOrEmpty("status") == "stale") s.tr("原建议依据已变化，请重新查询并核对", "Suggestion basis changed; query and review again")
                else s.tr("仍缺少必要资料，暂不能自动提交", "Required facts are missing; automatic submission remains unavailable"))
            listOf("mismatches", "blockers").forEach { field -> review.optJSONArray(field)?.let { values ->
                repeat(values.length()) { Text(alignmentReason(values.getString(it), s.english), style = MaterialTheme.typography.bodySmall) }
            } }
        } }
        rows("sections").forEach { row -> AlignmentCard(if (row.optString("name") == "risk") s.tr("风险资料分区", "Risk section") else s.tr("规划资料分区", "Planning section")) {
            Text(status(row.optString("status")))
            Text(s.tr("读取时间：", "As of: ") + missing(row.stringOrEmpty("evaluated_at")), style = MaterialTheme.typography.bodySmall)
            if (row.stringOrEmpty("snapshot_id").isNotBlank()) Text(s.tr("快照：", "Snapshot: ") + row.getString("snapshot_id"), style = MaterialTheme.typography.labelSmall)
            reasons(row)
        } }
        rows("consumption_summary").forEach { row -> AlignmentCard(s.tr("已记录消费 · ", "Recorded consumption · ") + row.stringOrEmpty("name")) {
            Text(missing(row.stringOrEmpty("effective_quantity")) + " " + s.unit(row.stringOrEmpty("unit"), row.stringOrEmpty("quantity")), style = MaterialTheme.typography.titleLarge)
            Text("${row.stringOrEmpty("window_start")} → ${row.stringOrEmpty("window_end_exclusive")} " + s.tr("（不含结束日）", "(end exclusive)"))
            Text(s.tr("有效事件 ${row.stringOrEmpty("effective_events")} 次 · 观察 ${row.stringOrEmpty("observed_days")} 天 · 消费分布 ${row.stringOrEmpty("consumption_dates")} 天", "${row.stringOrEmpty("effective_events")} effective events · ${row.stringOrEmpty("observed_days")} observed days · ${row.stringOrEmpty("consumption_dates")} consumption dates"))
            Text(status(row.optString("status"))); reasons(row)
            TextButton(onClick = { events("") }) { Text(s.tr("核对真实消费流水", "Review consumption ledger")) }
        } }
        rows("forecast").forEach { row -> AlignmentCard(s.tr("耗尽参考 · ", "Stock forecast · ") + row.stringOrEmpty("name")) {
            Text(status(row.optString("status")))
            Text(s.tr("登记库存：", "Recorded stock: ") + missing(row.stringOrEmpty("current_stock")) + " " + s.unit(row.stringOrEmpty("unit"), row.stringOrEmpty("quantity")))
            Text(s.tr("日均记录消费：", "Daily recorded consumption: ") + missing(row.stringOrEmpty("daily_recorded_consumption")))
            Text(s.tr("参考剩余天数：", "Reference days remaining: ") + missing(row.stringOrEmpty("remaining_days")))
            Text(s.tr("参考日期：", "Reference date: ") + missing(row.stringOrEmpty("reference_date")))
            Text(if (s.english && row.stringOrEmpty("conditions").isNotBlank()) "Conditional estimate based on the recorded observation window and verified stock; future consumption may differ." else row.stringOrEmpty("conditions"), style = MaterialTheme.typography.bodySmall)
            row.optJSONObject("summary")?.let { summary ->
                Text(s.tr("记录依据：完整观察 ${missing(summary.stringOrEmpty("observed_days"))}/14 天；有效消费 ${missing(summary.stringOrEmpty("effective_events"))}/5 次，分布 ${missing(summary.stringOrEmpty("consumption_dates"))}/3 天。",
                    "Recorded basis: ${missing(summary.stringOrEmpty("observed_days"))}/14 observed days; ${missing(summary.stringOrEmpty("effective_events"))}/5 effective events across ${missing(summary.stringOrEmpty("consumption_dates"))}/3 dates."), style = MaterialTheme.typography.bodySmall)
            }
            Text(s.tr("通常需至少 14 个连续完整日、5 次有效消费（跨至少 3 天）及有效库存盘点。不能预测不等于库存充足。", "Usually requires 14 complete consecutive days, 5 valid events across 3 dates and fresh stock verification. An unavailable forecast does not mean sufficient stock."), style = MaterialTheme.typography.bodySmall)
            reasons(row)
            TextButton(onClick = { facts("", "coverage") }) { Text(s.tr("核对记录与盘点资料", "Review recording & count facts")) }
        } }
        rows("recommendations").forEach { row -> AlignmentCard(s.tr("本次 AI 补货建议 · ", "AI restock suggestion · ") + row.stringOrEmpty("name")) {
            Text(status(row.optString("status")))
            listOf("current_stock" to s.tr("当前量", "Current"), "pending_quantity" to s.tr("待购量", "Pending"), "target_stock" to s.tr("目标量", "Target"), "suggested_quantity" to s.tr("建议量", "Suggested")).forEach { (key, label) ->
                Text("$label: ${missing(row.stringOrEmpty(key))} ${s.unit(row.stringOrEmpty("unit"), row.stringOrEmpty("quantity"))}")
            }
            Text(s.tr("依据：", "Basis: ") + when(row.stringOrEmpty("source")) { "minimum_stock" -> s.tr("最低库存", "Minimum stock"); "recorded_history" -> s.tr("已记录消费历史", "Recorded history"); else -> s.tr("待核对", "Needs review") })
            reasons(row)
            Text(s.tr("当前服务不支持计算建议直接提交。请在采购清单独立核对并明确输入手动采购数量。", "Calculated suggestions cannot be committed directly. Review and enter an explicit manual quantity in Shopping."), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { facts("", "preferences") }) { Text(s.tr("核对补货偏好", "Review restock preferences")) }
        } }
        rows("risks").forEach { row -> AlignmentCard(s.tr("风险资料 · ", "Risk facts · ") + row.stringOrEmpty("name")) {
            Text(when (row.optString("level")) {
                "red" -> s.tr("需优先处理", "Needs priority attention")
                "orange" -> s.tr("需核对条件", "Check storage or opening conditions")
                "yellow" -> s.tr("日期临近", "Recorded date approaching")
                "green" -> s.tr("当前记录未触发提醒", "No alert from the recorded information")
                else -> s.tr("未知，不能判断为安全", "Unknown; not a safety assurance")
            })
            Text(if (row.optBoolean("attention")) s.tr("需要关注", "Needs attention") else s.tr("未触发当前规则的关注标记，不表示安全", "No attention flag under current rules; this does not establish safety"))
            Text(if (!s.english) row.stringOrEmpty("recommended_action") else if (row.optBoolean("excluded")) "This item is no longer active; it is excluded from current-stock attention checks." else when(row.optString("level")) {
                "red" -> "Stop using it and check the package label. Follow applicable instructions; ask a pharmacist about medicines."
                "orange" -> "Check storage and opening requirements and the actual item's condition before treating it as usable."
                "yellow" -> "The configured reminder window has started. Check the label and arrange handling."
                "green" -> "Known rules did not trigger an attention flag. Still follow the package instructions and check the actual item."
                else -> "Facts or applicable reviewed rules are missing. Review the listed fields and reassess."
            }); reasons(row)
            row.optJSONArray("evidence")?.objects()?.forEach { evidence ->
                Text(if (s.english) alignmentReason(evidence.stringOrEmpty("reason_code"), true) else evidence.stringOrEmpty("explanation"), style = MaterialTheme.typography.bodySmall)
                evidence.optJSONObject("source")?.stringOrEmpty("title")?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall)
                }
            }
            val missingFacts = row.optJSONArray("missing_information")?.let { entries ->
                (0 until entries.length()).mapNotNull { entries.opt(it) as? String }
            }.orEmpty().map { alignmentReason(it, s.english) }.filter(String::isNotBlank).distinct()
            if (missingFacts.isNotEmpty()) Text(s.tr("缺少资料：", "Missing facts: ") +
                missingFacts.joinToString(s.tr("、", ", ")), style = MaterialTheme.typography.bodySmall)
            Text(if (row.optBoolean("source_human_reviewed")) s.tr("来源已人工审核；结论仍受事实与规则限制", "Sources reviewed; conclusions remain limited by facts and rules") else s.tr("当前缺少已审核来源，不能给出专业安全结论", "Reviewed sources are unavailable; no professional safety conclusion"), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { facts(row.stringOrEmpty("batch_id"), "risk_facts") }) { Text(s.tr("补充这批的标签与储存资料", "Review this batch's label & storage")) }
        } }
        rows("guidance").forEach { row -> AlignmentCard(s.tr("补录任务", "Facts to review")) {
            row.optJSONArray("instructions")?.let { array -> if (s.english && array.length()>0) Text("Review the listed missing fields in item facts, save, and query again.") else repeat(array.length()) { Text(array.getString(it)) } }
            val fields = row.optJSONArray("missing_fields")?.let { values -> (0 until values.length()).map { values.getString(it) } }.orEmpty()
            TextButton(onClick = { facts(row.stringOrEmpty("batch_id"), sectionFor(fields)) }) { Text(s.tr("选择批次并补录", "Select batch & review facts")) }
        } }
        result.optJSONArray("data_gaps")?.takeIf { it.length() > 0 }?.let { gaps ->
            AlignmentCard(s.tr("资料缺口", "Data gaps")) {
                repeat(gaps.length()) { Text(alignmentReason(gaps.getString(it), s.english)) }
                TextButton(onClick = { facts("", sectionFor((0 until gaps.length()).map { gaps.getString(it) })) }) { Text(s.tr("补充缺失资料", "Review missing facts")) }
            }
        }
        if (result.optBoolean("truncated")) Text(s.tr("仅展示部分结果；符合条件总数：", "Partial results only; total matching: ") + result.stringOrEmpty("total_count").ifBlank { s.tr("未知", "unknown") }, color = MaterialTheme.colorScheme.primary)
    }
}
