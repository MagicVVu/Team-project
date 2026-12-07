package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.ring.RingInventoryPage
import com.example.teamapp.ui.theme.TeamAppTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.util.UUID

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
        compose.onNodeWithTag("product-inventory-detail").assertExists()
        compose.onNodeWithTag("product-inventory-detail").performScrollToNode(hasTestTag("product-batch-apple-0"))
        compose.onNodeWithTag("product-batch-apple-0").assertExists()
        compose.onAllNodesWithText(if (english) "Stocked on: Not recorded" else "入库日期：未登记").onFirst().assertExists()
        compose.onAllNodesWithText(if (english) "Opening status: Unopened" else "开封状态：未开封").onFirst().assertExists()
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
        compose.setContent { AppLanguageProvider(language) { TeamAppTheme {
            RingInventoryPage(store, { _, action -> routes.add(action) }, {}, {})
        } } }
        compose.onNodeWithTag("ring-selected-info").performClick()
        return routes
    }

    @Test fun consumeDeletesOnlyTheSelectedItemWithoutClosingDetailsEvenWhenRefreshFails() {
        api.failProductRefresh = true
        val routes = openProductDetails()
        val details = compose.onNodeWithTag("product-inventory-detail")
        val tag = "consume-item-red-apple-3"
        details.performScrollToNode(hasTestTag(tag))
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
        var rejectDelete = false
        var failProductRefresh = false

        fun products(): List<JSONObject> {
            fun product(id: String, name: String, batches: List<JSONObject>) =
                JSONObject().put("product_id", id).put("name", name).put("base_unit", "个").put("category", "food")
                    .put("version", 1).put("count", batches.count { it.getString("status") == "ACTIVE" })
                    .put("inventory_items", JSONArray(batches))
            return listOf(product("one", "苹果", inventory), product("empty", "全麦面包", emptyList()))
        }

        override suspend fun request(method: String, path: String, body: JSONObject?): JSONObject {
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
