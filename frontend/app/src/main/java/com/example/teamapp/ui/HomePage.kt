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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = PageGutter, end = PageGutter, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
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
                        letterSpacing = if (strings.english) (-0.5).sp else 0.3.sp,
                        lineBreak = LineBreak.Heading,
                    ),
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
                    style = type.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            MewMascot(
                MewPose.Overview, Modifier.size(width = 90.dp, height = 57.dp),
                strings.get(R.string.ui_mew__your_stock_companion),
            )
        }

        HomeAssistantCard(ask = ask, open = { panel("AI 智能管家") })

        HomeSection(padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HomeAddButton("camera", strings.get(R.string.ui_photo), primary = true, Modifier.weight(1f)) { panel("拍照添加") }
                HomeAddButton("mic", strings.get(R.string.ui_voice), primary = false, Modifier.weight(1f)) { panel("语音添加") }
            }
        }

        HomeSection(Modifier.testTag("home-stock-overview")) {
            HomeSectionHeader(strings.get(R.string.ui_recent_stock)) {
                TextButton(onClick = all) { Text(strings.get(R.string.ui_view_all)) }
            }
            Column {
                if (overview.isEmpty()) {
                    MewEmptyState(strings.get(R.string.ui_no_items_yet), strings.get(R.string.ui_add_your_first_item_by_photo))
                }
                overview.forEachIndexed { index, item ->
                    key(item.id) {
                        if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                        HomeStockRow(item, reminderDays) { open(item) }
                    }
                }
            }
        }

        reminderPreview?.let { V15ReminderSummary(it) { panel("提醒") } }

        if (store.cloud.signedIn) {
            HomeSection(padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.tr("登记日期与阈值提醒", "Recorded dates & stock thresholds"),
                        Modifier.weight(1f), style = type.labelMedium, color = colors.onSurfaceVariant)
                    TextButton(onClick = { panel("关注概览") }) { Text(strings.tr("AI 关注概览", "AI overview")) }
                }
            }
        }
    }
}

@Composable
internal fun HomeSection(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    padding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = color,
        contentColor = colors.onSurface, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
internal fun HomeSectionHeader(title: String, action: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
private fun HomeAddButton(icon: String, label: String, primary: Boolean, modifier: Modifier, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (primary) colors.onPrimaryContainer else colors.primary
    val borderColor = if (LocalLightDesign.current && !primary) colors.outline else colors.outlineVariant
    OutlinedButton(
        onClick = action, modifier = modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (primary) colors.primaryContainer else Color.Transparent, contentColor = ink
        ),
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
    HomeSection(Modifier.testTag("home-assistant-card"), color = colors.surfaceContainerHigh,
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
                focusedContainerColor = colors.surfaceContainerLow,
                unfocusedContainerColor = colors.surfaceContainerLow,
            ),
            placeholder = {
                Text(strings.get(R.string.ui_ask_about_stock__add_items), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium)
            },
            keyboardOptions = KeyboardOptions(imeAction = if (hasQuestion) ImeAction.Send else ImeAction.Done),
            keyboardActions = KeyboardActions(onSend = { submit() }, onDone = { focus.clearFocus() }),
            trailingIcon = {
                TextButton(onClick = ::submit, modifier = Modifier.testTag("home-assistant-action"),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(strings.get(if (hasQuestion) R.string.ui_send else R.string.ui_home_ask_mew))
                }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val promptColors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
            )
            val prompts = listOf(R.string.ui_expiring_soon to "哪些快过期了？", R.string.ui_restock to "需要补什么？")
            prompts.forEach { (label, prompt) ->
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
        status.attention -> colors.secondary
        else -> colors.onSurfaceVariant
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
            Text(facts.joinToString(" · "), style = type.bodySmall, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(strings.label(status.label), Modifier.widthIn(max = 96.dp), style = type.labelMedium,
            color = statusColor, textAlign = TextAlign.End)
    }
}
