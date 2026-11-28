package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import org.json.JSONObject
import java.net.URI

@Composable
internal fun V15AdviceCards(
    advice: JSONObject, facts: (String, String) -> Unit, purchase: ((String) -> Unit)? = null
) {
    val s = rememberUiStrings()
    val objectId = advice.stringOrEmpty("object_id")
    advice.optJSONObject("risk")?.let { risk ->
        AlignmentCard(s.tr("库存核对", "Inventory review")) {
            val level = when (risk.stringOrEmpty("level")) {
                "red" -> s.tr("高风险", "High risk")
                "orange" -> s.tr("需尽快核对", "Review soon")
                "yellow" -> s.tr("需要关注", "Needs attention")
                "green" -> s.tr("登记资料未显示风险提示", "Recorded facts show no risk alert")
                else -> s.tr("风险资料不足", "Insufficient risk evidence")
            }
            val priority = when (risk.stringOrEmpty("priority")) {
                "high" -> s.tr("高优先级", "High priority")
                "normal" -> s.tr("常规优先级", "Normal priority")
                "low" -> s.tr("低优先级", "Low priority")
                else -> s.tr("优先级待核实", "Unverified priority")
            }
            val status = risk.stringOrEmpty("status")
            Text(if (status == "unavailable") s.tr("库存风险暂不可核实", "Risk is currently unavailable") else "$level · $priority")
            V15Reasons(risk.v15Strings("reason_codes"))
            val missing = risk.v15Strings("missing_information")
            if (missing.isNotEmpty()) {
                Text(s.tr("待补充资料", "Missing information"), style = MaterialTheme.typography.labelMedium)
                V15Reasons(missing)
                if (objectId.isNotBlank()) TextButton(onClick = { facts(objectId, "risk_facts") }) {
                    Text(s.tr("核对标签与保存条件", "Review label and storage facts"))
                }
            }
            val days = risk.optJSONObject("forecast")?.stringOrEmpty("days_remaining").orEmpty()
            if (days.isNotBlank()) Text(s.tr("预计剩余 $days 天", "Estimated days remaining: $days"))
            advice.stringOrEmpty("checked_at").takeIf { it.isNotBlank() }?.let {
                Text(s.tr("核对时间 $it", "Checked $it"), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    advice.optJSONObject("knowledge")?.let { V15KnowledgeCard(it) }
    advice.optJSONObject("procurement")?.let { plan ->
        val productId = plan.stringOrEmpty("product_id")
        val quantity = plan.stringOrEmpty("suggested_quantity")
        val unit = plan.stringOrEmpty("order_unit").ifBlank { plan.stringOrEmpty("unit") }
        AlignmentCard(s.tr("采购建议", "Purchase suggestion")) {
            if (plan.optString("status") == "suggested" && quantity.isNotBlank() && unit.isNotBlank()) {
                Text("$quantity ${s.unit(unit, quantity)}")
                if (productId.isNotBlank() && purchase != null) {
                    TextButton(onClick = { purchase(productId) }) { Text(s.tr("查看采购依据", "Review purchase basis")) }
                }
            } else Text(v15SuggestionStatus(plan.stringOrEmpty("status")))
            V15Reasons(plan.v15Strings("reason_codes"))
        }
    }
}

@Composable
private fun V15KnowledgeCard(knowledge: JSONObject) {
    val s = rememberUiStrings()
    val uri = LocalUriHandler.current
    var linkError by remember { mutableStateOf(false) }
    val sources = knowledge.optJSONArray("sources")?.objects().orEmpty()
    AlignmentCard(s.tr("知识依据", "Knowledge sources")) {
        if (sources.isEmpty()) Text(when (knowledge.stringOrEmpty("status")) {
            "no_evidence" -> s.tr("未找到适用资料", "No applicable sources found")
            "out_of_scope" -> s.tr("此类物品暂未提供联网知识", "Online sources for this category are unavailable")
            else -> s.tr("知识服务暂不可用", "Knowledge service is unavailable")
        })
        V15Reasons(knowledge.v15Strings("reason_codes"))
        sources.forEach { source ->
            val title = source.stringOrEmpty("title")
            val link = v15SourceUrl(source.stringOrEmpty("url"))
            if (link == null) Text(title) else TextButton(onClick = {
                linkError = runCatching { uri.openUri(link) }.isFailure
            }) { Text(title.ifBlank { s.tr("打开原文", "Open source") }) }
            source.stringOrEmpty("excerpt").takeIf { it.isNotBlank() }?.let { Text(it) }
            source.stringOrEmpty("applicability").takeIf { it.isNotBlank() }?.let {
                Text(s.tr("适用条件 $it", "Applies to $it"), style = MaterialTheme.typography.bodySmall)
            }
            val version = source.stringOrEmpty("version")
            val checked = source.stringOrEmpty("checked_at")
            if (version.isNotBlank() || checked.isNotBlank()) Text(
                listOfNotNull(version.takeIf { it.isNotBlank() }?.let { s.tr("版本 $it", "Version $it") },
                    checked.takeIf { it.isNotBlank() }?.let { s.tr("核对时间 $it", "Checked $it") }).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall
            )
        }
        if (linkError) Text(s.tr("无法打开来源链接", "Could not open the source link"), color = MaterialTheme.colorScheme.error)
    }
}

internal fun v15SourceUrl(value: String): String? = runCatching {
    val uri = URI(value)
    value.takeIf { uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null }
}.getOrNull()

@Composable
internal fun V15Reasons(reasons: List<String>) {
    val s = rememberUiStrings()
    if (reasons.isNotEmpty()) Text(reasons.joinToString(" · ") { alignmentReason(it, s.english) },
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun v15SuggestionStatus(status: String): String {
    val s = rememberUiStrings()
    return when (status) {
        "covered" -> s.tr("现有库存与待购已覆盖目标", "Stock and pending purchases cover the target")
        "excluded", "out_of_scope" -> s.tr("此类物品暂不提供采购建议", "Suggestions for this category are unavailable")
        "unavailable" -> s.tr("采购依据暂不可用", "Purchase evidence is unavailable")
        else -> s.tr("采购依据待核对", "Review the purchase evidence")
    }
}

@Composable
internal fun V15KnowledgePanel(cloud: CloudStore, batch: StockItem, facts: () -> Unit) {
    val s = rememberUiStrings()
    val scope = cloud.scopeKey
    var attempt by remember(scope, batch.id) { mutableIntStateOf(0) }
    var result by remember(scope, batch.id) { mutableStateOf<JSONObject?>(null) }
    var message by remember(scope, batch.id) { mutableStateOf("") }
    var loading by remember(scope, batch.id) { mutableStateOf(true) }
    LaunchedEffect(scope, batch.id, batch.version, attempt, cloud.assistantLocale) {
        loading = true
        message = ""
        try { result = cloud.v15.knowledge(scope, batch.id) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) {
            result = null
            message = s.tr("暂时无法核实资料，请联网后重试。", "Evidence could not be verified. Try again when connected.")
        } finally { loading = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp).testTag("v15-knowledge"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(batch.name, style = MaterialTheme.typography.titleMedium)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
        result?.let { V15AdviceCards(it, facts = { _, _ -> facts() }) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = facts) { Text(s.tr("补充标签与保存信息", "Review label and storage facts")) }
            TextButton(enabled = !loading, onClick = { attempt++ }) { Text(s.tr("重新核对", "Check again")) }
        }
    }
}
