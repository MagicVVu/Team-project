package com.example.teamapp

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.core.content.ContextCompat
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.*
import com.example.teamapp.ui.PhotoScanFlow
import com.example.teamapp.ui.theme.TeamAppTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.time.LocalDate

/** Uses isolated local records and synthetic recognition results except in device OCR and camera tests. */
class PhotoScanFlowTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var context: Context
    private lateinit var store: InventoryStore
    private lateinit var fixture: File
    private lateinit var uri: String
    private val preferences = listOf("magicvvu_v1", "mewstow_media_drafts_v1")

    @Before fun setup() {
        context = isolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        clearPreferences()
        store = InventoryStore(context)
        fixture = File.createTempFile("p3_ui_", ".png", photoDirectory(context))
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        fixture.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        uri = photoUri(context, fixture).toString()
    }

    @After fun clean() {
        fixture.delete()
        clearPreferences()
    }

    private fun clearPreferences() {
        preferences.forEach { context.getSharedPreferences(it, 0).edit().clear().commit() }
    }

    private fun isolatedContext(base: Context): Context = object : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences("p3_photo_test_$name", mode)
    }

    private fun recognized(expiry: String = "") = PhotoRecognitionResult(
        uri, uri, PhotoDraft("Milk", "250ml", "", "食品", expiry), "Milk 250ml", false, true
    )

    private fun launch(service: PhotoRecognizer = PhotoRecognizer { _, _ -> recognized() }, initialUri: String = uri) {
        compose.setContent { IsolatedPhotoFlow(service, initialUri) }
    }

    @Composable
    private fun IsolatedPhotoFlow(service: PhotoRecognizer, initialUri: String) {
        val activityContext = LocalContext.current
        val photoContext = remember(activityContext) { isolatedContext(activityContext) }
        CompositionLocalProvider(LocalContext provides photoContext) {
            TeamAppTheme { PhotoScanFlow(store, {}, {}, service, initialUri) }
        }
    }

    private fun openEditor() {
        val reviewButtons = compose.onAllNodesWithText("核对入库").filter(isEnabled())
        compose.waitUntil(8_000) { reviewButtons.fetchSemanticsNodes().isNotEmpty() }
        reviewButtons[0].performScrollTo().performClick()
        compose.onNodeWithTag("photo-name").assertExists()
    }

    @Test fun realBundledOcrReadsPackageAndDoesNotWriteStock() = runBlocking {
        val bitmap = Bitmap.createBitmap(1000, 1400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(247, 245, 234))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.WHITE
        canvas.drawRoundRect(140f, 90f, 860f, 1270f, 70f, 70f, paint)
        paint.color = Color.rgb(42, 59, 38)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 128f
        canvas.drawText("纯牛奶", 500f, 420f, paint)
        paint.textSize = 62f
        canvas.drawText("净含量 250mL", 500f, 590f, paint)
        canvas.drawText("计量单位：瓶", 500f, 730f, paint)
        paint.textSize = 48f
        canvas.drawText("生产日期 2026-10-25", 500f, 900f, paint)
        canvas.drawText("有效期至 2026-10-28", 500f, 1020f, paint)
        fixture.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()

        val result = LocalPhotoRecognizer(context).recognize(uri, false)
        assertTrue("Bundled OCR must run on the device", result.rawText.contains("纯牛奶"))
        assertEquals("纯牛奶", result.draft.name)
        assertEquals("250ml", result.draft.specification)
        assertEquals("2026-10-28", result.draft.expiry)
        assertTrue(store.items.isEmpty())
        if (!result.cutout) assertEquals(uri, result.displayUri)
    }

    @Test fun realCameraShutterProducesAReadablePhotoBeforeReview() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            val command = "pm grant ${context.packageName} ${Manifest.permission.CAMERA}"
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
                it.readBytes()
            }
        }
        var captured = ""
        launch(
            service = PhotoRecognizer { value, _ ->
                captured = value
                PhotoRecognitionResult(value, value, PhotoDraft(), "", false, true)
            },
            initialUri = ""
        )

        val shutters = compose.onAllNodesWithTag("photo-shutter").filter(isEnabled())
        compose.waitUntil(20_000) { shutters.fetchSemanticsNodes().isNotEmpty() }
        shutters[0].performClick()
        val recognizeSelection = compose.onAllNodesWithText("识别选定区域").filter(isEnabled())
        compose.waitUntil(8_000) { recognizeSelection.fetchSemanticsNodes().isNotEmpty() }
        recognizeSelection[0].performScrollTo().performClick()
        openEditor()
        assertTrue(captured.startsWith("content://"))
        assertNotNull(loadPhotoBitmap(context, captured, 128))
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }
    }

    @Test fun recognitionAndPreviewNeverWriteStock() {
        launch()
        openEditor()
        compose.onNodeWithTag("photo-specification").assertTextContains("250ml")
        compose.onNodeWithTag("photo-quantity").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
        )
        compose.onNodeWithTag("photo-confirm").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }
    }

    @Test fun oneConfirmationAddsIndividualItemsAndPreservesPhoto() {
        launch()
        openEditor()
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("2")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("photo-confirm").performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.size == 2 }
        compose.runOnIdle {
            store.items.forEach { item ->
                assertEquals(1.0, item.quantity, 0.0)
                assertEquals("件", item.unit)
                assertEquals("250ml", item.specification)
                assertEquals("Milk", item.name)
                assertEquals(uri, item.image)
                assertEquals(LocalDate.now().toString(), item.purchasedAt)
            }
        }
        compose.onNodeWithText("Milk · 已完成", substring = true).assertExists()
    }

    @Test fun packageVolumeCannotBeSubmittedAsCount() {
        launch()
        openEditor()
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("250ml")
        compose.onNodeWithTag("photo-confirm").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }
    }

    @Test fun editedDraftAndDateSurviveRestoreWithoutDuplicateWrites() {
        val restorer = StateRestorationTester(compose)
        restorer.setContent {
            IsolatedPhotoFlow(PhotoRecognizer { _, _ -> recognized("2026-10-28") }, uri)
        }
        openEditor()
        compose.onNodeWithTag("photo-name").performTextReplacement("My milk")
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("2")
        compose.onNodeWithTag("photo-location").performScrollTo().performTextReplacement("Kitchen shelf")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("photo-expiry").performScrollTo()
        compose.onNodeWithTag("expiry-wheel-day-29").performClick()
        compose.onNodeWithTag("expiry-wheel-day-30").performClick()
        restorer.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("photo-name").performScrollTo().assertTextContains("My milk")
        compose.onNodeWithTag("photo-quantity").performScrollTo().assertTextContains("2")
        compose.onNodeWithTag("photo-location").performScrollTo().assertTextContains("Kitchen shelf")
        compose.onNodeWithTag("photo-expiry").performScrollTo()
        compose.onNodeWithTag("expiry-wheel-year-2026").assertIsSelected()
        compose.onNodeWithTag("expiry-wheel-month-10").assertIsSelected()
        compose.onNodeWithTag("expiry-wheel-day-30").assertIsSelected()
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }

        compose.onNodeWithTag("photo-confirm").performScrollTo().performClick()
        compose.waitUntil(5_000) { store.items.size == 2 }
        compose.runOnIdle {
            assertEquals(listOf("2026-10-30", "2026-10-30"), store.items.map { it.expiry })
            assertEquals(listOf(1.0, 1.0), store.items.map { it.quantity })
        }
    }

    @Test fun skippingRecognizedItemDoesNotWrite() {
        launch()
        val skipButtons = compose.onAllNodesWithText("跳过").filter(isEnabled())
        compose.waitUntil(8_000) { skipButtons.fetchSemanticsNodes().isNotEmpty() }
        skipButtons[0].performScrollTo().performClick()
        compose.onNodeWithText("Milk · 已跳过", substring = true).assertExists()
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }
    }

    @Test fun multiItemStagingCanSkipOneWithoutLosingTheOther() {
        val rows = listOf(MediaCandidate(name = "Milk", quantity = "1"), MediaCandidate(name = "Apple", quantity = "5"))
        MediaDrafts(context, "guest|inventory").save(JSONObject().put("uri", uri).put("items", JSONArray(rows.map { it.json() })))
        launch()
        compose.onAllNodesWithText("跳过")[0].performScrollTo().performClick()
        compose.onNodeWithText("Milk · 已跳过", substring = true).assertExists()
        compose.onNodeWithText("2. Apple").assertExists()
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }
    }

    @Test fun cancellationIgnoresLateRecognitionResult() {
        val response = CompletableDeferred<PhotoRecognitionResult>()
        launch(PhotoRecognizer { _, _ -> response.await() })
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("photo-cancel-recognition").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("photo-cancel-recognition").performClick()
        compose.runOnIdle { response.complete(recognized()) }
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }
        compose.onNodeWithText("已停止识别", substring = true).assertExists()
        compose.onNodeWithText("核对入库").assertDoesNotExist()
    }

    @Test fun failedRecognitionStillAllowsManualReview() {
        launch(PhotoRecognizer { _, _ -> error("synthetic OCR failure") })
        openEditor()
        compose.onNodeWithTag("photo-name").performTextReplacement("Apple")
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("1")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("photo-expiry").performScrollTo()
        compose.onNodeWithText("未设置").assertExists()
        compose.runOnIdle { assertTrue(store.items.isEmpty()) }
    }
}
