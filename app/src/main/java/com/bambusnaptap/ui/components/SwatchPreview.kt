package com.bambusnaptap.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bambusnaptap.R
import com.bambusnaptap.ui.theme.HarmonyTheme

/**
 * Parses an 8-hex-char RGBA string (e.g. "FF6A13FF", "0047BB80", "00000000")
 * or 6-hex-char RGB string into a Compose [Color].
 */
fun parseBambuRgba(rgbaHex: String): Color {
    val clean = rgbaHex.trim().removePrefix("#")
    return try {
        when (clean.length) {
            8 -> {
                val r = clean.substring(0, 2).toInt(16)
                val g = clean.substring(2, 4).toInt(16)
                val b = clean.substring(4, 6).toInt(16)
                val a = clean.substring(6, 8).toInt(16)
                Color(red = r / 255f, green = g / 255f, blue = b / 255f, alpha = a / 255f)
            }
            6 -> {
                val r = clean.substring(0, 2).toInt(16)
                val g = clean.substring(2, 4).toInt(16)
                val b = clean.substring(4, 6).toInt(16)
                Color(red = r / 255f, green = g / 255f, blue = b / 255f, alpha = 1f)
            }
            else -> Color(0xFF9CA3AF)
        }
    } catch (_: NumberFormatException) {
        Color(0xFF9CA3AF)
    }
}

@StringRes
fun finishDisplayLabelRes(finish: String): Int? = when (finish.lowercase()) {
    "matte" -> R.string.swatch_tag_matte
    "silk" -> R.string.swatch_tag_silk
    "metal" -> R.string.swatch_tag_metal
    "sparkle" -> R.string.swatch_tag_sparkle
    "galaxy" -> R.string.swatch_tag_galaxy
    "marble" -> R.string.swatch_tag_marble
    "wood" -> R.string.swatch_tag_wood
    "glow" -> R.string.swatch_tag_glow
    "translucent" -> R.string.swatch_tag_translucent
    "cf" -> R.string.swatch_tag_cf
    "gf" -> R.string.swatch_tag_gf
    "aero" -> R.string.swatch_tag_aero
    "tough" -> R.string.swatch_tag_tough
    "support" -> R.string.swatch_tag_support
    "flexible" -> R.string.swatch_tag_flexible
    else -> null
}

/**
 * Visual filament swatch supporting solid, translucent checkerboard, 2–4 color split/gradient,
 * metallic/silk sheen, and HarmonyOS `10sp` Caption_M micro-badge.
 */
@Composable
fun SwatchPreview(
    colorsRgba: List<String>,
    modifier: Modifier = Modifier,
    colorType: String = "solid",
    finish: String = "basic",
    alpha: Int = 255,
    size: Dp = 48.dp,
    cornerRadius: Dp = 10.dp,
    showFinishTag: Boolean = true,
) {
    val parsedColors = remember(colorsRgba) {
        if (colorsRgba.isEmpty()) listOf(Color(0xFF9CA3AF))
        else colorsRgba.map(::parseBambuRgba)
    }
    val shape = RoundedCornerShape(cornerRadius)
    val isTranslucent = alpha < 255 || colorType.equals("clear", true) || colorType.equals("translucent", true)
    val isShiny = finish.lowercase() in setOf("silk", "metal", "sparkle", "galaxy")
    val badgeRes = remember(colorType, finish) {
        when {
            colorType.equals("dual", true) -> R.string.swatch_tag_dual
            colorType.equals("multi", true) -> R.string.swatch_tag_multi
            colorType.equals("gradient", true) -> R.string.swatch_tag_gradient
            colorType.equals("clear", true) -> R.string.swatch_tag_clear
            else -> finishDisplayLabelRes(finish)
        }
    }
    val badge = badgeRes?.let { stringResource(it) }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(0.5.dp, HarmonyTheme.colors.divider, shape),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height

            if (isTranslucent) {
                val cell = (w / 6f).coerceAtLeast(4f)
                val cols = (w / cell).toInt() + 1
                val rows = (h / cell).toInt() + 1
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val light = (r + c) % 2 == 0
                        drawRect(
                            color = if (light) Color(0xFFF3F4F6) else Color(0xFFD1D5DB),
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell, cell),
                        )
                    }
                }
            }

            when {
                parsedColors.size == 1 -> {
                    val col = parsedColors[0]
                    if (colorType.equals("clear", true) && col.alpha < 0.05f) {
                        drawRect(Color.White.copy(alpha = 0.35f))
                    } else {
                        drawRect(col)
                    }
                }
                parsedColors.size == 2 && !colorType.equals("gradient", true) -> {
                    drawRect(parsedColors[0])
                    val secondHalf = Path().apply {
                        moveTo(w, 0f)
                        lineTo(w, h)
                        lineTo(0f, h)
                        close()
                    }
                    drawPath(path = secondHalf, color = parsedColors[1])
                }
                colorType.equals("gradient", true) -> {
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = parsedColors,
                            start = Offset(0f, 0f),
                            end = Offset(w, h),
                        ),
                    )
                }
                else -> {
                    val bandH = h / parsedColors.size.toFloat()
                    parsedColors.forEachIndexed { idx, col ->
                        drawRect(
                            color = col,
                            topLeft = Offset(0f, idx * bandH),
                            size = Size(w, bandH + 1f),
                        )
                    }
                }
            }

            if (isShiny) {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.0f),
                            Color.White.copy(alpha = 0.32f),
                            Color.White.copy(alpha = 0.0f),
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(w, h),
                    ),
                )
            }
        }

        if (showFinishTag && badge != null && size >= 44.dp) {
            Text(
                text = badge,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 12.sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}
