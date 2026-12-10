package com.example.teamapp

import android.content.ClipboardManager
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityEvent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.CloudAccount
import com.example.teamapp.data.CloudApi
import com.example.teamapp.data.CloudCredentials
import com.example.teamapp.data.CloudFailure
import com.example.teamapp.data.CloudStore
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.ui.AppEntry
import com.example.teamapp.ui.CloudFamilySetup
import com.example.teamapp.ui.HouseholdPage
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.theme.TeamAppTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class HouseholdPageTest {
    @get:Rule val compose = createComposeRule()
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "household_ui_${UUID.randomUUID()}_"
    private val prefs = mutableSetOf<String>()
    private val context = object : ContextWrapper(target) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            prefs += prefix + name
            return super.getSharedPreferences(prefix + name, mode)
        }
    }

    @After fun cleanUp() {
        prefs.forEach { target.getSharedPreferences(it, 0).edit().clear().commit() }
    }

    @Test fun guestCreatesOneHouseholdAndKeepsItsNameOnReopen() {
        val store = InventoryStore(context)
        compose.setContent { TeamAppTheme(darkTheme = false) { MagicApp(store) } }
        compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
        val profileCard = compose.onNodeWithTag("profile-household-card")
        profileCard.performScrollTo().performClick()
        compose.onNodeWithText("创建/加入家庭").assertIsDisplayed().performClick()
        compose.onNodeWithTag("household-join-tab").assertIsDisplayed().performClick()
        compose.onNodeWithText("登录后加入").assertIsDisplayed()
        compose.onNodeWithTag("household-create-tab").performClick()
        compose.onNodeWithTag("household-setup-input").performTextInput("试验家庭")
        compose.onNodeWithTag("household-setup-submit").performClick()
        assertIdentity("试验家庭", "本机管理员")
        compose.onNodeWithTag("household-setup-entry").assertDoesNotExist()
        compose.onNodeWithText("新家庭名称").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        profileCard.performScrollTo().performClick()
        assertIdentity("试验家庭", "本机管理员")
        assertEquals("试验家庭", InventoryStore(context).family)
    }

    @Test fun signedInUserWithoutMembershipCanChooseToJoinWithAnInvite() {
        CloudCredentials(context).save(CloudAccount(BuildConfig.CLOUD_API_URL, "offline-test", "user", "测试用户"))
        val store = InventoryStore(context)
        compose.setContent { TeamAppTheme(darkTheme = true) { CloudFamilySetup(store) {} } }
        compose.onNodeWithTag("household-identity").assertDoesNotExist()
        compose.onNodeWithText("创建/加入家庭").performClick()
        compose.onNodeWithTag("household-setup-submit").assertTextEquals("创建家庭").assertIsNotEnabled()
        compose.onNodeWithTag("household-join-tab").performClick()
        val submit = compose.onNodeWithTag("household-setup-submit").assertTextEquals("加入家庭")
        submit.assertIsNotEnabled()
        compose.onNodeWithTag("household-setup-input").performTextInput("fixture-invitation")
        submit.assertIsEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("household-setup-entry").assertIsDisplayed()
        assertEquals("", store.cloud.account?.householdId)
    }

    @Test fun cloudProfileCardOpensHouseholdWithExpandableStockRules() {
        val store = seedCloudHousehold(HouseholdApi("owner", JSONArray()))
        compose.setContent { TeamAppTheme(darkTheme = false) { MagicApp(store) } }
        compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
        compose.onNodeWithText("库存规则").assertDoesNotExist()
        compose.onNodeWithText("家庭与库存").assertDoesNotExist()
        compose.onNodeWithText("我的家庭").assertDoesNotExist()
        val profileCard = compose.onNodeWithTag("profile-household-card").assertIsDisplayed()
        val cardBounds = profileCard.getUnclippedBoundsInRoot()
        val avatarBounds = compose.onNodeWithTag("profile-avatar", useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val cordBounds = compose.onNodeWithTag("assistant-pull-cord").getUnclippedBoundsInRoot()
        val screenRight = compose.onRoot().getUnclippedBoundsInRoot().right
        val textBounds = listOf("测试用户", "原有家庭", "编辑我的家庭 ›").map { label ->
            compose.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot()
        }
        val textStart = textBounds.first().left
        val textEnd = textBounds.maxOf { it.right }
        val contentHeight = maxOf(avatarBounds.bottom - avatarBounds.top, textBounds.last().bottom - textBounds.first().top)
        assertEquals("Profile card height follows its contents", 24f, (cardBounds.bottom - cardBounds.top - contentHeight).value, 1f)
        assertTrue("Profile text shares a common left edge", textBounds.all { it.left == textStart })
        val cardCenter = (cardBounds.left + cardBounds.right) / 2
        val textCenter = (textStart + textEnd) / 2
        assertEquals("Avatar is inset from the card edge", 24f, (avatarBounds.left - cardBounds.left).value, 1f)
        assertEquals("Profile text is shifted right of center", 24f, (textCenter - cardCenter).value, 1f)
        assertEquals("Pull cord is inset from the screen edge", 8f, (screenRight - cordBounds.right).value, 1f)
        assertTrue("Profile text stays between the avatar and pull cord",
            textStart >= avatarBounds.right && textEnd <= cordBounds.left)
        profileCard.performClick()
        assertIdentity("原有家庭", "所有者")
        val rules = compose.onNodeWithText("库存规则").performScrollTo()
        val days = compose.onNodeWithText("提前提醒天数")
        val stockNotice = compose.onNodeWithText("当数量少于物品最低库存时提示不足。", substring = true)
        val aiNotice = compose.onNodeWithText("此处修改登记阈值。", substring = true)
        val help = compose.onNodeWithContentDescription("库存规则说明")
        days.assertDoesNotExist()
        help.assertIsDisplayed().performTouchInput { click() }
        stockNotice.assertIsDisplayed()
        aiNotice.assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        days.assertDoesNotExist()
        rules.performClick()
        days.performScrollTo().assertIsDisplayed()
        stockNotice.assertDoesNotExist()
        aiNotice.assertDoesNotExist()
        compose.onNodeWithTag("subpage-title").assertTextEquals("我的家庭")
        compose.onNodeWithContentDescription("返回").performClick()
        profileCard.assertIsDisplayed()
    }

    @Test fun ownerEditsWithPencilAndCancelDiscardsDraft() {
        val api = openCloudHousehold("owner")
        assertIdentity(api.homeName, "所有者")
        val name = compose.onNodeWithTag("household-name", useUnmergedTree = true)
        val edit = compose.onNodeWithTag("household-edit-name").assertContentDescriptionEquals("修改家庭名称")
        val nameBounds = name.fetchSemanticsNode().boundsInRoot
        assertTrue("Pencil is on the right of the household name",
            edit.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left >= nameBounds.right)
        edit.performClick()
        val input = compose.onNodeWithTag("household-name-input")
        input.performTextReplacement("取消的名字")
        compose.onNodeWithTag("household-cancel-name").performClick()
        name.assertTextEquals("原有家庭")
        assertEquals(0, api.renames)
        edit.performClick()
        input.assertTextContains("原有家庭")
        input.performTextReplacement("更新后的家庭")
        compose.onNodeWithTag("household-save-name").performClick()
        name.assertTextEquals("更新后的家庭")
        assertEquals(1, api.renames)
        compose.onNodeWithText("加入时间：2026年10月2日").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("所有者退出", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("household-setup-entry").assertDoesNotExist()
    }

    @Test fun ordinaryMemberSeesIdentityAndDateWithoutOwnerControls() {
        openCloudHousehold("member")
        assertIdentity("原有家庭", "成员")
        compose.onNodeWithTag("household-edit-name").assertDoesNotExist()
        compose.onNodeWithText("解散家庭").assertDoesNotExist()
        compose.onNodeWithText("邀请新成员").assertDoesNotExist()
        compose.onNodeWithTag("household-setup-entry").assertDoesNotExist()
        compose.onNodeWithText("加入时间：2026年10月2日").performScrollTo().assertIsDisplayed()
    }

    @Test fun pullingDownReloadsMembersAndPermissions() {
        val api = openCloudHousehold("owner")
        compose.onNodeWithText("刷新成员与权限").assertDoesNotExist()
        compose.onNodeWithText("测试用户").assertIsDisplayed()
        compose.runOnIdle {
            api.memberName = "更新后的成员"
            api.role = "member"
        }
        val page = compose.onNodeWithTag("household-pull-refresh")
        page.performTouchInput { swipeDown(startY = height * 0.25f, endY = height * 0.30f) }
        compose.onNodeWithText("测试用户").assertIsDisplayed()
        compose.onNodeWithText("邀请新成员").assertExists()
        page.performTouchInput { swipeDown(startY = height * 0.2f, endY = height * 0.85f) }
        compose.onNodeWithText("更新后的成员").assertIsDisplayed()
        assertIdentity("原有家庭", "成员")
        compose.onNodeWithText("解散家庭").assertDoesNotExist()
        compose.onNodeWithText("邀请新成员").assertDoesNotExist()
        compose.onNodeWithText("退出家庭").assertExists()
    }

    @Test fun scheduledSyncKeepsHouseholdInteractiveAndAppliesChangedData() {
        val inventory = JSONArray()
        val api = HouseholdApi("owner", inventory)
        val store = seedCloudHousehold(api)
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        api.beforeAccountRead = {
            started.complete(Unit)
            response.await()
        }
        compose.setContent { TeamAppTheme(darkTheme = false) { AppEntry(store) } }
        compose.waitUntil(5_000) { started.isCompleted }
        compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("profile-household-card").performScrollTo().performClick()

        assertIdentity("原有家庭", "所有者")
        compose.onNodeWithText("邀请新成员").assertIsEnabled()
        compose.onNodeWithText("解散家庭").assertIsEnabled()
        compose.onNodeWithTag("household-pull-refresh").assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)
        )
        locationCard("冰箱").assert(hasText("0 件物品"))
        compose.onNodeWithTag("household-edit-name").assertIsEnabled().performClick()
        val draft = compose.onNodeWithTag("household-name-input")
        draft.performTextReplacement("进行中的编辑")
        compose.onNodeWithTag("household-save-name").assertIsEnabled()

        compose.runOnIdle {
            api.homeName = "同步后的家庭"
            inventory.put(JSONObject().put("id", "remote-item").put("version", 1)
                .put("name", "共享牛奶").put("unit", "盒").put("storage_location", "冰箱"))
            response.complete(Unit)
        }
        compose.waitUntil(5_000) { store.cloud.items.any { it.id == "remote-item" } }
        draft.assertTextContains("进行中的编辑")
        compose.onNodeWithTag("household-cancel-name").performClick()
        assertIdentity("同步后的家庭", "所有者")
        locationCard("冰箱").performScrollTo().assert(hasText("1 件物品"))
        compose.onNodeWithText("邀请新成员").assertIsEnabled()
    }

    @Test fun backgroundFailureKeepsExistingDataAndStillRecognizesAnExpiredSession() {
        val api = HouseholdApi("owner", JSONArray())
        val cloud = seedCloudHousehold(api).cloud
        val unavailable = CloudFailure(503, "测试同步暂不可用")
        api.beforeAccountRead = { throw unavailable }

        runBlocking {
            assertEquals(unavailable, runCatching { cloud.refresh(inBackground = true) }.exceptionOrNull())
            assertNull(cloud.error)
            assertEquals("原有家庭", cloud.household?.name)
            assertEquals(unavailable, runCatching { cloud.refresh() }.exceptionOrNull())
            assertEquals(unavailable.message, cloud.error)

            val unauthorized = CloudFailure(401, "测试登录已失效")
            api.beforeAccountRead = { throw unauthorized }
            assertEquals(unauthorized, runCatching { cloud.refresh(inBackground = true) }.exceptionOrNull())
            assertTrue(cloud.expired)
            assertEquals(unauthorized.message, cloud.error)
        }
    }

    @Test fun inviteAndDissolveUseTheHouseholdContentWidth() {
        openCloudHousehold("owner")
        val card = compose.onNodeWithTag("household-identity").getUnclippedBoundsInRoot()
        val invite = compose.onNodeWithText("邀请新成员").performScrollTo().assertIsDisplayed()
        val button = invite.getUnclippedBoundsInRoot()
        val dissolve = compose.onNodeWithText("解散家庭").getUnclippedBoundsInRoot()
        assertEquals(card.left, button.left)
        assertEquals(card.right, button.right)
        assertEquals(card.left, dissolve.left)
        assertEquals(card.right, dissolve.right)
        assertTrue("The invite button must be above the dissolve action", button.bottom <= dissolve.top)
    }

    @Test fun inviteDialogCopiesTheEightCharacterCodeAndClosesOnConfirm() {
        val api = openCloudHousehold("owner")
        compose.onNodeWithText("邀请新成员").performScrollTo().performClick()
        val inDialog = hasAnyAncestor(isDialog())
        val code = compose.onNode(hasText(api.inviteCode) and inDialog).assertIsDisplayed()
        val copy = compose.onNode(hasContentDescription("复制") and hasClickAction() and inDialog).assertIsDisplayed()
        val confirm = compose.onNode(hasText("确定") and inDialog).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        code.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        assertEquals(1, layout.lineCount)
        assertEquals(api.inviteCode.length, layout.getLineEnd(0, visibleEnd = true))
        assertTrue("The invite code must not be ellipsized", !layout.isLineEllipsized(0))
        val visible = code.fetchSemanticsNode().boundsInRoot
        assertTrue("The full line must fit inside the code field",
            layout.getLineLeft(0) >= 0f && layout.getLineRight(0) <= visible.width + 1f &&
                layout.getLineBottom(0) <= visible.height + 1f)
        assertTrue(copy.getUnclippedBoundsInRoot().left >= code.getUnclippedBoundsInRoot().right)
        assertTrue(confirm.getUnclippedBoundsInRoot().top >= copy.getUnclippedBoundsInRoot().bottom)

        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeAndWaitForEvent(
            { copy.performClick() },
            { event ->
                event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED &&
                    event.text.any { it.toString() == "邀请码30分钟内有效，仅能使用一次" }
            },
            5_000
        )
        compose.runOnIdle {
            val clipboard = target.getSystemService(ClipboardManager::class.java)
            assertEquals(api.inviteCode, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
        code.assertIsDisplayed()
        confirm.performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithText(api.inviteCode).assertDoesNotExist()
    }

    @Test fun locationCardsShowTwoColumnsAndOnlyTheSelectedActiveInventory() {
        val store = InventoryStore(context)
        store.createLocalHousehold("测试家庭")
        store.saveItem(StockItem(name = "酸奶", quantity = 2.0, unit = "瓶", location = "冰箱"))
        store.saveItem(StockItem(name = "鸡蛋", quantity = 1.0, unit = "个", location = "冰箱"))
        store.saveItem(StockItem(name = "食盐", quantity = 1.0, unit = "袋", location = "厨房"))
        val finished = StockItem(name = "用完的牛奶", quantity = 1.0, unit = "盒", location = "冰箱")
        store.saveItem(finished)
        store.changeQuantity(finished.id, -1.0)
        compose.setContent { TeamAppTheme { MagicApp(store, startInHousehold = true) } }

        val fridge = locationCard("冰箱").performScrollTo().assertIsDisplayed()
        val kitchen = locationCard("厨房")
        val cabinet = locationCard("储物柜")
        val balcony = locationCard("阳台")
        val first = fridge.getUnclippedBoundsInRoot()
        val second = kitchen.getUnclippedBoundsInRoot()
        val third = cabinet.getUnclippedBoundsInRoot()
        val fourth = balcony.getUnclippedBoundsInRoot()
        assertEquals(first.top, second.top)
        assertEquals(third.top, fourth.top)
        assertEquals(first.left, third.left)
        assertEquals(second.right, fourth.right)
        assertTrue(first.right < second.left && first.bottom < third.top)
        fridge.assert(hasText("3 件物品"))
        kitchen.assert(hasText("1 件物品"))
        cabinet.assert(hasText("0 件物品"))

        fridge.performClick()
        compose.onNodeWithText("鸡蛋").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("酸奶").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("食盐").assertDoesNotExist()
        compose.onNodeWithText("用完的牛奶").assertDoesNotExist()
        compose.onNodeWithText("鸡蛋").performClick()
        val details = compose.onNodeWithTag("product-inventory-detail")
        details.assert(hasAnyDescendant(hasText("鸡蛋")))
        compose.onNodeWithTag("inventory-detail-close").performClick()
        details.assertDoesNotExist()
        compose.onNodeWithText("鸡蛋").assertIsDisplayed()
        Espresso.pressBack()
        cabinet.performScrollTo().performClick()
        compose.onNodeWithText("这里还没有在库物品").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        fridge.performScrollTo().assertIsDisplayed()
    }

    @Test fun addLocationOpensAFormAndPersistsOnlyOnSave() {
        val store = InventoryStore(context)
        store.createLocalHousehold("测试家庭")
        showHouseholdPage(store)
        val add = compose.onNode(hasText("新增存放位置") and hasClickAction())
        add.performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        add.performClick()
        compose.onNode(hasSetTextAction()).performTextInput("不保存的位置")
        compose.onNodeWithText("取消").performClick()
        locationCard("不保存的位置").assertDoesNotExist()

        add.performClick()
        val input = compose.onNode(hasSetTextAction())
        val save = compose.onNodeWithText("保存").assertIsNotEnabled()
        input.performTextInput("冰箱")
        save.assertIsNotEnabled()
        input.assertTextContains("冰箱")
        input.performTextReplacement("地下室")
        save.performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        val added = locationCard("地下室").performScrollTo().assertIsDisplayed()
        added.assert(hasText("0 件", substring = true))
        assertEquals(1, InventoryStore(context).locations.count { it == "地下室" })
        val first = locationCard("冰箱").getUnclippedBoundsInRoot()
        val last = added.getUnclippedBoundsInRoot()
        assertEquals(first.right - first.left, last.right - last.left)
    }

    @Test fun cloudInventoryIntroducesItsOwnStorageLocation() {
        val stock = JSONObject().put("id", "remote-item").put("version", 1)
            .put("name", "共享储物箱").put("unit", "个").put("storage_location", "楼梯间")
        openCloudHousehold("member", JSONArray().put(stock))
        val location = locationCard("楼梯间").performScrollTo().assertIsDisplayed()
        location.assert(hasText("1 件", substring = true)).performClick()
        compose.onNodeWithText("共享储物箱").assertIsDisplayed()
    }

    private fun locationCard(name: String) = compose.onNode(hasText(name) and hasClickAction())

    private fun assertIdentity(expectedName: String, expectedRole: String) {
        val inCard = hasAnyAncestor(hasTestTag("household-identity"))
        compose.onNode(hasText(expectedName) and inCard, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText(expectedRole, substring = true) and inCard, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun openCloudHousehold(role: String, inventory: JSONArray = JSONArray()): HouseholdApi {
        val api = HouseholdApi(role, inventory)
        showHouseholdPage(seedCloudHousehold(api))
        return api
    }

    private fun seedCloudHousehold(api: HouseholdApi): InventoryStore {
        CloudCredentials(context).save(CloudAccount(BuildConfig.CLOUD_API_URL, "offline-test", "user", "测试用户", "home"))
        val cloud = CloudStore(context) { _, _ -> api }
        runBlocking { cloud.refresh() }
        return InventoryStore(context, cloud)
    }

    private fun showHouseholdPage(store: InventoryStore) {
        val snackbar = SnackbarHostState()
        compose.setContent {
            TeamAppTheme {
                AppLanguageProvider("zh-CN") {
                    HouseholdPage(store, snackbar, notify = {}, onOpenAuth = {}, onBack = {})
                }
            }
        }
    }

    private class HouseholdApi(var role: String, private val inventory: JSONArray) : CloudApi(BuildConfig.CLOUD_API_URL) {
        val inviteCode = "A7T4W6X9"
        var homeName = "原有家庭"
        var memberName = "测试用户"
        var renames = 0
        var beforeAccountRead: suspend () -> Unit = {}

        override suspend fun request(method: String, path: String, body: JSONObject?): JSONObject {
            fun listOfRow(row: JSONObject) = JSONObject().put("items", JSONArray().put(row))
            return when {
                method == "GET" && path == "/api/v1/users/me" -> {
                    beforeAccountRead()
                    JSONObject().put("display_name", "测试用户")
                }
                method == "GET" && path == "/api/v1/households" ->
                    listOfRow(JSONObject().put("id", "home").put("name", homeName).put("my_role", role))
                method == "GET" && path == "/api/v1/households/home/members" ->
                    listOfRow(JSONObject().put("user_id", "user").put("display_name", memberName)
                        .put("role", role).put("joined_at", "2026-10-02T08:09:11Z"))
                method == "GET" && path.startsWith("/api/v1/households/home/inventory-items?") ->
                    JSONObject().put("items", inventory).put("total", inventory.length())
                method == "GET" && path.startsWith("/api/v1/households/home/") ->
                    JSONObject().put("items", JSONArray()).put("total", 0)
                method == "POST" && path == "/api/v1/households/home/invitations" ->
                    JSONObject().put("invite_code", inviteCode)
                method == "PATCH" && path == "/api/v1/households/home" -> {
                    check(role == "owner")
                    homeName = requireNotNull(body).getString("name")
                    renames++
                    JSONObject().put("id", "home").put("name", homeName)
                }
                else -> error("Unexpected fixture route: $method $path")
            }
        }
    }
}
