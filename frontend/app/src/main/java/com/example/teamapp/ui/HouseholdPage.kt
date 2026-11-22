package com.example.teamapp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.CloudMember
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.ui.theme.LocalLightDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable
internal fun HouseholdPage(
    store: InventoryStore,
    snackbar: SnackbarHostState,
    notify: (String) -> Unit,
    onOpenAuth: () -> Unit,
    onBack: () -> Unit
) = HouseholdScreen(store, snackbar, notify, onOpenAuth, onBack)

@Composable
internal fun CloudFamilySetup(store: InventoryStore, onLogin: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    HouseholdScreen(store, snackbar, { scope.launch { snackbar.showSnackbar(it) } }, onLogin, onBack = null)
}

@Composable
private fun HouseholdScreen(
    store: InventoryStore,
    snackbar: SnackbarHostState,
    notify: (String) -> Unit,
    onOpenAuth: () -> Unit,
    onBack: (() -> Unit)?
) {
    val strings = rememberUiStrings()
    val cloud = store.cloud
    val scope = rememberCoroutineScope()
    val scopeKey = cloud.scopeKey
    val householdId = cloud.household?.id
    var members by remember(scopeKey) { mutableStateOf(emptyList<CloudMember>()) }
    val memberReads = remember(scopeKey) { Mutex() }
    suspend fun syncMembers(refreshHousehold: Boolean): Boolean {
        try {
            memberReads.withLock {
                if (cloud.scopeKey != scopeKey || !cloud.signedIn || cloud.expired) return false
                if (refreshHousehold) cloud.refresh()
                // A newly selected household loads its own members in the effect below.
                if (householdId != null && cloud.scopeKey == scopeKey && cloud.household?.id == householdId) {
                    members = cloud.members()
                }
            }
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            notify(failure.message ?: strings.tr("家庭成员同步失败，请下拉重试。", "Could not sync members. Pull down to try again."))
            return false
        }
    }
    LaunchedEffect(scopeKey, householdId) {
        if (householdId != null) syncMembers(refreshHousehold = false)
    }
    val light = LocalLightDesign.current
    val headerInk = if (light) DesignInk else DarkInk
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        snackbarHost = { InventoryFeedbackHost(snackbar) }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .background(if (light) DesignHeaderColor else DarkHeaderColor)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, strings.tr("返回", "Back"), tint = headerInk)
                    }
                }
                Text(
                    strings.get(R.string.ui_my_household), modifier = Modifier.weight(1f)
                        .padding(start = if (onBack == null) 12.dp else 0.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = headerInk
                )
                if (onBack == null) TextButton(
                    onClick = { scope.launch { cloud.logout(); onOpenAuth() } }, enabled = !cloud.busy
                ) { Text(strings.get(R.string.ui_log_out_2), color = headerInk) }
            }
            HouseholdPullRefresh(
                enabled = cloud.signedIn && !cloud.expired,
                busy = cloud.busy,
                onRefresh = { syncMembers(refreshHousehold = true) },
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CloudStatus(store, onOpenAuth)
                    val hasHousehold = if (cloud.signedIn) !cloud.account?.householdId.isNullOrBlank() else store.hasLocalHousehold
                    if (!hasHousehold) {
                        HouseholdSetupEntry(store, scope, notify, onOpenAuth)
                    } else if (cloud.signedIn && cloud.household == null) {
                        Text(strings.tr("家庭信息待同步", "Household details pending sync"))
                        OutlinedButton(enabled = !cloud.busy && !cloud.expired, onClick = {
                            scope.launch { syncMembers(refreshHousehold = true) }
                        }) { Text(strings.tr("刷新家庭信息", "Refresh household details")) }
                    } else {
                        if (cloud.signedIn) {
                            CloudFamilyPanel(cloud, members, onMembersChanged = {
                                scope.launch {
                                    if (syncMembers(refreshHousehold = true)) {
                                        notify(strings.tr("家庭成员已更新", "Household members updated"))
                                    }
                                }
                            }, notify = notify)
                        } else {
                            HouseholdIdentityCard(
                                name = store.family, role = strings.tr("本机管理员", "Local administrator"),
                                canRename = true, busy = false
                            ) { name ->
                                store.renameLocalHousehold(name)
                                notify(strings.get(R.string.ui_household_name_saved))
                            }
                            Text(strings.get(R.string.ui_household_members), fontWeight = FontWeight.Bold)
                            ModeNotice(strings.get(R.string.ui___local_administrator_invites_and_live, store.nickname))
                        }
                        HouseholdLocations(store, notify)
                    }
                }
            }
        }
    }
}

