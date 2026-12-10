package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.UiStrings
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit

internal const val HomeReminderPreviewLimit = 3

@Composable
internal fun V15ReminderSummary(reminders: List<V15Reminder>, open: () -> Unit) {
    val s = rememberUiStrings()
    val type = MaterialTheme.typography
    HomeSection(
        HomeBackdrop.Reminders,
        Modifier.testTag("home-reminders"),
        padding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 25.dp)
    ) {
        HomeSectionHeader(s.tr("今日提醒", "Today's reminders")) {
            TextButton(onClick = open, modifier = Modifier.testTag("v15-open-reminders"),
                colors = ButtonDefaults.textButtonColors(contentColor = homeActionInk)) {
                Text(s.get(R.string.ui_view_all))
            }
        }
        if (reminders.isEmpty()) {
            Text(s.tr("暂无提醒", "No notifications yet"), style = type.bodyMedium, color = homeMutedInk)
        }
        reminders.take(HomeReminderPreviewLimit).forEachIndexed { index, reminder ->
            if (index > 0) HorizontalDivider(color = HomeBackdrop.Reminders.borderColor())
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.reminderTitle(reminder), style = type.titleSmall)
                Text(reminderReason(reminder.reason), style = type.bodySmall, color = homeMutedInk)
            }
        }
    }
}

@Composable
internal fun V15ReminderCenter(
    cloud: CloudStore, openBatch: (StockItem) -> Unit, openPreferences: () -> Unit, changed: () -> Unit
) {
    val s = rememberUiStrings()
    val householdScope = cloud.scopeKey
    val work = rememberCoroutineScope()
    var rows by remember(householdScope) { mutableStateOf<List<V15Reminder>>(emptyList()) }
    var cursor by remember(householdScope) { mutableStateOf("") }
    var message by remember(householdScope) { mutableStateOf("") }
    var busy by remember(householdScope) { mutableStateOf(false) }
    var pending by rememberSaveable(householdScope) { mutableStateOf("") }

    suspend fun load(append: Boolean) {
        val pageCursor = if (append) cursor else ""
        val page = cloud.v15.reminders(householdScope, pageCursor)
        check(page.nextCursor.isBlank() || page.nextCursor != pageCursor) { "Notification cursor did not advance" }
        rows = (if (append) rows + page.items else page.items).distinctBy { it.id }
        cursor = page.nextCursor
    }
    suspend fun run(operation: suspend () -> Unit) {
        try { operation() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            message = when ((failure as? CloudFailure)?.status) {
                409 -> s.tr("提醒状态已变化，请刷新核对。", "This reminder changed. Refresh to check its status.")
                404 -> s.tr("提醒已不存在或无法访问。", "This reminder is no longer available.")
                else -> s.tr("提醒服务暂不可用，请联网后重试。", "Reminders are unavailable. Try again when connected.")
            }
        } finally { busy = false }
    }
    fun startOperation(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        work.launch { run(operation) }
    }
    suspend fun sendPending() {
        val request = JSONObject(pending)
        val id = request.getString("id")
        val updated = try { cloud.v15.changeReminder(householdScope, id, request.getJSONObject("body")) }
        catch (failure: CloudFailure) {
            if (failure.status in setOf(401, 403, 404, 409, 422)) pending = ""
            throw failure
        }
        pending = ""
        rows = rows.map { if (it.id == updated.id) updated else it }
        changed()
        load(append = false)
    }
    fun setStatus(row: V15Reminder, action: String) {
        if (busy || pending.isNotBlank()) return
        val until = if (action == "snooze") Instant.now().plus(1, ChronoUnit.HOURS) else null
        pending = JSONObject().put("id", row.id).put("body", reminderChange(action, until)).toString()
        startOperation { sendPending() }
    }
    LaunchedEffect(householdScope) {
        busy = true
        run { load(append = false) }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("v15-reminder-center"),
        contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = openPreferences) { Text(s.tr("提醒设置", "Reminder preferences")) }
                TextButton(enabled = !busy, onClick = { startOperation { load(append = false); changed() } }) {
                    Text(s.tr("刷新", "Refresh"))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
            if (pending.isNotBlank()) TextButton(enabled = !busy, onClick = { startOperation { sendPending() } }) {
                Text(s.tr("核实并重试原操作", "Retry the original update"))
            }
        }
        if (!busy && rows.isEmpty() && message.isBlank()) item { Text(s.tr("没有可显示的通知", "No notifications to show")) }
        items(rows, key = { it.id }) { row ->
            val isDigest = row.kind == "daily_digest"
            val allowed = !busy && pending.isBlank() && row.status !in setOf("dismissed", "resolved")
            AlignmentCard(s.reminderTitle(row)) {
                Text(reminderReason(row.reason))
                Text("${reminderStatus(row.status)} · ${row.createdAt}", style = MaterialTheme.typography.labelMedium)
                if (row.batchId.isNotBlank()) {
                    val batch = cloud.items.firstOrNull { it.id == row.batchId }
                    if (batch != null) TextButton(onClick = { openBatch(batch) }) {
                        Text(s.tr("查看库存记录", "View stock record"))
                    } else Text(s.tr("该库存记录暂不可查看，请刷新库存。", "This stock record is unavailable. Refresh inventory to check."),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (allowed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (row.status == "unread") TextButton(onClick = { setStatus(row, "read") }) { Text(s.tr("标为已读", "Mark read")) }
                        if (!isDigest && row.status != "snoozed") TextButton(onClick = { setStatus(row, "snooze") }) {
                            Text(s.tr("延后 1 小时", "Snooze 1 hour"))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { setStatus(row, "resolve") }) { Text(s.tr("已处理", "Resolve")) }
                        TextButton(onClick = { setStatus(row, "dismiss") }) { Text(s.tr("忽略", "Dismiss")) }
                    }
                }
            }
        }
        if (cursor.isNotBlank()) item(key = "notifications-next-page") {
            LaunchedEffect(cursor, busy, message) {
                if (!busy && message.isBlank()) startOperation { load(append = true) }
            }
            if (message.isBlank()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                TextButton(enabled = !busy, onClick = { startOperation { load(append = true) } }) {
                    Text(s.tr("重试加载更多通知", "Retry loading more notifications"))
                }
            }
        }
    }
}

