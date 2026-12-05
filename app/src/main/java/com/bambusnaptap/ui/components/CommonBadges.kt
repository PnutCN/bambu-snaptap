package com.bambusnaptap.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bambusnaptap.R
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

enum class BadgeTone { SAFE, INFO, WARN, DANGER, NEUTRAL }

/**
 * HarmonyOS NEXT semantic badge pill (`4dp`/`6dp` crisp radius, theme-aware Light/Dark contrast,
 * strict `maxLines = 1, Ellipsis` preventing vertical 1-char squishing on narrow rows — Bug #8 fix).
 */
@Composable
fun StatusPill(
    text: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier,
) {
    val colors = HarmonyTheme.colors
    val (bg, fg) = when (tone) {
        BadgeTone.SAFE -> colors.confirmTint to colors.confirmText
        BadgeTone.INFO -> colors.infoTint to colors.infoText
        BadgeTone.WARN -> colors.alertTint to colors.alertText
        BadgeTone.DANGER -> colors.warningTint to colors.warningText
        BadgeTone.NEUTRAL -> colors.controlFill to colors.textSecondary
    }
    Text(
        text = text,
        color = fg,
        style = MaterialTheme.typography.labelMedium.tabular(),
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * trayGroupId-aware spool capacity badge (#11 / #12) + 348-color official catalog 0-dump badge.
 * Uses [FlowRow] so multi-badge rows gracefully wrap instead of clipping on 360–400dp screens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpoolCapacityBadge(
    maxNewDualTagSpools: Int,
    maxNewSingleTagSpools: Int,
    modifier: Modifier = Modifier,
    totalDumps: Int = -1,
    sampleWeightOnlyG: Int? = null,
) {
    val (label, tone) = when {
        totalDumps == 0 -> stringResource(R.string.capacity_official_no_dump) to BadgeTone.WARN
        maxNewDualTagSpools >= 2 -> stringResource(R.string.capacity_dual_spools, maxNewDualTagSpools) to BadgeTone.SAFE
        maxNewDualTagSpools == 1 -> stringResource(R.string.capacity_one_dual_spool) to BadgeTone.WARN
        maxNewSingleTagSpools >= 1 -> stringResource(R.string.capacity_single_spools, maxNewSingleTagSpools) to BadgeTone.WARN
        else -> stringResource(R.string.capacity_empty_reclaim) to BadgeTone.DANGER
    }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        StatusPill(text = label, tone = tone)
        if (totalDumps != 0 && sampleWeightOnlyG != null && sampleWeightOnlyG < 1000) {
            StatusPill(text = stringResource(R.string.badge_sample_weight, sampleWeightOnlyG), tone = BadgeTone.INFO)
        }
    }
}

/**
 * Clean HarmonyOS `16dp` flat vector card illustrating opposing inner-core placement
 * of the 2 NFC tags on a Bambu filament spool.
 */
@Composable
fun DualTagPlacementGraphic(modifier: Modifier = Modifier) {
    val colors = HarmonyTheme.colors
    Row(
        modifier = modifier
            .background(colors.controlFill, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(modifier = Modifier.size(44.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = colors.textTertiary,
                radius = size.minDimension * 0.45f,
                center = c,
                style = Stroke(width = 2.6f),
            )
            drawCircle(
                color = colors.textTertiary,
                radius = size.minDimension * 0.22f,
                center = c,
                style = Stroke(width = 2.2f),
            )
            drawCircle(color = colors.brand, radius = 5.5f, center = Offset(c.x - size.minDimension * 0.34f, c.y))
            drawCircle(color = colors.info, radius = 5.5f, center = Offset(c.x + size.minDimension * 0.34f, c.y))
        }
        Box(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.dual_tag_placement_tip),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}
