package com.example.teamapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.display
import com.example.teamapp.data.localMinimum
import com.example.teamapp.data.nonNegativeNumber
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun HouseholdStockRules(store: InventoryStore, notify: (String) -> Unit) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val cloudMode = store.cloud.signedIn
    val helpTitle = strings.tr("库存规则说明", "About stock rules")
    var expanded by rememberSaveable(store.cloud.scopeKey) { mutableStateOf(false) }
    var helpOpen by rememberSaveable(store.cloud.scopeKey) { mutableStateOf(false) }
    var saving by remember(store.cloud.scopeKey) { mutableStateOf(false) }
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, colors.outlineVariant),
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceContainerLow),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !saving, role = Role.Button) { expanded = !expanded }
                .semantics { stateDescription = if (expanded) strings.tr("已展开", "Expanded") else strings.tr("已折叠", "Collapsed") }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.get(R.string.ui_stock_rules), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
                IconButton(
                    onClick = { helpOpen = true },
                    modifier = Modifier.size(48.dp).semantics { contentDescription = helpTitle },
                ) { DesignGlyph("help", Modifier.size(22.dp), colors.primary) }
            }
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null,
                modifier = Modifier.rotate(if (expanded) 180f else 0f), tint = colors.primary)
        }
        if (expanded) {
            HorizontalDivider(color = colors.outlineVariant)
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                var days by rememberSaveable { mutableStateOf(store.reminderDays.toString()) }
                val localProducts = if (cloudMode) emptyList() else store.localProducts
                val ruleItems = if (cloudMode) store.items else localProducts.map { product ->
                    product.batches.first().copy(minimum = product.localMinimum)
                }
                val minimumEdits = remember(store.cloud.scopeKey) { mutableStateMapOf<String, String>() }
                var error by remember { mutableStateOf("") }
                Field(strings.get(R.string.ui_days_before_expiry_to_alert), days, { days = it }, numeric = true)
                ruleItems.forEach { item -> key(item.id) {
                    Field(strings.get(R.string.ui_minimum_for, item.name),
                        minimumEdits[item.id] ?: item.minimum.display(), { minimumEdits[item.id] = it }, numeric = true)
                } }
                if (ruleItems.isEmpty()) Text(strings.get(R.string.ui_add_items_first_to_set_their))
                MotionErrorText(error)
                Button(onClick = {
                    val d = days.toIntOrNull()
                    val values = ruleItems.associate { item ->
                        val draft = minimumEdits[item.id]
                        item.id to if (draft == null) item.minimum else nonNegativeNumber(draft)
                    }
                    if (d == null || d !in 0..365 || values.values.any { it == null }) {
                        error = strings.tr("请核对天数与最低库存，不能填写负数或无效数字。", "Check the reminder days and minimum stock. Enter valid, nonnegative numbers.")
                        return@Button
                    }
                    val amounts = values.mapValues { requireNotNull(it.value) }
                    val itemMinimums = if (cloudMode) amounts else buildMap {
                        for (product in localProducts) {
                            val minimum = amounts[product.batches.first().id] ?: continue
                            product.batches.forEach { put(it.id, minimum) }
                        }
                    }
                    saving = true
                    scope.launch {
                        try {
                            store.rulesSynced(d, itemMinimums)
                            notify(strings.get(R.string.ui_rules_saved_and_stock_status_updated))
                            expanded = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: strings.tr("保存失败，请刷新核对", "Could not save. Refresh and try again.")
                        } finally {
                            saving = false
                        }
                    }
                }, enabled = !saving && !store.cloud.busy) { Text(strings.get(R.string.ui_save_rules)) }
            }
        }
    }
    if (helpOpen) {
        AlertDialog(
            onDismissRequest = { helpOpen = false },
            title = { Text(helpTitle) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(strings.get(R.string.ui_stock_is_low_when_the_quantity))
                    if (cloudMode) {
                        Text(strings.tr(
                            "此处修改登记阈值。AI 补货偏好请到库存详情 → 资料与盘点核对；修改阈值后请重新读取偏好来源。",
                            "This edits registered thresholds. Review AI preferences in Item details → Facts & verification, and refresh their source after changes.",
                        ))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { helpOpen = false }) { Text(strings.get(R.string.ui_close_2)) }
            },
        )
    }
}
