package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.ring.InventoryReceiveDialog
import com.example.teamapp.ui.ring.InventoryRecordEditor
import com.example.teamapp.ui.theme.TeamAppTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class InventoryExpiryWheelUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var context: Context
    private lateinit var store: InventoryStore
    private lateinit var item: StockItem
    private val preferenceNames = listOf("magicvvu_v1", "magicvvu_cloud_credentials", "magicvvu_cloud_cache")

    @Before fun setup() {
        context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("inventory_expiry_wheel_test_$name", mode)
        }
        clearTestPreferences()
        store = InventoryStore(context)
        store.saveItem(StockItem(name = "牛奶", unit = "盒", quantity = 1.0, location = "冰箱", expiry = "2028-01-31"))
        item = store.items.single()
    }

    @After fun cleanup() = clearTestPreferences()

    @Test fun receiptAppliesTheChosenDateOnlyToNewPreviewRecords() {
        val saved = store.export()
        compose.setContent {
            AppLanguageProvider("zh-CN") {
                TeamAppTheme(darkTheme = true) {
                    var showing by remember { mutableStateOf(true) }
                    if (showing) InventoryReceiveDialog(store, item, dismiss = { showing = false })
                }
            }
        }

        compose.onNodeWithTag("inventory-receive-expiry").performScrollTo()
        compose.onNodeWithText("有效期").assertExists()
        compose.onNodeWithText("未设置").assertExists()
        chooseExpiryOnWheel(compose, LocalDate.of(2028, 2, 29))
        compose.onNodeWithTag("expiry-wheel-clear").performScrollTo().performClick()
        compose.onNodeWithText("未设置").assertExists()
        compose.onNodeWithTag("inventory-receive-expiry").performScrollTo()
        chooseExpiryOnWheel(compose, LocalDate.of(2028, 2, 29))
        compose.onNodeWithTag("inventory-receive-quantity").performScrollTo().performTextReplacement("2")
        compose.onNodeWithTag("inventory-receive-confirm").performClick()
        compose.onNodeWithTag("inventory-receive-dialog").assertDoesNotExist()

        compose.runOnIdle {
            val records = store.inventoryPreviews.preview(store.inventoryPreviewScope, item).records
            assertEquals(listOf("2028-01-31", "2028-02-29", "2028-02-29"), records.map { it.expiryDate })
            assertEquals(saved, store.export())
        }
    }

    @Test fun recordEditorRetainsExistingDateOnCancelAndSavesWheelSelection() {
        val saved = store.export()
        val record = store.inventoryPreviews.preview(store.inventoryPreviewScope, item).records.single()
        var showing by mutableStateOf(true)
        compose.setContent {
            AppLanguageProvider("zh-CN") {
                TeamAppTheme(darkTheme = false) {
                    if (showing) InventoryRecordEditor(store, item, record, number = 1, dismiss = { showing = false })
                }
            }
        }

        compose.onNodeWithTag("inventory-preview-record-expiry").performScrollTo()
        compose.onNodeWithTag("expiry-wheel-day-31").assertIsSelected()
        compose.onNodeWithTag("expiry-wheel-month-2").performClick()
        compose.onNodeWithTag("expiry-wheel-day-29").assertIsSelected()
        compose.onNodeWithTag("inventory-preview-record-cancel").performClick()
        compose.onNodeWithTag("inventory-preview-record-editor").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(record, store.inventoryPreviews.preview(store.inventoryPreviewScope, item).records.single())
            showing = true
        }

        compose.onNodeWithTag("inventory-preview-record-expiry").performScrollTo()
        compose.onNodeWithTag("expiry-wheel-day-31").assertIsSelected()
        compose.onNodeWithTag("expiry-wheel-month-2").performClick()
        compose.onNodeWithTag("expiry-wheel-day-29").assertIsSelected()
        compose.onNodeWithTag("inventory-preview-record-save").performClick()
        compose.onNodeWithTag("inventory-preview-record-editor").assertDoesNotExist()

        compose.runOnIdle {
            val after = store.inventoryPreviews.preview(store.inventoryPreviewScope, item).records.single()
            assertEquals(record.copy(expiryDate = "2028-02-29"), after)
            assertEquals(saved, store.export())
        }
    }

    private fun clearTestPreferences() {
        preferenceNames.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }
}
