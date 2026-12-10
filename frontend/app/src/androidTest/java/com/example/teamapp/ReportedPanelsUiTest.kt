package com.example.teamapp

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.CloudAccount
import com.example.teamapp.data.CloudApi
import com.example.teamapp.data.CloudCredentials
import com.example.teamapp.data.CloudStore
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.PhotoDraft
import com.example.teamapp.data.PhotoRecognitionResult
import com.example.teamapp.data.PhotoRecognizer
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.toCloudJson
import com.example.teamapp.ui.CloudShopping
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.PhotoScanFlow
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.theme.TeamAppTheme
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportedPanelsUiTest {
    @get:Rule val compose = createComposeRule()
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "reported_panels_${UUID.randomUUID()}_"
    private val preferences = mutableSetOf<String>()
    private val context = object : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = prefix + name
            preferences += isolated
            return super.getSharedPreferences(isolated, mode)
        }
    }

    @After fun cleanup() {
        preferences.forEach { base.deleteSharedPreferences(it) }
    }

    @Test fun reminderShowsTheExpiryWithoutTheSwitchExplanation() {
        val expiry = LocalDate.now().plusDays(1).toString()
        val store = InventoryStore(context)
        store.saveItem(StockItem(name = "测试牙刷", quantity = 1.0, unit = "件", expiry = expiry))
        compose.setContent { AppLanguageProvider("zh-CN") { TeamAppTheme(darkTheme = false) { MagicApp(store) } } }
        compose.onNodeWithTag("app-top-bar-notifications").performClick()
        compose.onNodeWithText("有效期 $expiry，剩余 1 天").assertExists()
        compose.onAllNodesWithText("开关只影响提醒", substring = true).assertCountEquals(0)
    }

    @Test fun photoReviewSavesACustomLocationWithBlankSpecification() {
        val store = InventoryStore(context)
        val recognize = PhotoRecognizer { _, _ ->
            PhotoRecognitionResult("", "", PhotoDraft(name = "牙刷"), "", false, true)
        }
        compose.setContent { AppLanguageProvider("zh-CN") { TeamAppTheme(darkTheme = false) {
            PhotoScanFlow(store, {}, {}, recognize, "content://com.example.teamapp.test/fixture")
        } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("photo-name").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("规格（选填，如 500g/盒）").assertExists()
        compose.onNode(hasText("存放位置", substring = true) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("自定义位置").performClick()
        compose.onNodeWithTag("custom-storage-location").performTextInput("浴室置物架")
        compose.onNodeWithText("使用此位置").performClick()
        compose.onNodeWithTag("photo-confirm").performClick()
        compose.waitUntil(5_000) { store.items.isNotEmpty() }
        assertEquals("浴室置物架", store.items.single().location)
        assertEquals("", store.items.single().specification)
    }

    @Test fun shoppingRowsKeepActionsAndHideRecordIdentifiers() {
        val account = CloudAccount(BuildConfig.CLOUD_API_URL, "offline-test", "buyer", "家人", UUID.randomUUID().toString())
        CloudCredentials(context).save(account)
        val batch = StockItem(name = "牛肉", quantity = 1.0, unit = "件", location = "冰箱")
        val shopping = JSONObject().put("id", UUID.randomUUID().toString()).put("source_inventory_item_id", batch.id)
            .put("name", batch.name).put("quantity", "1").put("unit", "件")
            .put("is_checked", false).put("added_by_user_id", account.userId)
        val cache = JSONObject().put("inventory_schema", "individual-v1")
            .put("inventory", JSONArray().put(batch.toCloudJson().put("version", 1)))
            .put("shopping", JSONArray().put(shopping)).toString()
        context.getSharedPreferences("magicvvu_cloud_cache", 0).edit()
            .putString("${account.address}|${account.userId}|${account.householdId}", cache).commit()
        val store = InventoryStore(context)

        compose.setContent { AppLanguageProvider("zh-CN") { TeamAppTheme(darkTheme = false) {
            CloudShopping(store, { _, _ -> }, {})
        } } }
        compose.onNodeWithText("牛肉").assertExists()
        compose.onNodeWithText("购买入库").assertExists()
        compose.onNodeWithText("调整").assertExists()
        compose.onNodeWithText("移除").assertExists()
        compose.onAllNodesWithText(batch.id, substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("购买后生成独立库存批次", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("关联批次", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("低库存补货", substring = true).assertCountEquals(0)

        compose.onNodeWithText("调整").performClick()
        compose.onNodeWithText("调整采购").assertIsDisplayed()
        compose.onNodeWithText("物品名称").assertIsDisplayed()
        compose.onNodeWithText("单位").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
    }

    @Test fun toBuyAddIconOpensThePurchaseEditor() {
        val store = InventoryStore(context)
        compose.setContent { AppLanguageProvider("en") { TeamAppTheme(darkTheme = false) {
            CloudShopping(store, { _, _ -> }, {})
        } } }

        compose.onNodeWithText("Your shopping list is empty").assertIsDisplayed()
        compose.onNodeWithText("Add purchase").assertDoesNotExist()
        compose.onNodeWithText("Review purchase suggestions").assertDoesNotExist()
        val addIcon = compose.onNodeWithContentDescription("Add purchase").assertIsDisplayed()
        val paperBounds = compose.onNodeWithTag("shopping-paper-foot").getUnclippedBoundsInRoot()
        val iconBounds = addIcon.getUnclippedBoundsInRoot()
        assertTrue("The add button should be below the shopping card", iconBounds.top >= paperBounds.bottom)
        val paperCenter = (paperBounds.left.value + paperBounds.right.value) / 2
        val iconCenter = (iconBounds.left.value + iconBounds.right.value) / 2
        assertEquals("The add button should be centered under the shopping card", paperCenter, iconCenter, 1f)
        addIcon.performClick()
        compose.onNodeWithText("Add purchase").assertIsDisplayed()
        val purchaseSuggestions = compose.onNodeWithText("Purchase suggestion").assertIsDisplayed()
        compose.onNodeWithText("Item name").assertIsDisplayed()
        compose.onNodeWithText("Planned quantity").assertIsDisplayed()
        compose.onNodeWithText("Unit").assertDoesNotExist()
        purchaseSuggestions.performClick()
        compose.onNodeWithText("No purchase suggestions").assertIsDisplayed()
        compose.onNodeWithText("New item").assertIsDisplayed().performClick()
        compose.onNodeWithText("Item name").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Add purchase").assertDoesNotExist()

        compose.onNodeWithText("Purchase history").performClick()
        compose.onNodeWithContentDescription("Add purchase").assertDoesNotExist()
    }

    @Test fun purchaseSuggestionRowsOpenTheSelectedProductForReview() {
        val homeId = UUID.randomUUID().toString()
        val teaId = UUID.randomUUID().toString()
        val riceId = UUID.randomUUID().toString()
        val account = CloudAccount(BuildConfig.CLOUD_API_URL, "offline-test", "buyer", "家人", homeId)
        CloudCredentials(context).save(account)
        fun suggestion(id: String, name: String, quantity: String, unit: String) = JSONObject()
            .put("product_id", id).put("name", name).put("status", "suggested").put("basis_version", "fixture-basis")
            .put("suggested_quantity", quantity).put("order_unit", unit).put("stock_unit", "克")
        val fake = object : CloudApi(account.address) {
            override suspend fun householdCapabilities(householdId: String): JSONObject {
                assertEquals(homeId, householdId)
                return JSONObject().put("v15_procurement", true)
            }

            override suspend fun request(method: String, path: String, body: JSONObject?): JSONObject {
                assertEquals("GET", method)
                assertEquals("/api/v1/households/$homeId/purchase-suggestions?limit=30&offset=0", path)
                return JSONObject().put("items", JSONArray()
                    .put(suggestion(teaId, "Fixture tea", "2", "包"))
                    .put(suggestion(riceId, "Fixture rice", "3", "盒")))
            }
        }
        val cloud = CloudStore(context) { _, _ -> fake }
        runBlocking { cloud.v15.discover(cloud.scopeKey) }
        val store = InventoryStore(context, cloud)
        val actions = mutableListOf<Pair<String, String>>()
        compose.setContent { AppLanguageProvider("en") { TeamAppTheme(darkTheme = false) {
            CloudShopping(store, { id, action -> actions += id to action }, {})
        } } }

        compose.onNodeWithContentDescription("Add purchase").performClick()
        compose.onNodeWithText("Purchase suggestion").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Fixture rice", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText("Fixture tea", substring = true) and hasClickAction()).assertIsDisplayed()
        compose.onNodeWithText("2 packs", substring = true).assertIsDisplayed()
        compose.onNodeWithText("3 boxes", substring = true).assertIsDisplayed()
        compose.onNode(hasText("Fixture rice", substring = true) and hasClickAction()).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(riceId to "采购建议"), actions) }
        compose.onNodeWithText("Add purchase").assertDoesNotExist()
    }

    @Test fun cachedProductBelowMinimumPrefillsThePurchaseWithoutV15() {
        val account = CloudAccount(BuildConfig.CLOUD_API_URL, "offline-test", "buyer", "家人", UUID.randomUUID().toString())
        CloudCredentials(context).save(account)
        val productName = "Fixture orange juice"
        val batch = StockItem(name = productName, quantity = 1.0, unit = "瓶", minimum = 3.0, location = "冰箱")
            .toCloudJson().put("status", "ACTIVE").put("version", 1)
        val product = JSONObject().put("product_id", UUID.randomUUID().toString()).put("name", productName)
            .put("base_unit", "瓶").put("category", "food").put("version", 1).put("inventory_items", JSONArray().put(batch))
        val cache = JSONObject().put("inventory_schema", "individual-v1")
            .put("inventory", JSONArray().put(batch)).put("shopping", JSONArray()).put("products", JSONArray().put(product))
        val cacheKey = "${account.address}|${account.userId}|${account.householdId}"
        check(context.getSharedPreferences("magicvvu_cloud_cache", 0).edit().putString(cacheKey, cache.toString()).commit())
        val cloud = CloudStore(context) { _, _ -> error("Cached suggestions should not require a cloud request") }
        val store = InventoryStore(context, cloud)
        compose.setContent { AppLanguageProvider("en") { TeamAppTheme(darkTheme = false) {
            CloudShopping(store, { _, _ -> }, {})
        } } }

        compose.onNodeWithContentDescription("Add purchase").performClick()
        compose.onNodeWithText("Purchase suggestion").performClick()
        compose.onNodeWithText("2 bottles").assertIsDisplayed()
        compose.onNode(hasText(productName) and hasClickAction()).assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction() and hasText("Item name") and hasText(productName)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Planned quantity (bottles)") and hasText("2")).assertIsDisplayed()
        compose.onNodeWithText("Unit").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
    }
}
