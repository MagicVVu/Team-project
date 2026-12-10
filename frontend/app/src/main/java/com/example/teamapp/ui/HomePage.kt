package com.example.teamapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.teamapp.R
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.V15Reminder
import com.example.teamapp.data.display
import com.example.teamapp.data.status
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.ui.ring.RingItemIllustration
import com.example.teamapp.ui.theme.AppFonts
import com.example.teamapp.ui.theme.LocalLightDesign
import com.example.teamapp.ui.theme.PageGutter

@Composable
internal fun Home(store: InventoryStore, open: (StockItem) -> Unit, all: () -> Unit, panel: (String) -> Unit,
    ask: (String) -> Unit, reminderPreview: List<V15Reminder>? = null) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val items = store.items
    val reminderDays = store.reminderDays
    val overview = items.sortedBy { it.status(reminderDays).priority }.take(4)
    val welcomeInk = remember(colors.onSurface, colors.primary) {
        Brush.horizontalGradient(listOf(colors.onSurface, colors.primary))
    }
    val welcomeTypeface = if (strings.english) {
        TextStyle(fontFamily = AppFonts.welcome, fontWeight = FontWeight.Bold, fontSynthesis = FontSynthesis.Weight)
    } else TextStyle.Default
    val actionColors = ButtonDefaults.textButtonColors(contentColor = homeActionInk)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = PageGutter, end = PageGutter, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .then(HomeBackdrop.Welcome.paint(includeFill = false))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    strings.get(R.string.ui_welcome_home_2),
                    modifier = Modifier.semantics { heading() },
                    style = type.headlineMedium.copy(
                        brush = welcomeInk,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = if (strings.english) 0.sp else 0.3.sp,
                        lineBreak = LineBreak.Heading,
                    ).merge(welcomeTypeface),
                )
                Canvas(Modifier.width(52.dp).height(4.dp)) {
                    val width = size.width
                    val height = size.height
                    val stroke = Path().apply {
                        moveTo(0f, height * .82f)
                        cubicTo(width * .20f, 0f, width * .68f, 0f, width, height * .30f)
                        cubicTo(width * .77f, height * .49f, width * .30f, height * .55f, 0f, height * .98f)
                        close()
                    }
                    drawPath(stroke, colors.primary.copy(alpha = .52f))
                }
                Text(
                    strings.get(R.string.ui_home_welcome_subtitle),
                    modifier = Modifier.padding(top = 4.dp),
                    style = type.bodySmall.merge(welcomeTypeface),
                    color = homeMutedInk,
                )
            }
            MewMascot(
                MewPose.Overview, Modifier.size(width = 90.dp, height = 57.dp),
                strings.get(R.string.ui_mew__your_stock_companion),
            )
        }

        HomeAssistantCard(ask = ask, open = { panel("AI 智能管家") })

        HomeSection(HomeBackdrop.Actions, padding = PaddingValues(horizontal = 7.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeAddButton("camera", strings.get(R.string.ui_photo), HomeBackdrop.Photo, Modifier.weight(1f)) { panel("拍照添加") }
                HomeAddButton("mic", strings.get(R.string.ui_voice), HomeBackdrop.Voice, Modifier.weight(1f)) { panel("语音添加") }
            }
        }

        HomeSection(
            HomeBackdrop.Stock,
            Modifier.testTag("home-stock-overview"),
            padding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 25.dp)
        ) {
            HomeSectionHeader(strings.get(R.string.ui_recent_stock)) {
                TextButton(onClick = all, colors = actionColors) { Text(strings.get(R.string.ui_view_all)) }
            }
            Column {
                if (overview.isEmpty()) {
                    MewEmptyState(strings.get(R.string.ui_no_items_yet), strings.get(R.string.ui_add_your_first_item_by_photo))
                }
                overview.forEachIndexed { index, item ->
                    key(item.id) {
                        if (index > 0) HorizontalDivider(color = HomeBackdrop.Stock.borderColor())
                        HomeStockRow(item, reminderDays) { open(item) }
                    }
                }
            }
        }

        reminderPreview?.let { V15ReminderSummary(it) { panel("提醒") } }
    }
}

@Composable
internal fun HomeSection(
    backdrop: HomeBackdrop,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = Color.Transparent,
        contentColor = colors.onSurface, border = BorderStroke(1.dp, backdrop.borderColor())) {
        Column(backdrop.paint().padding(padding), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
internal fun HomeSectionHeader(title: String, action: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).wrapContentHeight().semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        action?.invoke()
    }
}