@Composable
internal fun HouseholdIdentityCard(
    name: String,
    role: String,
    canRename: Boolean,
    busy: Boolean,
    onRename: suspend (String) -> Unit
) {
    val strings = rememberUiStrings()
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable(canRename) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("household-identity"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, Modifier.testTag("household-name").semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(strings.tr("我的角色：", "My role: ") + role, style = MaterialTheme.typography.bodyMedium)
            }
            if (canRename) IconButton(
                onClick = { editing = true }, enabled = !busy,
                modifier = Modifier.size(48.dp).testTag("household-edit-name")
            ) { Icon(Icons.Filled.Edit, strings.tr("修改家庭名称", "Edit household name")) }
        }
    }
    if (editing && canRename) {
        var draft by rememberSaveable { mutableStateOf(name) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        val trimmed = draft.trim()
        val tooLong = trimmed.length > 100
        AlertDialog(
            onDismissRequest = { if (!saving) editing = false },
            title = { Text(strings.tr("修改家庭名称", "Edit household name")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(draft, { draft = it; error = "" }, modifier = Modifier.fillMaxWidth().testTag("household-name-input"),
                        label = { Text(strings.get(R.string.ui_household_name)) }, singleLine = true, enabled = !saving,
                        isError = tooLong || error.isNotBlank())
                    MotionErrorText(if (tooLong) strings.tr("家庭名称最多 100 个字符", "Use at most 100 characters.") else error)
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }, enabled = !saving,
                    modifier = Modifier.testTag("household-cancel-name")) { Text(strings.get(R.string.ui_cancel)) }
            },
            confirmButton = {
                TextButton(enabled = !busy && !saving && trimmed.length in 1..100 && trimmed != name,
                    modifier = Modifier.testTag("household-save-name"), onClick = {
                        saving = true
                        scope.launch {
                            try {
                                onRename(trimmed)
                                editing = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = failure.message ?: strings.get(R.string.ui_could_not_save)
                            } finally { saving = false }
                        }
                    }) { Text(strings.tr("保存", "Save")) }
            }
        )
    }
}

@Composable
private fun HouseholdSetupEntry(
    store: InventoryStore,
    scope: CoroutineScope,
    notify: (String) -> Unit,
    onOpenAuth: () -> Unit
) {
    val strings = rememberUiStrings()
    val cloud = store.cloud
    val title = strings.tr("创建/加入家庭", "Create or join a household")
    var open by rememberSaveable(cloud.scopeKey) { mutableStateOf(false) }
    Button(onClick = { open = true }, enabled = !cloud.busy && !cloud.expired,
        modifier = Modifier.fillMaxWidth().testTag("household-setup-entry")) { Text(title) }
    if (!open) return
    var joining by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val needsLogin = joining && !cloud.signedIn
    val nameTooLong = !joining && name.trim().length > 100
    val label = if (needsLogin) strings.tr("登录后加入", "Sign in to join") else
        strings.get(if (joining) R.string.ui_join_household else R.string.ui_create_household)
    AlertDialog(
        onDismissRequest = { if (!working) open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!joining, { joining = false; error = "" }, modifier = Modifier.testTag("household-create-tab"),
                        enabled = !working, label = { Text(strings.tr("创建", "Create")) })
                    FilterChip(joining, { joining = true; error = "" }, modifier = Modifier.testTag("household-join-tab"),
                        enabled = !working, label = { Text(strings.tr("加入", "Join")) })
                }
                if (needsLogin) {
                    Text(strings.tr("登录后可通过邀请码加入共享家庭。", "Sign in to join a shared household with an invite code."))
                } else {
                    OutlinedTextField(
                        value = if (joining) code else name,
                        onValueChange = { if (joining) code = it else name = it; error = "" },
                        label = { Text(strings.get(if (joining) R.string.ui_household_invite_code else R.string.ui_household_name)) },
                        enabled = !working, singleLine = true, isError = nameTooLong || error.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("household-setup-input")
                    )
                    if (!cloud.signedIn) Text(strings.tr("家庭保存在此设备上。", "This household is stored on this device."),
                        style = MaterialTheme.typography.bodySmall)
                }
                MotionErrorText(if (nameTooLong) strings.tr("家庭名称最多 100 个字符", "Use at most 100 characters.") else error)
            }
        },
        dismissButton = {
            TextButton(onClick = { open = false }, enabled = !working) { Text(strings.get(R.string.ui_cancel)) }
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("household-setup-submit"),
                enabled = !working && !cloud.busy && !cloud.expired && !nameTooLong &&
                    (needsLogin || (if (joining) code else name).isNotBlank()),
                onClick = {
                    if (needsLogin) {
                        open = false
                        onOpenAuth()
                    } else {
                        working = true
                        scope.launch {
                            try {
                                when {
                                    joining -> cloud.joinHousehold(code.trim())
                                    cloud.signedIn -> cloud.createHousehold(name.trim())
                                    else -> store.createLocalHousehold(name.trim())
                                }
                                open = false
                                notify(strings.label(if (joining) "已加入家庭" else "家庭已创建"))
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = failure.message ?: strings.get(R.string.ui_could_not_save)
                            } finally { working = false }
                        }
                    }
                }) { Text(label) }
        }
    )
}

@Composable
private fun HouseholdLocations(store: InventoryStore, notify: (String) -> Unit) {
    val strings = rememberUiStrings()
    var location by rememberSaveable { mutableStateOf("") }
    val initialLocations = remember { store.locations.toSet() }
    Text(strings.get(R.string.ui_storage_location), fontWeight = FontWeight.Bold)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        store.locations.forEach { place ->
            key(place) {
                val visible = remember {
                    MutableTransitionState(place in initialLocations).apply { targetState = true }
                }
                AnimatedVisibility(
                    visibleState = visible,
                    enter = fadeIn(tween(AppMotion.Quick)) +
                        expandVertically(tween(AppMotion.Duration, easing = AppMotion.easing))
                ) { Text("◇  $place") }
            }
        }
    }
    Field(strings.get(R.string.ui_new_storage_location), location, { location = it })
    OutlinedButton(onClick = {
        if (location.isBlank()) {
            notify(strings.get(R.string.ui_enter_a_location_name))
        } else {
            store.addLocation(location)
            location = ""
            notify(strings.get(R.string.ui_location_saved))
        }
    }) { Text(strings.get(R.string.ui_add_location)) }
}
