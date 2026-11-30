package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import org.json.JSONObject

@Composable
internal fun WorkPlanCard(assistant: AssistantStore) {
    val s = rememberUiStrings()
    val plan = JSONObject(assistant.workPlan)
    val steps = plan.optJSONArray("steps")?.objects().orEmpty()
    val done = steps.count { it.optString("status") in setOf("completed", "skipped") }
    val pending = plan.optJSONObject("pending_control") != null
    Card(Modifier.fillMaxWidth().testTag("assistant-work-plan")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.tr("正在逐项办理 · $done/${steps.size}", "Working through your list · $done/${steps.size}"))
            steps.filter { it.optString("status") !in setOf("completed", "skipped") }.take(4).forEach { step ->
                val status = when (step.optString("status")) {
                    "queued" -> s.tr("待办理", "Queued")
                    "awaiting_confirmation" -> s.tr("请核对下方预览", "Review the preview below")
                    "awaiting_input" -> s.tr("待补充资料", "Needs your input")
                    else -> s.tr("需要核对", "Needs review")
                }
                Text("${step.getInt("position") + 1}. ${step.getString("text")} · $status", style = MaterialTheme.typography.bodySmall)
            }
            if (plan.optString("status") == "completed") Text(s.tr("这组事项已完成。", "This group is complete."))
            else if (plan.optString("status") == "cancelled") Text(s.tr("已停止后续办理，已完成的操作仍保留。", "Further work is stopped. Completed operations are retained."))
            else {
                TextButton(onClick = { assistant.launch { workPlanAction() } }, enabled = !assistant.busy) {
                    Text(if (pending) s.tr("核对上次进度", "Recover previous progress") else s.tr("继续办理", "Continue"))
                }
                Row {
                    TextButton(onClick = { assistant.launch { workPlanAction("skip") } }, enabled = !assistant.busy && !pending) { Text(s.tr("跳过此项并继续", "Skip this item")) }
                    TextButton(onClick = { assistant.launch { workPlanAction("stop") } }, enabled = !assistant.busy && !pending) { Text(s.tr("停止这组任务", "Stop this group")) }
                }
            }
        }
    }
}
