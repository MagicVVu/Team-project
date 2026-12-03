package com.example.teamapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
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
import com.example.teamapp.data.StockItem
import com.example.teamapp.data.loadPhotoBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val englishToothbrush = Regex("""(?:^|[\s_-])tooth[\s_-]*brush(?:es)?$""", RegexOption.IGNORE_CASE)

/** Show a photo when available, otherwise use the matching item illustration. */
@Composable
internal fun StockItemImage(
    item: StockItem,
    modifier: Modifier,
    fallback: @Composable (Modifier) -> Unit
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
            val assets = remember(context) { StockItemIconAssets.get(context) }
            val icon = remember(assets, item.name) { assets.catalog.find(item.name) }
            val toothbrush = remember(item.name) {
                val name = item.name.trim()
                name.endsWith("牙刷") || englishToothbrush.containsMatchIn(name)
            }
            when {
                icon != null -> PhosphorItemIcon(icon, assets.typeface, artwork)
                toothbrush -> Icon(painterResource(R.drawable.ic_item_toothbrush), contentDescription = null,
                    modifier = artwork.testTag("item-icon-toothbrush"), tint = MaterialTheme.colorScheme.primary)
                else -> fallback(artwork)
            }
        }
    }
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

    companion object {
        private var loaded: StockItemIconAssets? = null

        @Synchronized
        fun get(context: Context): StockItemIconAssets = loaded ?: StockItemIconAssets(context).also { loaded = it }
    }
}
