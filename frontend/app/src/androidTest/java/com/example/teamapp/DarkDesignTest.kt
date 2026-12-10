package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.PhotoScanFlow
import com.example.teamapp.ui.theme.TeamAppTheme
import java.time.LocalDate
import org.junit.*
import org.junit.runner.RunWith

/** All mutations are confined to a dedicated test preferences file. */
@RunWith(AndroidJUnit4::class)
class DarkDesignTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var context: Context
    private lateinit var store: InventoryStore
    private lateinit var milk: StockItem

    @Before fun setup() {
        context = isolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        clearPreferences()
        store = InventoryStore(context)
        store.updateAppearance("深色")
        milk = StockItem(name = "测试纯牛奶", quantity = 1.0, unit = "盒", location = "冰箱", minimum = 3.0, expiry = LocalDate.now().plusDays(2).toString())
        store.saveItem(milk)
        store.saveItem(StockItem(name = "测试全麦面包", quantity = 2.0, unit = "袋", expiry = LocalDate.now().minusDays(2).toString()))
        store.saveItem(StockItem(name = "测试洗衣液", quantity = 1.0, unit = "瓶", category = "日用品", location = "阳台", minimum = 2.0))
    }

    @After fun cleanup() { clearPreferences() }

    private fun isolatedContext(base: Context): Context = object : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences("dark_design_test_$name", mode)
    }

    private fun clearPreferences() {
        listOf("magicvvu_v1", "mewstow_media_drafts_v1").forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun launch() {
        compose.setContent { TeamAppTheme(darkTheme = store.appearance != "浅色") { MagicApp(store) } }
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        // MuMu's renderer presents frames after Compose becomes idle.
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        android.os.SystemClock.sleep(500)
        val folder = context.cacheDir.resolve("dark-design-verification").apply { mkdirs() }
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        folder.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun tabsSearchFilterDetailAndRemindersUseRealRecords() {
        launch()
        compose.onNodeWithContentDescription("Mew 库存管家").assertExists()
        compose.onNodeWithText("欢迎回家").assertIsDisplayed()
        compose.onNodeWithText("种待关注", substring = true).assertDoesNotExist()
        compose.onNodeWithText("依据本机库存").assertDoesNotExist()
        screenshot("home-fixture")
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        screenshot("inventory-fixture")
        compose.onNodeWithTag("ring-category-日用品").performClick()
        compose.onNodeWithTag("ring-selected-info").assertContentDescriptionEquals("已选中物品：测试洗衣液")
        compose.onNodeWithTag("ring-position").assertTextEquals("1 / 1")
        compose.onNodeWithTag("ring-category-全部").performClick()
        compose.onNodeWithTag("ring-search-toggle").performClick()
        compose.onNodeWithTag("ring-search").performTextInput("测试纯牛奶")
        compose.onNodeWithTag("ring-selected-info").performClick()
        compose.onNodeWithTag("product-detail-minimum").assert(
            hasAnyDescendant(hasText("最低库存")) and hasAnyDescendant(hasText("3 盒"))
        )
        screenshot("detail-fixture")
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithContentDescription("库存提醒").performClick()
        compose.onAllNodesWithText("测试全麦面包").onFirst().assertExists()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
        screenshot("profile-fixture")
        compose.onNodeWithText("关于 Mewstow").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Mewstow").assertIsDisplayed()
        compose.onNodeWithText("猫又 Nekomata · 昵称 Mew").assertExists()
        screenshot("about-mewstow")
        compose.runOnIdle { Assert.assertEquals(4, store.items.size) }
    }

    @Test fun purchaseStillValidatesActualQuantityBeforeUpdatingStock() {
        store.plan(milk.id, 2.0)
        launch()
        compose.onNodeWithText("清单", useUnmergedTree = true).performClick()
        screenshot("shopping-fixture")
        compose.onNodeWithText("购买入库").performScrollTo().performClick()
        screenshot("purchase-fixture")
        compose.onNodeWithText("确认入库").performClick()
        compose.onNodeWithText("请输入有效正数").assertExists()
        compose.onNodeWithTag("purchase-received-stamp").assertDoesNotExist()
        compose.runOnIdle { Assert.assertEquals(1.0, store.items.first { it.id == milk.id }.quantity, 0.0) }
        compose.onNodeWithText("实际购入数量（盒）").performTextInput("1")
        val stamp = compose.onNodeWithTag("purchase-received-stamp")
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("确认入库").performClick()
            for (frame in 1..20) {
                if (stamp.isDisplayed()) break
                compose.mainClock.advanceTimeBy(48)
            }
            compose.mainClock.advanceTimeBy(210)
            stamp.assertIsDisplayed()
            screenshot("shopping-stamp-dark")
            compose.mainClock.advanceTimeBy(720)
            stamp.assertDoesNotExist()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle {
            Assert.assertEquals(listOf(1.0, 1.0), store.items.filter { it.name == milk.name }.map(StockItem::quantity))
            Assert.assertTrue(store.purchases.isEmpty())
        }
    }

    @Test fun cancelledPhotoAndManualEntryDoNotChangeStock() {
        val inventoryBefore = store.items.toList()
        compose.setContent {
            val activityContext = LocalContext.current
            val testContext = remember(activityContext) { isolatedContext(activityContext) }
            var open by remember { mutableStateOf(true) }
            CompositionLocalProvider(LocalContext provides testContext) {
                TeamAppTheme(darkTheme = true) {
                    if (open) PhotoScanFlow(store, {}, close = { open = false })
                }
            }
        }
        screenshot("photo-fixture")
        compose.onNodeWithText("手动填写").performClick()
        compose.onNodeWithText("核对入库").performScrollTo().performClick()
        screenshot("manual-fixture")
        compose.onNodeWithTag("photo-name").performTextInput("取消测试")
        repeat(2) { compose.onNodeWithText("返回").performClick() }
        compose.onNodeWithTag("photo-scan-flow").assertDoesNotExist()
        compose.runOnIdle { Assert.assertEquals(inventoryBefore, store.items) }
    }

    @Test fun appearanceSwitchKeepsCurrentPanelAndInventory() {
        val inventoryBefore = store.items.toList()
        launch()
        compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
        compose.onNodeWithText("通用设置").performScrollTo().performClick()
        screenshot("settings-fixture")
        compose.onNodeWithText("外观模式", substring = true).performClick()
        compose.onNodeWithText("浅色").performClick()
        compose.runOnIdle { Assert.assertEquals("浅色", store.appearance) }
        compose.onNodeWithText("外观模式", substring = true).performClick()
        compose.onNodeWithText("深色").performClick()
        compose.runOnIdle {
            Assert.assertEquals("深色", store.appearance)
            Assert.assertEquals(inventoryBefore, store.items)
        }
        compose.onNodeWithText("界面语言").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("profile-household-card").assertExists()
    }
}
