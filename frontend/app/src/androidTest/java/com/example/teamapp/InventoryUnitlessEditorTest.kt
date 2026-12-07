package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.*
import com.example.teamapp.ui.Editor
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.theme.TeamAppTheme
import org.junit.*

class InventoryUnitlessEditorTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val prefix = "unitless_${java.util.UUID.randomUUID()}_"
    private val preferences = mutableSetOf<String>()
    private val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            preferences += prefix + name
            return super.getSharedPreferences(prefix + name, mode)
        }
    }
    @After fun cleanup() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        preferences.forEach { base.getSharedPreferences(it, 0).edit().clear().commit() }
    }
    private fun show(store: InventoryStore, initial: StockItem? = null, draft: VoiceDraft? = null) {
        compose.setContent { AppLanguageProvider("zh-CN") { TeamAppTheme {
            Editor(store, initial, draft = draft, notify = {}, onSaved = {})
        } } }
        compose.onAllNodes(hasSetTextAction() and hasText("单位", substring = true)).assertCountEquals(0)
    }
    @Test fun addingThreeObjectsNeedsNoUnitInput() {
        val store = InventoryStore(context)
        show(store, draft = VoiceDraft("苹果", "3", "盒", "冰箱"))
        compose.onNodeWithTag("inventory-editor-confirm").performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.size == 3 }
        Assert.assertTrue(store.items.all { it.individualRecord && it.quantity == 1.0 && it.unit == "件" })
        Assert.assertTrue(store.items.all { it.purchasedAt == java.time.LocalDate.now().toString() })
    }
    @Test fun editingDoesNotRequireOrRewriteLegacyUnit() {
        val store = InventoryStore(context)
        store.saveItem(StockItem(name = "牛奶", quantity = 1.0, unit = "瓶", location = "冰箱", purchasedAt = "2026-10-01"))
        val item = store.items.single()
        show(store, initial = item)
        compose.onNodeWithTag("inventory-editor-confirm").performScrollTo().performClick()
        compose.waitForIdle()
        Assert.assertEquals("瓶", store.items.single().unit)
        Assert.assertEquals(item.id, store.items.single().id)
        Assert.assertEquals("2026-10-01", store.items.single().purchasedAt)
    }

    @Test fun inlineExpiryWheelSnapsToValidDatesAndSavesWithTheForm() {
        val store = InventoryStore(context)
        store.saveItem(StockItem(name = "牛奶", quantity = 1.0, unit = "瓶", location = "冰箱", expiry = "2028-01-31"))
        show(store, initial = store.items.single())
        val field = compose.onNodeWithTag("inventory-editor-expiry")

        field.performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("expiry-wheel-day-31").assertIsSelected()
        compose.onNodeWithTag("expiry-wheel-month").performTouchInput {
            swipeUp(startY = height * .55f, endY = height * .21f, durationMillis = 600)
        }
        compose.onNodeWithTag("expiry-wheel-month-2").assertIsSelected()
        compose.onNodeWithTag("expiry-wheel-day-29").assertIsSelected()
        compose.runOnIdle { Assert.assertEquals("2028-01-31", store.items.single().expiry) }
        val save = compose.onNodeWithTag("inventory-editor-confirm")
        save.performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.single().expiry == "2028-02-29" }

        compose.onNodeWithTag("expiry-wheel-clear").performScrollTo().performClick()
        compose.onNodeWithText("未设置").assertIsDisplayed()
        save.performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.single().expiry.isEmpty() }
    }

    @Test fun editingShowsStorageLocationButtonsAndSavesACustomSelection() {
        val store = InventoryStore(context)
        store.saveItem(StockItem(name = "牙刷", quantity = 1.0, unit = "支", location = "  旧书房  "))
        val initial = store.items.single()
        show(store, initial = initial)

        listOf("物品名称 *", "规格", "类别", "存放位置 *", "最低库存", "有效期").forEach { label ->
            compose.onNodeWithText(label).assertExists()
        }
        compose.onNodeWithText("编辑物品信息").assertDoesNotExist()
        compose.onNodeWithText("未确认前不会更改库存", substring = true).assertDoesNotExist()

        fun location(name: String) = compose.onNode(hasText(name) and hasClickAction())
        location("旧书房").performScrollTo().assertIsSelected()
        location("阳台").performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        location("旧书房").assertIsNotSelected()
        location("自定义位置").performScrollTo().performClick()
        compose.onNodeWithText("使用此位置").assertIsNotEnabled()
        compose.onNodeWithTag("custom-storage-location").performTextInput("  浴室置物架  ")
        compose.onNodeWithText("使用此位置").performClick()
        location("浴室置物架").performScrollTo().assertIsSelected()
        location("阳台").assertIsNotSelected()

        compose.onNodeWithTag("inventory-editor-confirm").performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.single().location == "浴室置物架" }
        val saved = InventoryStore(context).items.single()
        Assert.assertEquals(initial.id, saved.id)
        Assert.assertEquals("支", saved.unit)
        Assert.assertEquals("浴室置物架", saved.location)
    }

    @Test fun measuredVoiceInputBecomesOneObjectWithSpecification() {
        val store = InventoryStore(context)
        show(store, draft = VoiceDraft("肉", "500", "克", "冰箱"))
        compose.onNodeWithTag("inventory-editor-confirm").performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.isNotEmpty() }
        Assert.assertEquals(1, store.items.size)
        Assert.assertEquals("500克", store.items.single().specification)
    }

    @Test fun optionalSpecificationAndCustomLocationAreSaved() {
        val store = InventoryStore(context)
        show(store, draft = VoiceDraft("牙刷", "1", "件", "冰箱"))
        compose.onNodeWithText("规格（选填，如 500g/盒）").assertExists()
        compose.onNode(hasText("存放位置", substring = true) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("阳台").assertIsDisplayed()
        compose.onNodeWithText("自定义位置").performClick()
        compose.onNodeWithText("使用此位置").assertIsNotEnabled()
        compose.onNodeWithTag("custom-storage-location").performTextInput("  书房抽屉  ")
        compose.onNodeWithText("使用此位置").performClick()
        compose.onNode(hasText("书房抽屉", substring = true) and hasClickAction()).assertExists()
        compose.onNodeWithTag("inventory-editor-confirm").performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.isNotEmpty() }
        val saved = InventoryStore(context).items.single()
        Assert.assertEquals("书房抽屉", saved.location)
        Assert.assertEquals("", saved.specification)
    }
}
