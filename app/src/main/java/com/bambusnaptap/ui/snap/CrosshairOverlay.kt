package com.bambusnaptap.ui.snap

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bambusnaptap.R
import com.bambusnaptap.ui.theme.HarmonyDarkColors
import com.bambusnaptap.ui.theme.tabular
import com.bambusnaptap.vision.ColorStability
import com.bambusnaptap.vision.RoiSampleResult

/**
 * Center crosshair reticle with live sampled color ring and glare/exposure stability cue.
 *
 * Bug #9 Fix:
 * - The `88dp` circular reticle itself sits at the EXACT geometric center `(0.5, 0.5)` of its parent
 *   (NOT shifted ~16dp upward by a surrounding Column), aligning pixel-for-pixel with `ColorRoiSampler`
 *   and `lockCenterAeAwb()`.
 * - Telemetry pill floats cleanly beneath via `offset(y = 66.dp)` without shifting reticle center.
 * - Uses circular ripple-free tap area on the reticle itself (never an unclipped rectangular ripple box).
 */
@Composable
fun CrosshairOverlay(
    sample: RoiSampleResult?,
    ocrOnlyMode: Boolean,
    stickerSurfaceAutoDeprioritized: Boolean = false,
    onTapFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val ringColor by animateColorAsState(
        targetValue = when {
            ocrOnlyMode || stickerSurfaceAutoDeprioritized -> Color.White.copy(alpha = 0.55f)
            sample == null -> Color.White.copy(alpha = 0.8f)
            sample.stability == ColorStability.LOCKED -> HarmonyDarkColors.brand
            sample.stability == ColorStability.GLARE_WARNING ||
                sample.stability == ColorStability.OVEREXPOSED -> HarmonyDarkColors.alert
            else -> Color.White
        },
        label = "reticleRing",
    )

    val sampledColor = if (sample != null) Color(sample.rgbInt) else Color.Transparent

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        // 1. Exact center 88dp circular reticle (strictly centered at 0.5, 0.5)
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onTapFocus,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(88.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val outerR = size.minDimension * 0.44f
                val innerR = size.minDimension * 0.28f

                if (!ocrOnlyMode && !stickerSurfaceAutoDeprioritized && sample != null) {
                    drawCircle(
                        color = sampledColor,
                        radius = (outerR + innerR) * 0.5f,
                        center = center,
                        style = Stroke(width = (outerR - innerR)),
                    )
                }

                drawCircle(
                    color = Color.Black.copy(alpha = 0.45f),
                    radius = outerR + 1.5f,
                    center = center,
                    style = Stroke(width = 3f),
                )
                drawCircle(
                    color = ringColor,
                    radius = outerR,
                    center = center,
                    style = Stroke(width = 2.5f),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.9f),
                    radius = innerR,
                    center = center,
                    style = Stroke(width = 1.5f),
                )

                val tick = 5.dp.toPx()
                drawLine(Color.White, Offset(center.x - tick, center.y), Offset(center.x + tick, center.y), strokeWidth = 1.5f)
                drawLine(Color.White, Offset(center.x, center.y - tick), Offset(center.x, center.y + tick), strokeWidth = 1.5f)
            }
        }

        // 2. Micro telemetry pill positioned cleanly BELOW center without shifting reticle center
        val statusText: String? = when {
            ocrOnlyMode -> stringResource(R.string.crosshair_text_only)
            stickerSurfaceAutoDeprioritized -> stringResource(R.string.crosshair_sticker_priority)
            sample == null -> null // Avoid duplicating top HUD hint before first frame arrives
            sample.stability == ColorStability.OVEREXPOSED -> stringResource(R.string.crosshair_overexposed)
            sample.stability == ColorStability.GLARE_WARNING -> stringResource(R.string.crosshair_glare)
            sample.stability == ColorStability.LOCKED -> stringResource(R.string.crosshair_locked, sample.hexRgb)
            else -> stringResource(R.string.crosshair_sampling, sample.hexRgb)
        }

        if (statusText != null) {
            Row(
                modifier = Modifier
                    .offset(y = 64.dp)
                    .background(HarmonyDarkColors.cameraGlass, RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!ocrOnlyMode && !stickerSurfaceAutoDeprioritized && sample != null) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(sampledColor),
                    )
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = when {
                        ocrOnlyMode -> Color.White
                        stickerSurfaceAutoDeprioritized -> HarmonyDarkColors.brand
                        sample?.stability == ColorStability.GLARE_WARNING ||
                            sample?.stability == ColorStability.OVEREXPOSED -> HarmonyDarkColors.alert
                        sample?.stability == ColorStability.LOCKED -> HarmonyDarkColors.brand
                        else -> Color.White
                    },
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}
