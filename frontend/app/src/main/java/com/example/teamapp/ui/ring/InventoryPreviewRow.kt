package com.example.teamapp.ui.ring

import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.*
import com.example.teamapp.ui.AppMotion
import com.example.teamapp.ui.i18n.rememberUiStrings
import java.time.LocalDate

@Composable
internal fun InventoryPreviewRow(
    item: StockItem, record: InventoryPreviewRecord, number: Int, individual: Boolean, unit: String,
    expanded: Boolean, setExpanded: (Boolean) -> Unit, edit: () -> Unit, opened: () -> Unit,
    consumed: () -> Unit, modifier: Modifier = Modifier
) {
    val s = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val visibility = remember(record.id) { MutableTransitionState(true) }
    var removing by remember(record.id) { mutableStateOf(false) }
    LaunchedEffect(removing) { visibility.targetState = !removing }
    // Observe actual transition completion, including the device animator duration scale.
    LaunchedEffect(visibility.isIdle, visibility.currentState) {
        if (removing && visibility.isIdle && !visibility.currentState) consumed()
    }
    AnimatedVisibility(visibleState = visibility, modifier = modifier,
        enter = EnterTransition.None,
        exit = fadeOut(tween(300, easing = AppMotion.easing)) +
            shrinkVertically(tween(300, easing = AppMotion.easing), shrinkTowards = Alignment.Top) +
            slideOutHorizontally(tween(240, easing = AppMotion.easing)) { -it / 10 }) {
        InventorySwipeCard(
            id = record.id,
            expanded = expanded,
            setExpanded = setExpanded,
            swipeEnabled = individual,
            modifier = Modifier.padding(bottom = 12.dp).testTag("inventory-preview-record-${record.id}"),
            cardModifier = Modifier.testTag("inventory-preview-card-${record.id}"),
            removing = removing,
            actions = { fullyOpen ->
                @Composable fun Action(label: String, tag: String, available: Boolean = true,
                    background: Color, foreground: Color, action: () -> Unit) {
                    InventorySwipeAction(
                        label, fullyOpen, available, background, foreground, action,
                        modifier = Modifier.testTag("inventory-preview-action-$tag-${record.id}")
                            .semantics { contentDescription = s.get(R.string.ui_preview_record_action, label, item.name, number) },
                    )
                }
                Action(s.get(R.string.ui_edit), "edit", background = colors.surfaceVariant, foreground = colors.onSurfaceVariant) {
                    setExpanded(false); edit()
                }
                Action(s.get(if (record.openedAt == null) R.string.ui_preview_open else R.string.ui_preview_already_open), "open",
                    available = record.openedAt == null, background = colors.secondaryContainer, foreground = colors.onSecondaryContainer) {
                    setExpanded(false); opened()
                }
                Action(s.get(R.string.ui_preview_consume), "consume", background = colors.primaryContainer, foreground = colors.onPrimaryContainer) {
                    if (!removing) { removing = true; setExpanded(false) }
                }
            }
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(s.get(if (individual) R.string.ui_preview_piece_title else R.string.ui_preview_batch_title,
                    item.name, number), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                if (!individual) Text("${record.quantity.previewText()} $unit", color = colors.primary)
                Text(s.get(R.string.ui_preview_location, record.location.ifBlank { s.get(R.string.ui_not_set) }),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Text(s.get(R.string.ui_preview_expiry, record.expiryDate ?: s.get(R.string.ui_not_set)),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Text(s.get(R.string.ui_preview_opened, record.openedAt ?: s.get(R.string.ui_preview_not_recorded)),
                    style = MaterialTheme.typography.bodyMedium, color = if (record.openedAt == null) colors.onSurfaceVariant else colors.primary)
                if (record.openedAt != null) {
                    OpeningSticker(record.openedAt, LocalDate.now(), Modifier.testTag("preview-opening-${record.id}"))
                }
            }
        }
    }
}
