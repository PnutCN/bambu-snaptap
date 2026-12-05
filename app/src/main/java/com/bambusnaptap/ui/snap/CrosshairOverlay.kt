package com.bambusnaptap.ui.snap

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bambusnaptap.ui.theme.JadePrimaryDark
import com.bambusnaptap.ui.theme.WarnAmberDark
import com.bambusnaptap.vision.ColorStability
import com.bambusnaptap.vision.RoiSampleResult

/**
 * Center crosshair reticle with live sampled color ring and glare/exposure stability cue.
 */
@Composable
fun CrosshairOverlay(
    sample: RoiSampleResult?,
    ocrOnlyMode: Boolean,
    stickerSurfaceAutoDeprioritized: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ringColor by animateColorAsState(
        targetValue = when {
            ocrOnlyMode || stickerSurfaceAutoDeprioritized -> Color.White.copy(alpha = 0.55f)
            sample == null -> Color.White.copy(alpha = 0.8f)
            sample.stability == ColorStability.LOCKED -> JadePrimaryDark
            sample.stability == ColorStability.GLARE_WARNING ||
                sample.stability == ColorStability.OVEREXPOSED -> WarnAmberDark
            else -> Color.White
        },
        label = "reticleRing",
    )

    val sampledColor = if (sample != null) Color(sample.rgbInt) else Color.Transparent

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(88.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(88.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val outerR = size.minDimension * 0.44f
                val innerR = size.minDimension * 0.28f

                // Sampled color halo ring (when color sampling is active)
                if (!ocrOnlyMode && sample != null) {
                    drawCircle(
                        color = sampledColor,
                        radius = (outerR + innerR) * 0.5f,
                        center = center,
                        style = Stroke(width = (outerR - innerR)),
                    )
                }

                // Crisp outer + inner stability strokes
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

                // Center tiny crosshair ticks
                val tick = 5.dp.toPx()
                drawLine(Color.White, Offset(center.x - tick, center.y), Offset(center.x + tick, center.y), strokeWidth = 1.5f)
                drawLine(Color.White, Offset(center.x, center.y - tick), Offset(center.x, center.y + tick), strokeWidth = 1.5f)
            }
        }

        // Micro telemetry pill directly below crosshair
        val statusText = when {
            ocrOnlyMode -> "仅用文字匹配（忽略取色）"
            stickerSurfaceAutoDeprioritized -> "已按标签文字优先匹配"
            sample == null -> "对准贴纸即识别 · 无色名时再对准料丝"
            sample.stability == ColorStability.OVEREXPOSED -> "离太近过曝，请稍拉远"
            sample.stability == ColorStability.GLARE_WARNING -> "反光偏强，微调角度或开补光灯"
            sample.stability == ColorStability.LOCKED -> "已稳色 ${sample.hexRgb}"
            else -> "取色中 ${sample.hexRgb}"
        }

        Row(
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!ocrOnlyMode && !stickerSurfaceAutoDeprioritized && sample != null) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(sampledColor, RoundedCornerShape(999.dp)),
                )
            }
            Text(
                text = statusText,
                color = when {
                    ocrOnlyMode -> Color.White
                    stickerSurfaceAutoDeprioritized -> JadePrimaryDark
                    sample?.stability == ColorStability.GLARE_WARNING ||
                        sample?.stability == ColorStability.OVEREXPOSED -> WarnAmberDark
                    sample?.stability == ColorStability.LOCKED -> JadePrimaryDark
                    else -> Color.White
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
