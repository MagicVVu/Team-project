package com.example.teamapp.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import org.json.JSONObject
import java.util.UUID

@Composable
internal fun CloudAssistant(cloud: CloudStore, initial: String = "", consumed: () -> Unit = {}, showIntro: Boolean = true, closeAssistant: (() -> Unit)? = null,
    assistant: AssistantStore = cloud.assistant, navigate: ((String) -> Unit)? = null, page: String = "home", initialDraft: String = "", onRequestRecorded: ((String) -> Unit)? = null, initialSource:String="text",
    curtainReady: Boolean = true) {
    val strings = rememberUiStrings()
    val sendMotion = rememberAssistantSendMotion()
    val recordedEntries = assistant.visibleEntries
    var toolsExpanded by rememberAssistantToolsExpanded(cloud.scopeKey, recordedEntries.lastOrNull()?.requestId)
    var input by rememberSaveable(cloud.scopeKey, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var draftRevision by remember(cloud.scopeKey) { mutableIntStateOf(0) }
    var submitting by remember(cloud.scopeKey) { mutableStateOf(false) }
    var hiddenDraftRevision by remember(cloud.scopeKey) { mutableStateOf<Int?>(null) }
    var optimisticEntry by remember(cloud.scopeKey) { mutableStateOf<AssistantEntry?>(null) }
    var localError by remember { mutableStateOf("") }
    var photoOpen by remember { mutableStateOf(false) }
    var mediaReference by rememberSaveable(cloud.scopeKey) { mutableStateOf("") }
    var inputSource by rememberSaveable(cloud.scopeKey) { mutableStateOf("text") }
    LaunchedEffect(initialDraft) { if(initialDraft.isNotBlank() && input.text.isBlank()) {input = TextFieldValue(initialDraft);inputSource=initialSource} }
    if(photoOpen) androidx.compose.ui.window.Dialog(onDismissRequest={photoOpen=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        MediaPhotoFlow(null,cloud,notify={localError=it},close={photoOpen=false},attachment={text,reference->
            input = TextFieldValue(listOf(input.text,text).filter {it.isNotBlank()}.joinToString("\n"))
            mediaReference=reference?.toString().orEmpty(); inputSource="photo";draftRevision++
        })
    }
    var confirmId by rememberSaveable { mutableStateOf<String?>(null) }
    var submittingConfirmation by remember { mutableStateOf(false) }
    LaunchedEffect(cloud.scopeKey) { assistant.bind() }
    LaunchedEffect(cloud.scopeKey, curtainReady) {
        if (curtainReady) {
            // Recovery can update history and write the outbox. Start after the cover settles.
            assistant.launch { connectAndRecover() }
        }
    }
    LaunchedEffect(assistant.workPlan, assistant.busy, curtainReady) {
        if (!curtainReady) return@LaunchedEffect
        val plan = JSONObject(assistant.workPlan)
        val current = plan.optJSONArray("steps")?.objects()?.firstOrNull { it.optString("id") == plan.optString("current_step_id") }
        if (!assistant.busy && assistant.error.isBlank() && plan.optString("status") == "active" &&
            current?.optString("status") == "queued" && plan.optJSONObject("pending_control") == null) {
            assistant.launch { workPlanAction() }
        }
    }
    fun send(text: String, fromComposer: Boolean = false) {
        if (text.isBlank() || assistant.busy || submitting || cloud.expired) return
        val active = assistant.activeEntry?.takeIf { !assistant.conversationEnabled && it.state == AssistantStatus.CLARIFICATION }
        val answers = active?.let { ClarificationReplies.resolve(text, it.allowedFields.toSet(), it.candidates.map { c -> c.batchId() }) }
        if (!assistant.conversationEnabled) {
            if (answers == null && (text.trim().startsWith("它") || text.contains("把它"))) {
                localError = "当前服务尚未启用连续引用，请写明物品名称或使用候选按钮"; return
            }
        }
        if (text.length > 1000) { localError = "消息最多 1000 字，不会自动截断"; return }
        localError = ""
        toolsExpanded = false
        // Acquire before launching so taps in the same frame cannot queue duplicate requests.
        submitting = true
        val submittedRevision = draftRevision
        val expectedScope = cloud.scopeKey
        val submittedMedia = mediaReference
        val submittedSource = inputSource
        val requestId = if (answers != null) active.requestId else UUID.randomUUID().toString()
        if (fromComposer) {
            // Keep the submitted draft in saveable state until it is accepted.
            hiddenDraftRevision = submittedRevision
            if (answers == null) {
                sendMotion.start(requestId, text)
                optimisticEntry = AssistantEntry(requestId, JSONObject().put("text", text).toString())
            }
        }
        assistant.launch {
            try {
                if (answers != null) clarify(requestId, answers) else this.send(
                    text,
                    recognition = submittedMedia.takeIf(String::isNotBlank)?.let(::JSONObject),
                    inputSource = submittedSource,
                    requestId = requestId
                )
                val recorded = entries.firstOrNull { it.requestId == requestId && !it.messageRejected }
                val accepted = recorded != null && recorded.state != AssistantStatus.UNKNOWN
                if (cloud.scopeKey == expectedScope && recorded != null && (answers == null || accepted)) {
                    onRequestRecorded?.invoke(requestId)
                }
                // Errors and uncertain results keep the draft. Edits made while awaiting a
                // response also survive, even if the user changes the text back to the original.
                if (cloud.scopeKey == expectedScope && error.isBlank() && accepted &&
                    draftRevision == submittedRevision && input.text == text && input.composition == null) { input = TextFieldValue(); mediaReference = "";inputSource="text" }
            } finally {
                if (this.visibleEntries.none { it.requestId == requestId }) sendMotion.finish(requestId)
                optimisticEntry = null
                hiddenDraftRevision = null
                submitting = false
            }
        }
    }
    LaunchedEffect(initial) {
        if (initial.isNotBlank()) {
            val expectedScope = cloud.scopeKey
            assistant.launch {
                connectAndRecover()
                if (cloud.scopeKey == expectedScope && error.isBlank()) {
                    toolsExpanded = false
                    this.send(initial)
                    if (error.isBlank()) consumed()
                }
            }
        }
    }
    val hasContext = assistant.activeEntry != null || assistant.referenceLabel.isNotBlank()
    val hasWorkPlan = JSONObject(assistant.workPlan).has("id")
    val hasEarlierMessages = assistant.historyCursor.isNotBlank()
    val visibleEntries = recordedEntries.let { entries ->
        val outgoing = optimisticEntry
        if (outgoing != null && entries.none { it.requestId == outgoing.requestId }) entries + outgoing else entries
    }
    val hidingSubmittedDraft = hiddenDraftRevision == draftRevision
    val composerInput = if (hidingSubmittedDraft) TextFieldValue() else input
    val waiting = submitting || assistant.busy
    val followingReply = submitting ||
        (assistant.busy && visibleEntries.lastOrNull()?.state == AssistantStatus.PROCESSING)
    val leadingItems = listOf(hasContext, hasWorkPlan, hasEarlierMessages).count { it }
    val latestItem = if (visibleEntries.isEmpty() && !followingReply) -1
        else leadingItems + visibleEntries.size.coerceAtLeast(1) - 1 + if (followingReply) 1 else 0
    // Lay out cached history at the latest message without a second entrance animation.
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = latestItem.coerceAtLeast(0))
    var positionedItem by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(visibleEntries.size, followingReply) {
        val previousItem = positionedItem
        positionedItem = latestItem
        if (latestItem >= 0 && previousItem != null) {
            val lastVisible = scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            val restoringHistory = previousItem < 0 && !submitting
            val distantSend = submitting && lastVisible != null && latestItem - lastVisible > 3
            if (!curtainReady || restoringHistory || distantSend) {
                scroll.scrollToItem(latestItem)
            } else {
                scroll.animateScrollToItem(latestItem)
            }
        }
    }
    AssistantChatViewport(sendMotion) {
        Column(Modifier.weight(1f).padding(horizontal = 18.dp)) {
            AssistantChatHeader(toolsExpanded, toggle = { toolsExpanded = !toolsExpanded }, showBrand = showIntro, close = closeAssistant)
            AssistantShortcutPanel(toolsExpanded) {
                val additionalActions = buildList {
                    if (assistant.conversationEnabled) {
                        add(strings.get(R.string.ui_start_a_new_task) to strings.tr("开始新任务", "Start a new task"))
                    }
                }
                AssistantQuickActions(enabled = !waiting && !cloud.expired, send = { send(it) }, additionalActions = additionalActions)
                if (strings.english) Text(strings.get(R.string.ui_ai_language_note), style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(
                Modifier.weight(1f).keepLatestMessageOnResize(scroll).testTag("ai-tasks"),
                state = scroll,
                verticalArrangement = Arrangement.spacedBy(12.dp,
                    if (visibleEntries.isEmpty()) Alignment.Top else Alignment.Bottom),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                if (hasContext) item(key = "ai-context") { AssistantChatContext(cloud) }
                if (hasWorkPlan) item(key = "work-plan") { WorkPlanCard(assistant) }
                if (hasEarlierMessages) item {
                    TextButton(onClick = { assistant.launch { loadEarlierConversation() } }, enabled = !assistant.busy) {
                        Text(strings.tr("加载更早对话", "Load earlier messages"))
                    }
                }
                if (visibleEntries.isEmpty()) item {
                    Text(when (page) {
                        "shopping" -> strings.tr("想买什么，或者怕重复买？告诉我，我们一起看看清单。", "Planning a purchase? Tell me what you need and we can review the list.")
                        "inventory" -> strings.tr("想找东西、核对日期或登记变化，都可以直接告诉我。", "Ask me to find an item, check its label, or help record a change.")
                        "household" -> strings.tr("家庭设置或物品管理遇到问题，可以直接问我。", "Ask me about household settings or managing your items.")
                        else -> strings.tr("我是 Mew。想看看家里、安排采购，或者聊聊怎么整理，都可以直接说。", "I'm Mew. Ask about your household, plan shopping, or work through organizing ideas with me.")
                    })
                }
                items(visibleEntries, key = { it.requestId }) { entry ->
                    AssistantTaskCard(entry, cloud, waiting || submittingConfirmation || cloud.expired,
                        navigate = navigate, assistantStore = assistant,
                        modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = tween(AppMotion.Page, easing = AppMotion.easing)),
                        userBubbleModifier = sendMotion.bubbleModifier(entry.requestId),
                        confirm = {
                            if (!submittingConfirmation) {
                                if (JSONObject(assistant.capabilities).optBoolean("assistant_inline_confirmation")) {
                                    submittingConfirmation = true
                                    assistant.launch { try { confirm(entry.requestId) } finally { submittingConfirmation = false } }
                                } else assistant.launch { validateDraft(entry.requestId); if (assistant.error.isBlank()) confirmId = entry.requestId }
                            }
                        })
                }
                if (waiting) item(key = "assistant-thinking") {
                    Box(Modifier.height(AssistantThinkingBubbleHeight)) {
                        if (sendMotion.flight == null) AssistantThinkingBubble()
                    }
                }
            }
            if (assistant.error.isNotBlank() || localError.isNotBlank()) {
                val message = ChatMessages.displayText(strings.system(localError.ifBlank { assistant.error }))
                Text(message.ifBlank { strings.get(R.string.ui_review_the_current_task_before_continuing) },
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        AssistantComposer(composerInput, onValueChange = {
            val submittedDraftIsHidden = hiddenDraftRevision == draftRevision
            if (!submittedDraftIsHidden || it.text.isNotEmpty()) {
                if (submittedDraftIsHidden || it.text != input.text) draftRevision++
                if (submittedDraftIsHidden) {
                    mediaReference = ""
                    inputSource = "text"
                }
                input = it
            }
        }, onSend = { if (composerInput.composition == null) send(composerInput.text, fromComposer = true) },
            onVoiceError = { localError = it },
            enabled = !cloud.expired, sending = waiting, cloud = cloud, onPhoto = { photoOpen = true },
            onVoiceApplied={if(inputSource!="photo")inputSource="voice"},
            onTextBoundsChanged = { sendMotion.composerTextBounds = it },
            sendAnimationRunning = sendMotion.flight != null,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp))
    }
    confirmId?.let { id ->
        val entry = assistant.entries.firstOrNull { it.requestId == id }
        if (entry != null) AlertDialog(onDismissRequest = { confirmId = null },
            title = { Text(strings.get(R.string.ui_confirm, strings.label(actionLabel(entry.action)))) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${strings.label(actionLabel(entry.action))}：${entry.command.stringOrEmpty("name")}")
                    val command = entry.command
                    if (entry.action in setOf("ADD", "CONSUME", "DISCARD", "PLAN_ADD"))
                        Text(strings.get(R.string.ui_quantity_2, command.stringOrEmpty("quantity"), strings.unit(command.stringOrEmpty("unit"), command.stringOrEmpty("quantity"))) + if (command.optString("discard_mode") == "all") strings.get(R.string.ui__all) else "")
                    if (entry.action == "MOVE") Text(strings.get(R.string.ui_destination, command.stringOrEmpty("to_location")))
                    if (entry.action == "ADD") Text(strings.get(R.string.ui_location_2, command.stringOrEmpty("location")))
                    if (entry.action == "OPEN") Text(strings.get(R.string.ui_opened_on____quantity_unchanged, command.stringOrEmpty("opened_at")))
                    Text(strings.get(R.string.ui_nothing_has_been_executed__the_server))
                }
            },
            confirmButton = { TextButton(onClick = { confirmId = null; assistant.launch { confirm(id) } }, modifier = Modifier.testTag("ai-final-confirm")) { Text(strings.get(R.string.ui_confirm_action)) } },
            dismissButton = { TextButton(onClick = { confirmId = null }) { Text(strings.get(R.string.ui_back_to_review)) } })
    }
}

@Composable
private fun AssistantChatContext(cloud: CloudStore) {
    val strings = rememberUiStrings()
    val assistant = cloud.assistant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        assistant.activeEntry?.let { Text(strings.get(R.string.ui_current_task, JSONObject(it.requestBody).optString("text").take(50)), style = MaterialTheme.typography.labelMedium) }
        assistant.activeEntry?.takeIf { it.draftId.isNotBlank() && it.state != AssistantStatus.ANSWERED }?.let { active ->
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().testTag("ai-active-draft")) {
                Column(Modifier.padding(12.dp)) {
                    Text(strings.tr("当前草稿 · ", "Current draft · ") + strings.label(active.state.label), fontWeight = FontWeight.SemiBold)
                    Text(strings.label(actionLabel(active.action)) + " · " + active.command.stringOrEmpty("name"))
                    Text(if (active.receipt.isNotBlank()) strings.tr("已收到服务器成功记录；刷新失败不会再次执行。", "The server confirmed success; a refresh failure will not repeat the operation.")
                        else if (assistant.hasConfirmation(active)) strings.tr("已有确认记录，请核实执行结果，勿重复提交。", "A confirmation exists. Check its result before submitting again.")
                        else strings.tr("聊天和预览不会执行；核对下方当前草稿后再确认。", "Chat and previews do not execute changes. Review the current draft below before confirming."), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (assistant.referenceLabel.isNotBlank()) {
            ChatMessages.displayText(strings.system(assistant.referenceLabel)).takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            val active = assistant.activeEntry
            val batchId = active?.command?.stringOrEmpty("batch_id").orEmpty().ifBlank {
                active?.conversationBody?.takeIf { it.isNotBlank() }?.let { JSONObject(it).stringOrEmpty("batch_id") }.orEmpty()
            }.ifBlank { active?.result?.optJSONArray("facts")?.objects()?.singleOrNull()?.stringOrEmpty("id").orEmpty() }
            cloud.items.firstOrNull { it.id == batchId }?.let { batch ->
                Text(strings.tr("当前物品：", "Current item: ") + batch.locationAndDates(strings), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun JSONObject.batchId() = stringOrEmpty("batch_id").ifBlank { stringOrEmpty("id") }
internal fun actionLabel(action: String) = mapOf("ADD" to "添加库存", "MOVE" to "移动", "CONSUME" to "消耗", "PLAN_ADD" to "添加采购", "OPEN" to "开封", "DISCARD" to "丢弃")[action] ?: action
private val fieldLabels = mapOf("name" to "物品名称", "quantity" to "数量", "unit" to "单位", "location" to "存放位置（必填）",
    "to_location" to "目标位置", "purchased_at" to "购入日期（YYYY-MM-DD，可空）", "label_expiry" to "有效期", "opened_at" to "开封日期")

@Composable
internal fun AssistantTaskCard(entry: AssistantEntry, cloud: CloudStore, disabled: Boolean, confirm: () -> Unit,
    navigate: ((String) -> Unit)? = null, assistantStore: AssistantStore = cloud.assistant,
    modifier: Modifier = Modifier, userBubbleModifier: Modifier = Modifier) {
    val strings = rememberUiStrings()
    val assistant = assistantStore
    val id = entry.requestId
    val historical = entry.historical || (entry.taskId.isNotBlank() && assistant.entries.lastOrNull { it.taskId == entry.taskId && !it.historical }?.requestId != id)
    val processingInFlight = entry.state == AssistantStatus.PROCESSING && disabled
    var answers by rememberSaveable(id, entry.taskRevision) { mutableStateOf("") }
    var selectedField by rememberSaveable(id, entry.taskRevision) { mutableStateOf("") }
    var factsTarget by rememberSaveable(cloud.scopeKey) { mutableStateOf<String?>(null) }
    var factsSection by rememberSaveable { mutableStateOf("preferences") }
    var eventTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var purchaseTarget by rememberSaveable(cloud.scopeKey) { mutableStateOf<String?>(null) }
    val structuredResults = entry.structuredResults
    val inlineConfirm = JSONObject(assistant.capabilities).optBoolean("assistant_inline_confirmation")
    LaunchedEffect(id, entry.taskRevision, entry.draftRevision, entry.edits, assistant.busy) {
        if (inlineConfirm && !historical && entry.state == AssistantStatus.PENDING && entry.checkedPreview.isBlank() &&
            !assistant.hasConfirmation(entry) && !assistant.busy && assistant.error.isBlank()) {
            kotlinx.coroutines.delay(300)
            assistant.launch { validateDraft(id) }
        }
    }
    Column(modifier.fillMaxWidth().testTag("ai-task-$id"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistantMessageBubble(JSONObject(entry.requestBody).getString("text"), fromUser = true, bubbleModifier = userBubbleModifier)
        val reply = ChatMessages.displayText(entry.reply)
        if (reply.isNotBlank() && structuredResults.none { it.optJSONObject("inventory_summary") != null }) {
            val caption = if (entry.state in setOf(AssistantStatus.COMMITTED, AssistantStatus.CANCELLED))
                strings.get(R.string.ui_ai_reply_when_generated__history) else null
            AssistantMessageBubble(reply, fromUser = false, caption = caption)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!historical && entry.state != AssistantStatus.ANSWERED && !processingInFlight) {
                Text(strings.label(entry.state.label), color = if (entry.state == AssistantStatus.COMMITTED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("ai-state-$id"))
            }
            val dialogueNotice = ConversationFeedback.dialogue(entry.conversationResponse, strings.language)
            if (dialogueNotice.isNotBlank()) Text(dialogueNotice,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("ai-dialogue-$id"))
            structuredResults.forEach { result ->
                AgentResultCards(result, facts = { batch, section -> factsTarget = batch; factsSection = section }, events = { eventTarget = it },
                    purchase = if (cloud.v15.flags.procurement) { productId -> purchaseTarget = productId } else null, navigate = navigate)
            }
            if (entry.planningReview.isNotBlank()) AgentResultCards(JSONObject().put("planning_review", JSONObject(entry.planningReview)),
                facts = { batch, section -> factsTarget = batch; factsSection = section }, events = { eventTarget = it })
            val recoveryNotice = if (entry.recoveryNotice.isBlank()) "" else JSONObject(entry.conversationRecovery).let {
                ConversationFeedback.recovery(it.stringOrEmpty("phase"), it.stringOrEmpty("recovery_hint"), strings.language)
            }
            listOf(entry.notice, recoveryNotice).map {
                ChatMessages.displayText(strings.system(ChatMessages.notice(it, strings.language)))
            }.filter(String::isNotBlank).distinct().forEach {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            if (entry.state == AssistantStatus.CANCELLED && entry.referenceClearBody.isNotBlank() && !entry.referenceCleared) {
                TextButton(onClick = { assistant.launch { cancel(id) } }, enabled = !disabled) { Text(strings.tr("核实会话解绑", "Recover conversation reset")) }
            }
            if (entry.errorCode.isNotBlank() && !entry.notice.contains(entry.errorCode)) {
                val fallback = ChatMessages.displayText(ChatMessages.notice(entry.notice, strings.language))
                    .ifBlank { strings.get(R.string.ui_review_the_current_task_before_continuing) }
                Text(ChatMessages.reason(entry.errorCode, fallback, strings.language), style = MaterialTheme.typography.bodySmall)
            }
            if (!historical && entry.state == AssistantStatus.CLARIFICATION) {
                Text(if (entry.clarificationExpired) strings.tr("候选已过期，请恢复任务或重新查询。", "Candidates expired. Recover the task or query again.")
                    else strings.tr("请从本次候选中选择；旧消息里的选择不再生效。", "Choose from the current candidates; older selections are inactive."), style = MaterialTheme.typography.bodySmall)
                if (entry.clarificationExpired) TextButton(onClick = { assistant.launch { recover(id) } }, enabled = !disabled) {
                    Text(strings.tr("核实当前任务", "Check current task"))
                }
                if ("batch_id" in entry.allowedFields) entry.candidates.forEachIndexed { index, c ->
                    OutlinedButton(onClick = { assistant.launch { clarify(id, mapOf("batch_id" to c.batchId())) } }, enabled = !disabled && !entry.clarificationExpired,
                        modifier = Modifier.fillMaxWidth().testTag("ai-candidate-$id-$index")) {
                        Text(strings.get(R.string.ui_______purchased___expires, index + 1, c.stringOrEmpty("name"), c.stringOrEmpty("quantity"), strings.unit(c.stringOrEmpty("unit"), c.stringOrEmpty("quantity")), c.stringOrEmpty("location").ifBlank { c.stringOrEmpty("storage_location") }, c.stringOrEmpty("purchased_at").ifBlank { strings.get(R.string.ui_unknown) }, c.stringOrEmpty("label_expiry").ifBlank { strings.get(R.string.ui_unknown) }))
                    }
                }
                entry.allowedFields.filter { it != "batch_id" && it in fieldLabels }.forEach { field ->
                    val value = if (selectedField == field) answers else ""
                    val enabled = !disabled && !entry.clarificationExpired && entry.clarificationBody.isBlank()
                    val modifier = Modifier.fillMaxWidth().testTag("ai-clarify-$field-$id")
                    val change: (String) -> Unit = { selectedField = field; answers = it }
                    if (field == "label_expiry") {
                        ExpiryDateField(value, change, modifier, enabled = enabled, allowClear = false)
                    } else {
                        OutlinedTextField(value, change, label = { Text(strings.label(fieldLabels[field] ?: field)) },
                            enabled = enabled, modifier = modifier)
                    }
                }
                if (selectedField.isNotBlank()) TextButton(onClick = { assistant.launch { clarify(id, mapOf(selectedField to answers)) } }, enabled = !disabled && !entry.clarificationExpired && answers.isNotBlank()) { Text(strings.get(R.string.ui_continue_clarification)) }
            }
            if (!historical && entry.draftId.isNotBlank()) {
                val command = entry.command
                Text("${strings.label(actionLabel(entry.action))}：${command.stringOrEmpty("name")}", fontWeight = FontWeight.SemiBold)
                if (entry.action in setOf("ADD", "PLAN_ADD")) Text("${entry.edits["quantity"] ?: command.stringOrEmpty("quantity")} ${strings.unit(entry.edits["unit"] ?: command.stringOrEmpty("unit"))}")
                if (entry.action == "ADD" && entry.checkedPreview.isNotBlank()) {
                    val count = JSONObject(entry.checkedPreview).optInt("created_count", 0)
                    if (count > 0) Text(strings.tr("确认后新增 $count 件独立物品。", "Confirmation will create $count individual item(s)."), style = MaterialTheme.typography.bodySmall)
                }
                val before = entry.preview.optJSONObject("before")
                val after = entry.preview.optJSONObject("after")
                if (before != null || after != null) Text(strings.get(R.string.ui__not_an_execution_result, if (entry.checkedPreview.isNotBlank()) strings.tr("已校验的预览", "Validated preview") else strings.tr("生成时的预览", "Original preview")) +
                    (before?.let { strings.get(R.string.ui_original, it.stringOrEmpty("quantity"), strings.unit(it.stringOrEmpty("unit"), it.stringOrEmpty("quantity")), it.stringOrEmpty("location").ifBlank { it.stringOrEmpty("storage_location") }) } ?: "") +
                    (after?.let { strings.get(R.string.ui_expected, it.stringOrEmpty("quantity"), strings.unit(it.stringOrEmpty("unit"), it.stringOrEmpty("quantity")), it.stringOrEmpty("location").ifBlank { it.stringOrEmpty("storage_location") }) } ?: ""),
                    style = MaterialTheme.typography.bodySmall)
                if (entry.action == "OPEN") Text(strings.get(R.string.ui_opened_on____quantity_unchanged_2, command.stringOrEmpty("opened_at")))
                if (entry.action == "DISCARD") Text(if (command.optString("discard_mode") == "all") strings.get(R.string.ui_discard_all___quantity_comes_from) else strings.get(R.string.ui_discard_an_amount_you_specify__this))
                val target = cloud.items.firstOrNull { it.id == command.stringOrEmpty("batch_id") }
                if (entry.action in listOf("MOVE", "CONSUME", "OPEN", "DISCARD") && entry.state in setOf(AssistantStatus.PENDING, AssistantStatus.CONFLICT)) {
                    if (target != null) Text(target.locationAndDates(strings))
                    else Text(strings.get(R.string.ui_this_batch_is_not_synced__refresh))
                    if (entry.action == "MOVE") Text(strings.get(R.string.ui_from, target?.location ?: strings.tr("待核对", "Needs verification"), entry.edits["to_location"] ?: command.stringOrEmpty("to_location")))
                    if (entry.action == "CONSUME") {
                        val amount = (entry.edits["quantity"] ?: command.stringOrEmpty("quantity")).toBigDecimalOrNull()
                        val unit = entry.edits["unit"] ?: command.stringOrEmpty("unit")
                        Text(strings.get(R.string.ui_consume, amount ?: strings.tr("待填写", "Required"), strings.unit(unit, amount?.toPlainString())))
                        if (target != null && amount != null && unit == target.unit) Text(strings.get(R.string.ui_expected_remaining___subject_to_the_final, java.math.BigDecimal.valueOf(target.quantity).subtract(amount).toPlainString(), strings.unit(unit)))
                        else Text(strings.get(R.string.ui_remaining_stock_must_be_calculated_in))
                    }
                }
                if (entry.action in setOf("OPEN", "DISCARD")) {
                    listOf(strings.tr("操作前", "Before") to before, strings.tr("确认后", "After confirmation") to after).forEach { (label, facts) ->
                        if (facts != null) {
                            val opened = facts.stringOrEmpty("opened_at").ifBlank { strings.tr("未登记", "Not recorded") }
                            Text("$label · " + strings.tr("开封日期 $opened", "Opened on $opened") + " · " +
                                strings.stockLifecycle(facts.stringOrEmpty("status")), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (entry.state == AssistantStatus.PENDING && !assistant.hasConfirmation(entry)) {
                    entry.editableFields.forEach { field ->
                        val value = entry.edits[field] ?: command.stringOrEmpty(field).let { if (field == "unit") strings.unit(it, "1") else it }
                        val modifier = Modifier.fillMaxWidth().testTag("ai-edit-$field-$id")
                        val change: (String) -> Unit = { assistant.edit(id, field, it) }
                        if (field == "label_expiry") {
                            ExpiryDateField(value, change, modifier, enabled = !disabled)
                        } else {
                            OutlinedTextField(value, change, label = {
                                Text(if (field == "opened_at" && strings.english) "Opened on (YYYY-MM-DD, today or yesterday)" else strings.label(fieldLabels[field] ?: field))
                            }, enabled = !disabled, modifier = modifier)
                        }
                    }
                    Row {
                        Button(onClick = confirm, enabled = !disabled && (!inlineConfirm || entry.checkedPreview.isNotBlank()) && JSONObject(assistant.capabilities).optJSONObject("actions")?.optBoolean(entry.action) == true,
                            modifier = Modifier.testTag("ai-confirm-$id")) { Text(if (inlineConfirm) strings.tr("确认此项", "Confirm this item") else strings.get(R.string.ui_review_and_confirm)) }
                        TextButton(onClick = { assistant.launch { cancel(id) } }, enabled = !disabled, modifier = Modifier.testTag("ai-cancel-$id")) { Text(strings.get(R.string.ui_cancel_draft)) }
                    }
                    if (inlineConfirm && entry.checkedPreview.isBlank()) TextButton(onClick = { assistant.launch { validateDraft(id) } }, enabled = !disabled) {
                        Text(strings.tr("重新核对完整预览", "Check the full preview"))
                    }
                } else if (entry.state == AssistantStatus.UNSUPPORTED && entry.commitBody.isBlank()) {
                    Text(strings.get(R.string.ui_draft_quantity____location, command.stringOrEmpty("quantity"), strings.unit(command.stringOrEmpty("unit"), command.stringOrEmpty("quantity")), command.stringOrEmpty("location").ifBlank { command.stringOrEmpty("to_location") }))
                    Text(strings.get(R.string.ui_automatic_execution_is_not_supported_here))
                    if (entry.automaticPlan) TextButton(onClick = { assistant.launch { revalidatePlanning(id) } }, enabled = !disabled && !assistant.hasConfirmation(entry),
                        modifier = Modifier.testTag("ai-revalidate-$id")) { Text(strings.tr("重新核对建议依据", "Recheck suggestion basis")) }
                    TextButton(onClick = { assistant.launch { cancel(id) } }, enabled = !disabled && !assistant.hasConfirmation(entry)) { Text(strings.get(R.string.ui_cancel_draft)) }
                }
            }
            if (entry.receipt.isNotBlank()) {
                val receipt = JSONObject(entry.receipt)
                Text(strings.get(R.string.ui_server_confirmed, strings.label(actionLabel(receipt.getString("action")))), fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("ai-receipt-$id"))
                val result = receipt.getJSONObject("result")
                val resource = result.optJSONObject("inventory_item") ?: result.optJSONObject("shopping_item")
                resource?.let { Text("${it.stringOrEmpty("name")} · ${it.stringOrEmpty("quantity")} ${strings.unit(it.stringOrEmpty("unit"), it.stringOrEmpty("quantity"))} ${it.stringOrEmpty("storage_location")}") }
            }
            if (!historical && entry.state == AssistantStatus.CONFLICT) Text(strings.get(R.string.ui_inventory_or_draft_versions_changed__refresh))
            if (!historical && assistant.hasConfirmation(entry) && entry.commitBody.isBlank()) {
                Text(strings.tr("这份草稿已有原确认，请先查询，不能再提交一次。", "This draft already has a confirmation. Check its result before another submission."))
                TextButton(onClick = { assistant.launch { recover(id) } }, enabled = !disabled) { Text(strings.tr("查询原确认结果", "Check original confirmation")) }
            }
            if (!historical && !processingInFlight && (entry.state in listOf(AssistantStatus.UNKNOWN, AssistantStatus.PROCESSING, AssistantStatus.FAILED, AssistantStatus.CONFLICT, AssistantStatus.EXPIRED) || entry.refreshNeeded)) {
                TextButton(onClick = { assistant.launch { if (entry.taskId.isBlank() && entry.conversationBody.isBlank()) retryMessage(id) else recover(id) } }, enabled = !disabled, modifier = Modifier.testTag("ai-recover-$id")) { Text(if (entry.refreshNeeded) strings.get(R.string.ui_refresh_inventory) else strings.get(R.string.ui_check_and_recover)) }
                if (entry.state == AssistantStatus.UNKNOWN && entry.commitBody.isNotBlank()) TextButton(onClick = { assistant.launch { retryCommit(id) } }, enabled = !disabled) { Text(strings.get(R.string.ui_recover_the_original_confirmation)) }
                if (entry.state == AssistantStatus.UNKNOWN && entry.clarificationBody.isNotBlank()) TextButton(onClick = { assistant.launch { retryClarification(id) } }, enabled = !disabled) { Text(strings.get(R.string.ui_recover_clarification)) }
                if (entry.state == AssistantStatus.UNKNOWN && entry.cancelBody.isNotBlank()) TextButton(onClick = { assistant.launch { cancel(id) } }, enabled = !disabled) { Text(strings.get(R.string.ui_recover_cancellation)) }
            }
        }
    }
    factsTarget?.let { target ->
        Dialog(onDismissRequest = { factsTarget = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth(.94f).fillMaxHeight(.92f), shape = MaterialTheme.shapes.extraLarge) {
                Column {
                    TextButton(onClick = { factsTarget = null }) { Text(strings.tr("关闭资料中心", "Close facts center")) }
                    val selected = cloud.items.firstOrNull { it.id == target }
                    if (selected == null) {
                        Text(strings.tr("选择要核对的真实批次", "Select the actual batch to review"), Modifier.padding(18.dp))
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp)) {
                            stockSelectionOptions(cloud.items, strings).forEach { (itemId, label) ->
                                OutlinedButton(onClick = { factsTarget = itemId }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                            }
                        }
                    } else PlanningFactsPanel(cloud, selected, factsSection)
                }
            }
        }
    }
    eventTarget?.let { target ->
        Dialog(onDismissRequest = { eventTarget = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth(.94f).fillMaxHeight(.92f), shape = MaterialTheme.shapes.extraLarge) {
                Column {
                    TextButton(onClick = { eventTarget = null }) { Text(strings.tr("关闭消费流水", "Close ledger")) }
                    ConsumptionEventsPanel(cloud, target)
                }
            }
        }
    }
    purchaseTarget?.let { target ->
        Dialog(onDismissRequest = { purchaseTarget = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth(.94f).fillMaxHeight(.92f), shape = MaterialTheme.shapes.extraLarge) {
                Column {
                    TextButton(onClick = { purchaseTarget = null }) { Text(strings.tr("关闭采购建议", "Close purchase suggestions")) }
                    Box(Modifier.weight(1f)) { V15PurchasePanel(cloud, target) }
                }
            }
        }
    }
}
