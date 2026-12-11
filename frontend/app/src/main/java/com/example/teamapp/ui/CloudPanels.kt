package com.example.teamapp.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.teamapp.data.*
import com.example.teamapp.ui.theme.PageGutter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

@Composable
internal fun CloudStatus(store: InventoryStore, onLogin: () -> Unit, modifier: Modifier = Modifier.padding(horizontal = PageGutter)) {
    val strings = rememberUiStrings()
    val cloud = store.cloud
    if (cloud.signedIn && (cloud.error != null || cloud.expired)) {
        Column(Modifier.fillMaxWidth().then(modifier).padding(vertical = 4.dp)) {
            cloud.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (cloud.expired) TextButton(onClick = onLogin) { Text(strings.get(R.string.ui_log_in_again)) }
        }
    }
}

@Composable
internal fun CloudFamilyPanel(
    cloud: CloudStore,
    members: List<CloudMember>,
    onMembersChanged: () -> Unit,
    notify: (String) -> Unit
) {
    val home = cloud.household ?: return
    val strings = rememberUiStrings()
    val scope = rememberCoroutineScope()
    var invitation by remember(cloud.scopeKey) { mutableStateOf("") }
    var error by remember(cloud.scopeKey) { mutableStateOf("") }
    val canManage = home.role == "owner" || home.role == "admin"
    fun createInvitation() {
        scope.launch {
            try {
                invitation = cloud.invitation()
                error = ""
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: strings.tr("操作失败，请重试", "Could not complete this action. Try again.")
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        key(cloud.scopeKey) {
            HouseholdIdentityCard(
                name = home.name, role = strings.householdRole(home.role),
                canRename = canManage && !cloud.expired, busy = cloud.busy
            ) { name ->
                cloud.profile(name = null, home = name)
                notify(strings.get(R.string.ui_household_name_updated))
            }
        }
        Text(strings.get(R.string.ui_household_members), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        FamilyManagement(cloud, members, changed = onMembersChanged) {
            if (canManage) {
                val colors = MaterialTheme.colorScheme
                FilledTonalButton(
                    onClick = ::createInvitation,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !cloud.busy && !cloud.expired,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
                    ),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.get(R.string.ui_create_member_invite))
                }
                if (invitation.isNotBlank()) HouseholdInvitationDialog(invitation) { invitation = "" }
            }
        }
        MotionErrorText(error)
    }
}

@Composable
private fun HouseholdInvitationDialog(code: String, onDismiss: () -> Unit) {
    val strings = rememberUiStrings()
    val context = LocalContext.current
    val title = strings.get(R.string.ui_household_invite_code)
    val colors = MaterialTheme.colorScheme
    fun copyCode() {
        val clip = ClipData.newPlainText(title, code)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        requireNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
        Toast.makeText(context, strings.get(R.string.ui_invite_validity_hint), Toast.LENGTH_SHORT).show()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) },
        text = {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                        .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HouseholdInviteCode(code, Modifier.weight(1f))
                    VerticalDivider(Modifier.height(24.dp), color = colors.onPrimaryContainer.copy(alpha = 0.24f))
                    IconButton(onClick = ::copyCode, modifier = Modifier.size(48.dp)) {
                        Icon(
                            painterResource(R.drawable.ic_content_copy),
                            contentDescription = strings.get(R.string.ui_copy_invite_code),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.medium
            ) { Text(strings.get(R.string.ui_dismiss_invite), style = MaterialTheme.typography.titleSmall) }
        }
    )
}

@Composable
private fun HouseholdInviteCode(code: String, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyLarge.copy(
        fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum",
        lineHeight = 1.25.em, letterSpacing = 0.035.em
    )
    BoxWithConstraints(modifier) {
        val widthPx = constraints.maxWidth
        val fontSize = remember(code, widthPx, style, measurer) {
            val size = (30 downTo 16 step 2).firstOrNull {
                measurer.measure(code, style.copy(fontSize = it.sp), softWrap = false).size.width <= widthPx
            }
            (size ?: 16).sp
        }
        Text(code, style = style, fontSize = fontSize)
    }
}

