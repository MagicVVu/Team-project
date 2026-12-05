package com.example.teamapp.data

object ChatMessages {
    fun inventoryState(value: String, locale: String = "zh-CN"): String = when (value) {
        "ACTIVE" -> if (locale == "en") "In stock" else "在库"
        "FINISHED" -> if (locale == "en") "Used up" else "已用完"
        "DISCARDED" -> if (locale == "en") "Discarded" else "已丢弃"
        "REVERSED" -> if (locale == "en") "Reversed" else "已撤销"
        else -> if (locale == "en") "Status needs checking" else "状态待核对"
    }

    fun notice(text: String, locale: String = "zh-CN"): String =
        if (Regex("[A-Z][A-Z0-9_]{2,}(?::[^\\s]*)?").matches(text.trim()))
            reason(text.substringBefore(":"), if (locale == "en") "Please review the current information and try again." else "请核对当前信息后继续。", locale)
        else text
    private const val UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    private const val BATCH_LABEL = "(?:批次(?:编号|ID)?|batch(?:[ _-]+id)?)"
    private val batchAside = Regex("""[（(]\s*$BATCH_LABEL\s*[:：#]?\s*(?:$UUID|[0-9a-f]{8})\s*[)）]""", RegexOption.IGNORE_CASE)
    private val batchReference = Regex("""$BATCH_LABEL\s*[:：#]?\s*(?:$UUID|[0-9a-f]{8})(?![0-9a-f-])""", RegexOption.IGNORE_CASE)
    private val uuid = Regex(UUID, RegexOption.IGNORE_CASE)
    private val metadata = Regex("""^(?:[-*]\s*)?["`]*(?:(?:batch|inventory_item|item|product|task|draft|request|operation|trace|user|household)_id|(?:expected_|original_|task_|draft_|batch_)?version|(?:task_|draft_)?revision)["`]*\s*[:=：]""", RegexOption.IGNORE_CASE)

    private val repeatedSpaces = Regex(" {2,}")

    internal fun displayText(text: String): String = text.lineSequence()
        .filterNot { line ->
            val label = line.trim().trim('*', '#', '[', ']', '【', '】', '`').trim()
            label == "已回答" || label.equals("Answered", ignoreCase = true) || metadata.containsMatchIn(line.trim())
        }
        .map { line ->
            val cleaned = uuid.replace(batchReference.replace(batchAside.replace(line, ""), ""), "")
            (if (cleaned != line) repeatedSpaces.replace(cleaned, " ") else cleaned).trimEnd()
        }
        .joinToString("\n")
        .trim()

