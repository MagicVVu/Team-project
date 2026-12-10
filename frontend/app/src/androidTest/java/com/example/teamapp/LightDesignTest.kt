package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.V15Reminder
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.Home
import com.example.teamapp.ui.MewPose
import com.example.teamapp.ui.MewPoseKey
import com.example.teamapp.ui.ring.StockQuantityFlip
import com.example.teamapp.ui.ring.StockQuantityPlate
import com.example.teamapp.ui.ring.rememberStockQuantityFlip
import com.example.teamapp.ui.theme.TeamAppTheme
import org.junit.*
import org.junit.runner.RunWith
import java.time.LocalDate

/** Test fixtures use a separate preferences file and never clear the user's inventory. */
@RunWith(AndroidJUnit4::class)
class LightDesignTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var context: Context
    private lateinit var store: InventoryStore
    private lateinit var milk: StockItem

    @Before fun setup() {
        context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("light_design_test_$name", mode)
        }
        context.getSharedPreferences("magicvvu_v1", Context.MODE_PRIVATE).edit().clear().commit()
        store = InventoryStore(context)
        milk = StockItem(name = "测试纯牛奶", quantity = 1.0, unit = "盒", location = "冰箱", minimum = 3.0)
        store.saveItem(milk)
    }

    @After fun cleanup() {
        context.getSharedPreferences("magicvvu_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun launch(dark: Boolean = false) {
        compose.setContent { TeamAppTheme(darkTheme = dark) { MagicApp(store) } }
    }

    private fun waitForSnackbarToClear(message: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(message).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        // MuMu can still be presenting the window transition after Compose is idle.
        android.os.SystemClock.sleep(450)
        val folder = context.cacheDir.resolve("light-design-verification").apply { mkdirs() }
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        folder.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun homeAssistantOpensWhenBlankAndSendsDraftAfterThemeSwitch() {
        val dark = mutableStateOf(false)
        val opened = mutableListOf<String>()
        val sent = mutableListOf<String>()
        val reminderPreview = listOf(
            V15Reminder("home-reminder", milk.id, milk.name, "item", "DATE_NEAR_EXPIRY", "unread", "", 1),
        )
        compose.setContent {
            TeamAppTheme(darkTheme = dark.value) {
                Home(store, {}, {}, { opened += it }, { sent += it }, reminderPreview)
            }
        }
        val mascot = compose.onNodeWithTag("home-assistant-mew", useUnmergedTree = true)
        val assistant = compose.onNodeWithTag("home-assistant-card", useUnmergedTree = true).assert(
            hasAnyDescendant(hasTestTag("home-assistant-mew")) and hasAnyDescendant(hasTestTag("home-assistant-input"))
        )
        mascot.assertIsDisplayed().assert(SemanticsMatcher.expectValue(MewPoseKey, MewPose.Thinking.name))
        compose.onNodeWithText("和 Mew 一起查库存，看看哪些快到期、哪些该补货。").assertIsDisplayed()
        val stock = compose.onNodeWithTag("home-stock-overview").getUnclippedBoundsInRoot()
        val reminders = compose.onNodeWithTag("home-reminders").getUnclippedBoundsInRoot()
        val assistantBottom = assistant.getUnclippedBoundsInRoot().bottom
        val addLabels = listOf("拍照添加", "语音添加")
        addLabels.forEach { label ->
            val button = compose.onNodeWithText(label).getUnclippedBoundsInRoot()
            Assert.assertTrue(
                "$label should be between the assistant and inventory",
                button.top >= assistantBottom && button.bottom <= stock.top,
            )
        }
        Assert.assertTrue("Inventory should be above today's reminders", stock.bottom <= reminders.top)
        val stockTitle = compose.onNodeWithText("库存概览").getUnclippedBoundsInRoot()
        val remindersTitle = compose.onNodeWithText("今日提醒").getUnclippedBoundsInRoot()
        Assert.assertEquals("Title left inset", (stockTitle.left - stock.left).value,
            (remindersTitle.left - reminders.left).value, 0.5f)
        Assert.assertEquals("Title top inset", (stockTitle.top - stock.top).value,
            (remindersTitle.top - reminders.top).value, 0.5f)
        screenshot("home-sections-light")
        val action = compose.onNodeWithTag("home-assistant-action")
        val field = compose.onNodeWithTag("home-assistant-input")
        action.assertTextEquals("问问 Mew").performClick()
        compose.runOnIdle {
            Assert.assertEquals(listOf("AI 智能管家"), opened)
            Assert.assertTrue(sent.isEmpty())
        }
        field.performTextInput("查看临期库存")
        compose.runOnIdle { dark.value = true }
        field.assertTextContains("查看临期库存")
        action.assertTextEquals("发送").performClick()
        compose.runOnIdle {
            Assert.assertEquals(listOf("查看临期库存"), sent)
            Assert.assertEquals(1, opened.size)
        }
        action.assertTextEquals("问问 Mew")
        mascot.assertIsDisplayed()
        screenshot("home-sections-dark")
        compose.onNodeWithText("临期物品").performClick()
        compose.onNodeWithText("补货建议").performClick()
        compose.onNodeWithTag("v15-open-reminders").performScrollTo().performClick()
        addLabels.forEach { label -> compose.onNodeWithText(label).performScrollTo().performClick() }
        compose.runOnIdle {
            Assert.assertEquals(listOf("查看临期库存", "哪些快过期了？", "需要补什么？"), sent)
            Assert.assertEquals(listOf("AI 智能管家", "提醒") + addLabels, opened)
        }
    }

    @Test fun lightTabsDetailAndProfileKeepTheirActions() {
        launch()
        compose.onNodeWithContentDescription("Mewstow").assertIsDisplayed()
        compose.onNodeWithText("欢迎回家").assertIsDisplayed()
        compose.onNodeWithText("种待关注", substring = true).assertDoesNotExist()
        compose.onNodeWithText("依据本机库存").assertDoesNotExist()
        screenshot("home-welcome-light")
        listOf("首页", "库存", "清单", "我的").forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertExists() }
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        screenshot("stock-ring-fixture")
        compose.onNodeWithText("查看详情 →").assertDoesNotExist()
        compose.onNodeWithTag("ring-info-icon", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("ring-selected-info").performClick()
        compose.onNodeWithTag("product-detail-minimum").assert(
            hasAnyDescendant(hasText("最低库存")) and hasAnyDescendant(hasText("3 盒"))
        )
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
        compose.onNodeWithText("圆环库存测试").assertDoesNotExist()
        compose.onNodeWithText("库存规则").assertDoesNotExist()
        compose.onNodeWithTag("profile-household-card").performScrollTo().performClick()
        compose.onNodeWithText("库存规则").performScrollTo().performClick()
        compose.onNodeWithText("提前提醒天数").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("通用设置").performScrollTo().performClick()
        compose.onNodeWithText("外观模式", substring = true).assertExists()
    }

    @Test fun ringUsesRealInventoryAndSearchFiltersWithoutChangingData() {
        launch()
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-position").assertTextEquals("1 / 1")
        compose.onNodeWithText("圆环测试设置").assertDoesNotExist()
        screenshot("stock-ring-fixture")
        compose.onNodeWithTag("ring-selected-info").performClick()
        compose.onNodeWithTag("product-detail-minimum").assert(
            hasAnyDescendant(hasText("最低库存")) and hasAnyDescendant(hasText("3 盒"))
        )
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithTag("ring-search-toggle").performClick()
        compose.onNodeWithTag("ring-search").performTextInput("纯牛奶")
        compose.onNodeWithTag("ring-position").assertTextEquals("1 / 1")
        compose.onNodeWithTag("ring-add").performClick()
        compose.onNodeWithTag("ring-category-日用品").performClick()
        compose.onNodeWithText("没有找到匹配的物品").assertIsDisplayed()
        compose.runOnIdle { Assert.assertEquals(1, store.items.size) }
    }

    @Test fun purchaseStillRequiresConfirmedActualQuantity() {
        store.plan(milk.id, 2.0)
        launch()
        compose.onNodeWithText("清单", useUnmergedTree = true).performClick()
        screenshot("shopping-fixture")
        compose.onNodeWithContentDescription("测试纯牛奶的更多操作").performClick()
        compose.onNodeWithText("调整数量").performClick()
        compose.onNodeWithText("调整采购数量").assertExists()
        compose.onNodeWithText("关闭").performClick()
        compose.runOnIdle { Assert.assertEquals(2.0, store.purchases.single().quantity, 0.0) }
        compose.onNodeWithContentDescription("测试纯牛奶的更多操作").performClick()
        compose.onNodeWithText("移除").performClick()
        compose.runOnIdle {
            Assert.assertTrue(store.purchases.isEmpty())
            Assert.assertEquals(1.0, store.items.single().quantity, 0.0)
            store.plan(milk.id, 2.0)
        }
        compose.onNodeWithText("购买入库").performScrollTo().performClick()
        compose.onNodeWithText("确认入库").performClick()
        compose.onNodeWithText("请输入有效正数").assertExists()
        compose.onNodeWithTag("purchase-received-stamp").assertDoesNotExist()
        compose.runOnIdle { Assert.assertEquals(1.0, store.items.single().quantity, 0.0) }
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
            stamp.assertContentDescriptionEquals("已入库").assertIsDisplayed()
            compose.onNodeWithText("购买入库").assertDoesNotExist()
            screenshot("shopping-stamp-light")
            compose.mainClock.advanceTimeBy(720)
            stamp.assertDoesNotExist()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle {
            Assert.assertEquals(listOf(1.0, 1.0), store.items.filter { it.name == milk.name }.map(StockItem::quantity))
            Assert.assertTrue(store.purchases.isEmpty())
        }
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-position").assertTextEquals("1 / 1")
    }

    @Test fun guestCategoryKeepsBothItemsWithASharedPrefix() {
        store.clear()
        store.saveItem(StockItem(name = "儿童牛奶", quantity = 1.0, unit = "盒"))
        store.saveItem(StockItem(name = "儿童牙刷", quantity = 1.0, unit = "支", category = "日用品"))
        launch()
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-position").assertTextEquals("1 / 2")
        compose.onNodeWithTag("ring-category-日用品").performClick()
        compose.onNodeWithTag("ring-info-name", useUnmergedTree = true).assertTextEquals("儿童牙刷")
        compose.onNodeWithTag("ring-position").assertTextEquals("1 / 1")
        screenshot("guest-category-fixed")
    }

    @Test fun guestRulesAndProductDetailsRestorePurchaseAndOpening() {
        store.rules(3, mapOf(milk.id to 0.0))
        launch()
        compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("profile-household-card").performScrollTo().performClick()
        compose.onNodeWithText("库存规则").performScrollTo().performClick()
        compose.onNodeWithText("测试纯牛奶最低库存").performScrollTo().performTextReplacement("3")
        compose.onNodeWithText("保存规则").performScrollTo().performClick()
        compose.onNodeWithText("提前提醒天数").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("清单", useUnmergedTree = true).performClick()
        val paper = compose.onNodeWithTag("shopping-paper-list")
        val recommendation = hasText("建议至少补充 2 盒", substring = true)
        paper.performScrollToNode(recommendation)
        compose.onNode(recommendation).assertIsDisplayed()
        screenshot("guest-restock-fixed")

        compose.runOnIdle { store.changeQuantity(milk.id, 1.0) }
        val newShortfall = hasText("建议至少补充 1 盒", substring = true)
        paper.performScrollToNode(newShortfall)
        compose.onAllNodes(newShortfall).assertCountEquals(1)
        val second = store.items.last()

        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-selected-info").performClick()
        val detail = compose.onNodeWithTag("product-inventory-detail")
        val openSecond = hasTestTag("open-item-${second.id}")
        waitForSnackbarToClear("规则已保存，库存状态已更新")
        val secondBatch = hasTestTag("product-batch-${second.id}")
        detail.performScrollToNode(secondBatch)
        compose.onNode(secondBatch).performTouchInput { swipeLeft(durationMillis = 250) }
        compose.onNode(openSecond).performClick()
        compose.onNode(openSecond).assertDoesNotExist()
        compose.runOnIdle {
            val reopened = InventoryStore(context).items
            Assert.assertEquals(2, reopened.size)
            Assert.assertTrue(reopened.first { it.id == milk.id }.openedAt.isBlank())
            Assert.assertEquals(java.time.LocalDate.now().toString(), reopened.first { it.id == second.id }.openedAt)
        }
        val plan = hasTestTag("product-purchase-plan")
        detail.performScrollToNode(plan)
        compose.onNode(plan).assertTextEquals("加入清单").performClick()
        compose.onNodeWithText("当前库存 2 盒").assertExists()
        compose.onNodeWithText("确认保存").performClick()
        compose.runOnIdle { Assert.assertEquals(1.0, store.purchases.single().quantity, 0.0) }
        compose.onNode(plan).assertTextEquals("已在清单 · 调整")
        screenshot("guest-detail-fixed")
        compose.onNode(plan).performClick()
        compose.onNodeWithText("确认保存").performClick()
        compose.runOnIdle { Assert.assertEquals(1, store.purchases.size) }

        compose.runOnIdle { store.changeQuantity(milk.id, 1.0) }
        compose.onNodeWithText("清单", useUnmergedTree = true).performClick()
        val stocked = hasText("目前没有低于最低库存的物品。")
        paper.performScrollToNode(stocked)
        compose.onNode(stocked).assertIsDisplayed()
    }

    @Test fun shoppingPaperKeepsNewEntriesReachableAcrossThemes() {
        val dark = mutableStateOf(false)
        val examples = listOf("纯牛奶", "全麦面包", "抽纸", "洗衣液", "五号电池", "洗洁精")
        val items = (1..30).map { number ->
            StockItem(name = examples.getOrNull(number - 1) ?: "待采购测试 $number", quantity = 1.0, unit = "件")
        }
        items.take(6).forEach { store.saveItem(it); store.plan(it.id, 1.0) }
        compose.setContent { TeamAppTheme(darkTheme = dark.value) { MagicApp(store) } }
        compose.onNodeWithText("清单", useUnmergedTree = true).performClick()
        compose.onNodeWithText("待采购").assertIsDisplayed()
        compose.onNodeWithTag("shopping-heading-underline").assertIsDisplayed()
        compose.onNodeWithText("6 项").assertIsDisplayed()
        screenshot("shopping-paper-light-6")
        compose.runOnIdle { dark.value = true }
        compose.onNodeWithText("6 项").assertIsDisplayed()
        compose.onNodeWithTag("shopping-heading-underline").assertIsDisplayed()
        screenshot("shopping-paper-dark-6")

        compose.runOnIdle {
            items.drop(6).forEach { store.saveItem(it); store.plan(it.id, 1.0) }
        }
        compose.onNodeWithText("30 项").assertIsDisplayed()
        val last = items.last()
        compose.onNodeWithTag("shopping-paper-list").performScrollToKey("purchase-${last.id}")
        compose.onNodeWithText(last.name).assertIsDisplayed()
        compose.onNodeWithContentDescription("${last.name}的更多操作").performClick()
        compose.onNodeWithText("调整数量").assertIsDisplayed()
        compose.onNodeWithText("移除").performClick()
        compose.runOnIdle {
            Assert.assertEquals(29, store.purchases.size)
            Assert.assertTrue(store.items.any { it.id == last.id })
        }
        compose.onNodeWithTag("shopping-paper-list").performScrollToIndex(0)
        compose.onNodeWithText("29 项").assertIsDisplayed()
        screenshot("shopping-paper-dark-long")
    }

    @Test fun stockDetailAccentsFollowGuestActionsAcrossThemes() {
        store.changeQuantity(milk.id, 2.0)
        store.openLocalItem(milk.id, LocalDate.now().minusDays(3))
        val ids = store.items.map { it.id }
        val dark = mutableStateOf(false)
        compose.setContent { TeamAppTheme(darkTheme = dark.value) { MagicApp(store) } }
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-selected-info").performClick()
        val quantity = compose.onNodeWithTag("product-detail-quantity")
        val detail = compose.onNodeWithTag("product-inventory-detail")
        fun consume(id: String) {
            val batchTag = "product-batch-$id"
            detail.performScrollToNode(hasTestTag(batchTag))
            compose.onNodeWithTag(batchTag).performTouchInput { swipeLeft(durationMillis = 250) }
            compose.onNodeWithTag("consume-item-$id").performClick()
            compose.onNodeWithTag(batchTag).assertDoesNotExist()
        }
        quantity.assertTextEquals("3 盒")
        compose.onNodeWithText("该补货了").assertDoesNotExist()

        consume(ids.last())
        detail.performScrollToIndex(0)
        quantity.assertTextEquals("2 盒").assertIsDisplayed()
        compose.onNodeWithText("该补货了").assertIsDisplayed()
        screenshot("inventory-quantity-light")
        val aged = hasText("已开封 3 天")
        detail.performScrollToNode(aged)
        compose.onNode(aged).assertIsDisplayed()
        val open = hasTestTag("open-item-${ids[1]}")
        waitForSnackbarToClear("已消耗 ${milk.name}")
        val batchToOpen = hasTestTag("product-batch-${ids[1]}")
        detail.performScrollToNode(batchToOpen)
        compose.onNode(batchToOpen).performTouchInput { swipeLeft(durationMillis = 250) }
        compose.onNode(open).performClick()
        val today = hasText("今日开封")
        detail.performScrollToNode(today)
        compose.onNode(today).assertIsDisplayed()
        compose.runOnIdle { Assert.assertEquals(2, store.localProducts.single().count) }
        screenshot("inventory-opening-light")

        compose.runOnIdle { dark.value = true }
        compose.onNode(today).assertIsDisplayed()
        screenshot("inventory-opening-dark")
        detail.performScrollToIndex(0)
        quantity.assertTextEquals("2 盒").assertIsDisplayed()
        screenshot("inventory-quantity-dark")

        consume(ids.first())
        detail.performScrollToIndex(0)
        quantity.assertTextEquals("1 盒")
        waitForSnackbarToClear("已消耗 ${milk.name}")
        consume(ids[1])
        detail.assertDoesNotExist()
        compose.runOnIdle { Assert.assertTrue(store.localProducts.isEmpty()) }
    }

    @Test fun stockQuantityPlateTurnsOnlyWhenQuantityChanges() {
        val quantity = mutableStateOf("3")
        lateinit var flip: StockQuantityFlip
        compose.setContent {
            TeamAppTheme(darkTheme = false) {
                flip = rememberStockQuantityFlip(quantity.value)
                StockQuantityPlate(flip, "盒", Modifier.testTag("test-quantity-plate"))
            }
        }
        val plate = compose.onNodeWithTag("test-quantity-plate")
        plate.assertTextEquals("3 盒")
        compose.runOnIdle { Assert.assertEquals(1f, flip.progress.value, 0f) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { quantity.value = "2" }
            compose.mainClock.advanceTimeBy(120)
            compose.runOnIdle {
                Assert.assertEquals("3" to "2", flip.faces)
                Assert.assertTrue(flip.progress.value > 0f && flip.progress.value < 1f)
            }
            compose.mainClock.advanceTimeBy(350)
            compose.runOnIdle { Assert.assertEquals(1f, flip.progress.value, 0f) }
            plate.assertTextEquals("2 盒")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun cancelAddKeepsInventoryUntouched() {
        launch()
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-add").performClick()
        compose.onNodeWithText("物品名称 *").performTextInput("取消测试物品")
        compose.onNodeWithText("关闭").performClick()
        compose.runOnIdle { Assert.assertEquals(1, store.items.size) }
    }

    @Test fun darkModeKeepsExistingNavigationAndDetailActions() {
        launch(dark = true)
        compose.onNodeWithContentDescription("Mewstow").assertIsDisplayed()
        compose.onNodeWithText("Mew 助手").assertExists()
        screenshot("dark-home-fixture")
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-inventory-page").assertExists()
        compose.onNodeWithText("圆环").assertDoesNotExist()
        compose.onNodeWithTag("ring-selected-info").performClick()
        compose.onNodeWithTag("product-detail-minimum").assert(
            hasAnyDescendant(hasText("最低库存")) and hasAnyDescendant(hasText("3 盒"))
        )
    }
}
