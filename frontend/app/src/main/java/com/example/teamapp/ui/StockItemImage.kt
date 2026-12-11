package com.example.teamapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.example.teamapp.R
import com.example.teamapp.data.InventoryContract
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.loadPhotoBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ItemOutline(val id: String, @get:DrawableRes val drawable: Int) {
    Toothbrush("toothbrush", R.drawable.ic_item_toothbrush),
    Apple("apple", R.drawable.ic_item_apple),
    Banana("banana", R.drawable.ic_item_banana),
    Milk("milk", R.drawable.ic_item_milk),
    Bottle("bottle", R.drawable.ic_item_bottle),
    Tissue("tissue", R.drawable.ic_item_tissue);

    companion object {
        private val englishToothbrush = Regex("""(?:^|[\s_-])tooth[\s_-]*brush(?:es)?$""", RegexOption.IGNORE_CASE)
        private val englishApple = Regex("""\bapples?$""", RegexOption.IGNORE_CASE)
        private val englishBanana = Regex("""\bbananas?$""", RegexOption.IGNORE_CASE)
        private val englishDairy = Regex("""\b(?:milk|yogh?urt)$""", RegexOption.IGNORE_CASE)
        private val englishBottle = Regex("""\bbottles?$""", RegexOption.IGNORE_CASE)
        private val englishTissue = Regex("""\b(?:tissues?|tissue box(?:es)?)$""", RegexOption.IGNORE_CASE)

        fun find(itemName: String): ItemOutline? {
            val name = itemName.trim().replace('_', ' ')
            return when {
                name.endsWith("牙刷") || englishToothbrush.containsMatchIn(name) -> Toothbrush
                name.contains("苹果") || name.contains("蘋果") || englishApple.containsMatchIn(name) -> Apple
                name.contains("香蕉") || englishBanana.containsMatchIn(name) -> Banana
                name.endsWith("奶") || name.endsWith("奶粉") || englishDairy.containsMatchIn(name) -> Milk
                name.endsWith("瓶") || englishBottle.containsMatchIn(name) -> Bottle
                name.endsWith("抽纸") || name.endsWith("纸巾") || name.endsWith("面巾纸") || englishTissue.containsMatchIn(name) -> Tissue
                else -> null
            }
        }
    }
}

/** Show the item photo or use a themed outline from the bundled icons. */
@Composable
internal fun StockItemImage(
    item: StockItem,
    modifier: Modifier
) {
    val context = LocalContext.current
    val photo = if (item.image.isBlank()) null else key(context, item.image) {
        val bitmap by produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) { loadPhotoBitmap(context, item.image, 256) }
        }
        bitmap
    }
    Box(modifier) {
        val artwork = Modifier.fillMaxSize()
        if (photo != null) {
            Image(photo.asImageBitmap(), item.name, artwork.testTag("item-photo-${item.id}"), contentScale = ContentScale.Fit)
        } else {
            val isFood = InventoryContract.category(item.category) == "food"
            val foodIcon = remember(item.name, isFood) { if (isFood) FoodItemIcon.find(item.name) else null }
            if (foodIcon != null) {
                StockOutlineIcon(foodIcon.id, foodIcon.drawable, artwork)
                return@Box
            }

            val assets = remember(context) { StockItemIconAssets.get(context) }
            val icon = remember(assets, item.name) { assets.catalog.find(item.name) }
            val outline = remember(icon, item.name) {
                if (icon == null) ItemOutline.find(item.name) else null
            }
            when {
                outline != null -> StockOutlineIcon(outline.id, outline.drawable, artwork)
                icon != null -> PhosphorItemIcon(icon, assets.typeface, artwork)
                isFood -> StockOutlineIcon(FoodItemIcon.Food.id, FoodItemIcon.Food.drawable, artwork)
                else -> PhosphorItemIcon(assets.packageIcon, assets.typeface, artwork)
            }
        }
    }
}

@Composable
private fun StockOutlineIcon(id: String, @DrawableRes drawable: Int, modifier: Modifier) {
    Icon(painterResource(drawable), contentDescription = null,
        modifier = modifier.testTag("item-icon-$id"), tint = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun StockPackageIcon(modifier: Modifier) {
    val context = LocalContext.current
    val assets = remember(context) { StockItemIconAssets.get(context) }
    PhosphorItemIcon(assets.packageIcon, assets.typeface, modifier)
}

@Composable
private fun PhosphorItemIcon(icon: ItemIcon, font: Typeface, modifier: Modifier) {
    val tint = MaterialTheme.colorScheme.primary.toArgb()
    Spacer(modifier.testTag("phosphor-item-${icon.name}").drawWithCache {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font
            textSize = size.minDimension
            textAlign = Paint.Align.CENTER
            color = tint
        }
        val metrics = paint.fontMetrics
        val baseline = (size.height - metrics.ascent - metrics.descent) / 2f
        onDrawBehind { drawContext.canvas.nativeCanvas.drawText(icon.glyph, center.x, baseline, paint) }
    })
}

private class StockItemIconAssets(context: Context) {
    val catalog = context.assets.open(ITEM_ICON_CATALOG_ASSET).bufferedReader().use(ItemIconCatalog::read)
    val typeface: Typeface = Typeface.createFromAsset(context.assets, ITEM_ICON_FONT_ASSET)
    val packageIcon = checkNotNull(catalog.find("package"))

    companion object {
        private var loaded: StockItemIconAssets? = null

        @Synchronized
        fun get(context: Context): StockItemIconAssets = loaded ?: StockItemIconAssets(context).also { loaded = it }
    }
}
