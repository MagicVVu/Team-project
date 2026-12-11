package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.*
import com.example.teamapp.ui.AgentResultCards
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.V15ReminderCenter
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.theme.TeamAppTheme
import com.example.teamapp.ui.v15SourceUrl
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.SocketTimeoutException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class V15AndroidTest {
    @get:Rule val compose = createComposeRule()
    private val home = "c7bfe7df-183f-4d17-a03e-2a7e1e4ada02"
    private val user = "849b8f39-1e3e-4fc2-b9ac-ddd768a18060"
    private val product = "a7aafe74-3841-4c4c-83e2-e664cef5e4cf"
    private val batch = "c933737e-4c1d-4692-8bc0-762ecc82e146"
    private val checked = "2026-11-28T09:00:00+08:00"

    private fun scopedContext(): Context {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "v15_test_${UUID.randomUUID()}_"
        return object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(prefix + name, mode)
        }.also { CloudCredentials(it).save(CloudAccount(BuildConfig.CLOUD_API_URL, "v15-test-token", user, "V1.5 Test", home)) }
    }

    @Test fun historyUsesV15TypedEvidenceAndPreservesAnUnavailableRisk() {
        val knowledge = JSONObject().put("status", "available").put("sources", JSONArray().put(
            JSONObject().put("title", "Food storage guidance").put("url", "https://www.foodsafety.gov/")
                .put("version", "v1").put("checked_at", checked).put("applicability", "Packaged food")
        ))
        val advice = JSONObject().put("object_id", batch).put("snapshot_version", "a").put("checked_at", checked)
            .put("knowledge", knowledge).put("risk", JSONObject().put("status", "needs_review").put("level", "unknown"))
        val typed = JSONObject().put("v15_advice", advice)
        val history = JSONObject().put("evidence", JSONArray().put(JSONObject().put("kind", "v15_advice").put("result", typed)))
        val restored = AssistantResults.collect(JSONObject(), history.toString())
        assertEquals(1, restored.size)
        assertEquals(1, AssistantResults.collect(typed, history.toString()).size)
        val richerResult = JSONObject(typed.toString()).put("status", "answered")
        assertEquals(1, AssistantResults.collect(richerResult, history.toString()).size)
        assertNull(v15SourceUrl("javascript:alert(1)"))
        assertNull(v15SourceUrl("https://example.org@untrusted.test/file"))

        compose.setContent { AppLanguageProvider("en") { TeamAppTheme(darkTheme = false) {
            Column { AgentResultCards(restored.single(), { _, _ -> }, {}) }
        } } }
        compose.onNodeWithText("Food storage guidance").assertExists()
        compose.onNodeWithText("Insufficient risk evidence", substring = true).assertExists()
    }

    @Test fun householdOverviewHasOneCardAndNavigatesFromHistory() {
        val snapshot = JSONObject().put("total_count", 2).put("pending_count", 3).put("checked_at", checked)
        val domain = JSONObject().put("household_overview", snapshot).put("status", "answered")
        val evidence = JSONObject().put("kind", "household_overview")
            .put("result", JSONObject().put("household_overview", snapshot))
        val response = JSONObject().put("task", JSONObject().put("result", domain))
            .put("evidence", JSONArray().put(evidence))
        val collected = AssistantResults.collect(domain, response.toString())
        assertEquals(1, collected.count { it.has("household_overview") })
        var destination = ""
        compose.setContent { AppLanguageProvider("en") { TeamAppTheme(darkTheme = false) {
            AgentResultCards(collected.single(), { _, _ -> }, {}, navigate = { destination = it })
        } } }
        compose.onNodeWithText("2 items · 3 pending purchases").assertExists()
        compose.onNodeWithText("Inventory").performClick()
        assertEquals("inventory", destination)
    }

    @Test fun remindersUseHouseholdRouteAndPreserveAFormalActionIdentifier() {
        val reminder = "7fa43ca9-d1f7-4a6d-891d-3c30af456fc8"
        var status = "unread"
        var handled = false
        fun item() = JSONObject().put("id", reminder).put("batch_id", batch).put("name", "牛奶")
            .put("kind", "expiry").put("reason", "DATE_NEAR_EXPIRY").put("status", status)
            .put("priority", 2).put("created_at", checked).put("visible_at", checked)
        val fake = object : CloudApi(BuildConfig.CLOUD_API_URL) {
            override suspend fun request(method: String, path: String, body: JSONObject?): JSONObject {
                assertTrue(path.startsWith("/api/v1/households/$home/reminders"))
                return when (method) {
                    "GET" -> JSONObject().put("items", JSONArray().put(item())).put("next_cursor", JSONObject.NULL)
                    "PATCH" -> {
                        assertEquals("/api/v1/households/$home/reminders/$reminder", path)
                        assertEquals("read", body!!.getString("action"))
                        UUID.fromString(body.getString("request_id"))
                        handled = true
                        status = "read"
                        item()
                    }
                    else -> error("Unexpected request")
                }
            }
        }
        val cloud = CloudStore(scopedContext()) { _, _ -> fake }
        compose.setContent { AppLanguageProvider("zh-CN") { TeamAppTheme(darkTheme = false) {
            V15ReminderCenter(cloud, {}, {})
        } } }
        compose.onNodeWithText("即将到达登记有效日期").assertExists()
        compose.onNodeWithText("标为已读").performClick()
        compose.onNodeWithText("已读 · $checked").assertExists()
        assertTrue(handled)
    }

    @Test fun homePreviewsThreeNotificationsAndHistoryLoadsMoreOnScroll() {
        val reminders = (1..22).map { index ->
            JSONObject().put("id", UUID.randomUUID().toString()).put("name", "通知测试 $index")
                .put("kind", "expiry").put("reason", "DATE_NEAR_EXPIRY").put("status", "resolved")
                .put("priority", 2).put("created_at", checked)
        }
        val firstPageCursor = reminders[19].getString("id")
        val route = "/api/v1/households/$home/reminders"
        val updatedTitle = "下拉后更新的通知"
        val updatedFirst = JSONObject(reminders.first().toString()).put("name", updatedTitle)
        var firstPageReads = 0
        fun page(items: List<JSONObject>, next: String? = null) = JSONObject()
            .put("items", JSONArray(items)).put("next_cursor", next ?: JSONObject.NULL)
        val fake = object : CloudApi(BuildConfig.CLOUD_API_URL) {
            override suspend fun householdCapabilities(householdId: String): JSONObject {
                assertEquals(home, householdId)
                return JSONObject().put("v15_reminders", true)
            }

            override suspend fun request(method: String, path: String, body: JSONObject?): JSONObject {
                assertEquals("GET", method)
                return when (path) {
                    "$route/today" -> page(emptyList()).put("summary", JSONObject().put("total", 1))
                    "$route?limit=3" -> page(reminders.take(3), reminders[2].getString("id"))
                    "$route?limit=20" -> {
                        firstPageReads++
                        val firstPage = if (firstPageReads == 1) reminders.take(20) else listOf(updatedFirst) + reminders.subList(1, 20)
                        page(firstPage, firstPageCursor)
                    }
                    "$route?limit=20&cursor=$firstPageCursor" -> page(reminders.drop(20))
                    else -> error("Unexpected request $path")
                }
            }
        }
        val context = scopedContext()
        val store = InventoryStore(context, CloudStore(context) { _, _ -> fake })
        compose.setContent { TeamAppTheme(darkTheme = false) { MagicApp(store) } }

        val viewAll = compose.onNodeWithTag("v15-open-reminders").performScrollTo().assertTextEquals("查看全部 ›")
        val card = compose.onNodeWithTag("home-reminders").getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("今日提醒").getUnclippedBoundsInRoot()
        val action = viewAll.getUnclippedBoundsInRoot()
        val firstPreview = compose.onNodeWithText("通知测试 1").getUnclippedBoundsInRoot()
        assertEquals((title.left - card.left).value, (card.right - action.right).value, 0.5f)
        assertEquals((title.top.value + title.bottom.value) / 2, (action.top.value + action.bottom.value) / 2, 2f)
        assertTrue(title.right <= action.left && action.bottom <= firstPreview.top)
        compose.onAllNodesWithText("即将到达登记有效日期").assertCountEquals(3)
        compose.onNodeWithText("共 1 条", substring = true).assertDoesNotExist()
        compose.onNodeWithText("通知测试 4").assertDoesNotExist()
        compose.onNodeWithText("AI 关注概览").assertDoesNotExist()

        viewAll.performClick()
        compose.onNodeWithText("消息通知").assertIsDisplayed()
        compose.onNodeWithText("刷新").assertDoesNotExist()
        compose.onNodeWithText("提醒设置").assertDoesNotExist()
        val history = compose.onNodeWithTag("v15-reminder-center")
        val firstCard = compose.onNodeWithTag("v15-reminder-${reminders[0].getString("id")}")
        val secondCard = compose.onNodeWithTag("v15-reminder-${reminders[1].getString("id")}")
        firstCard.assertIsDisplayed().assert(hasAnyDescendant(hasText("通知测试 1")))
        secondCard.assertIsDisplayed().assert(hasAnyDescendant(hasText("通知测试 2")))
        assertTrue(firstCard.getUnclippedBoundsInRoot().bottom < secondCard.getUnclippedBoundsInRoot().top)
        compose.runOnIdle { assertEquals(1, firstPageReads) }

        history.performTouchInput {
            swipe(Offset(width * 0.55f, height * 0.1f), Offset(width * 0.55f, height * 0.82f), 550)
        }
        firstCard.assertIsDisplayed().assert(hasAnyDescendant(hasText(updatedTitle)))
        compose.onNodeWithText("消息通知").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, firstPageReads) }

        history.performScrollToIndex(19)
        history.performScrollToNode(hasText("通知测试 22"))
        compose.onNodeWithText("通知测试 22").assertIsDisplayed()
    }

    @Test fun committedPurchaseSurvivesRestartAndUsesTheEditedOrderOnce() = runBlocking {
        val context = scopedContext()
        val remote = PurchaseAgent()
        var store = CloudStore(context)
        var assistant = AssistantStore(context, store, clientFactory = { remote }, refreshHousehold = {})
        val quantity = V15PurchaseSuggestion.fromJson(JSONObject()
            .put("product_id", product).put("name", "牛奶").put("status", "suggested")
            .put("basis_version", "basis-1").put("stock_quantity", "3").put("stock_unit", "盒")
            .put("pending_quantity", "2").put("suggested_quantity", "1").put("order_unit", "包").put("checked_at", checked))
        assertTrue(quantity.ready)
        assistant.preparePurchase(quantity)
        val draft = assistant.purchaseEntries.single()
        assertEquals(AssistantStatus.PENDING, draft.state)
        assertTrue(assistant.visibleEntries.isEmpty())
        assistant.edit(draft.requestId, "quantity", "2")
        assistant.confirm(draft.requestId)
        assertEquals(AssistantStatus.UNKNOWN, assistant.purchaseEntries.single().state)
        assertEquals(1, remote.commits)
        val originalOperation = assistant.purchaseEntries.single().operationId
        remote.receiptVisible = true
        store = CloudStore(context)
        assistant = AssistantStore(context, store, clientFactory = { remote }, refreshHousehold = {})
        assistant.bind()
        assistant.recoverPurchase(draft.requestId)
        val recovered = assistant.purchaseEntries.single()
        assertEquals(AssistantStatus.COMMITTED, recovered.state)
        assertEquals(originalOperation, recovered.operationId)
        assertEquals(1, remote.commits)
        assertFalse(JSONObject(recovered.receipt).getBoolean("inventory_written"))
    }

    private inner class PurchaseAgent : AgentClient(BuildConfig.CLOUD_API_URL, "v15-test-token") {
        private val taskId = UUID.randomUUID().toString()
        private val draftId = UUID.randomUUID().toString()
        private val command = JSONObject().put("action", "PLAN_ADD").put("name", "牛奶").put("quantity", "1").put("unit", "包")
        private var savedReceipt: JSONObject? = null
        var receiptVisible = false
        var commits = 0

        override suspend fun householdCapabilities(householdId: String) = JSONObject()
            .put("v15_procurement", true).put("actions", JSONObject().put("PLAN_ADD", true))

        override suspend fun purchaseDraft(householdId: String, body: JSONObject): JSONObject {
            assertEquals(home, householdId)
            assertEquals(product, body.getString("product_id"))
            assertEquals("basis-1", body.getString("basis_version"))
            UUID.fromString(body.getString("request_id"))
            return task(taskId)
        }

        override suspend fun task(id: String) = JSONObject().put("task_id", taskId).put("household_id", home)
            .put("draft_id", draftId).put("revision", 1).put("status", "needs_confirmation").put("inventory_written", false)
            .put("result", JSONObject().put("quantity_source", "planning_calculation"))

        override suspend fun draft(id: String) = JSONObject().put("id", draftId).put("task_id", taskId)
            .put("revision", 1).put("draft", command)

        override suspend fun execution(id: String) = JSONObject().put("draft_id", draftId).put("task_id", taskId)
            .put("draft_revision", 1).put("task_revision", 1).put("status", "pending")
            .put("editable_fields", JSONArray().put("quantity"))

        override suspend fun commit(id: String, body: JSONObject): JSONObject {
            commits++
            assertEquals("2", body.getJSONObject("edits").getString("quantity"))
            assertEquals(setOf("quantity"), body.getJSONObject("edits").keys().asSequence().toSet())
            savedReceipt = JSONObject().put("protocol_version", "draft-operation-receipt-1").put("status", "committed")
                .put("draft_id", draftId).put("task_id", taskId).put("action", "PLAN_ADD")
                .put("draft_revision", 1).put("task_revision", 1).put("operation_id", body.getString("operation_id"))
                .put("inventory_written", false).put("shopping_written", true)
                .put("scope", JSONObject().put("user_id", user).put("household_id", home))
            throw SocketTimeoutException("fixture dropped response")
        }

        override suspend fun operation(id: String): JSONObject {
            if (!receiptVisible) throw CloudFailure(404, "fixture receipt is not visible")
            return requireNotNull(savedReceipt).also { assertEquals(id, it.getString("operation_id")) }
        }
    }
}
