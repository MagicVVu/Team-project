package com.example.teamapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.example.teamapp.ui.theme.LocalLightDesign
import com.example.teamapp.ui.theme.PageGutter
import com.example.teamapp.R
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.ui.i18n.UiStrings
import com.example.teamapp.ui.i18n.rememberUiStrings

private fun UiStrings.locationItemCount(count: Int) = if (english) itemCount(count) else "$count 件物品"

@Composable
internal fun HouseholdLocationGrid(
    store: InventoryStore,
    inventoryByLocation: Map<String, List<StockItem>>,
    onOpen: (String) -> Unit,
    notify: (String) -> Unit
) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val light = LocalLightDesign.current
    val assets = LocalContext.current.assets
    val iconFont = remember(assets) { FontFamily(Font(ITEM_ICON_FONT_ASSET, assets)) }
    val iconMeasurer = rememberTextMeasurer()
    val locations = remember(store.locations, inventoryByLocation) {
        (store.locations.map { it.trim() } + inventoryByLocation.keys).filter { it.isNotEmpty() }.distinct()
    }
    var adding by rememberSaveable(store.cloud.scopeKey) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(strings.get(R.string.ui_storage_location), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        locations.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { place ->
                    // Icons from the bundled Phosphor Regular font (catalog.tsv).
                    val (glyph, warm) = when (place.lowercase()) {
                        "冰箱", "fridge", "refrigerator" -> "\uE5AA" to false // Snowflake
                        "厨房", "廚房", "kitchen" -> "\uE764" to true // Cooking pot
                        "储物柜", "儲物櫃", "cabinet", "storage cabinet" -> "\uE94E" to false // Dresser
                        "阳台", "陽台", "陽臺", "balcony" -> "\uEBAE" to true // Plant
                        else -> "\uE390" to false // Package
                    }
                    val badge = when {
                        !warm -> colors.primaryContainer
                        light -> colors.secondaryContainer
                        else -> colors.tertiaryContainer
                    }
                    val badgeInk = when {
                        !warm -> colors.onPrimaryContainer
                        light -> colors.onSecondaryContainer
                        else -> colors.onTertiaryContainer
                    }
                    OutlinedCard(
                        onClick = { onOpen(place) },
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("household-location-$place"),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = if (light) colors.surfaceContainerLowest else colors.surfaceContainerLow
                        )
                    ) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Canvas(Modifier.size(32.dp).background(badge, MaterialTheme.shapes.small)) {
                                val icon = iconMeasurer.measure(
                                    glyph, style = TextStyle(fontFamily = iconFont, fontSize = 20.dp.toSp())
                                )
                                drawText(icon, color = badgeInk, topLeft = Offset(
                                    center.x - icon.size.width / 2f, center.y - icon.size.height / 2f
                                ))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(place, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(strings.locationItemCount(inventoryByLocation[place].orEmpty().size),
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().testTag("household-location-add")) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(strings.get(R.string.ui_new_storage_location))
        }
    }
    if (adding) {
        var draft by rememberSaveable { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        val trimmed = draft.trim()
        val duplicate = trimmed in locations
        val message = when {
            trimmed.isEmpty() -> strings.get(R.string.ui_enter_a_location_name)
            duplicate -> strings.tr("此位置已存在", "This location already exists")
            else -> error
        }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(strings.get(R.string.ui_new_storage_location)) },
            text = {
                OutlinedTextField(value = draft, onValueChange = { draft = it; error = "" },
                    label = { Text(strings.tr("位置名称", "Location name")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("household-location-name"),
                    isError = duplicate || error.isNotEmpty(),
                    supportingText = if (message.isNotEmpty()) { { Text(message) } } else null)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        try {
                            store.addLocation(trimmed)
                            adding = false
                            notify(strings.get(R.string.ui_location_saved))
                        } catch (failure: Exception) {
                            error = if (strings.english) strings.get(R.string.ui_could_not_save)
                                else failure.message ?: strings.get(R.string.ui_could_not_save)
                        }
                    },
                    enabled = trimmed.isNotEmpty() && !duplicate,
                    modifier = Modifier.testTag("household-location-save")
                ) { Text(strings.tr("保存", "Save")) }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(strings.get(R.string.ui_cancel)) } }
        )
    }
}

@Composable
internal fun HouseholdLocationContents(items: List<StockItem>, onOpenItem: ((StockItem, Rect) -> Unit)?) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize().testTag("household-location-contents"),
        contentPadding = PaddingValues(horizontal = PageGutter, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(strings.locationItemCount(items.size), style = MaterialTheme.typography.titleMedium)
        }
        if (items.isEmpty()) item {
            Text(strings.tr("这里还没有在库物品", "No items are stored here yet"), color = colors.onSurfaceVariant)
        }
        items(items, key = { it.id }) { item ->
            var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
            val open = if (onOpenItem == null) Modifier else Modifier.clickable(role = Role.Button) {
                val origin = coordinates?.takeIf { it.isAttached }?.let { card ->
                    val screenPosition = card.positionOnScreen()
                    if (screenPosition.isSpecified) {
                        card.boundsInWindow().translate(screenPosition - card.positionInWindow())
                    } else Rect.Zero
                } ?: Rect.Zero
                onOpenItem(item, origin)
            }
            OutlinedCard(Modifier.fillMaxWidth().onGloballyPositioned { coordinates = it }) {
                Row(Modifier.fillMaxWidth().testTag("household-location-item-${item.id}").then(open).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                        val facts = listOf(strings.label(item.category), item.specification).filter { it.isNotBlank() }
                        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                        if (item.expiry.isNotBlank()) Text(strings.get(R.string.ui_expires, item.expiry),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    if (onOpenItem != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                        tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}