@Composable
private fun HomeAddButton(icon: String, label: String, backdrop: HomeBackdrop, modifier: Modifier, action: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(12.dp)
    OutlinedButton(
        onClick = action, modifier = modifier.heightIn(min = 48.dp).clip(shape).then(backdrop.paint()), shape = shape,
        border = BorderStroke(1.dp, backdrop.borderColor()),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = ink),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
    ) {
        DesignGlyph(icon, Modifier.size(20.dp), ink)
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun HomeAssistantCard(ask: (String) -> Unit, open: () -> Unit) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var question by rememberSaveable { mutableStateOf("") }
    val hasQuestion = question.isNotBlank()
    fun submit() {
        focus.clearFocus()
        if (hasQuestion) {
            ask(question)
            question = ""
        } else open()
    }
    HomeSection(HomeBackdrop.Assistant, Modifier.testTag("home-assistant-card"),
        padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(strings.get(R.string.ui_mew_assistant), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            MewMascot(MewPose.Thinking, Modifier.size(width = 56.dp, height = 35.dp).testTag("home-assistant-mew"),
                description = null)
        }
        OutlinedTextField(
            question, { question = it }, modifier = Modifier.fillMaxWidth().testTag("home-assistant-input"),
            singleLine = true, shape = MaterialTheme.shapes.medium,
            textStyle = MaterialTheme.typography.bodyMedium,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colors.surfaceContainerLowest,
                unfocusedContainerColor = colors.surfaceContainerLowest,
                focusedPlaceholderColor = homeMutedInk,
                unfocusedPlaceholderColor = homeMutedInk,
            ),
            placeholder = {
                Text(strings.get(R.string.ui_ask_about_stock__add_items), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium)
            },
            keyboardOptions = KeyboardOptions(imeAction = if (hasQuestion) ImeAction.Send else ImeAction.Done),
            keyboardActions = KeyboardActions(onSend = { submit() }, onDone = { focus.clearFocus() }),
            trailingIcon = {
                TextButton(onClick = ::submit, modifier = Modifier.testTag("home-assistant-action"),
                    colors = ButtonDefaults.textButtonColors(contentColor = homeActionInk),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(strings.get(if (hasQuestion) R.string.ui_send else R.string.ui_home_ask_mew))
                }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val restockColors = ButtonDefaults.filledTonalButtonColors(
                containerColor = lerp(colors.primaryContainer, colors.surfaceContainerLowest, .32f),
                contentColor = colors.onPrimaryContainer,
            )
            val expiryColors = if (LocalLightDesign.current) {
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = lerp(colors.secondaryContainer, colors.surfaceContainerLowest, .32f),
                    contentColor = colors.onSecondaryContainer,
                )
            } else {
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = lerp(colors.tertiaryContainer, colors.surfaceContainerLowest, .22f),
                    contentColor = colors.onTertiaryContainer,
                )
            }
            val prompts = listOf(
                Triple(R.string.ui_expiring_soon, "哪些快过期了？", expiryColors),
                Triple(R.string.ui_restock, "需要补什么？", restockColors),
            )
            prompts.forEach { (label, prompt, promptColors) ->
                FilledTonalButton(onClick = { focus.clearFocus(); ask(prompt) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium,
                    colors = promptColors, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                    Text(strings.get(label), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun HomeStockRow(item: StockItem, reminderDays: Int, open: () -> Unit) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val status = item.status(reminderDays)
    val statusColor = when {
        status.expired -> colors.error
        status.attention && !LocalLightDesign.current -> colors.tertiary
        status.attention -> homeActionInk
        else -> homeMutedInk
    }
    val facts = buildList {
        add("${item.quantity.display()} ${item.unit}")
        if (item.location.isNotBlank()) add(item.location)
        if (item.expiry.isNotBlank()) add("${strings.get(R.string.ui_expiry_date)} ${item.expiry}")
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(10.dp))
        .semantics { role = Role.Button }.motionClickable(onClick = open).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(38.dp).background(colors.surfaceVariant, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            RingItemIllustration(item, Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.name, style = type.titleSmall, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(facts.joinToString(" · "), style = type.bodySmall, color = homeMutedInk,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(strings.label(status.label), Modifier.widthIn(max = 96.dp), style = type.labelMedium,
            color = statusColor, textAlign = TextAlign.End)
    }
}
