package com.example.teamapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.*
import com.example.teamapp.ui.PhotoScanFlow
import com.example.teamapp.ui.theme.TeamAppTheme
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File

/** Synthetic UI fixtures. These do not replace camera/device/acoustic acceptance. */
class PhotoScanFlowTest {
    @get:Rule val compose=createComposeRule()
    private lateinit var context:Context
    private lateinit var store:InventoryStore
    private lateinit var fixture:File
    private lateinit var uri:String
    @Before fun setup(){
        context=object:ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext){
            override fun getSharedPreferences(name:String,mode:Int):SharedPreferences=super.getSharedPreferences("p3_photo_test_$name",mode)
        }
        listOf("magicvvu_v1","mewstow_media_drafts_v1").forEach {context.getSharedPreferences(it,0).edit().clear().commit()}
        context.getSharedPreferences("magicvvu_v1",0).edit().putString("ui_language","zh-CN").commit()
        store=InventoryStore(context)
        fixture=File.createTempFile("p3_ui_", ".png",photoDirectory(context))
        val bitmap=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
        fixture.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
        uri=photoUri(context,fixture).toString()
    }
    @After fun clean(){fixture.delete();context.getSharedPreferences("mewstow_media_drafts_v1",0).edit().clear().commit()}
    private fun recognized()=PhotoRecognitionResult(uri,uri,PhotoDraft("Milk","250ml","","食品"),"Milk 250ml",false,true)
    private fun launch(service:PhotoRecognizer=PhotoRecognizer{_,_->recognized()}){
        compose.setContent{CompositionLocalProvider(LocalContext provides context){TeamAppTheme{PhotoScanFlow(store,{}, {},service,uri)}}}
    }
    private fun openEditor(){
        compose.waitUntil(8000){compose.onAllNodesWithText("核对入库").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodesWithText("核对入库")[0].performScrollTo().performClick()
        compose.onNodeWithTag("photo-name").assertExists()
    }
    @Test fun recognitionAndPreviewNeverWriteStock(){
        launch();openEditor()
        compose.onNodeWithTag("photo-specification").assertTextContains("250ml")
        compose.onNodeWithTag("photo-quantity").assertTextEquals("")
        compose.onNodeWithTag("photo-confirm").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle{assertTrue(store.items.isEmpty())}
    }
    @Test fun oneConfirmationAddsIndividualItemsAndDoesNotRunNextItem(){
        launch();openEditor()
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("2")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("photo-confirm").performScrollTo().performClick()
        compose.waitUntil(5000){store.items.size==2}
        compose.runOnIdle{assertTrue(store.items.all{it.quantity==1.0&&it.specification=="250ml"&&it.name=="Milk"})}
        compose.onNodeWithText("Milk · 已完成",substring=true).assertExists()
    }
    @Test fun packageVolumeCannotBeSubmittedAsCount(){
        launch();openEditor()
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("250ml")
        compose.onNodeWithTag("photo-confirm").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle{assertTrue(store.items.isEmpty())}
    }
    @Test fun editedFieldsSurviveStateRestoreWithoutWrites(){
        val restorer=StateRestorationTester(compose)
        restorer.setContent{CompositionLocalProvider(LocalContext provides context){TeamAppTheme{PhotoScanFlow(store,{}, {},PhotoRecognizer{_,_->recognized()},uri)}}}
        openEditor()
        compose.onNodeWithTag("photo-name").performTextReplacement("My milk")
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("3")
        compose.onNodeWithTag("photo-location").performScrollTo().performTextReplacement("Kitchen shelf")
        Espresso.closeSoftKeyboard();restorer.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("photo-name").performScrollTo().assertTextContains("My milk")
        compose.onNodeWithTag("photo-quantity").performScrollTo().assertTextContains("3")
        compose.onNodeWithTag("photo-location").performScrollTo().assertTextContains("Kitchen shelf")
        compose.runOnIdle{assertTrue(store.items.isEmpty())}
    }
    @Test fun skippingRecognizedItemDoesNotWrite(){
        launch()
        compose.waitUntil(8000){compose.onAllNodesWithText("跳过").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("跳过").performScrollTo().performClick()
        compose.onNodeWithText("Milk · 已跳过",substring=true).assertExists()
        compose.runOnIdle{assertTrue(store.items.isEmpty())}
    }
    @Test fun multiItemStagingCanSkipOneWithoutLosingTheOther(){
        val rows=listOf(MediaCandidate(name="Milk",quantity="1"),MediaCandidate(name="Apple",quantity="5"))
        MediaDrafts(context,"guest|inventory").save(JSONObject().put("uri",uri).put("items",JSONArray(rows.map{it.json()})))
        launch()
        compose.onAllNodesWithText("跳过")[0].performScrollTo().performClick()
        compose.onNodeWithText("Milk · 已跳过",substring=true).assertExists()
        compose.onNodeWithText("Apple",substring=false).assertExists()
        compose.runOnIdle{assertTrue(store.items.isEmpty())}
    }
    @Test fun cancellationIgnoresLateRecognitionResult(){
        val response=CompletableDeferred<PhotoRecognitionResult>()
        launch(PhotoRecognizer{_,_->response.await()})
        compose.waitUntil(5000){compose.onAllNodesWithTag("photo-cancel-recognition").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("photo-cancel-recognition").performClick()
        compose.runOnIdle{response.complete(recognized())}
        compose.runOnIdle{assertTrue(store.items.isEmpty())}
        compose.onNodeWithText("已停止识别",substring=true).assertExists()
    }
    @Test fun failedRecognitionStillAllowsManualReview(){
        launch(PhotoRecognizer{_,_->error("synthetic OCR failure")})
        openEditor()
        compose.onNodeWithTag("photo-name").performTextReplacement("Apple")
        compose.onNodeWithTag("photo-quantity").performScrollTo().performTextReplacement("1")
        compose.onNodeWithTag("photo-expiry").performScrollTo().assertTextEquals("")
        compose.runOnIdle{assertTrue(store.items.isEmpty())}
    }
}
