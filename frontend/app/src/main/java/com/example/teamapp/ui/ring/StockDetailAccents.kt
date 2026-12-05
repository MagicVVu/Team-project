package com.example.teamapp.ui.ring

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.ui.AppMotion
import com.example.teamapp.ui.i18n.rememberUiStrings
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal class StockQuantityFlip(initial: String) {
    var faces by mutableStateOf(initial to initial)
        private set
    val progress = Animatable(1f)

    suspend fun turnTo(quantity: String) {
        val (from, to) = faces
        if (quantity != to) {
            val visible = if (progress.value < .5f) from else to
            progress.snapTo(if (visible == quantity) 1f else 0f)
            faces = visible to quantity
        }
        if (progress.value < 1f) progress.animateTo(1f, tween(320, easing = AppMotion.easing))
        faces = quantity to quantity
    }
}

@Composable
internal fun rememberStockQuantityFlip(quantity: String): StockQuantityFlip {
    val flip = remember { StockQuantityFlip(quantity) }
    LaunchedEffect(quantity) { flip.turnTo(quantity) }
    return flip
}

@Composable
internal fun StockQuantityPlate(flip: StockQuantityFlip, unit: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (from, to) = flip.faces
    val descending = (to.toDoubleOrNull() ?: 0.0) < (from.toDoubleOrNull() ?: 0.0)
    Row(modifier.clearAndSetSemantics {
        text = AnnotatedString("$to $unit")
        liveRegion = LiveRegionMode.Polite
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(contentAlignment = Alignment.Center) {
            for (number in listOf(from, to).distinct()) {
                Surface(
                    Modifier.graphicsLayer {
                        val t = flip.progress.value
                        val outgoing = number != to
                        val turning = from != to
                        alpha = if (!turning || outgoing == (t < .5f)) 1f else 0f
                        val rotation = if (outgoing) t * 156f else (t - 1f) * 156f
                        rotationX = if (!turning) 0f else if (descending) rotation else -rotation
                        cameraDistance = 20.dp.toPx()
                    },
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceContainerHigh,
                    contentColor = colors.onSurface,
                    border = BorderStroke(1.dp, colors.outlineVariant)
                ) {
                    Box(Modifier.defaultMinSize(minWidth = 54.dp)
                        .drawBehind {
                            val hinge = size.height / 2
                            drawLine(colors.outline.copy(alpha = .22f), Offset(1.dp.toPx(), hinge),
                                Offset(size.width - 1.dp.toPx(), hinge), 1.dp.toPx())
                        }.padding(horizontal = 11.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center) {
                        Text(number, style = MaterialTheme.typography.headlineMedium.copy(
                            fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Text(unit, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
    }
}

@Composable
internal fun OpeningSticker(openedAt: String, today: LocalDate, modifier: Modifier = Modifier) {
    val strings = rememberUiStrings()
    val days = remember(openedAt, today) {
        runCatching { ChronoUnit.DAYS.between(LocalDate.parse(openedAt), today) }.getOrNull()
    }
    val label = when {
        days == null || days < 0 -> strings.get(R.string.ui_opening_sticker_opened)
        days == 0L -> strings.get(R.string.ui_opening_sticker_today)
        days == 1L -> strings.get(R.string.ui_opening_sticker_one_day)
        else -> strings.get(R.string.ui_opening_sticker_days, days)
    }
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.extraSmall,
        color = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
        border = BorderStroke(1.dp, colors.outline.copy(alpha = .55f))) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun RestockDetailLabel() {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraSmall,
        color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
        Text(rememberUiStrings().get(R.string.ui_detail_time_to_restock),
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
    }
}