private fun UiStrings.reminderTitle(reminder: V15Reminder): String =
    if (reminder.kind == "daily_digest") tr("今日摘要", "Daily summary") else reminder.name

@Composable
private fun reminderReason(code: String): String {
    val s = rememberUiStrings()
    return when (code) {
        "DATE_EXPIRED" -> s.tr("已过登记的有效日期", "Past the recorded expiry date")
        "DATE_NEAR_EXPIRY" -> s.tr("即将到达登记有效日期", "Approaching the recorded expiry date")
        "STOCK_BELOW_MINIMUM" -> s.tr("低于登记的库存下限", "Below the recorded stock minimum")
        "FOOD_EXPIRY_MISSING" -> s.tr("食品有效日期待补充", "Food expiry date is missing")
        "STORAGE_LOCATION_MISSING" -> s.tr("存放位置待补充", "Storage location is missing")
        "DAILY_SUMMARY" -> s.tr("今日库存关注事项", "Today's inventory concerns")
        else -> s.tr("需要核对登记信息", "Review the recorded facts")
    }
}

@Composable
private fun reminderStatus(status: String): String {
    val s = rememberUiStrings()
    return when (status) {
        "unread" -> s.tr("未读", "Unread")
        "read" -> s.tr("已读", "Read")
        "snoozed" -> s.tr("已延后", "Snoozed")
        "dismissed" -> s.tr("已忽略", "Dismissed")
        "resolved" -> s.tr("已处理", "Resolved")
        else -> s.tr("状态待确认", "Unverified status")
    }
}

