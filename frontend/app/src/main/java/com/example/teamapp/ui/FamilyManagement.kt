package com.example.teamapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.CloudMember
import com.example.teamapp.data.CloudStore
import com.example.teamapp.ui.i18n.UiStrings
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun UiStrings.householdRole(role: String) = when (role) {
    "owner" -> tr("所有者", "Owner")
    "admin" -> tr("管理员", "Admin")
    "member" -> tr("成员", "Member")
    else -> tr("身份待同步", "Role pending sync")
}

private fun UiStrings.joinedDate(value: String): String {
    val date = runCatching { LocalDate.parse(value.take(10)) }.getOrNull() ?: return "—"
    val format = if (english) DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        else DateTimeFormatter.ofPattern("yyyy年M月d日", locale)
    return date.format(format)
}

@Composable
internal fun FamilyManagement(
    cloud: CloudStore,
    members: List<CloudMember>,
    changed: () -> Unit,
    inviteMembers: @Composable () -> Unit = {}
) {
    val s = rememberUiStrings()
    val scope = rememberCoroutineScope()
    var action by rememberSaveable(cloud.scopeKey) { mutableStateOf("") }
    var target by remember { mutableStateOf<CloudMember?>(null) }
    var confirmation by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val actor = cloud.household?.role
    fun actionLabel(key: String) = when(key) {
        "remove" -> s.tr("移除成员", "Remove member"); "admin" -> s.tr("设为管理员", "Make admin")
        "member" -> s.tr("取消管理员", "Remove admin role"); "transfer" -> s.tr("转让家庭", "Transfer ownership")
        "dissolve" -> s.tr("解散家庭", "Dissolve household"); else -> s.tr("退出家庭", "Leave household")
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (members.isEmpty()) Text(s.tr("在页面顶部下拉，可刷新成员列表。", "Pull down at the top to refresh the member list."))
        members.forEach { member ->
            HouseholdMemberCard(member) {
                if (member.userId != cloud.account?.userId && member.role != "owner") {
                    if (actor == "owner") {
                        TextButton(onClick = { target = member; action = if (member.role == "admin") "member" else "admin" }, enabled = !working && !cloud.busy) { Text(actionLabel(if (member.role == "admin") "member" else "admin")) }
                        TextButton(onClick = { target = member; action = "transfer" }, enabled = !working && !cloud.busy) { Text(actionLabel("transfer")) }
                    }
                    if (actor == "owner" || actor == "admin" && member.role == "member") TextButton(onClick = { target = member; action = "remove" }, enabled = !working && !cloud.busy) { Text(actionLabel("remove"), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        inviteMembers()
        if (actor == "owner") {
            val colors = MaterialTheme.colorScheme
            OutlinedButton(
                onClick = {
                    action = "dissolve"
                    target = null
                    confirmation = ""
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !working && !cloud.busy,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, colors.error.copy(alpha = if (!working && !cloud.busy) 0.35f else 0.12f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
            ) { Text(actionLabel("dissolve")) }
        } else if (actor in listOf("admin", "member")) TextButton(onClick = { action = "leave"; target = null }, enabled = !working && !cloud.busy) { Text(actionLabel("leave"), color = MaterialTheme.colorScheme.error) }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
    if (action.isNotBlank()) AlertDialog(onDismissRequest = { if (!working) action = "" },
        title = { Text(actionLabel(action)) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(target?.name ?: cloud.household?.name.orEmpty())
                Text(when(action) {
                    "dissolve" -> s.tr("将删除当前家庭及其共享库存、采购、任务和事件记录。输入完整家庭名以确认。", "This deletes this household and its shared inventory, shopping, tasks and events. Enter the full household name to confirm.")
                    "transfer" -> s.tr("确认后你将成为普通成员，管理权限交给选中的现有成员。", "You will become a regular member and transfer ownership to the selected existing member.")
                    "leave", "remove" -> s.tr("确认后将失去此家庭的访问权限；家庭共享记录保留。", "Access to this household will be removed; shared records remain.")
                    else -> s.tr("权限最终由服务器核验，其他成员资料不会更改。", "The server verifies permissions; other members' facts remain unchanged.")
                })
                if (action == "dissolve") Field(s.tr("完整家庭名", "Full household name"), confirmation, { confirmation = it })
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }, dismissButton = { TextButton(onClick = { action = "" }, enabled = !working) { Text(s.tr("取消", "Cancel")) } },
        confirmButton = { TextButton(onClick = {
            val selectedAction = action; val memberId = target?.userId.orEmpty()
            working = true
            scope.launch {
                runCatching { cloud.manageFamily(selectedAction, memberId, confirmation) }
                    .onSuccess { action = ""; error = ""; changed() }
                    .onFailure { failure -> error = if (s.english) "Could not change the household. Refresh permissions and review again." else failure.message.orEmpty(); action = ""; runCatching { cloud.refresh() }; changed() }
                working = false
            }
        }, enabled = !working && !cloud.expired && (action != "dissolve" || confirmation == cloud.household?.name), modifier = Modifier.testTag("family-confirm-management")) { Text(s.tr("确认操作", "Confirm action")) } })
}

@Composable
private fun HouseholdMemberCard(member: CloudMember, actions: @Composable ColumnScope.() -> Unit) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val (badgeColor, badgeText) = when (member.role) {
        "owner" -> colors.primaryContainer to colors.onPrimaryContainer
        "admin" -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.outlineVariant to colors.onSurface
    }
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().testTag("household-member-${member.userId}"),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, colors.outlineVariant),
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceContainerLowest),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(shape = CircleShape, color = badgeColor, contentColor = badgeText) {
                    Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(38.dp).padding(9.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(member.name, Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Surface(Modifier.widthIn(max = 108.dp), shape = CircleShape, color = badgeColor, contentColor = badgeText) {
                            Text(strings.householdRole(member.role), Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(strings.tr("加入时间：", "Joined: ") + strings.joinedDate(member.joinedAt),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            actions()
        }
    }
}
