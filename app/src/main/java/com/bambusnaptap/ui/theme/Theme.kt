package com.bambusnaptap.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val LocalHarmonyColors = staticCompositionLocalOf { HarmonyLightColors }

object HarmonyTheme {
    val colors: HarmonyColors
        @Composable
        @ReadOnlyComposable
        get() = LocalHarmonyColors.current
}

private val HarmonyShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),  // corner_radius_level2: micro badges
    small = RoundedCornerShape(8.dp),       // corner_radius_level4: images / cells
    medium = RoundedCornerShape(16.dp),     // corner_radius_level8: cards / containers
    large = RoundedCornerShape(20.dp),      // corner_radius_level10: buttons / search / tabs
    extraLarge = RoundedCornerShape(32.dp), // corner_radius_level16: bindsheet / dialogs
)

private val LightColorScheme = lightColorScheme(
    primary = HarmonyLightColors.brand,
    onPrimary = Color.White,
    primaryContainer = HarmonyLightColors.brandTint,
    onPrimaryContainer = HarmonyLightColors.brand,
    secondary = HarmonyLightColors.info,
    onSecondary = Color.White,
    secondaryContainer = HarmonyLightColors.infoTint,
    onSecondaryContainer = HarmonyLightColors.info,
    tertiary = HarmonyLightColors.alert,
    onTertiary = Color.White,
    tertiaryContainer = HarmonyLightColors.alertTint,
    onTertiaryContainer = HarmonyLightColors.alert,
    error = HarmonyLightColors.warning,
    onError = Color.White,
    errorContainer = HarmonyLightColors.warningTint,
    onErrorContainer = HarmonyLightColors.warning,
    background = HarmonyLightColors.canvas,
    onBackground = HarmonyLightColors.textPrimary,
    surface = HarmonyLightColors.card,
    onSurface = HarmonyLightColors.textPrimary,
    surfaceVariant = HarmonyLightColors.controlFill,
    onSurfaceVariant = HarmonyLightColors.textSecondary,
    outline = HarmonyLightColors.divider,
    outlineVariant = HarmonyLightColors.divider,
)

private val DarkColorScheme = darkColorScheme(
    primary = HarmonyDarkColors.brand,
    onPrimary = HarmonyDarkColors.brandOnColor,
    primaryContainer = HarmonyDarkColors.brandTint,
    onPrimaryContainer = HarmonyDarkColors.brand,
    secondary = HarmonyDarkColors.info,
    onSecondary = Color.White,
    secondaryContainer = HarmonyDarkColors.infoTint,
    onSecondaryContainer = HarmonyDarkColors.info,
    tertiary = HarmonyDarkColors.alert,
    onTertiary = Color.White,
    tertiaryContainer = HarmonyDarkColors.alertTint,
    onTertiaryContainer = HarmonyDarkColors.alert,
    error = HarmonyDarkColors.warning,
    onError = Color.White,
    errorContainer = HarmonyDarkColors.warningTint,
    onErrorContainer = HarmonyDarkColors.warning,
    background = HarmonyDarkColors.canvas,
    onBackground = HarmonyDarkColors.textPrimary,
    surface = HarmonyDarkColors.card,
    onSurface = HarmonyDarkColors.textPrimary,
    surfaceVariant = HarmonyDarkColors.controlFill,
    onSurfaceVariant = HarmonyDarkColors.textSecondary,
    outline = HarmonyDarkColors.divider,
    outlineVariant = HarmonyDarkColors.divider,
)

@Composable
fun BambuSnapTapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val harmonyColors = if (darkTheme) HarmonyDarkColors else HarmonyLightColors
    CompositionLocalProvider(LocalHarmonyColors provides harmonyColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            typography = HarmonyTypography,
            shapes = HarmonyShapes,
            content = content,
        )
    }
}
