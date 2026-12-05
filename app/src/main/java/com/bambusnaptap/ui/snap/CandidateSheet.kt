package com.bambusnaptap.ui.snap

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.domain.MatchCandidate
import com.bambusnaptap.domain.MatchMode
import com.bambusnaptap.domain.VariantCapacity
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.HarmonyCapsuleChip
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonyHairlineDivider
import com.bambusnaptap.ui.components.HarmonyOutlineButton
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.HarmonySheetHeader
import com.bambusnaptap.ui.components.SpoolCapacityBadge
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.components.parseBambuRgba
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Top 3–5 Swatch Confirmation Sheet (`32dp` top corners, flat `16dp` cards):
 * - Bug #8 Fix: `FlowRow` badge wrapping & `weight(1f, fill = false)` on primary title
 * - Bug #10 Fix: Rely on `ModalBottomSheet` built-in inset handling (no duplicate `.navigationBarsPadding()`)
 * - Bug #24 Fix: Footer shows `uiState.totalVariantCount` + empty filter fallback state
 * - 348-Color Official Catalog: Official-only (0-dump) variants display `官方已收录 · 暂缺固件`
 *   plus 1-tap `用同材质相近色写卡` CTA via `closestWritableVariantId`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CandidateSheet(
    uiState: SnapUiState,
    onSelectMaterialOverride: (String?) -> Unit,
    onSelectVariant: (FilamentVariant) -> Unit,
    onOpenCatalogFallback: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HarmonyTheme.colors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = colors.sheet,
        contentColor = colors.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            val subtitle = when {
                uiState.sheetStickerAutoDeprioritized -> "检测到贴纸表面 · 已按标签文字优先匹配"
                uiState.sheetMode == MatchMode.FULL_FUSION -> "OCR 文字 + CIELAB 色彩融合匹配"
                uiState.sheetMode == MatchMode.COLOR_ONLY -> "纯色差 ΔE2000 匹配（可点下方材质快速筛选）"
                else -> "仅文字匹配模式（已忽略取色）"
            }

            HarmonySheetHeader(
                title = "选择匹配的拓竹色卡",
                subtitle = subtitle,
                onClose = onDismiss,
                leading = if (uiState.frozenPrimaryHex != null) {
                    {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(parseBambuRgba(uiState.frozenPrimaryHex))
                                    .border(0.5.dp, colors.divider, RoundedCornerShape(8.dp)),
                            )
                            if (uiState.frozenSecondaryHex != null) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(parseBambuRgba(uiState.frozenSecondaryHex))
                                        .border(0.5.dp, colors.divider, RoundedCornerShape(8.dp)),
                                )
                            }
                        }
                    }
                } else {
                    null
                },
            )

            // Latched OCR pills summary
            val pills = uiState.frozenQuery?.ocrSignals?.pills.orEmpty()
            if (pills.isNotEmpty() || uiState.sheetStickerAutoDeprioritized) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (uiState.sheetStickerAutoDeprioritized) {
                        StatusPill(text = "已按标签文字优先匹配", tone = BadgeTone.SAFE)
                    }
                    pills.forEach { pill ->
                        StatusPill(text = pill.displayLabel, tone = BadgeTone.INFO)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Quick Material Override Capsule Chips (<1 ms re-ranking, 40dp min touch targets)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HarmonyCapsuleChip(
                    label = "全部材质",
                    selected = uiState.selectedMaterialOverride == null,
                    onClick = { onSelectMaterialOverride(null) },
                )
                uiState.materialOverrideChips.forEach { mat ->
                    HarmonyCapsuleChip(
                        label = mat,
                        selected = uiState.selectedMaterialOverride == mat,
                        onClick = {
                            onSelectMaterialOverride(
                                if (uiState.selectedMaterialOverride == mat) null else mat,
                            )
                        },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HarmonyHairlineDivider(horizontalInset = 0.dp)
            Spacer(Modifier.height(10.dp))

            // Top 3–5 Candidate Swatches (or explicit empty filter state — Bug #24)
            if (uiState.sheetCandidates.isEmpty()) {
                HarmonyCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(20.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (uiState.selectedMaterialOverride != null) {
                                "在「${uiState.selectedMaterialOverride}」下未匹配到色卡"
                            } else {
                                "暂无候选色卡，可重拍或进入全库搜索"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                        if (uiState.selectedMaterialOverride != null) {
                            HarmonySecondaryButton(
                                text = "重置为全部材质",
                                onClick = { onSelectMaterialOverride(null) },
                                tinted = true,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    itemsIndexed(
                        items = uiState.sheetCandidates,
                        key = { _, c -> c.variant.id },
                    ) { index, candidate ->
                        val capacity = uiState.capacities[candidate.variant.id]
                        val closestWritable = candidate.variant.closestWritableVariantId
                            ?.let { uiState.variantsById[it] }
                        CandidateSwatchCard(
                            rank = index + 1,
                            candidate = candidate,
                            capacity = capacity,
                            closestWritable = closestWritable,
                            onSelectVariant = onSelectVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            val totalCount = if (uiState.totalVariantCount > 0) uiState.totalVariantCount else uiState.capacities.size
            HarmonyOutlineButton(
                text = "没找到？去色卡库搜索全部 ($totalCount 色)",
                onClick = onOpenCatalogFallback,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidateSwatchCard(
    rank: Int,
    candidate: MatchCandidate,
    capacity: VariantCapacity?,
    closestWritable: FilamentVariant?,
    onSelectVariant: (FilamentVariant) -> Unit,
) {
    val variant = candidate.variant
    val colors = HarmonyTheme.colors
    val isTop = rank == 1
    val totalDumps = capacity?.totalDumps ?: variant.dumps.size
    val isWritable = totalDumps > 0

    HarmonyCard(
        containerColor = if (isTop) colors.brandTint else colors.card,
        border = if (isTop) BorderStroke(1.dp, colors.brand.copy(alpha = 0.55f)) else null,
        onClick = if (isWritable) {
            { onSelectVariant(variant) }
        } else {
            null
        },
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SwatchPreview(
                colorsRgba = variant.colorsRgba,
                colorType = variant.colorType.name,
                finish = variant.finish.name,
                alpha = variant.alpha,
                size = 52.dp,
                cornerRadius = 8.dp,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = variant.nameZh.ifBlank { variant.nameEn },
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (variant.nameZh.isNotBlank() && variant.nameEn.isNotBlank()) {
                        Text(
                            text = variant.nameEn,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusPill(text = variant.material, tone = BadgeTone.NEUTRAL)
                    variant.filamentCode?.let { code ->
                        Text(
                            text = "#$code",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.textSecondary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                    if (variant.minHotendC > 0 && variant.maxHotendC > 0) {
                        Text(
                            text = "${variant.minHotendC}-${variant.maxHotendC}°C",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.textSecondary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusPill(
                        text = "${candidate.scorePercent}% · ${candidate.reasonBadge}",
                        tone = if (candidate.scorePercent >= 80) BadgeTone.SAFE else BadgeTone.INFO,
                    )
                    if (capacity != null) {
                        val fallbackWeight = if (!capacity.preferredWeightAvailable && capacity.freeDumps > 0) {
                            variant.dumps.maxOfOrNull { it.weightG }
                        } else {
                            null
                        }
                        SpoolCapacityBadge(
                            maxNewDualTagSpools = capacity.maxNewDualTagSpools,
                            maxNewSingleTagSpools = capacity.maxNewSingleTagSpools,
                            totalDumps = capacity.totalDumps,
                            sampleWeightOnlyG = fallbackWeight,
                        )
                    }
                }
            }

            if (isWritable) {
                Text(
                    text = "写卡",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.brand,
                    maxLines = 1,
                )
            }
        }

        // Official-only (0-dump) variant helper: 1-tap same-material closest writable substitute
        if (!isWritable) {
            Spacer(Modifier.height(10.dp))
            HarmonyHairlineDivider(horizontalInset = 0.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "该官方色卡暂未收录社区 RFID 固件；若您手头有原厂盘，可在「读卡」页扫描一键导入本机。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (closestWritable != null) {
                Spacer(Modifier.height(8.dp))
                val closestName = closestWritable.nameZh.ifBlank { closestWritable.nameEn }
                HarmonySecondaryButton(
                    text = "用同材质相近色写卡 · $closestName",
                    onClick = { onSelectVariant(closestWritable) },
                    tinted = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
