package com.bambusnaptap.ui.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.bambusnaptap.ui.components.SpoolCapacityBadge
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview

@Composable
fun CatalogScreen(
    viewModel: CatalogViewModel,
    onSelectVariant: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = modifier.fillMaxSize()) {
        // Search box
        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::setQuery,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            placeholder = { Text("搜色名 / 材质 / 编号（如 炭黑、Matte、PETG HF）") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.setQuery("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "清空")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )

        // Category chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = state.selectedCategory == null,
                onClick = { viewModel.selectCategory(null) },
                label = { Text("全部 (${state.totalVariantCount})") },
            )
            state.categories.forEach { cat ->
                FilterChip(
                    selected = state.selectedCategory == cat,
                    onClick = {
                        viewModel.selectCategory(if (state.selectedCategory == cat) null else cat)
                    },
                    label = { Text(cat) },
                )
            }
        }

        // Material sub-chips when a category is chosen (or quick popular materials)
        if (state.selectedCategory != null && state.materials.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = state.selectedMaterial == null,
                    onClick = { viewModel.selectMaterial(null) },
                    label = { Text("全部子类") },
                )
                state.materials.forEach { mat ->
                    FilterChip(
                        selected = state.selectedMaterial == mat,
                        onClick = {
                            viewModel.selectMaterial(if (state.selectedMaterial == mat) null else mat)
                        },
                        label = { Text(mat) },
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        when {
            state.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state.filteredVariants.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "未找到匹配色卡，请尝试更短关键词或清空筛选",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = state.filteredVariants,
                        key = { it.id },
                    ) { variant ->
                        CatalogVariantCard(
                            variant = variant,
                            capacity = state.capacities[variant.id],
                            onClick = { onSelectVariant(variant) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogVariantCard(
    variant: FilamentVariant,
    capacity: VariantCapacity?,
    onClick: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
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
                size = 48.dp,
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
                    variant.filamentCode?.let {
                        Text(
                            text = "#$it",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "${variant.minHotendC}-${variant.maxHotendC}°C · ${variant.dumps.size}卡库",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (capacity != null) {
                    Spacer(Modifier.height(6.dp))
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

            Text(
                text = "写卡 →",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
