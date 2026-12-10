package com.example.teamapp.ui.theme

import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font as NativeFont
import android.graphics.fonts.FontFamily as NativeFontFamily
import android.graphics.fonts.FontStyle as NativeFontStyle
import android.os.Build
import androidx.annotation.FontRes
import androidx.annotation.RequiresApi
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.example.teamapp.R

internal object AppFonts {
    val yuan = FontFamily(
        Font(R.font.lxgw_yuan_regular, FontWeight.Normal),
        Font(R.font.lxgw_yuan_bold, FontWeight.Bold),
    )
    val nunito = FontFamily(
        latinFont(R.font.nunito_regular, FontWeight.Normal),
        latinFont(R.font.nunito_semibold, FontWeight.SemiBold),
        latinFont(R.font.nunito_bold, FontWeight.Bold),
    )
    val baloo = FontFamily(
        latinFont(R.font.baloo_two_semibold, FontWeight.SemiBold),
        latinFont(R.font.baloo_two_bold, FontWeight.Bold),
    )
    val welcome = FontFamily(latinFont(R.font.a_little_monster, FontWeight.Normal))

    private fun latinFont(@FontRes resId: Int, weight: FontWeight): Font =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) LatinFontWithYuan(resId, weight)
        else Font(resId, weight)
}

/** Keep saved Chinese item names and other mixed text rounded on English screens as well. */
@RequiresApi(Build.VERSION_CODES.Q)
private class LatinFontWithYuan(
    @param:FontRes val resId: Int,
    override val weight: FontWeight,
) : AndroidFont(FontLoadingStrategy.Blocking, Loader, FontVariation.Settings()) {
    override val style: FontStyle = FontStyle.Normal

    private object Loader : TypefaceLoader {
        private var yuan: NativeFontFamily? = null

        @Synchronized
        private fun yuanFallback(resources: Resources): NativeFontFamily =
            yuan ?: NativeFontFamily.Builder(NativeFont.Builder(resources, R.font.lxgw_yuan_regular).build())
                .addFont(NativeFont.Builder(resources, R.font.lxgw_yuan_bold).build())
                .build()
                .also { yuan = it }

        override fun loadBlocking(context: Context, font: AndroidFont): Typeface {
            val latin = font as LatinFontWithYuan
            val resources = context.resources
            val primary = NativeFontFamily.Builder(NativeFont.Builder(resources, latin.resId).build()).build()
            return Typeface.CustomFallbackBuilder(primary)
                .addCustomFallback(yuanFallback(resources))
                .setSystemFallback("sans-serif")
                .setStyle(NativeFontStyle(latin.weight.weight, NativeFontStyle.FONT_SLANT_UPRIGHT))
                .build()
        }

        override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface =
            loadBlocking(context, font)
    }
}