@Composable
internal fun CloudShopping(store: InventoryStore, action: (String, String) -> Unit, notify: (String) -> Unit) {
    val strings = rememberUiStrings()
    val cloud = store.cloud
    val scope = rememberCoroutineScope()
    var history by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CloudShoppingItem?>(null) }
    var adding by remember { mutableStateOf(false) }
    val householdScope = cloud.scopeKey
    var purchasing by remember(householdScope) { mutableStateOf<StampedPurchase<CloudShoppingItem>?>(null) }
    var receiptStamp by remember(householdScope) { mutableStateOf<StampedPurchase<CloudShoppingItem>?>(null) }
    val confirmedWhileStale = remember(householdScope) { mutableStateSetOf<String>() }
    LaunchedEffect(receiptStamp) {
        if (receiptStamp != null) {
            delay(PurchaseStampHoldMillis)
            receiptStamp = null
        }
    }
    var removing by remember { mutableStateOf<CloudShoppingItem?>(null) }
    val entries = cloud.shopping.filter { it.purchased == history && (history || it.id !in confirmedWhileStale) }
    val stamp = receiptStamp.takeUnless { history }
    val visibleEntries = stamp?.retainIn(entries) { it.id == stamp.entry.id } ?: entries
    val lowStock = if (history) emptyList() else store.items.filter {
        it.activeBatch && InventoryContract.category(it.category) != "medicine" && it.status(store.reminderDays).low
    }
    ShoppingPaperList(paperItems = if (history) 0 else maxOf(1, visibleEntries.size) + 2) {
        item(key = "shopping-toolbar") {
            Column(Modifier.padding(bottom = if (history) 12.dp else 20.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!history, { history = false }, modifier = Modifier.weight(1f), label = {
                        Text(strings.get(R.string.ui_to_buy), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    })
                    FilterChip(history, { history = true }, modifier = Modifier.weight(1f), label = {
                        Text(strings.get(R.string.ui_purchase_history), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    })
                }
                if (history) {
                    Text(strings.itemCount(entries.size), Modifier.fillMaxWidth().padding(top = 8.dp),
                        textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (!history) item(key = "shopping-title") { ShoppingPaperHeading(entries.size) }
        if (visibleEntries.isEmpty()) item(key = "shopping-empty") {
            val empty: @Composable () -> Unit = {
                Empty(if (history) strings.get(R.string.ui_no_purchase_history_yet) else strings.get(R.string.ui_your_shopping_list_is_empty),
                    strings.get(R.string.ui_add_a_purchase_here_or_from))
            }
            if (history) empty() else ShoppingPaperRow { empty() }
        }
        items(visibleEntries, key = { "shopping-entry-${it.id}" }) { entry ->
            val details: @Composable () -> Unit = {
                Column(Modifier.padding(horizontal = if (history) 16.dp else 4.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val preview = store.items.firstOrNull { it.id == entry.sourceId }
                            ?: StockItem(id = "shopping:${entry.id}", name = entry.name, quantity = entry.quantity, unit = entry.unit)
                        com.example.teamapp.ui.ring.RingItemIllustration(preview, Modifier.size(44.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(entry.name, style = MaterialTheme.typography.titleSmall)
                            Text("${entry.quantity.display()} ${entry.unit}", style = MaterialTheme.typography.bodyMedium)
                            Text(if (entry.purchased) strings.get(R.string.ui_recorded_the_purchase, if (entry.purchasedBy == cloud.account?.userId) strings.get(R.string.ui_me_actor) else strings.get(R.string.ui_household_member)) else strings.get(R.string.ui_added_by, if (entry.addedBy == cloud.account?.userId) strings.get(R.string.ui_me_actor) else strings.get(R.string.ui_household_member)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (!entry.purchased) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (stamp?.entry?.id == entry.id) PurchaseStamp()
                        else {
                            val padding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            Button(enabled = !cloud.busy && !cloud.expired, modifier = Modifier.weight(1f), contentPadding = padding,
                                onClick = { purchasing = StampedPurchase(entry, entries.indexOf(entry)) }) {
                                Text(strings.get(R.string.ui_receive), textAlign = TextAlign.Center)
                            }
                            TextButton(enabled = !cloud.busy, onClick = { editing = entry }, modifier = Modifier.weight(1f), contentPadding = padding) {
                                Text(strings.get(R.string.ui_adjust), textAlign = TextAlign.Center)
                            }
                            TextButton(enabled = !cloud.busy, onClick = { removing = entry }, modifier = Modifier.weight(1f), contentPadding = padding) {
                                Text(strings.get(R.string.ui_remove), textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
            if (history) Card(Modifier.fillMaxWidth().padding(bottom = 12.dp)) { details() }
            else ShoppingPaperRow(Modifier.animateItem()) { details() }
        }
        if (!history) {
            item(key = "shopping-paper-foot") { ShoppingPaperEnd() }
            item(key = "shopping-add-purchase") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    FilledTonalIconButton(
                        onClick = { adding = true },
                        enabled = !cloud.busy && !cloud.expired,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = strings.get(R.string.ui_add_purchase))
                    }
                }
            }
            if (lowStock.isNotEmpty()) {
                item(key = "shopping-low-stock-heading") {
                    Text(strings.tr("低库存补货", "Low-stock restock"), Modifier.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.titleMedium)
                }
            }
            items(lowStock, key = { "recommend-${it.id}" }) { item ->
                OutlinedButton(onClick = { action(item.id, "加入采购清单") }, enabled = !cloud.busy) {
                    Text(strings.get(R.string.ui___suggested_restock, item.name, item.restockAmount(), item.unit))
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
    if (adding || editing != null) {
        CloudShoppingEditor(store, editing, lowStock, notify,
            reviewSuggestion = { productId -> action(productId, "采购建议") }
        ) { adding = false; editing = null }
    }
    purchasing?.let { pending ->
        CloudPurchaseDialog(store, pending.entry, notify, onReceived = { quantity ->
            if (cloud.scopeKey == householdScope) {
                if (cloud.shopping.any { it.id == pending.entry.id && !it.purchased }) confirmedWhileStale += pending.entry.id
                receiptStamp = pending.copy(entry = pending.entry.copy(quantity = quantity))
            }
        }) { purchasing = null }
    }
    removing?.let { entry -> Confirm(strings.get(R.string.ui_remove_2, entry.name), strings.get(R.string.ui_only_this_shopping_entry_will_be), { removing = null }) {
        scope.launch { runCatching { cloud.removeShopping(entry.id) }.onSuccess { removing = null; notify(strings.get(R.string.ui_removed)) }.onFailure { notify(it.message ?: strings.get(R.string.ui_could_not_remove)) } }
    } }
}

private const val DefaultShoppingUnit = "个"

@Composable
private fun CloudShoppingEditor(
    store: InventoryStore,
    item: CloudShoppingItem?,
    lowStock: List<StockItem>,
    notify: (String) -> Unit,
    reviewSuggestion: (String) -> Unit,
    close: () -> Unit
) {
    val strings = rememberUiStrings()
    val id = rememberSaveable { item?.id ?: UUID.randomUUID().toString() }
    var name by rememberSaveable { mutableStateOf(item?.name.orEmpty()) }
    var quantity by rememberSaveable { mutableStateOf(item?.quantity?.display() ?: "1") }
    var unit by rememberSaveable { mutableStateOf(item?.unit ?: DefaultShoppingUnit) }
    var sourceId by rememberSaveable { mutableStateOf(item?.sourceId.orEmpty()) }
    val sourceOperationId = rememberSaveable { UUID.randomUUID().toString() }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val canLink = item != null && item.sourceId.isBlank() && item.sourceProductId.isBlank() && item.version.isNotBlank() &&
        store.cloud.v15.flags.procurement
    val isAdding = item == null
    val dialogModifier = if (isAdding) Modifier.widthIn(max = 420.dp).fillMaxWidth(.88f)
        .heightIn(min = 440.dp).purchaseNotePaper() else Modifier
    AlertDialog(
        onDismissRequest = { if (!store.cloud.busy) close() },
        modifier = dialogModifier,
        properties = DialogProperties(usePlatformDefaultWidth = !isAdding),
        containerColor = if (isAdding) Color.Transparent else AlertDialogDefaults.containerColor,
        title = { Text(strings.get(if (isAdding) R.string.ui_add_purchase else R.string.ui_edit_purchase)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item == null) {
                PurchaseSuggestionPicker(
                    cloud = store.cloud,
                    lowStock = lowStock,
                    selectedStock = store.items.firstOrNull { it.id == sourceId },
                    selectStock = { suggestion ->
                        val selected = suggestion?.source
                        sourceId = selected?.id.orEmpty()
                        unit = selected?.unit ?: DefaultShoppingUnit
                        if (suggestion != null) {
                            name = suggestion.source.name
                            quantity = InventoryContract.amount(suggestion.amount, 3, true)?.toPlainString().orEmpty()
                        }
                    },
                    review = { suggestion ->
                        close()
                        reviewSuggestion(suggestion.id)
                    }
                )
            } else if (canLink) {
                val candidates = store.items.filter { batch ->
                    batch.lifecycleStatus in setOf("ACTIVE", "FINISHED") && batch.name == name.trim() &&
                        InventoryContract.unit(batch.unit) == InventoryContract.unit(unit)
                }
                ContractChoice(strings.tr("核对待购来源", "Review the purchase source"),
                    listOf(Triple("", "暂不关联", "Keep unlinked")) + stockSelectionOptions(candidates, strings).map { (id, label) ->
                        Triple(id, label, label)
                    }, sourceId) { sourceId = it }
                if (candidates.isEmpty()) Text(strings.tr("未找到名称和单位一致的库存记录。", "No same-name stock record with a matching unit was found."),
                    style = MaterialTheme.typography.bodySmall)
            }
            Field(strings.get(R.string.ui_item_name_2), name, { value ->
                if (isAdding && sourceId.isNotBlank() && value.trim() != name.trim()) {
                    sourceId = ""
                    unit = DefaultShoppingUnit
                }
                name = value
            })
            val quantityLabel = strings.get(R.string.ui_planned_quantity)
            val quantityWithUnit = if (isAdding && sourceId.isNotBlank()) {
                "$quantityLabel (${strings.unit(unit)})"
            } else quantityLabel
            Field(quantityWithUnit, quantity, { quantity = it }, numeric = true)
            if (!isAdding) Field(strings.get(R.string.ui_unit), unit, { unit = it })
            MotionErrorText(error)
        } }, dismissButton = { TextButton(onClick = close, enabled = !store.cloud.busy) { Text(strings.get(R.string.ui_cancel)) } },
        confirmButton = { TextButton(enabled = !store.cloud.busy, onClick = {
            val amount = positiveNumber(quantity)
            if (name.trim().length !in 1..80 || InventoryContract.unit(unit) == null || InventoryContract.amount(quantity, 3, true) == null || amount == null) {
                error = if (isAdding) strings.tr("请输入最多 80 字的名称和最多三位小数的正数数量。",
                    "Enter a name up to 80 characters and a positive quantity with up to three decimal places.")
                else strings.tr("名称最多 80 字，数量最多三位小数，请核对支持的单位", "Name up to 80 characters; quantity up to three decimals; review the supported unit")
            }
            else scope.launch { runCatching {
                val reviewedVersion = if (canLink && sourceId.isNotBlank()) item?.version.orEmpty() else ""
                store.cloud.saveShopping(id, name, amount, unit, item == null, sourceId, reviewedVersion, sourceOperationId)
            }
                .onSuccess { notify(strings.get(R.string.ui_shopping_list_saved)); close() }.onFailure { error = it.message ?: "保存失败" } }
        }) { Text(strings.get(R.string.ui_save)) } })
}

@Composable
private fun CloudPurchaseDialog(store: InventoryStore, item: CloudShoppingItem, notify: (String) -> Unit,
    onReceived: (Double) -> Unit, close: () -> Unit
) {
    val strings = rememberUiStrings()
    var quantity by rememberSaveable { mutableStateOf(item.quantity.display()) }
    var location by rememberSaveable { mutableStateOf(store.items.firstOrNull { it.id == item.sourceId }?.location.orEmpty()) }
    var expiry by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!store.cloud.busy) close() }, title = { Text(strings.get(R.string.ui_record_purchase_of, item.name)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.get(R.string.ui_check_the_amount_actually_bought__confirmation))
            Field(strings.get(R.string.ui_actual_quantity, item.unit), quantity, { quantity = it }, numeric = true)
            Field(strings.get(R.string.ui_location__optional), location, { location = it })
            ExpiryDateField(expiry, { expiry = it }, enabled = !store.cloud.busy)
            MotionErrorText(error)
        } }, dismissButton = { TextButton(onClick = close, enabled = !store.cloud.busy) { Text(strings.get(R.string.ui_cancel)) } },
        confirmButton = { TextButton(enabled = !submitting && !store.cloud.busy, onClick = {
            val amount = positiveNumber(quantity)
            if (amount == null) error = "请输入有效正数"
            else if (expiry.isNotBlank() && runCatching { LocalDate.parse(expiry.trim()) }.isFailure) error = "请输入有效日期"
            else if (!submitting) {
                submitting = true
                scope.launch {
                    try {
                        store.cloud.purchase(item.id, amount, location, expiry)
                        onReceived(amount)
                        notify(strings.get(R.string.ui_purchase_recorded_and_inventory_synced))
                        close()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        error = failure.message ?: "入库失败"
                    } finally {
                        submitting = false
                    }
                }
            }
        }) { Text(strings.get(R.string.ui_confirm_purchase_and_receive)) } })
}
