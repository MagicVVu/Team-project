package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.*
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.ring.ProductInventoryDetail
import com.example.teamapp.ui.ring.RingInventoryPage
import com.example.teamapp.ui.theme.TeamAppTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs

class ProductRingIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val prefs = mutableSetOf<String>()
    private lateinit var context: Context
    private lateinit var store: InventoryStore
    private lateinit var api: InventoryFixtureApi

    @Before fun setup() {
        val prefix = "product_ring_${UUID.randomUUID()}_"
        context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                prefs += prefix + name
                return super.getSharedPreferences(prefix + name, mode)
            }
        }
        seedStock(buildList {
            repeat(10) { add(stockRow("apple-$it", "苹果")) }
            repeat(12) { add(stockRow("red-apple-$it", "红苹果", version = 4)) }
            add(stockRow("finished", "苹果", "FINISHED"))
        })
    }

    private fun seedStock(rows: List<JSONObject>) {
        val account = CloudAccount(BuildConfig.CLOUD_API_URL, "offline-never-sent", "fixture-user", "Fixture", "fixture-home")
        CloudCredentials(context).save(account)
        api = InventoryFixtureApi(account, rows)
        val cache = JSONObject().put("inventory_schema", "individual-v1")
            .put("inventory", JSONArray(rows)).put("shopping", JSONArray()).put("products", JSONArray(api.products()))
        val key = "${account.address}|${account.userId}|${account.householdId}"
        check(context.getSharedPreferences("magicvvu_cloud_cache", 0).edit().putString(key, cache.toString()).commit())
        store = InventoryStore(context, CloudStore(context) { _, _ -> api })
    }

    private fun stockRow(id: String, name: String, status: String = "ACTIVE", version: Int = 1) =
        JSONObject().put("id", id).put("name", name).put("unit", "个").put("category", "food")
            .put("minimum_quantity", "5").put("storage_location", "冰箱").put("expires_on", "2026-12-01")
            .put("status", status).put("version", version)
            .apply { if (id == "apple-0") put("specification", "85–90 mm") }

    @After fun cleanup() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        prefs.forEach { base.getSharedPreferences(it, 0).edit().clear().commit() }
    }
    private fun run(dark: Boolean, english: Boolean) {
        compose.setContent { AppLanguageProvider(if (english) "en" else "zh-CN") { TeamAppTheme(darkTheme = dark) {
            RingInventoryPage(store, { _, _ -> }, {}, {})
        } } }
        compose.onAllNodesWithText("*0", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("全麦面包", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("ring-info-name", useUnmergedTree = true).assertTextEquals("苹果")
        compose.onAllNodesWithText("*22", useUnmergedTree = true).onFirst().assertExists()
        shot("product-ring-${if (dark) "dark" else "light"}")
        compose.onNodeWithTag("ring-selected-info").performClick()
        scrollToBatch("apple-0").assertIsDisplayed()
        val record = hasAnyAncestor(hasTestTag("product-batch-apple-0"))
        fun batchText(text: String) = compose.onNode(record and hasText(text), useUnmergedTree = true)
        batchText(if (english) "Location" else "位置").assertExists()
        batchText(if (english) "Expiry" else "有效期").assertExists()
        compose.onNodeWithTag("product-stocked-apple-0", useUnmergedTree = true).assert(
            hasAnyDescendant(hasText(if (english) "Stocked on" else "入库日期")) and
                hasAnyDescendant(hasText(if (english) "Not recorded" else "未登记"))
        )
        batchText(if (english) "Opening status" else "开封状态").assertExists()
        batchText(if (english) "Unopened" else "未开封").assertExists()
        batchText("苹果").assertExists()
        batchText("85–90 mm").assertExists()
        val title = bounds("product-batch-name-apple-0")
        val specification = bounds("product-batch-spec-apple-0")
        Assert.assertTrue(title.right <= specification.left)
        Assert.assertTrue(title.top < specification.bottom && specification.top < title.bottom)
        assertBatchFactGrid("apple-0")
        compose.onAllNodesWithText(if (english) "Status: In stock" else "状态：在库").assertCountEquals(0)
        compose.onNodeWithTag("product-inventory-detail").performScrollToNode(hasTestTag("product-batch-red-apple-11"))
        compose.onNodeWithTag("product-batch-red-apple-11").assertExists()
        compose.onNodeWithTag("product-batch-finished").assertDoesNotExist()
        compose.onNodeWithTag("product-inventory-detail").performScrollToIndex(0)
        compose.onNodeWithTag("product-show-ended").performClick()
        compose.onNodeWithTag("product-inventory-detail").performScrollToNode(hasTestTag("product-batch-finished"))
        compose.onNodeWithTag("product-batch-finished").assertExists()
        compose.onNodeWithTag("product-inventory-detail").performScrollToIndex(0)
        shot("product-detail-${if (dark) "dark" else "light"}")
        if (dark) {
            revealActions("apple-0")
            shot("product-detail-swipe-dark")
        }
        compose.onNodeWithTag("inventory-detail-close").performClick()
        compose.onNodeWithTag("ring-info-name", useUnmergedTree = true).assertTextEquals("苹果")
    }
    private fun shot(name: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        context.cacheDir.resolve("$name.png").outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
    }
    @Test fun lightChineseProductOpensAllRealBatches() = run(false, false)
    @Test fun darkEnglishProductOpensAllRealBatches() = run(true, true)
    private fun openProductDetails(language: String = "zh-CN"): List<String> {
        val routes = mutableListOf<String>()
        compose.setContent { AppLanguageProvider(language) { TeamAppTheme(darkTheme = false) {
            RingInventoryPage(store, { _, action -> routes.add(action) }, {}, {})
        } } }
        compose.onNodeWithTag("ring-selected-info").performClick()
        return routes
    }

    private fun scrollToBatch(id: String): SemanticsNodeInteraction {
        val tag = "product-batch-$id"
        compose.onNodeWithTag("product-inventory-detail").performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun assertBatchFactGrid(id: String) {
        val location = bounds("product-location-$id")
        val expiry = bounds("product-expiry-$id")
        val stockedOn = bounds("product-stocked-$id")
        val opening = bounds("product-opening-status-$id")
        Assert.assertTrue(location.right <= expiry.left && abs(location.top - expiry.top) <= 2f)
        Assert.assertTrue(stockedOn.right <= opening.left && abs(stockedOn.top - opening.top) <= 2f)
        Assert.assertTrue(location.bottom <= stockedOn.top && abs(location.left - stockedOn.left) <= 2f)
        Assert.assertTrue(expiry.bottom <= opening.top && abs(expiry.left - opening.left) <= 2f)
    }

    private fun revealActions(id: String) {
        val row = scrollToBatch(id)
        compose.onNodeWithTag("edit-item-$id").assertDoesNotExist()
        compose.onNodeWithTag("consume-item-$id").assertDoesNotExist()
        compose.onNodeWithTag("open-item-$id").assertDoesNotExist()
        row.performTouchInput { swipeLeft(durationMillis = 250) }
        compose.onNodeWithTag("edit-item-$id").assertIsDisplayed()
    }

    @Test fun swipeShowsEditOpenAndConsumeInOrderAndRoutesToTheSelectedBatch() {
        val routes = openProductDetails("en")
        revealActions("apple-0")
        val edit = compose.onNodeWithTag("edit-item-apple-0").assertTextEquals("Edit")
        val open = compose.onNodeWithTag("open-item-apple-0").assertTextEquals("Open")
        val consume = compose.onNodeWithTag("consume-item-apple-0").assertTextEquals("Use")
        val bounds = listOf(edit, open, consume).map { it.fetchSemanticsNode().boundsInRoot }
        Assert.assertTrue(bounds[0].right <= bounds[1].left && bounds[1].right <= bounds[2].left)
        compose.onNodeWithText("More").assertDoesNotExist()
        shot("product-detail-swipe")
        open.performClick()
        compose.onNodeWithTag("product-inventory-detail").assertIsDisplayed()
        compose.runOnIdle { Assert.assertEquals(listOf("开封"), routes) }

        val row = scrollToBatch("apple-0")
        open.assertDoesNotExist()
        val reveal = row.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        compose.runOnIdle { Assert.assertTrue(reveal.action()) }
        compose.onNodeWithTag("edit-item-apple-0").assertIsDisplayed().performClick()
        compose.onNodeWithTag("product-inventory-detail").assertIsDisplayed()
        compose.runOnIdle { Assert.assertEquals(listOf("开封", "编辑物品"), routes) }
    }

    @Test fun homeOpensTheSameDetailsAndOpeningPersistsOnlyTheSelectedItem() {
        CloudCredentials(context).save(null)
        store = InventoryStore(context)
        store.saveItem(StockItem(id = "home-guest", name = "测试卫生纸", quantity = 2.0, unit = "个"))
        compose.setContent { TeamAppTheme(darkTheme = false) { MagicApp(store) } }
        compose.onAllNodes(hasText("测试卫生纸") and hasClickAction()).onFirst().performClick()
        compose.onAllNodesWithTag("inventory-detail-card").assertCountEquals(1)
        compose.onNodeWithTag("inventory-detail-content").assertDoesNotExist()
        revealActions("home-guest")
        compose.onNodeWithTag("open-item-home-guest").assertTextEquals("开封").performClick()
        compose.onNodeWithTag("product-opening-home-guest").assertIsDisplayed()
        revealActions("home-guest")
        compose.onNodeWithTag("open-item-home-guest").assertTextEquals("已开封").assertIsNotEnabled()
        compose.runOnIdle {
            val saved = InventoryStore(context).items.associateBy { it.id }
            Assert.assertEquals(2, saved.size)
            Assert.assertTrue(saved.getValue("home-guest").openedAt.isNotBlank())
            Assert.assertTrue(saved.getValue("home-guest:unit:1").openedAt.isBlank())
        }
        compose.onNodeWithTag("edit-item-home-guest").performClick()
        compose.onNodeWithText("保存修改").performScrollTo().performClick()
        compose.onNodeWithText("保存修改").assertDoesNotExist()
        compose.onAllNodesWithTag("inventory-detail-card").assertCountEquals(1)
        compose.onNodeWithTag("inventory-detail-content").assertDoesNotExist()
        compose.onNodeWithTag("inventory-detail-close").performClick()
        compose.onNodeWithTag("inventory-detail-card").assertDoesNotExist()
    }

    @Test fun cloudOpeningShowsOnlyTheOpeningFormForTheSelectedItem() {
        compose.setContent { TeamAppTheme(darkTheme = false) { MagicApp(store) } }
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-selected-info").performClick()
        revealActions("apple-0")
        compose.onNodeWithTag("open-item-apple-0").performClick()
        compose.onNodeWithTag("batch-operations").assertIsDisplayed()
        compose.onNodeWithText("苹果 · 冰箱 · 85–90 mm").assertIsDisplayed()
        compose.onNodeWithText("实际开封日期 YYYY-MM-DD").assertExists()
        compose.onNodeWithText("丢弃这件").assertDoesNotExist()
        compose.onAllNodesWithTag("inventory-detail-card").assertCountEquals(1)
    }

    @Test fun guestAddBelowItemCardsSavesOneNewUnopenedItemWithTheProductName() {
        CloudCredentials(context).save(null)
        store = InventoryStore(context)
        store.saveItem(StockItem(id = "tissue", name = "卫生纸", quantity = 1.0, unit = "件",
            category = "日用品", location = "储物柜", expiry = "2026-11-07", specification = "ML"))
        store.openLocalItem("tissue")
        compose.setContent { TeamAppTheme(darkTheme = false) { MagicApp(store) } }
        compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("ring-selected-info").performClick()
        compose.onNodeWithText("左划单件卡片显示操作").assertDoesNotExist()
        val detail = compose.onNodeWithTag("product-inventory-detail")
        val add = hasTestTag("product-add-item")
        val original = scrollToBatch("tissue")
        detail.performScrollToNode(add)
        val button = compose.onNode(add).assertTextEquals("添加")
        Assert.assertTrue(original.fetchSemanticsNode().boundsInRoot.bottom <= button.fetchSemanticsNode().boundsInRoot.top)
        button.performClick()
        val notice = hasText("卫生纸已增加 1 件")
        compose.onNode(notice).assertIsDisplayed()
        compose.waitUntil(1_800) { compose.onAllNodes(notice).fetchSemanticsNodes().isEmpty() }
        val newItem = compose.runOnIdle {
            val items = InventoryStore(context).items
            Assert.assertEquals(2, items.size)
            val added = items.single { it.id != "tissue" }
            Assert.assertEquals("卫生纸", added.name)
            Assert.assertEquals("ML", added.specification)
            Assert.assertEquals("储物柜", added.location)
            Assert.assertEquals("", added.openedAt)
            Assert.assertEquals("", added.expiry)
            Assert.assertEquals(LocalDate.now().toString(), added.purchasedAt)
            added
        }
        scrollToBatch(newItem.id).assertIsDisplayed()
        detail.performScrollToIndex(0)
        compose.onNodeWithTag("product-detail-quantity").assertTextEquals("2 件")
    }

    @Test fun cloudAddUsesProductTitleAndRetriesTheSameRequestAfterLostResponse() {
        seedStock(listOf(stockRow("red-stock", "红苹果", version = 4)))
        api.loseNextCreateResponse = true
        openProductDetails("en")
        val detail = compose.onNodeWithTag("product-inventory-detail")
        val add = hasTestTag("product-add-item")
        detail.performScrollToNode(add)
        val button = compose.onNode(add)
        button.assertTextEquals("Add").performClick()
        compose.onNodeWithText("Response lost").assertIsDisplayed()
        compose.runOnIdle { Assert.assertNotNull(store.cloud.pendingProductGrouping()) }
        button.performClick()
        detail.performScrollToIndex(0)
        compose.onNodeWithTag("product-detail-quantity").assertTextEquals("2 items")
        val addedId = compose.runOnIdle {
            Assert.assertNull(store.cloud.pendingProductGrouping())
            Assert.assertEquals(2, api.creates.size)
            val first = api.creates.first()
            Assert.assertEquals(first.toString(), api.creates.last().toString())
            Assert.assertEquals("苹果", first.getString("name"))
            Assert.assertEquals(1.0, first.getString("quantity").toDouble(), 0.0)
            Assert.assertEquals("red-stock", first.getJSONObject("product_grouping").getString("candidate_inventory_item_id"))
            Assert.assertEquals(4, first.getJSONObject("product_grouping").getInt("expected_inventory_version"))
            Assert.assertEquals(1, first.getJSONObject("product_grouping").getInt("expected_product_version"))
            first.getString("id")
        }
        scrollToBatch(addedId).assertIsDisplayed()
    }

    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun swipeActionColorStaysStableWhenReleased() {
        openProductDetails()
        val row = scrollToBatch("apple-0")
        val consume = compose.onNodeWithTag("consume-item-apple-0")
        val inset = with(compose.density) { 24.dp.roundToPx() }
        // Sample inside the rightmost button, away from its label and rounded corners.
        fun consumeBackground() = row.captureToImage().toPixelMap().let { pixels ->
            pixels[pixels.width - inset, inset]
        }

        row.performTouchInput {
            down(Offset(right - inset, center.y))
            moveBy(Offset(-72.dp.toPx(), 0f))
        }
        val partiallyRevealed = consumeBackground()
        row.performTouchInput { moveBy(Offset(-160.dp.toPx(), 0f)) }
        consume.assertDoesNotExist()
        val fullyRevealed = consumeBackground()
        row.performTouchInput { up() }
        consume.assertIsDisplayed().assertIsEnabled()

        Assert.assertNotEquals("The action should fade in as it is revealed", fullyRevealed, partiallyRevealed)
        Assert.assertEquals("Releasing the drag should preserve the action color", fullyRevealed, consumeBackground())
        row.performTouchInput { swipeRight(startX = width * .15f, durationMillis = 250) }
        consume.assertDoesNotExist()
    }

    @Test fun narrowDetailAtDefaultTextSizeKeepsBatchFactsInTwoColumns() {
        val product = store.cloud.products.first { group -> group.activeItems.any { it.id == "apple-0" } }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppLanguageProvider("en") {
                    TeamAppTheme {
                        Box(Modifier.requiredSize(288.dp, 390.dp)) {
                            ProductInventoryDetail(
                                product = product, cloudMode = true, consumingItemId = null,
                                consumeEnabled = true, consume = { _, _ -> }, purchasePlanned = false,
                                onPlanPurchase = null, onOpenItem = null, actionPanelVisible = false,
                                action = { _, _ -> },
                            )
                        }
                    }
                }
            }
        }

        scrollToBatch("apple-0")
        assertBatchFactGrid("apple-0")
    }

    @Test fun compactLargeTextStacksStockSummaryAndKeepsRecordActionsUsable() {
        val batch = StockItem(
            id = "compact", name = "测试高钙鲜牛奶", quantity = 1.0, unit = "盒", location = "冰箱",
            minimum = 3.0, expiry = "2026-12-01", specification = "250 mL", individualRecord = true,
        )
        val product = localInventoryProducts(listOf(batch)).single()
        var selectedBatchId: String? = null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                AppLanguageProvider("zh-CN") {
                    TeamAppTheme {
                        Box(Modifier.requiredSize(320.dp, 390.dp)) {
                            ProductInventoryDetail(
                                product = product, cloudMode = false, consumingItemId = null,
                                consumeEnabled = true, consume = { item, _ -> selectedBatchId = item.id },
                                purchasePlanned = false, onPlanPurchase = null, onOpenItem = null,
                                actionPanelVisible = false, action = { _, _ -> },
                            )
                        }
                    }
                }
            }
        }

        val stock = compose.onNodeWithTag("product-detail-quantity").assertIsDisplayed().assertTextEquals("1 盒")
        val minimum = compose.onNodeWithTag("product-detail-minimum").assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("3 盒")))
        Assert.assertTrue(stock.fetchSemanticsNode().boundsInRoot.bottom <= minimum.fetchSemanticsNode().boundsInRoot.top)

        scrollToBatch(batch.id)
        val location = compose.onNodeWithTag("product-location-${batch.id}").assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("冰箱"))).fetchSemanticsNode().boundsInRoot
        val expiry = compose.onNodeWithTag("product-expiry-${batch.id}").assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("2026-12-01"))).fetchSemanticsNode().boundsInRoot
        Assert.assertTrue(location.bottom <= expiry.top && abs(location.left - expiry.left) <= 2f)
        revealActions(batch.id)
        compose.onNodeWithTag("consume-item-${batch.id}").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { Assert.assertEquals(batch.id, selectedBatchId) }
    }

    @Test fun consumeDeletesOnlyTheSelectedItemWithoutClosingDetailsEvenWhenRefreshFails() {
        api.failProductRefresh = true
        val routes = openProductDetails()
        val details = compose.onNodeWithTag("product-inventory-detail")
        val tag = "consume-item-red-apple-3"
        revealActions("red-apple-3")
        compose.onNodeWithTag(tag).assertTextEquals("消耗").performClick()
        details.assertIsDisplayed()
        compose.onNodeWithTag("product-batch-red-apple-3").assertDoesNotExist()
        details.performScrollToNode(hasTestTag("product-batch-red-apple-4"))
        compose.onNodeWithTag("product-batch-red-apple-4").assertExists()
        compose.runOnIdle {
            val (id, body) = api.deletions.single()
            Assert.assertEquals("red-apple-3", id)
            Assert.assertEquals(4, body.getInt("expected_version"))
            UUID.fromString(body.getString("operation_id"))
            Assert.assertTrue(routes.isEmpty())
            Assert.assertEquals(21, store.cloud.products.first { it.id == "one" }.count)
            Assert.assertFalse(store.items.any { it.id == id })
            val reloaded = InventoryStore(context)
            Assert.assertFalse(reloaded.cloud.products.flatMap { it.batches }.any { it.id == id })
        }
    }

    @Test fun consumingTheLastItemClosesDetailsAndRemovesTheRingProduct() {
        seedStock(listOf(stockRow("only", "苹果")))
        val routes = openProductDetails("en")
        revealActions("only")
        compose.onNodeWithTag("consume-item-only").assertTextEquals("Use").performClick()
        compose.onNodeWithTag("product-inventory-detail").assertDoesNotExist()
        compose.onNodeWithTag("ring-info-name", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle {
            Assert.assertEquals("only", api.deletions.single().first)
            Assert.assertTrue(routes.isEmpty())
            Assert.assertTrue(store.items.isEmpty())
            Assert.assertTrue(store.cloud.products.none { it.count > 0 })
        }
    }

    @Test fun failedConsumeKeepsTheItemAndRetryUsesTheSameOperationId() {
        api.rejectDelete = true
        val routes = openProductDetails()
        val consume = compose.onNodeWithTag("consume-item-apple-0")
        revealActions("apple-0")
        consume.performClick().assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle {
            Assert.assertTrue(store.items.any { it.id == "apple-0" })
            api.rejectDelete = false
        }
        consume.performClick()
        compose.onNodeWithTag("product-batch-apple-0").assertDoesNotExist()
        compose.onNodeWithTag("product-inventory-detail").assertIsDisplayed()
        compose.runOnIdle {
            Assert.assertEquals(listOf("apple-0", "apple-0"), api.deletions.map { it.first })
            val operationIds = api.deletions.map { it.second.getString("operation_id") }
            Assert.assertEquals(operationIds.first(), operationIds.last())
            Assert.assertTrue(routes.isEmpty())
        }
    }

    @Test fun guestDetailsStayOpenWhenTheirFirstItemIsConsumed() {
        CloudCredentials(context).save(null)
        store = InventoryStore(context)
        store.saveItem(StockItem(id = "guest", name = "苹果", quantity = 2.0, unit = "个"))
        val routes = openProductDetails()

        revealActions("guest")
        compose.onNodeWithTag("open-item-guest").assertIsDisplayed()
        compose.onNodeWithTag("consume-item-guest").performClick()

        compose.onNodeWithTag("product-inventory-detail").assertIsDisplayed()
        compose.onNodeWithTag("product-batch-guest").assertDoesNotExist()
        compose.onNodeWithTag("product-batch-guest:unit:1").assertIsDisplayed()
        compose.runOnIdle {
            Assert.assertEquals(listOf("guest:unit:1"), InventoryStore(context).items.map { it.id })
            Assert.assertTrue(routes.isEmpty())
        }
    }

    private class InventoryFixtureApi(account: CloudAccount, rows: List<JSONObject>) : CloudApi(account.address) {
        private val root = "/api/v1/households/${account.householdId}"
        private val inventory = rows.toMutableList()
        val deletions = mutableListOf<Pair<String, JSONObject>>()
        val creates = mutableListOf<JSONObject>()
        var rejectDelete = false
        var failProductRefresh = false
        var loseNextCreateResponse = false

        fun products(): List<JSONObject> {
            fun product(id: String, name: String, batches: List<JSONObject>) =
                JSONObject().put("product_id", id).put("name", name).put("base_unit", "个").put("category", "food")
                    .put("version", 1).put("count", batches.count { it.getString("status") == "ACTIVE" })
                    .put("inventory_items", JSONArray(batches))
                    .apply { if (id == "one") put("specification", "85–90 mm") }
            return listOf(product("one", "苹果", inventory), product("empty", "全麦面包", emptyList()))
        }

        override suspend fun request(method: String, path: String, body: JSONObject?): JSONObject {
            if (method == "POST" && path == "$root/inventory-items") {
                val input = requireNotNull(body)
                creates += input
                val id = input.getString("id")
                if (inventory.none { it.getString("id") == id }) {
                    val item = JSONObject(input.toString()).put("status", "ACTIVE").put("version", 1)
                    inventory += item
                }
                if (loseNextCreateResponse) {
                    loseNextCreateResponse = false
                    throw CloudFailure(503, "Response lost")
                }
                return JSONObject().put("id", id).put("inventory_item_ids", JSONArray(listOf(id)))
            }
            if (method == "DELETE" && path.startsWith("$root/inventory-items/")) {
                val id = path.substringAfterLast('/')
                deletions += id to requireNotNull(body)
                if (rejectDelete) throw CloudFailure(503, "库存服务暂不可用")
                check(inventory.removeAll { it.getString("id") == id })
                return JSONObject()
            }
            check(method == "GET") { "Unexpected inventory fixture request $method $path" }
            val rows = when (path.substringBefore('?')) {
                "$root/inventory-items" -> inventory
                "$root/shopping-list/items" -> emptyList()
                "$root/inventory-products" -> {
                    if (failProductRefresh) throw CloudFailure(503, "商品暂不可用")
                    products()
                }
                else -> error("Unexpected inventory fixture request $method $path")
            }
            return JSONObject().put("items", JSONArray(rows)).put("total", rows.size)
        }
    }
}
