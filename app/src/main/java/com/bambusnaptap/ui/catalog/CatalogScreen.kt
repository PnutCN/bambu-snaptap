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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Offline Filament Catalog (`348`-color official catalog):
 * - `16dp` outer margins, `44dp` capsule Search Bar with `ImeAction.Search` & `imePadding()` (Bug #10)
 * - `SegmentedPillToggle` switching `全部官方` vs `内置可写`
 * - `40dp` capsule filter chips, flat `16dp` cards, `FlowRow` badges (Bug #8)
 * - Official-only (0-dump) variants display `官方已收录 · 暂缺固件` + 1-tap `用同材质相近色写卡`
 */
@Composable
fun CatalogScreen(
    viewModel: CatalogViewModel,
    onSelectVariant: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = HarmonyTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // Capsule Search Bar (44dp height, 22dp radius, 16dp horizontal margin)
        HarmonyCapsuleSearchBar(
            query = state.query,
            onQueryChange = viewModel::setQuery,
            placeholder = "搜色名 / 材质 / 编号（如 炭黑、Matte、PETG HF）",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        // All Official (348) vs Writable Built-in + Imported Segmented Toggle
        if (state.totalVariantCount > 0) {
            SegmentedPillToggle(
                options = listOf(
                    CatalogFilterMode.ALL_OFFICIAL to "全部官方 (${state.totalVariantCount})",
                    CatalogFilterMode.WRITABLE_ONLY to "当前可写 (${state.writableVariantCount})",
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
                label = "全部材质",
                selected = state.selectedCategory == null,
                onClick = { viewModel.selectCategory(null) },
            )
            state.categories.forEach { cat ->
                HarmonyCapsuleChip(
                    label = cat,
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
                    label = "全部子类",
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
                                text = state.loadError ?: "加载失败",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.warning,
                            )
                            HarmonyPrimaryButton(
                                text = "重试加载色卡库",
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
                            text = "未找到匹配色卡，请尝试更短关键词或清空筛选",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                        if (state.query.isNotBlank() ||
                            state.selectedCategory != null ||
                            state.selectedMaterial != null ||
                            state.filterMode != CatalogFilterMode.ALL_OFFICIAL
                        ) {
                            HarmonySecondaryButton(
                                text = "清空筛选条件",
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
                            capacity = capacity,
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
    capacity: VariantCapacity?,
    closestWritable: FilamentVariant?,
    onSelectVariant: (FilamentVariant) -> Unit,
) {
    val colors = HarmonyTheme.colors
    val totalDumps = capacity?.totalDumps ?: variant.dumps.size
    val isWritable = totalDumps > 0

    HarmonyCard(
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
                    variant.filamentCode?.let {
                        Text(
                            text = "#$it",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.textSecondary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                    val meta = buildString {
                        if (variant.minHotendC > 0 && variant.maxHotendC > 0) {
                            append("${variant.minHotendC}-${variant.maxHotendC}°C · ")
                        }
                        append("${totalDumps}卡库")
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = colors.textSecondary,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }

                if (capacity != null) {
                    val fallbackWeight = if (!capacity.preferredWeightAvailable && capacity.freeDumps > 0) {
                        variant.dumps.maxOfOrNull { it.weightG }
                    } else {
                        null
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SpoolCapacityBadge(
                            maxNewDualTagSpools = capacity.maxNewDualTagSpools,
                            maxNewSingleTagSpools = capacity.maxNewSingleTagSpools,
                            totalDumps = capacity.totalDumps,
                            sampleWeightOnlyG = fallbackWeight,
                        )
                        if (capacity.importedDumps > 0) {
                            StatusPill(
                                text = "含本机导入 ${capacity.importedDumps} 份",
                                tone = BadgeTone.INFO,
                            )
                        }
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

        if (!isWritable) {
            Spacer(Modifier.height(10.dp))
            HarmonyHairlineDivider(horizontalInset = 0.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "该官方色卡暂缺社区固件，可在「读卡」页扫描手头原厂耗材一键导入本机。",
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
