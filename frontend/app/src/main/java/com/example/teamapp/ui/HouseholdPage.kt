package com.example.teamapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.CloudMember
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.activeBatch
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.ui.theme.PageGutter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

@Composable
internal fun HouseholdPage(
    store: InventoryStore,
    snackbar: SnackbarHostState,
    notify: (String) -> Unit,
    onOpenAuth: () -> Unit,
    onBack: () -> Unit,
    onOpenItem: ((StockItem, Rect) -> Unit)? = null
) = HouseholdScreen(store, snackbar, notify, onOpenAuth, onBack, onOpenItem)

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
    onBack: (() -> Unit)?,
    onOpenItem: ((StockItem, Rect) -> Unit)? = null
) {
    val strings = rememberUiStrings()
    val cloud = store.cloud
    val scope = rememberCoroutineScope()
    val scopeKey = cloud.scopeKey
    val householdId = cloud.household?.id
    var selectedLocation by rememberSaveable(scopeKey) { mutableStateOf<String?>(null) }
    var retainedLocation by remember(scopeKey) { mutableStateOf(selectedLocation) }
    val locationProgress = animateFloatAsState(
        targetValue = if (selectedLocation == null) 0f else 1f,
        animationSpec = tween(AppMotion.Page, easing = AppMotion.easing),
        label = "household-location-navigation"
    )
    val overviewVisible by remember { derivedStateOf { locationProgress.value < 1f } }
    val locationVisible by remember { derivedStateOf { locationProgress.value > 0f } }
    val householdScroll = rememberScrollState()
    val inventory = store.items
    val inventoryByLocation = remember(inventory) {
        inventory.asSequence().filter { it.activeBatch }.groupBy { it.location.trim().ifEmpty { "待定位" } }
    }
    BackHandler(enabled = selectedLocation != null) { selectedLocation = null }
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
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        snackbarHost = { InventoryFeedbackHost(snackbar) }
    ) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets).clipToBounds()) {
            val pageWidth = constraints.maxWidth
            val page: @Composable (String?) -> Unit = { location ->
                val backFromHeader = if (location == null) onBack else ({ selectedLocation = null })
                val pageTag = if (location == null) "household-locations-page" else "household-location-page"
                Column(Modifier.fillMaxSize().absoluteOffset {
                    // Both pages share one moving edge, including when Back reverses a slide.
                    val edge = ((1f - locationProgress.value) * pageWidth).roundToInt()
                    IntOffset(if (location == null) edge - pageWidth else edge, 0)
                }.testTag(pageTag).motionInput(location == selectedLocation)) {
                    SubpageHeader(location ?: strings.get(R.string.ui_my_household), backFromHeader) { headerInk ->
                        if (backFromHeader == null) TextButton(
                            onClick = { scope.launch { cloud.logout(); onOpenAuth() } }, enabled = !cloud.busy
                        ) { Text(strings.get(R.string.ui_log_out_2), color = headerInk) }
                    }
                    HouseholdPullRefresh(
                        enabled = location == selectedLocation && cloud.signedIn && !cloud.expired,
                        busy = cloud.busy,
                        onRefresh = { scope.launch { syncMembers(refreshHousehold = true) }.join() },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    ) {
                        if (location != null) {
                            Column(Modifier.fillMaxSize()) {
                                CloudStatus(store, onOpenAuth)
                                HouseholdLocationContents(inventoryByLocation[location].orEmpty(), onOpenItem)
                            }
                            return@HouseholdPullRefresh
                        }
                        Column(
                            Modifier.fillMaxSize().verticalScroll(householdScroll).padding(horizontal = PageGutter, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CloudStatus(store, onOpenAuth, modifier = Modifier)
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
                                    Text(strings.get(R.string.ui_household_members), style = MaterialTheme.typography.titleMedium)
                                    ModeNotice(strings.get(R.string.ui___local_administrator_invites_and_live, store.nickname))
                                }
                                HouseholdLocationGrid(store, inventoryByLocation, onOpen = {
                                    retainedLocation = it
                                    selectedLocation = it
                                }, notify = notify)
                            }
                            if (!cloud.signedIn || cloud.household != null) HouseholdStockRules(store, notify)
                        }
                    }
                }
            }
            if (selectedLocation == null || overviewVisible) page(null)
            val displayedLocation = selectedLocation ?: retainedLocation.takeIf { locationVisible }
            if (displayedLocation != null) page(displayedLocation)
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
    val colors = MaterialTheme.colorScheme
    var editing by rememberSaveable(canRename) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("household-identity"),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
        )
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().background(
                Brush.horizontalGradient(listOf(colors.primaryContainer,
                    lerp(colors.primaryContainer, colors.secondaryContainer, 0.65f)))
            )
        ) {
            val artWidth = (maxWidth * 0.40f).coerceAtMost(152.dp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).padding(start = 16.dp, top = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        Icons.Outlined.Home, contentDescription = null, tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(26.dp)
                            .background(colors.surface.copy(alpha = 0.52f), CircleShape).padding(5.dp),
                    )
                    Text(name, Modifier.testTag("household-name").semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Surface(
                        color = colors.surface.copy(alpha = 0.57f), contentColor = colors.onSurface,
                        shape = CircleShape,
                    ) {
                        Text(strings.tr("我的角色：", "My role: ") + role,
                            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
                Box(Modifier.width(artWidth).height(136.dp)) {
                    HouseholdMascotScene(Modifier.fillMaxSize())
                    if (canRename) IconButton(
                        onClick = { editing = true }, enabled = !busy,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp)
                            .size(48.dp).testTag("household-edit-name"),
                    ) {
                        Icon(Icons.Filled.Edit, strings.tr("修改家庭名称", "Edit household name"),
                            Modifier.size(32.dp).background(colors.surface.copy(alpha = 0.68f), CircleShape)
                                .padding(8.dp))
                    }
                }
            }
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
private fun HouseholdMascotScene(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            val width = size.width
            val height = size.height
            val house = Path().apply {
                moveTo(width * 0.10f, height * 0.52f)
                lineTo(width * 0.46f, height * 0.24f)
                lineTo(width * 0.83f, height * 0.52f)
                lineTo(width * 0.75f, height * 0.52f)
                lineTo(width * 0.75f, height * 0.86f)
                lineTo(width * 0.18f, height * 0.86f)
                lineTo(width * 0.18f, height * 0.52f)
                close()
            }
            drawCircle(colors.surface.copy(alpha = 0.32f), size.minDimension * 0.36f,
                center = Offset(width * 0.48f, height * 0.53f))
            drawPath(house, colors.surface.copy(alpha = 0.43f))
            drawPath(house, colors.onPrimaryContainer.copy(alpha = 0.29f),
                style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round))
            drawCircle(colors.onPrimaryContainer.copy(alpha = 0.32f), 2.dp.toPx(),
                center = Offset(width * 0.15f, height * 0.30f))
            drawCircle(colors.onPrimaryContainer.copy(alpha = 0.23f), 1.6.dp.toPx(),
                center = Offset(width * 0.87f, height * 0.54f))
        }
        MewMascot(MewPose.Success, Modifier.align(Alignment.BottomCenter)
            .padding(start = 5.dp, end = 15.dp, bottom = 14.dp).fillMaxWidth().height(82.dp), description = null)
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
