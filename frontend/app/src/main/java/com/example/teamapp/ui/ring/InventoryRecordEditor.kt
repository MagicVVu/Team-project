package com.example.teamapp.ui.ring

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.teamapp.R
import com.example.teamapp.data.*
import com.example.teamapp.ui.ExpiryDateField
import com.example.teamapp.ui.StorageLocationChoice
import com.example.teamapp.ui.i18n.rememberUiStrings
import java.time.LocalDate
import java.time.YearMonth

/** Edits the selected preview record only. No parent item save or location persistence. */
@Composable
internal fun InventoryRecordEditor(store: InventoryStore, item: StockItem, record: InventoryPreviewRecord,
    number: Int, dismiss: () -> Unit) {
    val s = rememberUiStrings()
    val scope = store.inventoryPreviewScope
    val focus = LocalFocusManager.current
    var location by rememberSaveable(scope, item.id, record.id) { mutableStateOf(record.location) }
    var expiry by rememberSaveable(scope, item.id, record.id) { mutableStateOf(record.expiryDate) }
    var opened by rememberSaveable(scope, item.id, record.id) { mutableStateOf(record.openedAt) }
    var pickingOpened by rememberSaveable(scope, item.id, record.id) { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxHeight).testTag("inventory-preview-record-editor"),
                shape = MaterialTheme.shapes.extraLarge) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.get(R.string.ui_preview_edit_record), style = MaterialTheme.typography.titleLarge)
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(s.get(R.string.ui_preview_piece_title, item.name, number), style = MaterialTheme.typography.titleMedium)
                        Box(Modifier.testTag("inventory-preview-record-location")) {
                            StorageLocationChoice(store, location) { location = it }
                        }
                        ExpiryDateField(
                            value = expiry.orEmpty(),
                            onValueChange = { expiry = it.takeIf(String::isNotBlank) },
                            modifier = Modifier.testTag("inventory-preview-record-expiry"),
                        )
                        OutlinedButton(onClick = { focus.clearFocus(); pickingOpened = true }, modifier = Modifier.fillMaxWidth().testTag("inventory-preview-record-opened")) {
                            Text(s.get(R.string.ui_preview_opened, opened ?: s.get(R.string.ui_preview_not_recorded)))
                        }
                        TextButton(onClick = { opened = null }, modifier = Modifier.testTag("inventory-preview-record-clear-opened")) { Text(s.get(R.string.ui_preview_clear_opened)) }
                        Text(s.get(R.string.ui_preview_session_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (failed) Text(s.get(R.string.ui_preview_record_error), color = MaterialTheme.colorScheme.error)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = dismiss, modifier = Modifier.weight(1f).testTag("inventory-preview-record-cancel")) { Text(s.get(R.string.ui_cancel)) }
                        Button(onClick = {
                            if (store.inventoryPreviews.updateRecord(scope, item.id, record.id, location, expiry, opened)) dismiss() else failed = true
                        }, enabled = location.isNotBlank(), modifier = Modifier.weight(1f).testTag("inventory-preview-record-save")) { Text(s.get(R.string.ui_save_changes)) }
                    }
                }
            }
        }
    }
    if (pickingOpened) {
        InventoryOpenedDateDialog(opened, dismiss = { pickingOpened = false }) {
            opened = it.toString()
            pickingOpened = false
        }
    }
}

@Composable
private fun InventoryOpenedDateDialog(current: String?, dismiss: () -> Unit, selected: (LocalDate) -> Unit) {
    val s = rememberUiStrings()
    val initial = remember(current) { current?.let { runCatching { LocalDate.parse(it) }.getOrNull() } }
    var month by remember { mutableStateOf(YearMonth.from(initial ?: LocalDate.now())) }
    var selection by remember { mutableStateOf(initial) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(onDismissRequest = dismiss,
        title = { Text(s.get(R.string.ui_preview_opened_label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { month = month.minusMonths(1) }, modifier = Modifier.testTag("inventory-opened-previous")) { Text(s.get(R.string.ui_preview_previous_month)) }
                    Text(month.toString(), modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    TextButton(onClick = { month = month.plusMonths(1) }, modifier = Modifier.testTag("inventory-opened-next")) { Text(s.get(R.string.ui_preview_next_month)) }
                }
                Row(Modifier.fillMaxWidth()) {
                    s.get(R.string.ui_preview_weekdays).split(",").forEach { label ->
                        Text(label, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                val leading = month.atDay(1).dayOfWeek.value % 7
                repeat((leading + month.lengthOfMonth() + 6) / 7) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { weekday ->
                            val day = week * 7 + weekday - leading + 1
                            if (day !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(40.dp))
                            else {
                                val date = month.atDay(day)
                                OutlinedButton(onClick = { selection = date }, modifier = Modifier.weight(1f).height(40.dp)
                                    .testTag("inventory-opened-$date"), contentPadding = PaddingValues(0.dp),
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    border = if (selection == date) androidx.compose.foundation.BorderStroke(1.dp, colors.primary) else null,
                                    colors = ButtonDefaults.outlinedButtonColors(containerColor = if (selection == date) colors.primaryContainer else colors.surface)) {
                                    Text(day.toString(), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                Text(selection?.toString() ?: s.get(R.string.ui_not_set), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { selection?.let(selected) }, enabled = selection != null,
            modifier = Modifier.testTag("inventory-opened-date-confirm")) { Text(s.get(R.string.ui_preview_choose_date)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(s.get(R.string.ui_cancel)) } })
}
