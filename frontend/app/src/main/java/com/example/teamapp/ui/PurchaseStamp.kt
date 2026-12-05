package com.example.teamapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.teamapp.R
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.ui.theme.LocalLightDesign

internal const val PurchaseStampHoldMillis = 700L

/** A completed row briefly stays at its former position while feedback plays. */
internal data class StampedPurchase<T>(val entry: T, val index: Int) {
    fun retainIn(entries: List<T>, matches: (T) -> Boolean): List<T> {
        if (entries.any(matches)) return entries
        return entries.toMutableList().apply { add(index.coerceIn(0, size), entry) }
    }
}

private val DarkStampInk = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .7f, 0f, 0f, 0f, 111f,
    0f, .7f, 0f, 0f, 118f,
    0f, 0f, .7f, 0f, 110f,
    0f, 0f, 0f, 1f, 0f
)))

@Composable
internal fun PurchaseStamp(visible: Boolean = true) {
    val strings = rememberUiStrings()
    val light = LocalLightDesign.current
    val scale = remember { Animatable(1.24f) }
    LaunchedEffect(visible) {
        if (visible) scale.animateTo(1f, keyframes {
            durationMillis = 195
            .91f at 95
            1.035f at 145
        })
    }
    Box(
        Modifier.size(78.dp, 32.dp).graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            translationY = -7.dp.toPx() * ((scale.value - 1f) / .24f).coerceIn(0f, 1f)
        },
        contentAlignment = Alignment.Center
    ) {
        if (visible) {
            if (strings.english) {
                val ink = if (light) Color(0xFF576B4D) else Color(0xFFBCC9AF)
                Box(Modifier.size(65.dp, 23.dp).graphicsLayer { rotationZ = -6f }
                    .border(2.dp, ink, RoundedCornerShape(5.dp)).testTag("purchase-received-stamp"),
                    contentAlignment = Alignment.Center) {
                    Text("✓ Stocked", color = ink, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            } else {
                Image(painterResource(R.drawable.purchase_received_stamp), contentDescription = "已入库",
                    modifier = Modifier.size(78.dp, 32.dp).testTag("purchase-received-stamp"),
                    colorFilter = if (light) null else DarkStampInk)
            }
        }
    }
}
