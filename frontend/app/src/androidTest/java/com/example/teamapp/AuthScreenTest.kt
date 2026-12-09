package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.CloudAccount
import com.example.teamapp.data.CloudCredentials
import com.example.teamapp.data.CloudStore
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.ui.AppEntry
import com.example.teamapp.ui.AuthScreen
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.theme.TeamAppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AuthScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun checkLoginFirstScreen() {
        val submit = compose.onNodeWithTag("auth-submit").assertIsDisplayed()
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        assertTrue("The login button is fully visible before scrolling",
            submit.fetchSemanticsNode().boundsInRoot.height >= 50f * density - 1f)
        compose.onAllNodesWithText("以游客身份体验").assertCountEquals(1)
        compose.onNodeWithText("登录后可与家人共享库存", substring = true).assertDoesNotExist()
        compose.onNodeWithText("数据与隐私说明").assertExists()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = context.cacheDir.resolve("auth-verification").apply { mkdirs() }
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        folder.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun accountChangesOpenPhoneVerificationWithoutCallingTheServer() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("account_verification_ui_$name", mode)
        }
        val credentials = CloudCredentials(context)
        credentials.save(CloudAccount(BuildConfig.CLOUD_API_URL, "test-session", "test-user", "测试用户"))
        try {
            val store = InventoryStore(context, CloudStore(context) { _, _ -> error("Preview must not create an API client") })
            compose.setContent { TeamAppTheme(darkTheme = false) { MagicApp(store) } }
            compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
            compose.onNode(hasText("账号设置") and hasClickAction()).performScrollTo().performClick()
            compose.onNodeWithText("已连接", substring = true).assertDoesNotExist()
            compose.onNodeWithText("保存资料").assertIsDisplayed()

            compose.onNodeWithText("改绑手机号").performScrollTo().performClick()
            compose.onNodeWithText("手机号验证").assertIsDisplayed()
            compose.onNodeWithText("改绑前，请先验证当前绑定的手机号。").assertIsDisplayed()
            compose.onNodeWithText("获取验证码").performClick()
            compose.onNodeWithText("短信验证暂未接入。").assertIsDisplayed()
            compose.onNodeWithText("知道了").performClick()

            compose.onNodeWithText("修改账号密码").performScrollTo().performClick()
            compose.onNodeWithText("修改密码前，请先验证当前绑定的手机号。").assertIsDisplayed()
            compose.onNodeWithText("获取验证码").assertIsEnabled()
            compose.onNodeWithText("取消").performClick()
            compose.onNode(isDialog()).assertDoesNotExist()
            assertEquals("测试用户", store.cloud.account?.displayName)
        } finally {
            credentials.save(null)
        }
    }

    @Test fun lightFormsValidateAndDoNotReportAuthenticationSuccess() {
        var guestCount = 0
        compose.setContent { TeamAppTheme(darkTheme = false) { AuthScreen { guestCount++ } } }
        compose.onNodeWithTag("auth-server").assertDoesNotExist()
        checkLoginFirstScreen()
        screenshot("light-login")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithText("请输入大陆 11 位手机号或带国家码的号码").assertExists()
        compose.onNodeWithText("请输入密码").assertExists()
        compose.onNodeWithTag("auth-phone").performScrollTo().performTextInput("13800138000")
        compose.onNodeWithTag("auth-password").performScrollTo().performTextInput("green123456")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithTag("auth-service-notice").assertExists()
        compose.onNodeWithText("去注册").performScrollTo().performClick()
        compose.onNodeWithTag("auth-server").assertDoesNotExist()
        compose.onNodeWithTag("auth-password").assertTextContains("")
        screenshot("light-register")
        compose.onNodeWithTag("auth-nickname").performScrollTo().performTextInput("猫又")
        compose.onNodeWithTag("auth-phone").performScrollTo().performTextInput("13800138000")
        compose.onNodeWithTag("auth-password").performScrollTo().performTextInput("green123456")
        compose.onNodeWithTag("auth-confirmation").performScrollTo().performTextInput("green456")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithText("两次输入的密码不一致").assertExists()
        compose.onNodeWithTag("auth-confirmation").performScrollTo().performTextClearance()
        compose.onNodeWithTag("auth-confirmation").performTextInput("green123456")
        compose.onNodeWithTag("auth-submit").performScrollTo().performClick()
        compose.onNodeWithTag("auth-service-notice").assertExists()
        compose.onNodeWithText("以游客身份体验").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, guestCount) }
    }

    @Test fun darkFormsAndGuestCanNavigateBackFromProfile() {
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("auth_test_$name", mode)
        }
        val preferences = context.getSharedPreferences("magicvvu_v1", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        try {
            val store = InventoryStore(context)
            compose.setContent { TeamAppTheme(darkTheme = true) { AppEntry(store) } }
            checkLoginFirstScreen()
            screenshot("dark-login")
            compose.onNodeWithText("去注册").performScrollTo().performClick()
            screenshot("dark-register")
            compose.onNodeWithText("以游客身份体验").performScrollTo().performClick()
            compose.onNodeWithText("我的", useUnmergedTree = true).performClick()
            compose.onNodeWithText("登录 / 注册").performScrollTo().performClick()
            compose.onNodeWithText("登录 Mewstow").assertExists()
            compose.onNodeWithText("以游客身份体验").performScrollTo().performClick()
            compose.onNodeWithText("首页", useUnmergedTree = true).assertExists()
        } finally {
            preferences.edit().clear().commit()
        }
    }
}
