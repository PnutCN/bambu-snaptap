package com.bambusnaptap.ui.catalog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.R
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.domain.VariantCapacity
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.HarmonyCapsuleChip
import com.bambusnaptap.ui.components.HarmonyCapsuleSearchBar
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonyHairlineDivider
import com.bambusnaptap.ui.components.HarmonyPrimaryButton
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.SpoolCapacityBadge
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.i18n.asString
import com.bambusnaptap.ui.i18n.isChineseLocale
import com.bambusnaptap.ui.i18n.localizedCategoryName
import com.bambusnaptap.ui.i18n.primaryDisplayName
import com.bambusnaptap.ui.i18n.secondaryDisplayName
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Offline Filament Catalog (`348`-color official catalog, 100% localized EN/ZH):
 * - `16dp` outer margins, `44dp` capsule Search Bar with `ImeAction.Search` & `imePadding()`
 * - `SegmentedPillToggle` switching All Official vs Writable
 * - `40dp` capsule filter chips, flat `16dp` cards, `FlowRow` badges
 * - Official-only (0-dump) variants display `Official · No Dump` + 1-tap `Write Closest Match`
 */
@Composable
fun CatalogScreen(
    ecosystem: PrinterEcosystem,
    viewModel: CatalogViewModel,
    onSelectVariant: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(ecosystem) {
        if (ecosystem != PrinterEcosystem.AMS_COMPATIBLE) viewModel.setFilterMode(CatalogFilterMode.ALL_OFFICIAL)
    }
    val colors = HarmonyTheme.colors
    val isZh = isChineseLocale()

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // Capsule Search Bar (44dp height, 22dp radius, 16dp horizontal margin)
        HarmonyCapsuleSearchBar(
            query = state.query,
            onQueryChange = viewModel::setQuery,
            placeholder = stringResource(R.string.catalog_search_placeholder),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        // All Official (348) vs Writable Built-in + Imported Segmented Toggle
        if (ecosystem == PrinterEcosystem.AMS_COMPATIBLE && state.totalVariantCount > 0) {
            SegmentedPillToggle(
                options = listOf(
                    CatalogFilterMode.ALL_OFFICIAL to stringResource(R.string.catalog_filter_all, state.totalVariantCount),
                    CatalogFilterMode.WRITABLE_ONLY to stringResource(R.string.catalog_filter_writable, state.writableVariantCount),
                ),
                selected = state.filterMode,
                onSelect = viewModel::setFilterMode,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            Spacer(Modifier.height(6.dp))
        }

        // Category capsule chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HarmonyCapsuleChip(
                label = stringResource(R.string.catalog_all_materials),
                selected = state.selectedCategory == null,
                onClick = { viewModel.selectCategory(null) },
            )
            state.categories.forEach { cat ->
                HarmonyCapsuleChip(
                    label = localizedCategoryName(cat),
                    selected = state.selectedCategory == cat,
                    onClick = {
                        viewModel.selectCategory(if (state.selectedCategory == cat) null else cat)
                    },
                )
            }
        }

        // Material sub-chips when a category is chosen
        if (state.selectedCategory != null && state.materials.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HarmonyCapsuleChip(
                    label = stringResource(R.string.catalog_all_subtypes),
                    selected = state.selectedMaterial == null,
                    onClick = { viewModel.selectMaterial(null) },
                )
                state.materials.forEach { mat ->
                    HarmonyCapsuleChip(
                        label = mat,
                        selected = state.selectedMaterial == mat,
                        onClick = {
                            viewModel.selectMaterial(if (state.selectedMaterial == mat) null else mat)
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        when {
            state.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.brand)
                }
            }

            state.loadError != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    HarmonyCard(contentPadding = PaddingValues(20.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = state.loadError?.asString() ?: stringResource(R.string.catalog_load_failed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.warningText,
                            )
                            HarmonyPrimaryButton(
                                text = stringResource(R.string.catalog_retry_load),
                                onClick = viewModel::retryLoadCatalog,
                            )
                        }
                    }
                }
            }

            state.filteredVariants.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.catalog_empty_search),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                        if (state.query.isNotBlank() ||
                            state.selectedCategory != null ||
                            state.selectedMaterial != null ||
                            state.filterMode != CatalogFilterMode.ALL_OFFICIAL
                        ) {
                            HarmonySecondaryButton(
                                text = stringResource(R.string.catalog_clear_filters),
                                onClick = viewModel::clearAllFilters,
                                tinted = true,
                            )
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = state.filteredVariants,
                        key = { it.id },
                    ) { variant ->
                        val capacity = state.capacities[variant.id]
                        val closestWritable = variant.closestWritableVariantId
                            ?.let { state.variantsById[it] }
                        CatalogVariantCard(
                            variant = variant,
                            isZh = isZh,
                            ecosystem = ecosystem,
                            capacity = capacity,
                            sampleWeightOnlyG = state.sampleWeightByVariant[variant.id],
                            closestWritable = closestWritable,
                            onSelectVariant = onSelectVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogVariantCard(
    variant: FilamentVariant,
    isZh: Boolean,
    ecosystem: PrinterEcosystem,
    capacity: VariantCapacity?,
    sampleWeightOnlyG: Int?,
    closestWritable: FilamentVariant?,
    onSelectVariant: (FilamentVariant) -> Unit,
) {
    val colors = HarmonyTheme.colors
    val totalDumps = capacity?.totalDumps ?: variant.dumps.size
    val ams = ecosystem == PrinterEcosystem.AMS_COMPATIBLE
    val canSelect = !ams || totalDumps > 0
    val primaryName = variant.primaryDisplayName(isZh)
    val secondaryName = variant.secondaryDisplayName(isZh)

    HarmonyCard(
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
                size = 48.dp,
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
                    variant.filamentCode?.let {
                        Text(
                            text = "#$it",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.textSecondary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                    val meta = if (!ams) {
                        stringResource(ecosystem.badgeRes)
                    } else if (variant.minHotendC > 0 && variant.maxHotendC > 0) {
                        stringResource(
                            R.string.catalog_hotend_and_dumps,
                            variant.minHotendC,
                            variant.maxHotendC,
                            totalDumps,
                        )
                    } else {
                        stringResource(R.string.catalog_dump_count, totalDumps)
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = colors.textSecondary,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }

                if (ams && capacity != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SpoolCapacityBadge(
                            maxNewDualTagSpools = capacity.maxNewDualTagSpools,
                            maxNewSingleTagSpools = capacity.maxNewSingleTagSpools,
                            totalDumps = capacity.totalDumps,
                            sampleWeightOnlyG = sampleWeightOnlyG,
                        )
                        if (capacity.importedDumps > 0) {
                            StatusPill(
                                text = stringResource(R.string.catalog_imported_dumps_badge, capacity.importedDumps),
                                tone = BadgeTone.INFO,
                            )
                        }
                    }
                }
            }

            if (canSelect) {
                Text(
                    text = stringResource(if (ecosystem.isReadOnlyOnStockFirmware) R.string.protocol_view else R.string.catalog_action_write),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.brand,
                    maxLines = 1,
                )
            }
        }

        if (!canSelect) {
            Spacer(Modifier.height(10.dp))
            HarmonyHairlineDivider(horizontalInset = 0.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.catalog_official_no_dump_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (closestWritable != null) {
                Spacer(Modifier.height(8.dp))
                val closestName = closestWritable.primaryDisplayName(isZh)
                HarmonySecondaryButton(
                    text = stringResource(R.string.catalog_use_closest_writable, closestName),
                    onClick = { onSelectVariant(closestWritable) },
                    tinted = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
