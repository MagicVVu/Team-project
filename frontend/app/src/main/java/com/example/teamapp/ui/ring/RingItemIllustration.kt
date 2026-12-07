package com.example.teamapp.ui.ring

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.teamapp.data.StockItem
import com.example.teamapp.ui.StockItemImage

@Composable
internal fun RingItemIllustration(item: StockItem, modifier: Modifier) {
    StockItemImage(item, modifier)
}
