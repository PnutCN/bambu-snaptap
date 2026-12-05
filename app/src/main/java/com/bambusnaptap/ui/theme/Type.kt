package com.bambusnaptap.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * HarmonyOS NEXT phone typography scale (`typography-0000002622688363.md` & `font-0000001828772001.md`).
 * - Primary Page Title: Title_M (24sp Bold / 32sp)
 * - Secondary Page / Sheet / Dialog Title: Title_S (20sp Bold / 26sp)
 * - Section / Hero Title: Subtitle_L (18sp Medium / 24sp)
 * - Card / List Primary Title: Subtitle_M (16sp Medium / 22sp)
 * - SubHeader / Secondary CTA: Subtitle_S (14sp Medium / 20sp)
 * - Body: Body_M (14sp Regular / 20sp), Body_S (12sp Regular / 16sp)
 * - Badges / Chips: Caption_L (12sp Medium / 16sp)
 * - Bottom Tab Label: Caption_M (10sp Medium / 14sp)
 */
val HarmonyTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
    ),
)

/**
 * Tabular numeral helper (`fontFeatureSettings = "tnum"`) recommended by `font-0000001828772001.md`
 * for UIDs, ΔE values, temperatures, percentages, and sector indices.
 */
fun TextStyle.tabular(monospace: Boolean = false): TextStyle = copy(
    fontFeatureSettings = "tnum",
    fontFamily = if (monospace) FontFamily.Monospace else fontFamily,
)
