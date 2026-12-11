package com.example.teamapp.ui

import com.example.teamapp.ui.i18n.rememberUiStrings
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.teamapp.data.*
import com.example.teamapp.R
import com.example.teamapp.ui.theme.LocalLightDesign
import com.example.teamapp.ui.theme.PageGutter
import com.example.teamapp.ui.theme.appearanceFade
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.ring.RingInventoryPage
import com.example.teamapp.ui.ring.RingArrival
import com.example.teamapp.ui.ring.InventoryDetailHeader
import com.example.teamapp.ui.ring.InventoryProductContent
import com.example.teamapp.ui.ring.RingPalette
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

internal val Red: Color
    @Composable get() = if (LocalLightDesign.current) Color(0xFFB44848) else MaterialTheme.colorScheme.error

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MagicApp(
    store: InventoryStore,
    startInHousehold: Boolean = false,
    onProfileAuthComplete: () -> Unit = {},
    onOpenAuth: () -> Unit = {},
) {
    AppLanguageProvider(store.language) { MagicAppContent(store, startInHousehold, onProfileAuthComplete, onOpenAuth) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MagicAppContent(
    store: InventoryStore,
    startInHousehold: Boolean,
    onProfileAuthComplete: () -> Unit,
    onOpenAuth: () -> Unit,
) {
    val strings = rememberUiStrings()
    val householdScope = store.cloud.scopeKey
    val v15 = store.cloud.v15.flags
    var reminderDay by remember(householdScope, store.cloud.expired) { mutableStateOf<V15ReminderDay?>(null) }
    var reminderPreview by remember(householdScope, store.cloud.expired) { mutableStateOf<List<V15Reminder>?>(null) }
    var reminderRevision by remember(householdScope) { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(if (startInHousehold) 3 else 0) }
    var profilePages by rememberSaveable { mutableStateOf(if (startInHousehold) listOf("我的家庭") else emptyList()) }
    var panel by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var detailBatchId by remember(householdScope) { mutableStateOf<String?>(null) }
    var detailProductId by remember(householdScope) { mutableStateOf<String?>(null) }
    var detailOrigin by remember(householdScope) { mutableStateOf<Rect?>(null) }
    var inventoryDetailVisible by remember { mutableStateOf(false) }
    var ringArrival by remember(store.cloud.scopeKey) { mutableStateOf<RingArrival?>(null) }
    var purchaseStamp by remember(store, householdScope) { mutableStateOf<StampedPurchase<Purchase>?>(null) }
    val showPurchaseStamp = panel == null && tab == 2
    LaunchedEffect(purchaseStamp, showPurchaseStamp) {
        if (purchaseStamp != null && showPurchaseStamp) {
            delay(PurchaseStampHoldMillis)
            purchaseStamp = null
        }
    }
    var initialQuestion by rememberSaveable { mutableStateOf("") }
    val conversation = rememberSaveable(store.cloud.scopeKey, saver = listSaver<androidx.compose.runtime.snapshots.SnapshotStateList<Pair<String, Boolean>>, String>(
        save = { messages -> messages.flatMap { listOf(it.first, if (it.second) "user" else "assistant") } },
        restore = { saved -> mutableStateListOf<Pair<String, Boolean>>().apply { saved.chunked(2).forEach { add(it[0] to (it[1] == "user")) } } }
    )) { mutableStateListOf<Pair<String, Boolean>>() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val pageStates = rememberSaveableStateHolder()
    fun openProfilePage(route: String) {
        if (profilePages.lastOrNull() == route) return
        focus.clearFocus()
        profilePages = profilePages + route
    }
    fun closeProfilePage() {
        focus.clearFocus()
        profilePages = profilePages.dropLast(1)
    }
    LaunchedEffect(store.cloud.scopeKey) {
        panel = null; selected = null
        store.cloud.assistant.bind(); store.cloud.planningFacts.bind()
    }
    LaunchedEffect(householdScope, store.cloud.expired, store.cloud.lastSync) {
        if (!store.cloud.expired && !store.cloud.account?.householdId.isNullOrBlank()) {
            try { store.cloud.v15.discover(householdScope) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* Existing cloud status owns offline feedback. */ }
        }
    }
    LaunchedEffect(householdScope, v15.reminders, store.cloud.lastSync, reminderRevision) {
        reminderDay = if (v15.reminders) try { store.cloud.v15.today(householdScope) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { null } else null
    }
    LaunchedEffect(householdScope, v15.reminders, store.cloud.lastSync, reminderRevision) {
        reminderPreview = if (v15.reminders) try {
            store.cloud.v15.reminders(householdScope, limit = HomeReminderPreviewLimit).items
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { null } else null
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var closingPanel by remember { mutableStateOf(false) }
    fun closePanel(arrival: RingArrival? = null) {
        if (closingPanel || panel == null) return
        val closingScope = store.cloud.scopeKey
        focus.clearFocus()
        closingPanel = true
        scope.launch {
            try {
                sheetState.hide()
                if (!sheetState.isVisible) {
                    panel = null
                    if (arrival != null && tab == 1 && store.cloud.scopeKey == closingScope) ringArrival = arrival
                }
            } finally { closingPanel = false }
        }
    }
    fun selectTab(value: Int) {
        focus.clearFocus()
        if (value != 1) ringArrival = null
        if (value != 2) purchaseStamp = null
        tab = value
    }
    val notify: (String) -> Unit = { message -> scope.launch { snackbar.showSnackbar(strings.label(if (store.cloud.signedIn) message else store.storageError ?: message)) } }
    val notifyQuickAdd: (String) -> Unit = { message -> scope.launch { snackbar.showSnackbar(InventoryQuickAddNotice(message)) } }
    val notifyInventorySaved: (String) -> Unit = { message ->
        if (!store.cloud.signedIn && store.storageError != null) notify(message)
        else scope.launch { snackbar.showSnackbar(InventorySavedNotice(strings.label(message))) }
    }
    val products = if (store.cloud.signedIn) store.cloud.products else store.localProducts
    fun productForBatch(id: String) = products.firstOrNull { product -> product.batches.any { it.id == id } }
    fun showItem(batch: StockItem, origin: Rect? = null) {
        detailBatchId = batch.id
        detailProductId = productForBatch(batch.id)?.id
        detailOrigin = origin
        panel = null
    }
    val openItem: (StockItem) -> Unit = { showItem(it) }
    val detailProduct = detailBatchId?.let { id ->
        productForBatch(id) ?: products.firstOrNull { it.id == detailProductId }
            ?: store.items.firstOrNull { it.id == id }?.let { batch ->
                CloudProduct("unlinked:${batch.id}", batch.name, batch.specification, batch.unit,
                    batch.category, batch.version, listOf(batch))
            }
    }
    val assistantPage = when (tab) { 1 -> "inventory"; 2 -> "shopping"; 3 -> "household"; else -> "home" }
    val navigateAssistant: (String) -> Unit = { destination ->
        panel = null
        when (destination) {
            "inventory" -> selectTab(1)
            "shopping" -> selectTab(2)
            "reminders" -> panel = "提醒"
        }
    }
    fun openPanel(route: String) {
        if (route == "关注概览") {
            initialQuestion = strings.tr("今天需要关注什么", "What needs attention today?")
            panel = "AI 智能管家"
        } else panel = route
    }
    val openItemAction: (StockItem, String) -> Unit = { batch, route ->
        selected = batch.id
        openPanel(route)
    }
    val item = store.items.firstOrNull { it.id == selected }
    // A deleted item's sheet keeps its last frame while sliding off screen.
    var retainedItem by remember(selected) { mutableStateOf(item) }
    SideEffect { if (item != null) retainedItem = item }
    val sheetItem = item ?: retainedItem
    val pageTravel = with(LocalDensity.current) { 28.dp.roundToPx() }
    val remindersTitle = strings.get(if (v15.reminders) R.string.ui_notifications else R.string.ui_alerts)
    BackHandler(profilePages.isNotEmpty()) { closeProfilePage() }
    BackHandler(panel != null) { closePanel() }
    ProfileNavigation(profilePages) { pages ->
        val route = pages.lastOrNull()
        if (route != null) {
            val close: () -> Unit = { if (profilePages == pages) closeProfilePage() }
            when (route) {
                "我的家庭" -> HouseholdPage(store, snackbar, notify, onOpenAuth, close, ::showItem)
                "登录 / 注册" -> AuthScreen(store, onBack = close) {
                    if (profilePages == pages) {
                        selectTab(0)
                        close()
                        onProfileAuthComplete()
                    }
                }
                else -> {
                    val title = when (route) {
                        "提醒" -> remindersTitle
                        else -> strings.label(route)
                    }
                    ProfileSubpage(title, snackbar, close) {
                        when {
                            route != "提醒" -> SettingsPanel(store, route, notify, onReminderChanged = { reminderRevision++ }, close = close)
                            v15.reminders -> V15ReminderCenter(store.cloud, openItem, changed = { reminderRevision++ })
                            else -> Attention(store, openItem)
                        }
                    }
                }
            }
            return@ProfileNavigation
        }
        AssistantPullLayer(tab, panel == null && !inventoryDetailVisible, store, conversation, snackbar, notify,
            navigate = navigateAssistant, page = assistantPage) { headerModifier ->
            Scaffold(snackbarHost = { InventoryFeedbackHost(snackbar) }, bottomBar = {
                AppNavigation(tab) { selectTab(it) }
            }) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    AppHeader(tab, store, { if (tab == 3) openProfilePage("提醒") else panel = "提醒" }, headerModifier,
                        cloudReminderCount = if (v15.reminders) reminderDay?.unread ?: 0 else null)
                    CloudStatus(store, onOpenAuth)
                    if (store.storageError != null && !store.cloud.signedIn) {
                        Text(store.storageError!!, color = Red, modifier = Modifier.padding(PageGutter))
                        Button(onClick = { panel = "隐私与安全" }, modifier = Modifier.padding(horizontal = PageGutter)) { Text(strings.get(R.string.ui_export___manage_data)) }
                    } else HouseholdPullRefresh(
                        enabled = store.cloud.signedIn && !store.cloud.expired && panel == null && !inventoryDetailVisible,
                        busy = store.cloud.busy,
                        onRefresh = { store.cloud.refresh() },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    ) {
                        AnimatedContent(tab, Modifier.fillMaxSize(), transitionSpec = {
                            val direction = if (targetState > initialState) 1 else -1
                            (fadeIn(tween(AppMotion.Duration)) + slideInHorizontally(tween(AppMotion.Page, easing = AppMotion.easing)) { direction * pageTravel })
                                .togetherWith(fadeOut(tween(AppMotion.Quick)) + slideOutHorizontally(tween(AppMotion.Duration, easing = AppMotion.easing)) { -direction * pageTravel / 2 })
                                .using(null)
                        }, label = "main-page") { page ->
                            pageStates.SaveableStateProvider(page) {
                                Box(Modifier.fillMaxSize().motionInput(page == tab)) {
                                    when (page) {
                                        0 -> Home(store, openItem, { selectTab(1) }, ::openPanel,
                                            { initialQuestion = it; panel = "AI 智能管家" },
                                            reminderPreview = if (v15.reminders) reminderPreview ?: reminderDay?.items else null)
                                        1 -> RingInventoryPage(store, openItemAction,
                                            { panel = "手动添加" }, notify, active = page == tab && detailProduct == null,
                                            actionPanelVisible = panel != null,
                                            onDetailVisibilityChanged = { inventoryDetailVisible = it },
                                            arrival = ringArrival.takeIf { page == tab },
                                            onArrivalFinished = { if (ringArrival === it) ringArrival = null },
                                            notifyQuickAdd = notifyQuickAdd)
                                        2 -> if (store.cloud.signedIn) {
                                            CloudShopping(store, { id, p -> selected = id; panel = p }, notify)
                                        } else {
                                            GuestShoppingPage(store, { id, p -> selected = id; panel = p }, notify,
                                                purchaseStamp, showPurchaseStamp)
                                        }
                                        3 -> ProfilePage(store, ::openProfilePage)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (detailProduct != null) {
        val light = LocalLightDesign.current
        val palette = remember(light) { RingPalette(if (light) 1f else 0f) }
        val openedBatchId = detailBatchId
        InventoryProductDialog(detailOrigin, strings.label("详情"), palette, onClosed = { detailBatchId = null }) { close ->
            InventoryDetailHeader(close)
            InventoryProductContent(store, detailProduct, scope, notify, panel != null,
                notifyQuickAdd = notifyQuickAdd,
                onConsumed = { remaining ->
                    if (detailBatchId == openedBatchId) detailBatchId = remaining?.id
                },
                onItemAction = openItemAction,
            )
        }
    }
    if (panel == "拍照添加") {
        Dialog(onDismissRequest = { panel = null }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    PhotoScanFlow(store, notify, close = { panel = null })
                }
            }
        }
    }
    if (panel != null && panel != "拍照添加") {
        ModalBottomSheet(onDismissRequest = { panel = null }, sheetState = sheetState, modifier = Modifier.appearanceFade(),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding().motionInput(!closingPanel)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = PageGutter), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppMotionContent(panel.orEmpty(), Modifier.weight(1f), label = "panel-title") { title ->
                        Text(when (title) {
                            "AI 智能管家" -> strings.get(R.string.brand_assistant_title)
                            "提醒" -> remindersTitle
                            "知识依据" -> strings.tr("知识依据", "Knowledge sources")
                            "采购建议" -> strings.tr("采购建议", "Purchase suggestions")
                            "核对标签与保存条件" -> strings.tr("核对标签与保存条件", "Review label and storage facts")
                            else -> strings.label(title)
                        },
                            modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    }
                    TextButton(onClick = { closePanel() }) { Text(strings.get(R.string.ui_close_2)) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(top = 10.dp))
                AppMotionContent(panel.orEmpty(), Modifier.weight(1f).fillMaxWidth(), label = "panel-content") { route ->
                    when (route) {
                        "AI 智能管家" -> Chat(store, conversation, initialQuestion, { initialQuestion = "" }, notify,
                            navigate = navigateAssistant, page = assistantPage)
                        "语音添加", "手动添加" -> {
                            var added by remember(route) { mutableStateOf<StockItem?>(null) }
                            AddFlow(store, route, notifyInventorySaved, onAdded = { added = it }) {
                                closePanel(added?.let(::RingArrival))
                            }
                        }
                        "编辑物品" -> sheetItem?.let { Editor(store, it, notify = notifyInventorySaved, onSaved = { closePanel() }) }
                        "资料与盘点", "核对标签与保存条件" -> sheetItem?.let {
                            PlanningFactsPanel(store.cloud, it, initialSection = if (route == "核对标签与保存条件") "risk_facts" else "preferences",
                                adjust = { panel = "盘点修正" })
                        }
                        "知识依据" -> if (v15.advice) sheetItem?.let {
                            V15KnowledgePanel(store.cloud, it) { panel = "核对标签与保存条件" }
                        }
                        "采购建议" -> if (store.cloud.signedIn) V15PurchasePanel(store.cloud, selected.orEmpty())
                        "消费流水" -> ConsumptionEventsPanel(store.cloud, sheetItem?.id.orEmpty())
                        "开封" -> sheetItem?.let { BatchOperationsPanel(store.cloud, it, "OPEN") }
                        "盘点修正" -> sheetItem?.let { QuantityAction(store, it, route, notify) { closePanel() } }
                        "加入采购清单", "调整采购数量", "购买入库", "增加库存", "消耗库存" -> sheetItem?.let {
                            QuantityAction(store, it, route, notify,
                                showSuccessNotice = route != "消耗库存" || !inventoryDetailVisible,
                                onPurchase = { stamp -> if (tab == 2) purchaseStamp = stamp }) { closePanel() }
                        }
                        "提醒" -> if (v15.reminders) V15ReminderCenter(store.cloud, openItem, changed = { reminderRevision++ })
                            else Attention(store, openItem)
                        else -> SettingsPanel(store, route, notify, onReminderChanged = { reminderRevision++ }) { closePanel() }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileNavigation(
    pages: List<String>,
    content: @Composable (List<String>) -> Unit,
) {
    AnimatedContent(
        targetState = pages,
        modifier = Modifier.fillMaxSize().clipToBounds(),
        transitionSpec = {
            val direction = if (targetState.size > initialState.size) 1 else -1
            val slide = tween<IntOffset>(AppMotion.Page, easing = AppMotion.easing)
            (slideInHorizontally(slide) { direction * it } togetherWith
                slideOutHorizontally(slide) { -direction * it }).using(null)
        },
        label = "profile-navigation",
    ) { stack ->
        val pageTag = when (val destination = stack.lastOrNull()) {
            null -> "main-tabs-page"
            "我的家庭" -> "household-page"
            else -> "profile-page-$destination"
        }
        Box(Modifier.fillMaxSize().testTag(pageTag).motionInput(stack == pages)) {
            content(stack)
        }
    }
}

@Composable
private fun ProfileSubpage(
    title: String,
    snackbar: SnackbarHostState,
    close: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        snackbarHost = { InventoryFeedbackHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SubpageHeader(title, onBack = close)
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
internal fun Empty(title: String, subtitle: String) {
    MewEmptyState(title, subtitle)
}

@Composable
private fun Attention(store: InventoryStore, open: (StockItem) -> Unit) {
    val strings = rememberUiStrings()
    val cloud = store.cloud
    val days = store.reminderDays
    var today by remember { mutableStateOf(LocalDate.now()) }
    val rows = store.items.map { it to it.status(days, today) }.filter { (_, status) ->
        (status.low && store.notifications[0]) || (status.soon && store.notifications[1]) ||
            (status.expired && store.notifications[2])
    }.sortedBy { (_, status) -> status.priority }.map { (item, _) -> item }
    HouseholdPullRefresh(
        enabled = !cloud.expired,
        busy = cloud.busy,
        onRefresh = {
            if (cloud.signedIn) cloud.refresh()
            today = LocalDate.now()
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(PageGutter),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            cloud.error?.let { error ->
                item { Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            if (rows.isEmpty()) item {
                Empty(strings.get(R.string.ui_no_alerts_need_attention), strings.get(R.string.ui_manage_alert_types_in_me))
            }
            items(rows, key = { it.id }) { item ->
                StockRow(item, days, Modifier.animateItem(), supportingText = reasons(item, days, strings = strings)) { open(item) }
            }
        }
    }
}

internal fun reasons(item: StockItem, days: Int, concise: Boolean = false, strings: com.example.teamapp.ui.i18n.UiStrings): String {
    val s = item.status(days)
    val duration = s.days?.let { if (strings.english) strings.days(kotlin.math.abs(it)) else kotlin.math.abs(it) }
    return buildList {
        if (s.low) add(if (concise) strings.get(R.string.ui_short_by, (item.minimum - item.quantity).display(), item.unit) else strings.get(R.string.ui_left__below_the_minimum_of, item.quantity.display(), item.unit, item.minimum.display(), item.unit))
        if (s.expired) add(if (concise) strings.get(R.string.ui_expired_day_s__ago__please_check, duration) else strings.get(R.string.ui_expired_on___day_s__ago__please, item.expiry, duration))
        if (s.soon) add(if (concise) strings.get(R.string.ui_expires_in_day_s, duration) else strings.get(R.string.ui_expires_on___in_day_s, item.expiry, duration))
        if (!s.attention) add(strings.get(R.string.ui_stock_status_is_normal))
        if (item.expiry.isBlank()) add(strings.get(R.string.ui_no_expiry_date_set))
    }.joinToString(if (concise) if (strings.english) "; " else "；" else "\n")
}

@Composable
private fun QuantityAction(store: InventoryStore, item: StockItem, mode: String, notify: (String) -> Unit,
    showSuccessNotice: Boolean = true, onPurchase: (StampedPurchase<Purchase>) -> Unit = {}, close: () -> Unit
) {
    val strings = rememberUiStrings()
    if (store.cloud.signedIn && mode == "消耗库存") {
        BatchOperationsPanel(store.cloud, item, "CONSUME")
        return
    }
    val scope = rememberCoroutineScope()
    val operationId = rememberSaveable(item.id, mode) { java.util.UUID.randomUUID().toString() }
    var submitting by remember { mutableStateOf(false) }
    val localProduct = if (!store.cloud.signedIn && mode in listOf("加入采购清单", "调整采购数量")) {
        store.localProducts.firstOrNull { product -> product.batches.any { it.id == item.id } }
    } else null
    val currentQuantity = localProduct?.count?.toDouble() ?: item.quantity
    var quantity by rememberSaveable(item.id, mode) {
        mutableStateOf(when (mode) {
            "加入采购清单" -> maxOf((localProduct?.localMinimum ?: item.minimum) - currentQuantity, 1.0).display()
            "调整采购数量" -> store.purchases.firstOrNull { it.itemId == item.id }?.quantity?.display().orEmpty()
            "消耗库存" -> if (item.individualRecord) "1" else ""
            else -> ""
        })
    }
    var error by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = PageGutter, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(item.name, style = MaterialTheme.typography.titleLarge)
        val inventoryCount = mode in setOf("增加库存", "消耗库存", "盘点修正")
        Text(if (inventoryCount) strings.tr("当前在库件数：${item.quantity.display()}", "Items in stock: ${item.quantity.display()}") else strings.get(R.string.ui_current_stock, currentQuantity.display(), item.unit))
        ModeNotice(if (mode == "购买入库") strings.get(R.string.ui_bought_this_item__check_the_quantity) else if (mode.contains("采购")) strings.get(R.string.ui_check_the_planned_quantity_before_saving) else strings.get(R.string.ui_check_this_quantity_before_confirming_the))
        if (item.individualRecord && mode == "消耗库存") Text(strings.tr("本次只消耗所选的这一件物品。", "Use the selected item."))
        else OutlinedTextField(quantity, { quantity = it; error = "" }, label = { Text(if (inventoryCount) strings.tr("物品件数", "Item count") else strings.get(R.string.ui_quantity_3, if (mode == "购买入库") strings.get(R.string.ui_actual_purchase) else strings.get(R.string.ui_this_change), item.unit)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = error.isNotBlank(), supportingText = { MotionErrorText(error) }, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            val amount = if (mode == "盘点修正") nonNegativeNumber(quantity) else positiveNumber(quantity)
            if (amount == null) error = "请输入有效正数" else if (!submitting) scope.launch {
                submitting = true
                try {
                    when (mode) {
                        "购买入库" -> {
                            val purchases = store.purchases
                            val index = purchases.indexOfFirst { it.itemId == item.id }
                            store.receive(item.id, amount)
                            check(store.storageError == null) { store.storageError.orEmpty() }
                            purchases.getOrNull(index)?.let { onPurchase(StampedPurchase(it.copy(quantity = amount), index)) }
                        }
                        "增加库存" -> store.changeQuantitySynced(item, amount, operationId)
                        "消耗库存" -> store.changeQuantitySynced(item, -amount, operationId)
                        "盘点修正" -> store.changeQuantitySynced(item, java.math.BigDecimal.valueOf(amount).subtract(item.quantityText.toBigDecimal()).toDouble(), operationId)
                        else -> store.planSynced(item, amount, operationId)
                    }
                    if (showSuccessNotice || store.storageError != null) {
                        notify(when (mode) {
                            "盘点修正" -> strings.tr("盘点修正已保存，未计为消费", "Stock correction saved; not counted as consumption")
                            "购买入库", "增加库存" -> strings.get(R.string.ui_added_to, item.name, amount.display(), item.unit)
                            "消耗库存" -> strings.get(R.string.ui_recorded_use_of, amount.display(), item.unit)
                            else -> strings.get(R.string.ui_shopping_plan_saved)
                        })
                    }
                    close()
                } catch (failure: Exception) { error = failure.message ?: "保存失败" }
                finally { submitting = false }
            }
        }, enabled = !submitting && !store.cloud.busy && !store.cloud.expired, modifier = Modifier.fillMaxWidth()) { Text(if (submitting) strings.get(R.string.ui_saving) else if (mode == "购买入库") strings.get(R.string.ui_confirm_receipt) else strings.get(R.string.ui_save)) }
    }
}

@Composable
internal fun Chat(store: InventoryStore, conversation: androidx.compose.runtime.snapshots.SnapshotStateList<Pair<String, Boolean>>, initial: String, consumed: () -> Unit, notify: (String) -> Unit, showIntro: Boolean = true, closeAssistant: (() -> Unit)? = null,
    navigate: ((String) -> Unit)? = null, page: String = "home", curtainReady: Boolean = true) {
    val strings = rememberUiStrings()
    if (store.cloud.signedIn) {
        key(store.cloud.scopeKey) { CloudAssistant(store.cloud, initial, consumed, showIntro = showIntro, closeAssistant = closeAssistant,
            navigate = navigate, page = page, curtainReady = curtainReady) }
        return
    }
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var confirming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    val latestMessage = conversation.lastIndex
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = latestMessage.coerceAtLeast(0))
    var positionedMessage by remember { mutableIntStateOf(latestMessage) }
    val sendMotion = rememberAssistantSendMotion()
    var toolsExpanded by rememberAssistantToolsExpanded("guest", conversation.lastIndex.takeIf { it >= 0 }?.toString())
    fun send(text: String, fromComposer: Boolean = false) {
        if (text.isNotBlank() && !asking) {
            toolsExpanded = false
            val answer = answerInventory(text, store.items, store.reminderDays)
            if (fromComposer) sendMotion.start("message-${conversation.size}", text)
            conversation.add(text to true)
            conversation.add(answer to false)
            input = TextFieldValue()
        }
    }
    LaunchedEffect(initial) { if (initial.isNotBlank()) { send(initial); consumed() } }
    AssistantChatViewport(sendMotion) {
        Column(Modifier.weight(1f).padding(horizontal = PageGutter)) {
            AssistantChatHeader(toolsExpanded, toggle = { toolsExpanded = !toolsExpanded }, showBrand = showIntro, close = closeAssistant)
            AssistantShortcutPanel(toolsExpanded) {
                AssistantQuickActions(enabled = !asking, send = { send(it) })
                if (strings.english) Text(strings.get(R.string.ui_ai_language_note), style = MaterialTheme.typography.bodySmall)
                Text(strings.get(if (showIntro) R.string.ui_local_stock_q_a___each_question else R.string.ui_based_on_local_stock___restocking),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LaunchedEffect(latestMessage) {
                val previousMessage = positionedMessage
                positionedMessage = latestMessage
                if (latestMessage >= 0 && latestMessage != previousMessage) {
                    if (curtainReady) scroll.animateScrollToItem(latestMessage) else scroll.scrollToItem(latestMessage)
                }
            }
            LazyColumn(
                Modifier.weight(1f).padding(vertical = 8.dp).keepLatestMessageOnResize(scroll).testTag("ai-tasks"),
                state = scroll,
                verticalArrangement = Arrangement.spacedBy(10.dp,
                    if (conversation.isEmpty()) Alignment.Top else Alignment.Bottom)
            ) {
                if (conversation.isEmpty()) item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(strings.get(R.string.ui_what_would_you_like_to_check), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                itemsIndexed(conversation.toList(), key = { index, _ -> "message-$index" }) { index, (message, user) ->
                    AssistantMessageBubble(
                        message,
                        fromUser = user,
                        modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = tween(AppMotion.Page, easing = AppMotion.easing)),
                        bubbleModifier = if (user) sendMotion.bubbleModifier("message-$index") else Modifier
                    )
                }
            }
            TextButton(onClick = { confirming = true }, enabled = store.items.any { it.status(store.reminderDays).low }) { Text(strings.get(R.string.ui_review_restock)) }
        }
        AssistantComposer(input, onValueChange = { input = it },
            onSend = { if (input.composition == null) send(input.text, fromComposer = true) },
            onVoiceError = notify, sending = asking,
            onTextBoundsChanged = { sendMotion.composerTextBounds = it },
            sendAnimationRunning = sendMotion.flight != null,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp))
    }
    if (confirming) {
        val low = store.items.filter { it.status(store.reminderDays).low && store.purchases.none { p -> p.itemId == it.id } }
        Confirm(strings.get(R.string.ui_confirm_restock_suggestions), if (low.isEmpty()) strings.get(R.string.ui_these_items_are_already_on_the) else low.joinToString("\n") { "${it.name}：${(it.minimum - it.quantity).display()} ${it.unit}" }, { confirming = false }) {
            scope.launch { runCatching { low.forEach { store.planSynced(it, it.minimum - it.quantity, java.util.UUID.randomUUID().toString()) } }
                .onSuccess { notify(if (low.isEmpty()) strings.get(R.string.ui_shopping_entries_already_exist) else strings.get(R.string.ui_added_to_shopping_list)) }.onFailure { notify(it.message ?: strings.get(R.string.ui_some_actions_may_have_been_saved)) }; confirming = false }
        }
    }
}

@Composable
internal fun Confirm(title: String, body: String, cancel: () -> Unit, confirm: () -> Unit) {
    val strings = rememberUiStrings()
    AlertDialog(onDismissRequest = cancel, modifier = Modifier.appearanceFade(), title = { Text(title) }, text = { Text(body) }, dismissButton = { TextButton(onClick = cancel) { Text(strings.get(R.string.ui_cancel)) } }, confirmButton = { TextButton(onClick = confirm) { Text(strings.get(R.string.ui_confirm_2)) } })
}

@Composable
internal fun Photo(uri: String) {
    val context = LocalContext.current
    // File access and bitmap decoding must not block the sheet's entrance or a form transition.
    val bitmap by produceState<android.graphics.Bitmap?>(null, uri, context) {
        value = null
        if (uri.isNotBlank()) value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(Uri.parse(uri))?.use { stream ->
                BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = 4 })
            } }.getOrNull()
        }
    }
    if (uri.isNotBlank()) Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        AnimatedVisibility(bitmap != null, enter = fadeIn(tween(AppMotion.Duration)), exit = fadeOut(tween(AppMotion.Quick))) {
            bitmap?.let { Image(it.asImageBitmap(), "物品照片", modifier = Modifier.fillMaxWidth().height(160.dp)) }
        }
    }
}
