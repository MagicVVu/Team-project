package com.example.teamapp.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp

internal val Typography = Typography(
    displayLarge = textRole(52, 60, FontWeight.Bold),
    displayMedium = textRole(44, 52, FontWeight.Bold),
    displaySmall = textRole(38, 46, FontWeight.ExtraBold),
    headlineLarge = textRole(32, 40, FontWeight.Bold),
    headlineMedium = textRole(28, 36, FontWeight.SemiBold),
    headlineSmall = textRole(24, 32, FontWeight.SemiBold),
    titleLarge = textRole(22, 28, FontWeight.SemiBold),
    titleMedium = textRole(18, 26, FontWeight.SemiBold),
    titleSmall = textRole(16, 22, FontWeight.Medium),
    bodyLarge = textRole(16, 24),
    bodyMedium = textRole(15, 22),
    bodySmall = textRole(13, 20),
    labelLarge = textRole(14, 20, FontWeight.Medium),
    labelMedium = textRole(12, 18, FontWeight.Medium),
    labelSmall = textRole(11, 16, FontWeight.Medium),
)

private fun textRole(size: Int, leading: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontSize = size.sp,
    lineHeight = leading.sp,
    fontWeight = weight,
    letterSpacing = 0.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