@Composable
internal fun V15ReminderPreferencesPanel(cloud: CloudStore, changed: () -> Unit) {
    val s = rememberUiStrings()
    val householdScope = cloud.scopeKey
    val work = rememberCoroutineScope()
    var attempt by remember(householdScope) { mutableIntStateOf(0) }
    var settings by remember(householdScope) { mutableStateOf<V15ReminderPreferences?>(null) }
    var days by remember(householdScope) { mutableStateOf("") }
    var cap by remember(householdScope) { mutableStateOf("") }
    var message by remember(householdScope) { mutableStateOf("") }
    var busy by remember(householdScope) { mutableStateOf(true) }
    var needsReload by remember(householdScope) { mutableStateOf(false) }

    LaunchedEffect(householdScope, attempt) {
        busy = true
        message = ""
        try {
            val latest = cloud.v15.reminderPreferences(householdScope)
            settings = latest
            days = latest.expiryDays.toString()
            cap = latest.dailyLimit.toString()
            needsReload = false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { message = s.tr("暂时无法读取偏好。", "Preferences are currently unavailable.") }
        finally { busy = false }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
    val current = settings
    if (current != null) {
        ReminderToggle(s.tr("家庭云端提醒", "Cloud household reminders"), current.enabled, !busy) {
            settings = current.copy(enabled = it)
        }
        ReminderToggle(s.tr("有效日期提醒", "Expiry reminders"), current.expiry, !busy) { settings = current.copy(expiry = it) }
        ReminderToggle(s.tr("低库存提醒", "Low-stock reminders"), current.lowStock, !busy) { settings = current.copy(lowStock = it) }
        ReminderToggle(s.tr("补充资料提醒", "Missing-information reminders"), current.missingInformation, !busy) {
            settings = current.copy(missingInformation = it)
        }
        Text(s.tr("免打扰按家庭时区生效。", "Quiet hours follow the household time zone."))
        OutlinedTextField(current.quietStart, { settings = current.copy(quietStart = it) },
            enabled = !busy, label = { Text(s.tr("开始时间 HH:MM", "Start HH:MM")) }, singleLine = true)
        OutlinedTextField(current.quietEnd, { settings = current.copy(quietEnd = it) },
            enabled = !busy, label = { Text(s.tr("结束时间 HH:MM", "End HH:MM")) }, singleLine = true)
        OutlinedTextField(days, { days = it }, enabled = !busy, label = { Text(s.tr("提前提醒天数（1–90）", "Days before expiry (1–90)")) }, singleLine = true)
        OutlinedTextField(cap, { cap = it }, enabled = !busy, label = { Text(s.tr("每日单项上限（0–20）", "Individual reminders per day (0–20)")) }, singleLine = true)
        val validTime = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
        val dayCount = days.toIntOrNull()
        val dailyCount = cap.toIntOrNull()
        val valid = dayCount != null && dayCount in 1..90 && dailyCount != null && dailyCount in 0..20 &&
            validTime.matches(current.quietStart) && validTime.matches(current.quietEnd)
        Button(enabled = !busy && valid && !needsReload, onClick = {
            busy = true
            message = ""
            work.launch {
                try {
                    settings = cloud.v15.saveReminderPreferences(householdScope,
                        current.copy(expiryDays = requireNotNull(dayCount), dailyLimit = requireNotNull(dailyCount)))
                    message = s.tr("提醒设置已保存。", "Reminder preferences saved.")
                    changed()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    needsReload = (failure as? CloudFailure)?.status == 409
                    message = if (needsReload) s.tr("偏好已更新，请重新读取。", "Preferences changed. Reload the latest settings.")
                        else s.tr("保存暂未确认，请重试。", "Saving could not be verified. Try again.")
                } finally { busy = false }
            }
        }) { Text(s.tr("保存提醒设置", "Save reminder preferences")) }
    }
    if (current == null || needsReload) TextButton(enabled = !busy, onClick = { attempt++ }) {
        Text(s.tr("重新读取偏好", "Reload preferences"))
    }
}

@Composable
private fun ReminderToggle(label: String, checked: Boolean, enabled: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = update, enabled = enabled)
    }
}
