package com.example.teamapp.ui

import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.R
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.*
import com.example.teamapp.ui.theme.appearanceFade
import java.time.LocalDate
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

private data class AddReviewStep(
    val version: Int,
    val index: Int,
    val draft: VoiceDraft?,
    val total: Int,
    val sourceText: String
)

@Composable
internal fun AddFlow(
    store: InventoryStore, mode: String, notify: (String) -> Unit,
    onAdded: (StockItem) -> Unit, close: () -> Unit
) {
    if (mode == "拍照添加") {
        PhotoScanFlow(store, notify, close)
        return
    }
    val strings = rememberUiStrings()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var transcript by rememberSaveable { mutableStateOf("") }
    var draftSource by rememberSaveable { mutableStateOf("") }
    val drafts = remember(draftSource) { if (draftSource.isBlank()) emptyList() else parseVoice(draftSource) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var review by rememberSaveable { mutableStateOf(mode == "手动添加") }
    var reviewVersion by rememberSaveable { mutableIntStateOf(0) }
    var error by rememberSaveable { mutableStateOf("") }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            transcript = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (transcript.isBlank()) error = "未识别到语音，请重试或手动输入。" else error = ""
        } else error = "语音输入已取消或未识别成功，可重试或手动输入。"
    }
    // Keep each outgoing review bound to its own draft while the next item enters.
    val reviewStep = if (review) AddReviewStep(reviewVersion, index, drafts.getOrNull(index), drafts.size, transcript) else null
    AppMotionContent(reviewStep, Modifier.fillMaxSize(), label = "add-step") { step ->
    if (step != null) {
        Column(Modifier.fillMaxSize()) {
            if (step.total > 0) Text(strings.get(R.string.ui_review_____each_item_is, step.index + 1, step.total), modifier = Modifier.padding(horizontal = 22.dp))
            key(step.index, mode) {
                Editor(store, initial = null, draft = step.draft, notify = notify, onSaved = {
                    focus.clearFocus()
                    if (step.index + 1 < step.total) index = step.index + 1 else close()
                }, cancel = { focus.clearFocus(); reviewVersion++; review = false; draftSource = ""; index = 0 }, sourceText = step.sourceText,
                    onAdded = { if (mode == "手动添加") onAdded(it) }, showGuidance = mode != "手动添加")
            }
        }
    } else {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            MewAddIntro(mode)
                Text(strings.get(R.string.ui_say_what_you_want_to_add), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                ModeNotice(strings.get(R.string.ui_speak_chinese__for_example____the))
                Button(onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN").putExtra(RecognizerIntent.EXTRA_PROMPT, "说出物品、数量和单位")
                    runCatching { speech.launch(intent) }.onFailure { error = "设备未安装可用的语音识别服务，请手动输入。" }
                }, modifier = Modifier.fillMaxWidth()) { Text(strings.get(R.string.ui_start___retry_voice_input)) }
                OutlinedTextField(transcript, { transcript = it; error = "" }, label = { Text(strings.get(R.string.ui_recognized_text___manual_input)) }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    focus.clearFocus()
                    draftSource = transcript; index = 0
                    if (parseVoice(transcript).isEmpty()) error = "请先说出或输入物品信息" else review = true
                }, modifier = Modifier.fillMaxWidth()) { Text(strings.get(R.string.ui_parse_and_review_items)) }
                Text(strings.get(R.string.ui_only_simple_names__quantities_and_units), style = MaterialTheme.typography.bodySmall)
            MotionErrorText(error)
            TextButton(onClick = { focus.clearFocus(); draftSource = ""; transcript = ""; review = true }) { Text(strings.get(R.string.ui_enter_manually)) }
        }
    }
    }
}

