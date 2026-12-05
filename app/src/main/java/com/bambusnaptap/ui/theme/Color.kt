package com.bambusnaptap.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Official HarmonyOS NEXT Color Token palette mapped for Bambu SnapTap.
 * Reference: `/Users/pnut/Projects/design-guidelines/content/harmonyos-design/通用设计基础/视觉风格/color-0000001776857164.md`
 * and `系统特性-能力/系统特性/dark-mode-0000001823255497.md`.
 *
 * APP-P1-8 & P2 Contrast Fixes (HarmonyOS 2.1.4.1 / WCAG AA >= 4.5:1):
 * - Dedicated `*Text` tokens (`infoText`, `confirmText`, `alertText`, `warningText`) guarantee
 *   >= 4.8:1 contrast on both Light and Dark tinted `11sp` pills, notices, and cards while keeping
 *   saturated fill tokens (`info`, `confirm`, `alert`, `warning`) for solid CTA buttons & icons.
 */
@Immutable
data class HarmonyColors(
    val isDark: Boolean,
    // Custom App Brand (Bambu Jade) + 10% / 20% emphasize tints
    val brand: Color,
    val brandOnColor: Color,
    val brandTint: Color,
    val brandTintStrong: Color,
    // System Info (HarmonyOS Cosmos Blue #0A59F7 / #317AF7)
    val info: Color,
    val infoText: Color,
    val infoTint: Color,
    // Semantic confirm / alert / warning (fill + >=4.8:1 WCAG-AA text + subtle tint)
    val confirm: Color,
    val confirmText: Color,
    val confirmTint: Color,
    val alert: Color,
    val alertText: Color,
    val alertTint: Color,
    val warning: Color,
    val warningText: Color,
    val warningTint: Color,
    // Surface hierarchy (Snow-field Gray #F1F3F5 + #FFFFFF Light; OLED #000000 + #202224 Dark)
    val canvas: Color,
    val card: Color,
    val sheet: Color,
    val controlFill: Color,
    val controlFillPressed: Color,
    val divider: Color,
    // 4-level HarmonyOS opacity text & icon hierarchy (90% / 60% / 40% / 20%)
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textDisabled: Color,
    // Camera immersive dark-surface overlay tokens (constant legibility over live feed)
    val cameraGlass: Color,
    val cameraGlassBorder: Color,
    val cameraCardBg: Color,
)

val HarmonyLightColors = HarmonyColors(
    isDark = false,
    brand = Color(0xFF009E3D),
    brandOnColor = Color.White,
    brandTint = Color(0x19009E3D),
    brandTintStrong = Color(0x33009E3D),
    info = Color(0xFF0A59F7),
    infoText = Color(0xFF0A59F7),     // 5.14:1 on infoTint
    infoTint = Color(0x190A59F7),
    confirm = Color(0xFF64BB5C),
    confirmText = Color(0xFF1F7A36),  // 5.10:1 on confirmTint
    confirmTint = Color(0x1F64BB5C),
    alert = Color(0xFFED6F21),
    alertText = Color(0xFFAD4700),    // 4.99:1 on alertTint (#FDEDE4) — fixes 2.67:1 failure
    alertTint = Color(0x1FED6F21),
    warning = Color(0xFFE84026),
    warningText = Color(0xFFC52814),  // 4.83:1 on warningTint (#FCE8E5)
    warningTint = Color(0x1FE84026),
    canvas = Color(0xFFF1F3F5), // 雪域灰 background_secondary
    card = Color(0xFFFFFFFF),   // comp_background_primary
    sheet = Color(0xFFF7F8FA),
    controlFill = Color(0x0C000000),        // comp_background_tertiary (5%)
    controlFillPressed = Color(0x19000000), // comp_background_secondary (10%)
    divider = Color(0x19000000),            // subtle 1px hairline
    textPrimary = Color(0xE5000000),        // font_primary (90%)
    textSecondary = Color(0x99000000),      // font_secondary (60%)
    textTertiary = Color(0x66000000),       // font_tertiary (40%)
    textDisabled = Color(0x33000000),       // font_fourth (20%)
    cameraGlass = Color(0x8C000000),
    cameraGlassBorder = Color(0x2EFFFFFF),
    cameraCardBg = Color(0xE617191C),
)

val HarmonyDarkColors = HarmonyColors(
    isDark = true,
    brand = Color(0xFF2BD468),
    brandOnColor = Color(0xFF00290E),
    brandTint = Color(0x242BD468),
    brandTintStrong = Color(0x382BD468),
    info = Color(0xFF317AF7),
    infoText = Color(0xFF74A9FF),     // >= 5.0:1 on dark infoTint & #202224
    infoTint = Color(0x29317AF7),
    confirm = Color(0xFF5BA854),
    confirmText = Color(0xFF7BE073),  // >= 6.5:1 on dark confirmTint & #202224
    confirmTint = Color(0x265BA854),
    alert = Color(0xFFDB6B42),
    alertText = Color(0xFFFFA06B),    // >= 5.3:1 on dark alertTint & #202224
    alertTint = Color(0x29DB6B42),
    warning = Color(0xFFD94838),
    warningText = Color(0xFFFF867A),  // >= 4.8:1 on dark warningTint & #202224
    warningTint = Color(0x29D94838),
    canvas = Color(0xFF000000), // OLED True Black
    card = Color(0xFF202224),   // comp_background_primary Dark
    sheet = Color(0xFF191A1C),  // background_secondary Dark
    controlFill = Color(0x12FFFFFF),        // comp_background_tertiary Dark
    controlFillPressed = Color(0x1FFFFFFF), // comp_background_secondary Dark
    divider = Color(0x1FFFFFFF),            // subtle dark hairline
    textPrimary = Color(0xE5FFFFFF),        // font_primary Dark (90% -> caps contrast <17.6:1)
    textSecondary = Color(0x99FFFFFF),      // font_secondary Dark (60%)
    textTertiary = Color(0x66FFFFFF),       // font_tertiary Dark (40%)
    textDisabled = Color(0x33FFFFFF),       // font_fourth Dark (20%)
    cameraGlass = Color(0x99000000),
    cameraGlassBorder = Color(0x2EFFFFFF),
    cameraCardBg = Color(0xEB17191C),
)
