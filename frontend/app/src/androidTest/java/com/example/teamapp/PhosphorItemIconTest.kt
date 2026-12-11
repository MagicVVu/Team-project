package com.example.teamapp

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.photoDirectory
import com.example.teamapp.data.photoUri
import com.example.teamapp.ui.ITEM_ICON_CATALOG_ASSET
import com.example.teamapp.ui.ITEM_ICON_FONT_ASSET
import com.example.teamapp.ui.ItemIcon
import com.example.teamapp.ui.ItemIconCatalog
import com.example.teamapp.ui.MagicApp
import com.example.teamapp.ui.i18n.AppLanguageProvider
import com.example.teamapp.ui.ring.RingItemIllustration
import com.example.teamapp.ui.theme.TeamAppTheme
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhosphorItemIconTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun packagedGlyphsHaveEnglishAndChineseNames() {
        val assets = context.assets
        val catalog = assets.open(ITEM_ICON_CATALOG_ASSET).bufferedReader().use(ItemIconCatalog::read)
        val rows = assets.open(ITEM_ICON_CATALOG_ASSET).bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith('#') }.map { it.split('\t') }.toList()
        }
        val paint = Paint().apply {
            typeface = Typeface.createFromAsset(assets, ITEM_ICON_FONT_ASSET)
            textSize = 32f
        }
        val outline = Path()
        assertEquals(1512, rows.size)
        assertEquals(rows.size, rows.map { it[1] }.toSet().size)
        for (row in rows) {
            val (english, code, chinese) = row
            val expected = ItemIcon(english, String(Character.toChars(code.toInt(16))))
            assertTrue(chinese.any { it in '\u3400'..'\u9fff' })
            val names = listOf(english.uppercase().replace('-', ' '), chinese) +
                row.drop(3).flatMap { it.split('|') }.filter(String::isNotBlank)
            names.forEach { name -> assertEquals(name, expected, catalog.find(name)) }
            assertTrue("Missing font glyph for $english", paint.hasGlyph(expected.glyph))
            outline.rewind()
            paint.getTextPath(expected.glyph, 0, expected.glyph.length, 0f, 0f, outline)
            assertFalse("Empty font outline for $english", outline.isEmpty)
        }
        assertEquals("carrot", catalog.find("有机红萝卜")?.name)
        assertEquals("carrot", catalog.find(" ＯＲＧＡＮＩＣ　ＣＡＲＲＯＴＳ ")?.name)
        assertEquals("orange-slice", catalog.find("Fresh Orange_Slices")?.name)
        assertEquals("fish", catalog.find("三文鱼")?.name)
        assertEquals("t-shirt", catalog.find("纯棉T恤")?.name)
        assertEquals("battery-full", catalog.find("Rechargeable AA Batteries")?.name)
        assertEquals("hard-drives", catalog.find("hard drives")?.name)
        assertNull(catalog.find("茄子"))
        assertNull(catalog.find("Eggplant"))
        assertNull(catalog.find("Scotch eggplant"))
        assertNull(catalog.find("Pegg"))
        assertNull(catalog.find("苹果"))
        assertNull(catalog.find("Apple"))
    }

    @Test fun drawsBothLanguagesAndPreservesPhotoAndMissingIconFallbacks() {
        val photo = File.createTempFile("phosphor-test-", ".png", photoDirectory(context))
        try {
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.RED)
            photo.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()

            val stock = listOf(
                StockItem(id = "chinese", name = "胡萝卜", quantity = 1.0, unit = "个"),
                StockItem(id = "english", name = "Carrots", quantity = 1.0, unit = "个"),
                StockItem(id = "unavailable", name = "Carrot", quantity = 1.0, unit = "个", image = "missing"),
                StockItem(id = "photo", name = "Carrot", quantity = 1.0, unit = "个", image = photoUri(context, photo).toString()),
                StockItem(id = "missing-icon", name = "量变分流适配件ZXQ", category = "其他", quantity = 1.0, unit = "个")
            )
            compose.setContent {
                TeamAppTheme(darkTheme = true) {
                    Row {
                        stock.forEach { item -> RingItemIllustration(item, Modifier.size(28.dp).testTag("sample-${item.id}")) }
                    }
                }
            }
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("item-photo-photo").fetchSemanticsNodes().size == 1 }
            compose.onNodeWithTag("item-photo-photo").assertIsDisplayed()
            val carrots = compose.onAllNodesWithTag("item-icon-carrot", useUnmergedTree = true).assertCountEquals(3)
            val packageIcon = compose.onNodeWithTag("phosphor-item-package", useUnmergedTree = true).assertIsDisplayed()
            val outlines = (0..2).map { carrots[it] } + packageIcon
            outlines.forEach { outline ->
                val rendered = outline.captureToImage().asAndroidBitmap()
                assertTrue("Stock outline should use the theme color", (0 until rendered.width).any { x ->
                    (0 until rendered.height).any { y -> rendered.getPixel(x, y) == 0xFF9BA78B.toInt() }
                })
            }
        } finally {
            photo.delete()
        }
    }

    @Test fun homeRingAndProductDetailShareTheSameIcon() {
        val prefix = "phosphor_navigation_${UUID.randomUUID()}_"
        val preferences = mutableSetOf<String>()
        val testContext = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val isolatedName = prefix + name
                preferences.add(isolatedName)
                return super.getSharedPreferences(isolatedName, mode)
            }
        }
        try {
            val store = InventoryStore(testContext)
            store.saveItem(StockItem(name = "有机香梨", quantity = 1.0, unit = "个"))
            val sector = hasTestTag("ring-card-product:${store.localProducts.single().id}")
            compose.setContent {
                AppLanguageProvider("zh-CN") { TeamAppTheme(darkTheme = false) { MagicApp(store) } }
            }
            val pear = hasTestTag("item-icon-pear")
            compose.onNode(pear, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("库存", useUnmergedTree = true).performClick()
            compose.onNode(pear and hasAnyAncestor(sector), useUnmergedTree = true).assertIsDisplayed()
            compose.onNode(pear and hasAnyAncestor(hasTestTag("ring-info-icon")), useUnmergedTree = true)
                .assertIsDisplayed()
            compose.onNodeWithTag("ring-selected-info").performClick()
            compose.onNode(pear and hasAnyAncestor(hasTestTag("product-inventory-detail")), useUnmergedTree = true)
                .assertIsDisplayed()
        } finally {
            preferences.forEach(context::deleteSharedPreferences)
        }
    }

    @Test fun foodIconsResolveEnglishAndChineseNamesAndUnknownFoodUsesAFoodOutline() {
        val examples = listOf(
            "pear" to "pear",
            "有机香梨" to "pear",
            "Fresh Pears 500g" to "pear",
            "茄子" to "eggplant",
            "Aubergine" to "eggplant",
            "大米" to "rice",
            "Cherry Tomatoes" to "tomato",
            "牛排" to "steak",
            "Frozen Shrimp" to "shrimp",
            "切达奶酪" to "cheese",
            "凤梨" to "pineapple",
            "Grapes" to "grapes",
            "葡萄汁" to "juice",
            "苹果汁" to "juice",
            "蓝莓" to "blueberry",
            "Fresh Mango" to "mango",
            "奇異果" to "kiwi",
            "拉面" to "ramen",
            "Soybeans" to "soybean",
            "Mixed Vegetables" to "vegetable",
            "周末自制混合料" to "food",
        )
        compose.setContent {
            TeamAppTheme(darkTheme = false) {
                Column {
                    examples.withIndex().chunked(6).forEach { row ->
                        Row {
                            row.forEach { (index, example) ->
                                RingItemIllustration(
                                    StockItem(name = example.first, category = "食品", quantity = 1.0, unit = "件"),
                                    Modifier.size(32.dp).testTag("food-example-$index"),
                                )
                            }
                        }
                    }
                }
            }
        }
        examples.forEachIndexed { index, (_, icon) ->
            val sample = hasAnyAncestor(hasTestTag("food-example-$index"))
            compose.onNode(hasTestTag("item-icon-$icon") and sample, useUnmergedTree = true).assertIsDisplayed()
        }
        compose.onAllNodesWithTag("phosphor-item-package", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun toothbrushUsesItsOwnIllustrationInEitherLanguage() {
        compose.setContent { TeamAppTheme(darkTheme = false) {
            Row {
                listOf("软毛牙刷", "Electric Toothbrush", "牙刷架").forEach { name ->
                    RingItemIllustration(StockItem(name = name, category = "日用品", quantity = 1.0, unit = "件"),
                        Modifier.size(32.dp))
                }
            }
        } }
        val brushes = compose.onAllNodesWithTag("item-icon-toothbrush", useUnmergedTree = true).assertCountEquals(2)
        for (index in 0..1) brushes[index].assertIsDisplayed()
    }

    @Test fun supplementalOutlinesCoverItemsMissingFromPhosphor() {
        compose.setContent {
            TeamAppTheme(darkTheme = true) {
                Row {
                    listOf("苹果", "红苹果", "Green Apples", "香蕉", "纯牛奶", "保温瓶", "抽纸", "卫生纸", "Apple logo").forEach { name ->
                        RingItemIllustration(StockItem(name = name, quantity = 1.0, unit = "件"), Modifier.size(32.dp))
                    }
                }
            }
        }
        val apples = compose.onAllNodesWithTag("item-icon-apple", useUnmergedTree = true).assertCountEquals(3)
        for (index in 0..2) apples[index].assertIsDisplayed()
        listOf("banana", "milk", "bottle", "tissue").forEach { id ->
            compose.onNodeWithTag("item-icon-$id", useUnmergedTree = true).assertIsDisplayed()
        }
        compose.onNodeWithTag("phosphor-item-toilet-paper", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("phosphor-item-apple-logo", useUnmergedTree = true).assertIsDisplayed()
    }
}