    fun reason(code: String, fallback: String = "请核对当前任务后继续", locale: String = "zh-CN"): String = if (locale == "en") english(code, fallback) else when (code) {
        "WORK_PLAN_REVISION_CONFLICT" -> "任务进度已变化，已保留你的输入。请核对最新进度后继续。"
        "WORK_STEP_REQUIRES_REVIEW", "WORK_PLAN_ACTIVE_TASK_CONFLICT", "WORK_STEP_NOT_CURRENT" -> "先核对当前项的预览或补充信息，再继续后续事项。"
        "WORK_PLAN_OUTCOME_UNRESOLVED" -> "上次办理结果还待核实，请先恢复原进度；不会重复提交。"
        "WORK_PLAN_STOPPED" -> "这组任务已停止。可以重新告诉我接下来想做什么。"
        "WORK_PLANS_UNAVAILABLE", "WORK_PLAN_NOT_FOUND" -> "暂时无法读取这组任务，请核对当前账号和家庭。"
        "APP_KEY_INVALID" -> "团队 API 访问密钥无效，请同步最新 App，或联系服务器维护者。"
        "APP_KEY_NOT_CONFIGURED" -> "服务器尚未配置团队 API 访问密钥，请联系服务器维护者。"
        "STOCK_COUNT_MISMATCH" -> "盘点数量与当前库存不同，请先盘点修正、刷新，再由你重新确认盘点。"
        "PLANNING_FACTS_VERSION_CONFLICT" -> "资料已被更新，输入仍保留。请读取最新版本并复核，不会自动覆盖。"
        "COVERAGE_DAY_OUT_OF_RANGE" -> "只能核对家庭时区中已经结束的日期，今天与未来不能提交。"
        "COVERAGE_LIMIT_EXCEEDED" -> "每次最多核对 366 天，累计最多 3660 天。"
        "LABEL_DATE_REQUIRED" -> "请先填写包装标签日期，再核实标签适用条件。"
        "OPENED_STATE_CONFLICT" -> "该批次已有开封日期，不能否认已开封。"
        "HOUSEHOLD_TIMEZONE_MISMATCH" -> "家庭时区已变化，请刷新并重新核对日期。"
        "OPERATION_ID_CONFLICT" -> "原操作 ID 对应不同内容，请保留原请求并核实，勿重复新建。"
        "CHAT_GREETING" -> "你好，可以继续补充当前任务，或问我能做什么。"
        "CHAT_HELP" -> "可以查库存和位置，整理库存或采购草稿。补充当前缺少的信息后，我会继续；需要实际操作时仍请你确认。"
        "CHAT_THANKS" -> "不客气。"
        "AMBIGUOUS_SUPPLEMENT" -> "暂时无法确定要补充哪个字段，请按下面的提示填写。"
        "INVALID_CANDIDATE", "CANDIDATES_CHANGED" -> "候选批次不存在或已经变化，请核对最新列表后重新选择。"
        "REFERENCE_REQUIRED" -> "请先选择一个批次，或写明物品名称。"
        "SUMMARY_OBJECT_SELECTION_REQUIRED" -> "刚才是库存汇总，还没有选中具体物品。告诉我要看什么，或从库存中选择一个。"
        "REFERENCE_EXPIRED", "REFERENCE_SOURCE_CHANGED", "REFERENCE_TERMINAL" -> "上次选择已失效，请重新查询或选择批次。"
        "INVALID_DATE", "OPEN_DATE_IN_FUTURE" -> "请填写有效日期；开封日期不能晚于家庭当地的今天。"
        "TASK_REVISION_CONFLICT", "TASK_SNAPSHOT_CHANGED", "TASK_SELECTOR_REQUIRED", "CLARIFICATION_CONFLICT", "INVENTORY_VERSION_CONFLICT" -> "任务或库存已变化，请先恢复并核对最新信息。"
        "REPLY_ADAPTER_UNAVAILABLE", "TRUSTED_REFERENCE_ADAPTER_UNAVAILABLE" -> "当前服务尚未启用这种连续对话，请使用候选按钮或补充表单。"
        "PLANNING_CONTEXT_UNAVAILABLE" -> "统计和预测所需资料尚未接通，暂时无法提供可靠结果；仍可查询库存。"
        "AI_OUTCOME_UNKNOWN" -> "这条消息的理解结果待核实，不会自动重新调用模型。请先恢复原任务。"
        "REQUEST_ID_CONFLICT" -> "这条请求与原请求不一致，已停止重试，请保留记录并核对。"
        "PROTECTED_OR_UNKNOWN_FIELD" -> "这项内容不允许直接修改，请核对草稿；切换动作、物品或模式需要新任务。"
        "ACTION_NOT_EXECUTABLE", "PLANNING_REVALIDATION_UNAVAILABLE" -> "当前服务尚不支持执行这项操作，草稿尚未写入。"
        "DRAFT_ALREADY_COMMITTED" -> "这份草稿已有执行结果，请恢复原回执，不要再次操作。"
        "DRAFT_ALREADY_DECIDED" -> "这份草稿已执行或取消，不能继续修改，请恢复记录或开始新任务。"
        "DRAFT_EDIT_REQUIRES_FORM" -> "请在当前待确认草稿中修改；已执行的记录不能直接改写。"
        "DRAFT_CANCEL_REQUIRES_CONFIRMATION" -> "请核对这份草稿的执行状态，并使用取消草稿按钮；取消草稿不会撤销已执行操作。"
        "CONVERSATION_SESSION_EXPIRED", "CONVERSATION_BINDING_CHANGED", "CONVERSATION_SUPERSEDED" -> "登录、家庭或活动任务已变化，请重新选择当前任务。"
        else -> fallback
    }
    private fun english(code: String, fallback: String): String = when {
        code == "CHAT_THANKS" -> "You're welcome."
        code == "SUMMARY_OBJECT_SELECTION_REQUIRED" -> "The summary did not select an individual item. Tell me its name or choose one from inventory."
        code == "WORK_PLAN_OUTCOME_UNRESOLVED" -> "Recover the previous progress first. No duplicate operation will be submitted."
        code in setOf("WORK_STEP_REQUIRES_REVIEW", "WORK_PLAN_ACTIVE_TASK_CONFLICT", "WORK_STEP_NOT_CURRENT") -> "Review or complete the current item before continuing."
        code == "WORK_PLAN_STOPPED" -> "This group is stopped. Tell me what you would like to do next."
        code in setOf("WORK_PLANS_UNAVAILABLE", "WORK_PLAN_NOT_FOUND") -> "This group is unavailable. Check the current account and household."
        code in setOf("REFERENCE_REQUIRED", "INVALID_CANDIDATE", "CANDIDATES_CHANGED") -> "Choose an item from the current candidate list."
        code.contains("CONFLICT") || code.contains("CHANGED") -> "The task or inventory changed. Refresh and review the latest information."
        code.contains("EXPIRED") -> "The task or reference expired. Select the current item again."
        code in setOf("AI_OUTCOME_UNKNOWN", "OPERATION_ID_CONFLICT") -> "Recover the original request and verify its outcome. Do not submit another operation."
        code == "DRAFT_ALREADY_COMMITTED" -> "This draft already has an execution result. Recover its receipt instead of confirming again."
        code == "SINGLE_OBJECT_CONSUMPTION_REQUIRED" -> "Only a whole physical item can be consumed or discarded. Fractions are not supported."
        code in setOf("INVALID_DATE", "OPEN_DATE_IN_FUTURE") -> "Provide a valid date. The opening date cannot be in the household's future."
        code == "INVALID_UNIT" -> "Choose a supported unit and review the item specification."
        else -> AssistantLanguage.system(fallback, true)
    }
}
