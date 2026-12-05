package com.bambusnaptap.ui.snap

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.bambusnaptap.ui.components.SpoolCapacityBadge
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.components.parseBambuRgba

/**
 * Top 3–5 Swatch Confirmation Bottom Sheet:
 * - Visual anchor comparing sampled RGB patch(es) + latched OCR pills vs official swatches
 * - <1ms Material Override horizontal filter chips
 * - Ranked candidate cards with CN/EN names, match confidence & reason, and trayGroupId-aware capacity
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            // Header: Sampled color anchor + OCR pills + Resample button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (uiState.frozenPrimaryHex != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(parseBambuRgba(uiState.frozenPrimaryHex))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                            )
                            if (uiState.frozenSecondaryHex != null) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(parseBambuRgba(uiState.frozenSecondaryHex))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                                )
                            }
                        }
                    }
                    Column {
                        Text(
                            text = "选择匹配的拓竹色卡",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val subtitle = when {
                            uiState.sheetStickerAutoDeprioritized -> "检测到贴纸表面 · 已按标签文字优先匹配"
                            uiState.sheetMode == MatchMode.FULL_FUSION -> "OCR 文字 + CIELAB 色彩融合匹配"
                            uiState.sheetMode == MatchMode.COLOR_ONLY -> "纯色差 ΔE2000 匹配（可点下方材质快速筛选）"
                            else -> "仅文字匹配模式（已忽略取色）"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("重拍")
                }
            }

            // Latched OCR pills summary (+ calm sticker auto-prioritized badge when active)
            val pills = uiState.frozenQuery?.ocrSignals?.pills.orEmpty()
            if (pills.isNotEmpty() || uiState.sheetStickerAutoDeprioritized) {
                Spacer(Modifier.height(6.dp))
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

            // Quick Material Override Chip Row (<1 ms re-ranking)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = uiState.selectedMaterialOverride == null,
                    onClick = { onSelectMaterialOverride(null) },
                    label = { Text("全部材质") },
                )
                uiState.materialOverrideChips.forEach { mat ->
                    FilterChip(
                        selected = uiState.selectedMaterialOverride == mat,
                        onClick = {
                            onSelectMaterialOverride(
                                if (uiState.selectedMaterialOverride == mat) null else mat,
                            )
                        },
                        label = { Text(mat) },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            // Top 3–5 Candidate Swatches
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                itemsIndexed(
                    items = uiState.sheetCandidates,
                    key = { _, c -> c.variant.id },
                ) { index, candidate ->
                    CandidateSwatchCard(
                        rank = index + 1,
                        candidate = candidate,
                        capacity = uiState.capacities[candidate.variant.id],
                        onClick = { onSelectVariant(candidate.variant) },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onOpenCatalogFallback,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("没找到？去色卡库搜索全部 (${uiState.capacities.size} 色) →")
            }
        }
    }
}

@Composable
private fun CandidateSwatchCard(
    rank: Int,
    candidate: MatchCandidate,
    capacity: VariantCapacity?,
    onClick: () -> Unit,
) {
    val variant = candidate.variant
    val isTop = rank == 1

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isTop) {
                    Modifier.border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(12.dp),
                    )
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (isTop) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SwatchPreview(
                colorsRgba = variant.colorsRgba,
                colorType = variant.colorType.name,
                finish = variant.finish.name,
                alpha = variant.alpha,
                size = 52.dp,
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = variant.nameZh.ifBlank { variant.nameEn },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (variant.nameZh.isNotBlank() && variant.nameEn.isNotBlank()) {
                        Text(
                            text = variant.nameEn,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(text = variant.material, tone = BadgeTone.NEUTRAL)
                    variant.filamentCode?.let { code ->
                        Text(
                            text = "#$code",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "${variant.minHotendC}-${variant.maxHotendC}°C",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = "${candidate.scorePercent}% · ${candidate.reasonBadge}",
                        tone = if (candidate.scorePercent >= 80) BadgeTone.SAFE else BadgeTone.INFO,
                    )
                    if (capacity != null) {
                        val fallbackWeight = if (!capacity.preferredWeightAvailable && capacity.freeDumps > 0) {
                            variant.dumps.maxOfOrNull { it.weightG }
                        } else null
                        SpoolCapacityBadge(
                            maxNewDualTagSpools = capacity.maxNewDualTagSpools,
                            maxNewSingleTagSpools = capacity.maxNewSingleTagSpools,
                            sampleWeightOnlyG = fallbackWeight,
                        )
                    }
                }
            }

            Spacer(Modifier.width(2.dp))
            Text(
                text = "写卡",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
