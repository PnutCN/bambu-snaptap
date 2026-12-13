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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bambusnaptap.R
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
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
import com.bambusnaptap.ui.i18n.MatchStrings
import com.bambusnaptap.ui.i18n.asString
import com.bambusnaptap.ui.i18n.isChineseLocale
import com.bambusnaptap.ui.i18n.localizedCategoryName
import com.bambusnaptap.ui.i18n.primaryDisplayName
import com.bambusnaptap.ui.i18n.secondaryDisplayName
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Top 3–5 Swatch Confirmation Sheet (`32dp` top corners, 100% localized EN/ZH).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CandidateSheet(
    ecosystem: PrinterEcosystem,
    uiState: SnapUiState,
    onSelectMaterialOverride: (String?) -> Unit,
    onSelectVariant: (FilamentVariant) -> Unit,
    onOpenCatalogFallback: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = HarmonyTheme.colors
    val isZh = isChineseLocale()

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
            val subtitle = stringResource(
                when {
                    uiState.sheetStickerAutoDeprioritized -> R.string.candidate_subtitle_sticker
                    uiState.sheetMode == MatchMode.FULL_FUSION -> R.string.candidate_subtitle_fusion
                    uiState.sheetMode == MatchMode.COLOR_ONLY -> R.string.candidate_subtitle_color_only
                    else -> R.string.candidate_subtitle_ocr_only
                },
            )

            HarmonySheetHeader(
                title = stringResource(R.string.candidate_sheet_title),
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
                        StatusPill(
                            text = stringResource(R.string.candidate_pill_sticker_priority),
                            tone = BadgeTone.SAFE,
                        )
                    }
                    pills.forEach { pill ->
                        StatusPill(
                            text = MatchStrings.pillLabel(pill, isZh),
                            tone = BadgeTone.INFO,
                        )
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
                    label = stringResource(R.string.candidate_all_materials),
                    selected = uiState.selectedMaterialOverride == null,
                    onClick = { onSelectMaterialOverride(null) },
                )
                uiState.materialOverrideChips.forEach { mat ->
                    HarmonyCapsuleChip(
                        label = localizedCategoryName(mat),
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

            // Top 3–5 Candidate Swatches (or explicit empty filter state)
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
                                stringResource(
                                    R.string.candidate_empty_for_material,
                                    localizedCategoryName(uiState.selectedMaterialOverride),
                                )
                            } else {
                                stringResource(R.string.candidate_empty_general)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                        if (uiState.selectedMaterialOverride != null) {
                            HarmonySecondaryButton(
                                text = stringResource(R.string.candidate_reset_material_filter),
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
                            isZh = isZh,
                            ecosystem = ecosystem,
                            capacity = capacity,
                            sampleWeightOnlyG = uiState.sampleWeightByVariant[candidate.variant.id],
                            closestWritable = closestWritable,
                            onSelectVariant = onSelectVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            val totalCount = if (uiState.totalVariantCount > 0) uiState.totalVariantCount else uiState.capacities.size
            HarmonyOutlineButton(
                text = stringResource(R.string.candidate_search_all_footer, totalCount),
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
    isZh: Boolean,
    ecosystem: PrinterEcosystem,
    capacity: VariantCapacity?,
    sampleWeightOnlyG: Int?,
    closestWritable: FilamentVariant?,
    onSelectVariant: (FilamentVariant) -> Unit,
) {
    val variant = candidate.variant
    val colors = HarmonyTheme.colors
    val isTop = rank == 1
    val totalDumps = capacity?.totalDumps ?: variant.dumps.size
    val ams = ecosystem == PrinterEcosystem.AMS_COMPATIBLE
    val canSelect = !ams || totalDumps > 0
    val primaryName = variant.primaryDisplayName(isZh)
    val secondaryName = variant.secondaryDisplayName(isZh)
    val reasonLabel = MatchStrings.matchReason(candidate).asString()

    HarmonyCard(
        containerColor = if (isTop) colors.brandTint else colors.card,
        border = if (isTop) BorderStroke(1.dp, colors.brand.copy(alpha = 0.55f)) else null,
        onClick = if (canSelect) {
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
                        text = primaryName,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (secondaryName != null) {
                        Text(
                            text = secondaryName,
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
                        text = "${candidate.scorePercent}% · $reasonLabel",
                        tone = if (candidate.scorePercent >= 80) BadgeTone.SAFE else BadgeTone.INFO,
                    )
                    if (ams && capacity != null) {
                        SpoolCapacityBadge(
                            maxNewDualTagSpools = capacity.maxNewDualTagSpools,
                            maxNewSingleTagSpools = capacity.maxNewSingleTagSpools,
                            totalDumps = capacity.totalDumps,
                            sampleWeightOnlyG = sampleWeightOnlyG,
                        )
                    }
                }
            }

            if (canSelect) {
                Text(
                    text = stringResource(if (ecosystem.isReadOnlyOnStockFirmware) R.string.protocol_view else R.string.candidate_action_write),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.brand,
                    maxLines = 1,
                )
            }
        }

        // Official-only (0-dump) variant helper: 1-tap same-material closest writable substitute
        if (!canSelect) {
            Spacer(Modifier.height(10.dp))
            HarmonyHairlineDivider(horizontalInset = 0.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.candidate_official_no_dump_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (closestWritable != null) {
                Spacer(Modifier.height(8.dp))
                val closestName = closestWritable.primaryDisplayName(isZh)
                HarmonySecondaryButton(
                    text = stringResource(R.string.candidate_use_closest_writable, closestName),
                    onClick = { onSelectVariant(closestWritable) },
                    tinted = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
