package com.example.teamapp.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp

private val chineseTypography = roundedTypography(AppFonts.yuan, AppFonts.yuan)
private val englishTypography = roundedTypography(AppFonts.baloo, AppFonts.nunito)

internal fun appTypography(language: String): Typography =
    if (language == "en") englishTypography else chineseTypography

private fun roundedTypography(titles: FontFamily, body: FontFamily) = Typography(
    displayLarge = titles.role(52, 60, FontWeight.Bold),
    displayMedium = titles.role(44, 52, FontWeight.Bold),
    displaySmall = titles.role(38, 46, FontWeight.Bold),
    headlineLarge = titles.role(32, 40, FontWeight.Bold),
    headlineMedium = titles.role(28, 36, FontWeight.SemiBold),
    headlineSmall = titles.role(24, 32, FontWeight.SemiBold),
    titleLarge = titles.role(22, 28, FontWeight.SemiBold),
    titleMedium = titles.role(18, 26, FontWeight.SemiBold),
    titleSmall = body.role(16, 22, FontWeight.Medium),
    bodyLarge = body.role(16, 24),
    bodyMedium = body.role(15, 22),
    bodySmall = body.role(13, 20),
    labelLarge = body.role(14, 20, FontWeight.SemiBold),
    labelMedium = body.role(12, 18, FontWeight.Medium),
    labelSmall = body.role(11, 16, FontWeight.Medium),
)

private fun FontFamily.role(size: Int, leading: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = this,
    fontSynthesis = FontSynthesis.Style,
    fontSize = size.sp,
    lineHeight = leading.sp,
    fontWeight = weight,
    letterSpacing = 0.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