@Composable
internal fun Editor(
    store: InventoryStore,
    initial: StockItem?,
    image: String = "",
    draft: VoiceDraft? = null,
    notify: (String) -> Unit,
    onSaved: () -> Unit,
    cancel: (() -> Unit)? = null,
    sourceText: String = "",
    onAdded: (StockItem) -> Unit = {},
    showGuidance: Boolean = true
) {
    val strings = rememberUiStrings()
    val scope = rememberCoroutineScope()
    val editing = initial != null
    val showIntakeGuidance = showGuidance && !editing
    var submitting by remember { mutableStateOf(false) }
    val saveInteractions = remember { MutableInteractionSource() }
    val canSave = !submitting && !store.cloud.busy && !store.cloud.expired
    val itemId = rememberSaveable { initial?.id ?: java.util.UUID.randomUUID().toString() }
    var name by rememberSaveable { mutableStateOf(initial?.name ?: draft?.name.orEmpty()) }
    val measuredDraft = draft != null && InventoryContract.unit(draft.unit) in InventoryContract.measuredUnits
    var quantity by rememberSaveable { mutableStateOf(initial?.quantity?.display() ?: if (measuredDraft) "1" else draft?.quantity.orEmpty()) }
    val unit = initial?.unit ?: "件"
    var specification by rememberSaveable { mutableStateOf(initial?.specification ?: if (measuredDraft) "${draft!!.quantity}${draft.unit}" else "") }
    var category by rememberSaveable { mutableStateOf(initial?.category?.let(InventoryContract::categoryLabel) ?: "食品") }
    var location by rememberSaveable { mutableStateOf(initial?.location ?: draft?.location?.takeIf { it.isNotBlank() } ?: store.locations.firstOrNull().orEmpty()) }
    var minimum by rememberSaveable { mutableStateOf(initial?.minimum?.display() ?: "0") }
    var expiry by rememberSaveable { mutableStateOf(initial?.expiry.orEmpty()) }
    var errors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var duplicate by remember { mutableStateOf<StockItem?>(null) }
    var pending by remember { mutableStateOf<StockItem?>(null) }
    var generalError by remember { mutableStateOf("") }
    var groupingInput by remember { mutableStateOf<ProductGroupingInput?>(null) }
    fun save(item: StockItem, mode: String = "新建") {
        if (!submitting) scope.launch {
            submitting = true
            try {
                store.saveItemSynced(item, initial, mode)
                if (initial == null && store.storageError == null) onAdded(item)
                notify(strings.get(R.string.ui_saved))
                onSaved()
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { generalError = failure.message ?: "保存失败" }
            finally { submitting = false }
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showIntakeGuidance) {
            Text(strings.get(R.string.ui_review_item), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (sourceText.isNotBlank()) Text(strings.get(R.string.ui_original_transcript, sourceText), style = MaterialTheme.typography.bodySmall)
        Photo(initial?.image ?: image)
        if (showIntakeGuidance) {
            if (store.cloud.signedIn) Text(strings.get(R.string.ui_save_to_the_current_household__items), style = MaterialTheme.typography.bodySmall)
            else ModeNotice(strings.get(R.string.ui___required__inventory_changes_only_after))
        }
        Field(strings.get(R.string.ui_item_name), name, { name = it }, errors["name"], enabled = !submitting)
        if (initial?.individualRecord != true) {
            Field(if (store.cloud.signedIn && !editing) strings.tr("入库件数（最多10000件）", "Items to add (up to 10,000)") else strings.get(R.string.ui_quantity), quantity, { quantity = it }, errors["quantity"], numeric = true, enabled = !submitting)
        }
        Field(if (editing) strings.tr("规格", "Specification") else strings.get(R.string.ui_optional_specification),
            specification, { specification = it }, errors["specification"], enabled = !submitting)
        if (showIntakeGuidance && store.cloud.signedIn) Text(strings.tr("每件物品单独保存；重量或容量作为一份的规格。", "Each object has its own record. Weight or volume describes one portion."), style = MaterialTheme.typography.bodySmall)
        Text(strings.get(R.string.ui_category), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("食品", "日用品", "药品", "其他").forEach { c -> FilterChip(selected = category == c, onClick = { category = c }, enabled = !submitting, label = { Text(if (c == "药品") strings.tr("药品", "Medicine") else strings.label(c)) }) } }
        StorageLocationChoice(store, location, enabled = !submitting, showButtons = editing) { location = it }
        MotionErrorText(errors["location"])
        Field(strings.get(if (editing) R.string.ui_minimum_stock else R.string.ui_minimum_stock__optional__default_0),
            minimum, { minimum = it }, errors["minimum"], numeric = true, enabled = !submitting)
        ExpiryDateField(expiry, {
            expiry = it
            errors = errors - "expiry"
        }, modifier = Modifier.testTag("inventory-editor-expiry"), enabled = !submitting, error = errors["expiry"])
        MotionErrorText(generalError)
        Button(onClick = {
            val q = if (initial?.individualRecord == true) initial.quantity else if (initial == null) positiveNumber(quantity) else nonNegativeNumber(quantity)
            val m = nonNegativeNumber(minimum.ifBlank { "0" })
            errors = buildMap {
                if (name.isBlank()) put("name", "请填写物品名称")
                else if (name.trim().length > 80) put("name", strings.tr("最多 80 字；旧名称不会自动截断，请核对后修改", "Up to 80 characters. Review legacy names explicitly; they are not truncated."))
                if (q == null) put("quantity", if (initial == null) "请输入有效正数" else "数量不能为负数")
                else if (initial == null && !InventoryContract.validReceipt(quantity, unit)) put("quantity", strings.tr("件数须为1–10000的整数；重量、容量请填写规格", "Use 1–10,000 whole items; put weight or volume in the specification"))
                if (specification.length > 200) put("specification", strings.tr("规格最多200字", "Specification: up to 200 characters"))
                if (location.isBlank()) put("location", strings.tr("请选择或输入存放位置", "Select or enter a location"))
                if (m == null) put("minimum", "最低库存必须是有效非负数")
                if (expiry.isNotBlank() && runCatching { LocalDate.parse(expiry) }.isFailure) put("expiry", "请填写有效日期，如 2026-10-20")
            }
            if (errors.isEmpty()) {
                val item = StockItem(itemId, name.trim(), q!!, unit, category, location.trim(), m!!, expiry, initial?.image ?: image,
                    purchasedAt = initial?.purchasedAt ?: LocalDate.now().toString(), version = initial?.version ?: 1,
                    openedAt = initial?.openedAt.orEmpty(), lifecycleStatus = initial?.lifecycleStatus ?: "ACTIVE", quantityExact = if (initial?.individualRecord == true) "" else quantity.trim(),
                    specification = specification.trim(), individualRecord = initial?.individualRecord ?: false)
                if (initial == null && store.cloud.signedIn) {
                    generalError = ""; submitting = true
                    groupingInput = ProductGroupingInput(item, store.cloud.scopeKey)
                } else save(item)
            }
        }, enabled = canSave, interactionSource = saveInteractions,
            modifier = Modifier.fillMaxWidth().testTag("inventory-editor-confirm")
                .springPressFeedback(saveInteractions, .96f, canSave)) {
            Text(if (submitting) strings.get(R.string.ui_saving) else if (initial == null) strings.get(R.string.ui_confirm_add) else strings.get(R.string.ui_save_changes))
        }
        cancel?.let { TextButton(onClick = it, enabled = !submitting) { Text(strings.get(R.string.ui_back___discard_unconfirmed_items)) } }
        Spacer(Modifier.height(16.dp))
    }
    duplicate?.let { old ->
        AlertDialog(onDismissRequest = { duplicate = null }, modifier = Modifier.appearanceFade(), title = { Text(strings.get(R.string.ui_this_item_is_already_in_inventory)) }, text = { Text(strings.get(R.string.ui_currently_has___adding_stock_increases, old.name, old.quantity.display(), old.unit)) }, dismissButton = { TextButton(onClick = { duplicate = null }) { Text(strings.get(R.string.ui_cancel)) } }, confirmButton = {
            Column { TextButton(onClick = { pending?.let { save(it, "入库") }; duplicate = null }) { Text(strings.get(R.string.ui_add_to_stock)) }; TextButton(onClick = { pending?.let { save(it, "盘点") }; duplicate = null }) { Text(strings.get(R.string.ui_update_stocktake)) } }
        })
    }
    val submittedItem = groupingInput?.item
    ProductGroupingFlow(store.cloud, groupingInput, clear = { groupingInput = null }, busy = { if (initial == null) submitting = it },
        error = { generalError = it }, saved = { savedId ->
            notify(strings.tr("已加入库存", "Added to inventory"))
            if (savedId == itemId) {
                submittedItem?.let(onAdded)
                onSaved()
            } else generalError = strings.tr("上次物品已保存，请再次确认当前物品。", "The previous item is saved. Confirm the current item again.")
        })
}

@Composable
internal fun Field(label: String, value: String, change: (String) -> Unit, error: String? = null,
    numeric: Boolean = false, enabled: Boolean = true, placeholder: String? = null) {
    OutlinedTextField(value, change, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().animateContentSize(tween(AppMotion.Duration, easing = AppMotion.easing)),
        isError = error != null, enabled = enabled, supportingText = { MotionErrorText(error) },
        placeholder = placeholder?.let { hint -> @Composable { Text(hint) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text))
}

@Composable
internal fun Choice(label: String, options: List<String>, selected: String, translateOptions: Boolean = false,
    enabled: Boolean = true, extraOption: Pair<String, () -> Unit>? = null, change: (String) -> Unit) {
    val strings = rememberUiStrings()
    var expanded by remember { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(if (expanded) 180f else 0f,
        tween(AppMotion.Quick, easing = AppMotion.easing), label = "choice-arrow")
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            AppMotionContent(selected, label = "choice-value") { value -> Text(strings.get(R.string.ui_choice_value, label, if (value.isBlank()) strings.get(R.string.ui_select) else if (translateOptions) strings.label(value) else value)) }
            Text("▾", Modifier.padding(start = 8.dp).rotate(arrowRotation))
        }
        DropdownMenu(expanded && enabled, { expanded = false }) {
            options.forEach { option -> DropdownMenuItem(text = { Text(if (translateOptions) strings.label(option) else option) }, onClick = { change(option); expanded = false }) }
            extraOption?.let { (title, select) ->
                DropdownMenuItem(text = { Text(title) }, onClick = { expanded = false; select() })
            }
        }
    }
}

@Composable
internal fun StorageLocationChoice(store: InventoryStore, selected: String, enabled: Boolean = true,
    showButtons: Boolean = false, change: (String) -> Unit) {
    val strings = rememberUiStrings()
    val inventory = store.items
    val options = remember(store.locations, inventory) {
        (store.locations + inventory.map { it.location }).map(String::trim).filter(String::isNotEmpty).distinct()
    }
    var entering by rememberSaveable { mutableStateOf(false) }
    val custom = strings.tr("自定义位置", "Custom location")
    val label = strings.get(R.string.ui_location)
    if (showButtons) {
        val current = selected.trim()
        val choices = if (current.isNotEmpty() && current !in options) options + current else options
        val colors = MaterialTheme.colorScheme
        val chipColors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = colors.primary, selectedLabelColor = colors.onPrimary)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
                val gap = 8.dp
                val minimumWidth = 90.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = ((maxWidth + gap) / (minimumWidth + gap)).toInt().coerceIn(1, 3)
                Column {
                    (choices + null).chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { location ->
                                if (location == null) {
                                    AssistChip(onClick = { entering = true }, enabled = enabled,
                                        label = { Text(custom, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                                        modifier = Modifier.weight(1f).testTag("storage-location-custom-action"))
                                } else {
                                    FilterChip(selected = location == current, onClick = { change(location) },
                                        enabled = enabled, colors = chipColors, modifier = Modifier.weight(1f),
                                        label = { Text(location, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) })
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    } else {
        Choice(label, options, selected, enabled = enabled,
            extraOption = custom to { entering = true }, change = change)
    }
    if (entering) {
        var text by rememberSaveable { mutableStateOf(selected.takeUnless { it in options }.orEmpty()) }
        val location = text.trim()
        val tooLong = location.codePointCount(0, location.length) > 100
        AlertDialog(onDismissRequest = { entering = false }, title = { Text(custom) },
            text = {
                OutlinedTextField(text, { text = it }, label = { Text(strings.tr("位置名称", "Location name")) },
                    singleLine = true, isError = tooLong, modifier = Modifier.fillMaxWidth().testTag("custom-storage-location"),
                    supportingText = if (tooLong) {
                        { Text(strings.tr("位置最多 100 字", "Use up to 100 characters")) }
                    } else null)
            },
            confirmButton = {
                TextButton(onClick = { change(location); entering = false }, enabled = enabled && location.isNotEmpty() && !tooLong) {
                    Text(strings.tr("使用此位置", "Use this location"))
                }
            },
            dismissButton = { TextButton(onClick = { entering = false }) { Text(strings.get(R.string.ui_cancel)) } })
    }
}

@Composable
internal fun MotionErrorText(message: String?, modifier: Modifier = Modifier) {
    val strings = rememberUiStrings()
    val visible = !message.isNullOrBlank()
    var retainedMessage by remember { mutableStateOf(message.orEmpty()) }
    SideEffect { if (visible) retainedMessage = message.orEmpty() }
    AnimatedVisibility(
        visible = visible, modifier = modifier,
        enter = fadeIn(tween(AppMotion.Quick)) + expandVertically(tween(AppMotion.Duration, easing = AppMotion.easing)),
        exit = fadeOut(tween(AppMotion.Quick)) + shrinkVertically(tween(AppMotion.Duration, easing = AppMotion.easing))
    ) {
        Text(strings.label(if (visible) message.orEmpty() else retainedMessage), color = Red)
    }
}
