package com.example.teamapp.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.example.teamapp.ui.theme.LocalLightDesign

private class HomePalette(fill: Long, accent: Long) {
    val fill = Color(fill)
    val accent = Color(accent)
}

internal enum class HomeBackdrop(private val light: HomePalette, private val dark: HomePalette) {
    Welcome(
        HomePalette(0xFFFFF7E6, 0xFFCAB477),
        HomePalette(0xFF302D23, 0xFFD0BB83),
    ),
    Assistant(
        HomePalette(0xFFEDF3E8, 0xFF7C9C70),
        HomePalette(0xFF27322A, 0xFF9DB892),
    ),
    Actions(
        HomePalette(0xFFFCF9F1, 0xFFC5B48F),
        HomePalette(0xFF262521, 0xFFABA28C),
    ),
    Photo(
        HomePalette(0xFFFFF2D4, 0xFFC5A85B),
        HomePalette(0xFF393223, 0xFFCCB373),
    ),
    Voice(
        HomePalette(0xFFF2ECF8, 0xFFAF95C2),
        HomePalette(0xFF302837, 0xFFC1A7D1),
    ),
    Stock(
        HomePalette(0xFFFFFCF3, 0xFF9DAD85),
        HomePalette(0xFF292B25, 0xFF9CAF8B),
    ),
    Reminders(
        HomePalette(0xFFF7F3DE, 0xFFB2A46E),
        HomePalette(0xFF333024, 0xFFC0B078),
    );

    @Composable
    fun borderColor(): Color {
        val lightDesign = LocalLightDesign.current
        val palette = if (lightDesign) light else dark
        return lerp(palette.fill, palette.accent, if (lightDesign) .35f else .24f)
    }

    @Composable
    fun paint(includeFill: Boolean = true): Modifier {
        val palette = if (LocalLightDesign.current) light else dark
        return Modifier.drawBehind {
            if (includeFill) drawRect(palette.fill)
            drawHomeBackdropArtwork(this@HomeBackdrop, palette.accent)
        }
    }
}

internal val homeMutedInk: Color
    @Composable get() = if (LocalLightDesign.current) Color(0xFF46543D) else MaterialTheme.colorScheme.onSurfaceVariant

internal val homeActionInk: Color
    @Composable get() = if (LocalLightDesign.current) Color(0xFF3C5731) else MaterialTheme.colorScheme.onPrimaryContainer
