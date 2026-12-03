package com.example.teamapp

import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.CloudAccount
import com.example.teamapp.data.CloudCredentials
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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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
    }
}
