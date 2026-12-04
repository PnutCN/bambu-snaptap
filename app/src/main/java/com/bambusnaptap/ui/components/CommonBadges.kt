package com.bambusnaptap.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bambusnaptap.ui.theme.DangerRed
import com.bambusnaptap.ui.theme.DangerRedBg
import com.bambusnaptap.ui.theme.DangerRedBgDark
import com.bambusnaptap.ui.theme.DangerRedDark
import com.bambusnaptap.ui.theme.InfoBlue
import com.bambusnaptap.ui.theme.InfoBlueBg
import com.bambusnaptap.ui.theme.InfoBlueBgDark
import com.bambusnaptap.ui.theme.InfoBlueDark
import com.bambusnaptap.ui.theme.SafeGreen
import com.bambusnaptap.ui.theme.SafeGreenBg
import com.bambusnaptap.ui.theme.SafeGreenBgDark
import com.bambusnaptap.ui.theme.SafeGreenDark
import com.bambusnaptap.ui.theme.WarnAmber
import com.bambusnaptap.ui.theme.WarnAmberBg
import com.bambusnaptap.ui.theme.WarnAmberBgDark
import com.bambusnaptap.ui.theme.WarnAmberDark

enum class BadgeTone { SAFE, INFO, WARN, DANGER, NEUTRAL }

@Composable
fun StatusPill(
    text: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val (bg, fg) = when (tone) {
        BadgeTone.SAFE -> if (dark) SafeGreenBgDark to SafeGreenDark else SafeGreenBg to SafeGreen
        BadgeTone.INFO -> if (dark) InfoBlueBgDark to InfoBlueDark else InfoBlueBg to InfoBlue
        BadgeTone.WARN -> if (dark) WarnAmberBgDark to WarnAmberDark else WarnAmberBg to WarnAmber
        BadgeTone.DANGER -> if (dark) DangerRedBgDark to DangerRedDark else DangerRedBg to DangerRed
        BadgeTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = text,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 14.sp,
        modifier = modifier
            .background(bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

/**
 * trayGroupId-aware spool capacity badge (#11 / #12):
 * - maxNewDualTagSpools = P + floor(S / 2)
 * - maxNewSingleTagSpools = P + S
 */
@Composable
fun SpoolCapacityBadge(
    maxNewDualTagSpools: Int,
    maxNewSingleTagSpools: Int,
    modifier: Modifier = Modifier,
    sampleWeightOnlyG: Int? = null,
) {
    val (label, tone) = when {
        maxNewDualTagSpools >= 2 -> "可写 $maxNewDualTagSpools 卷(双标)" to BadgeTone.SAFE
        maxNewDualTagSpools == 1 -> "仅余 1 卷(双标)" to BadgeTone.WARN
        maxNewSingleTagSpools >= 1 -> "仅余单标 $maxNewSingleTagSpools 卷" to BadgeTone.WARN
        else -> "余量为 0 · 需回收" to BadgeTone.DANGER
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusPill(text = label, tone = tone)
        if (sampleWeightOnlyG != null && sampleWeightOnlyG < 1000) {
            StatusPill(text = "${sampleWeightOnlyG}g样品", tone = BadgeTone.INFO)
        }
    }
}

/**
 * Simple lightweight vector diagram showing opposing inner-core placement
 * of the 2 NFC tags on a Bambu filament spool.
 */
@Composable
fun DualTagPlacementGraphic(modifier: Modifier = Modifier) {
    val ringColor = MaterialTheme.colorScheme.outline
    val accent = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    Row(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(modifier = Modifier.size(44.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            // Outer spool flange
            drawCircle(color = ringColor, radius = size.minDimension * 0.46f, center = c, style = Stroke(width = 3f))
            // Inner cardboard core
            drawCircle(color = ringColor, radius = size.minDimension * 0.22f, center = c, style = Stroke(width = 2.5f))
            // Opposing NFC stickers on left & right of inner core
            drawCircle(color = accent, radius = 5.5f, center = Offset(c.x - size.minDimension * 0.34f, c.y))
            drawCircle(color = secondary, radius = 5.5f, center = Offset(c.x + size.minDimension * 0.34f, c.y))
        }
        Box(modifier = Modifier.weight(1f)) {
            Text(
                text = "贴标提示：将两片标签分别贴在料盘内芯正反两侧，AMS 任意方向装盘均可快速识别。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
