package com.bambusnaptap.ui.ledger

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.HarmonyCapsuleSearchBar
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonyCircularIconButton
import com.bambusnaptap.ui.components.HarmonyOutlineButton
import com.bambusnaptap.ui.components.HarmonyPrimaryButton
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * HarmonyOS NEXT Spool & UID Ledger:
 * - `16dp` outer margins, 3-column tabular KPI card (removes duplicate page title — Bug #20)
 * - `40dp` `SegmentedPillToggle`, `44dp` capsule search bar + `imePadding()` (Bug #10)
 * - Shared screen-level `SimpleDateFormat` (Bug #21), distinct empty-search state (Bug #20)
 * - `FlowRow` UID chips, concise `"标记用完"` + `"再写一卷"` `44dp` capsules (Bug #8)
 * - `rememberSaveable` `32dp` HarmonyOS `AlertDialog`s surviving configuration changes (Bug #21)
 */
@Composable
fun LedgerScreen(
    viewModel: LedgerViewModel,
    onWriteAnotherSpool: (FilamentVariant) -> Unit,
    onTopUpSecondTag: (spoolId: String, variant: FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = HarmonyTheme.colors

    var pendingReclaimSpoolId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingNoteSpoolId by rememberSaveable { mutableStateOf<String?>(null) }
    var noteDraft by rememberSaveable { mutableStateOf("") }

    // Bug #21 Fix: Single shared formatter instead of one per LazyColumn card
    val dateFormatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    val pendingReclaimItem = remember(state.items, pendingReclaimSpoolId) {
        pendingReclaimSpoolId?.let { id -> state.items.firstOrNull { it.record.spool.spoolId == id } }
    }
    val editingNoteItem = remember(state.items, editingNoteSpoolId) {
        editingNoteSpoolId?.let { id -> state.items.firstOrNull { it.record.spool.spoolId == id } }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(2.dp))

        // HarmonyOS 3-Column Tabular KPI Summary Card (no duplicate page header!)
        HarmonyCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LedgerMetricColumn(
                    value = state.activeSpoolCount.toString(),
                    label = "在用料卷",
                    highlight = true,
                    modifier = Modifier.weight(1f),
                )
                LedgerMetricColumn(
                    value = state.activeUidCount.toString(),
                    label = "占用 UID",
                    highlight = false,
                    modifier = Modifier.weight(1f),
                )
                LedgerMetricColumn(
                    value = state.emptySpoolCount.toString(),
                    label = "已回收空卷",
                    highlight = false,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Catalog load error recovery banner if needed
        state.catalogLoadError?.let { err ->
            HarmonyCard(
                containerColor = colors.warningTint,
                contentPadding = PaddingValues(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warningText,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = viewModel::retryLoadCatalog) {
                        Text("重试", color = colors.warningText, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Active / Empty Segmented Toggle
        SegmentedPillToggle(
            options = listOf(
                LedgerFilter.ACTIVE to "在用料卷 (${state.activeSpoolCount})",
                LedgerFilter.EMPTY to "已回收 (${state.emptySpoolCount})",
            ),
            selected = state.filter,
            onSelect = viewModel::setFilter,
        )

        // Capsule Search Bar
        HarmonyCapsuleSearchBar(
            query = state.searchQuery,
            onQueryChange = viewModel::setSearchQuery,
            placeholder = "搜色名 / UID / 备注（如 eSUN、槽位2）",
        )

        if (state.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val emptyText = when {
                        state.searchQuery.isNotBlank() ->
                            "未找到与「${state.searchQuery.trim()}」匹配的料卷记录"
                        state.filter == LedgerFilter.ACTIVE ->
                            "暂无在用料卷记录，去「一拍」或「色卡」写第一卷标签吧"
                        else ->
                            "暂无已回收的空料卷记录"
                    }
                    Text(
                        text = emptyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    if (state.searchQuery.isNotBlank()) {
                        HarmonySecondaryButton(
                            text = "清空搜索词",
                            onClick = { viewModel.setSearchQuery("") },
                            tinted = true,
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(
                    items = state.items,
                    key = { it.record.spool.spoolId },
                ) { item ->
                    SpoolLedgerCard(
                        item = item,
                        formatTime = { ts -> dateFormatter.format(Date(ts)) },
                        onMarkEmpty = { pendingReclaimSpoolId = item.record.spool.spoolId },
                        onEditNote = {
                            noteDraft = item.record.spool.note.orEmpty()
                            editingNoteSpoolId = item.record.spool.spoolId
                        },
                        onWriteAnother = { item.variant?.let(onWriteAnotherSpool) },
                        onTopUpSecond = {
                            item.variant?.let { v -> onTopUpSecondTag(item.record.spool.spoolId, v) }
                        },
                    )
                }
            }
        }
    }

    // Reclaim Confirmation Dialog (32dp HarmonyOS AlertDialog + FUID/locked sticker conflict warning!)
    pendingReclaimItem?.let { target ->
        val mode = target.record.spool.accessMode
        val isLockedSticker = mode == "878787" || mode == "07878F"
        // APP-P1-1 Fix: Count distinct active (WRITTEN/RESERVED) UIDs rather than raw DB rows
        val activeDistinctUidCount = target.record.allocations
            .filter { it.state == AllocationState.WRITTEN || it.state == AllocationState.RESERVED }
            .map { it.uidHex.uppercase() }
            .distinct()
            .size
        AlertDialog(
            onDismissRequest = { pendingReclaimSpoolId = null },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.card,
            title = {
                Text(
                    text = "标记已用完并回收 UID？",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                )
            },
            text = {
                Text(
                    text = buildString {
                        append("回收后，该料卷占用的 $activeDistinctUidCount 个 UID 将归还可用池供新卷使用。")
                        if (isLockedSticker) {
                            append("\n\n⚠️ 提醒（$mode 锁卡）：若旧标签仍贴在废弃料盘上，请撕除或切勿再将该料盘装入 AMS，以免与新料卷发生 UID 冲突！")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.markSpoolEmptyAndReclaim(target.record.spool.spoolId)
                        pendingReclaimSpoolId = null
                    },
                ) {
                    Text("确认回收", color = colors.brand, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingReclaimSpoolId = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    // Edit Note Dialog (32dp HarmonyOS AlertDialog)
    editingNoteItem?.let { target ->
        AlertDialog(
            onDismissRequest = { editingNoteSpoolId = null },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.card,
            title = {
                Text(
                    text = "编辑料卷备注",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                )
            },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = { Text("例如：eSUN 哑光黑 / AMS 槽位 2") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.updateNote(target.record.spool.spoolId, noteDraft)
                        editingNoteSpoolId = null
                    },
                ) {
                    Text("保存", color = colors.brand, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteSpoolId = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }
}

@Composable
private fun LedgerMetricColumn(
    value: String,
    label: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = HarmonyTheme.colors
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.tabular(),
            fontWeight = FontWeight.Bold,
            color = if (highlight) colors.brand else colors.textPrimary,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpoolLedgerCard(
    item: LedgerSpoolItem,
    formatTime: (Long) -> String,
    onMarkEmpty: () -> Unit,
    onEditNote: () -> Unit,
    onWriteAnother: () -> Unit,
    onTopUpSecond: () -> Unit,
) {
    val spool = item.record.spool
    val variant = item.variant
    val colors = HarmonyTheme.colors

    HarmonyCard(contentPadding = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SwatchPreview(
                    colorsRgba = variant?.colorsRgba ?: listOf("9CA3AFFF"),
                    colorType = variant?.colorType?.name ?: "SOLID",
                    finish = variant?.finish?.name ?: "BASIC",
                    alpha = variant?.alpha ?: 255,
                    size = 44.dp,
                    cornerRadius = 8.dp,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = variant?.let { "${it.material} · ${it.nameZh.ifBlank { it.nameEn }}" }
                            ?: spool.variantId,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${formatTime(spool.createdAt)} · 模式 ${spool.accessMode}",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HarmonyCircularIconButton(
                    icon = Icons.Default.Edit,
                    contentDescription = "编辑备注",
                    onClick = onEditNote,
                )
            }

            if (!spool.note.isNullOrBlank()) {
                Text(
                    text = "备注：${spool.note}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.brand,
                    fontWeight = FontWeight.Medium,
                )
            }

            // UID chips for Side 1 & Side 2 (APP-P1-1 Fix: filter ACTIVE spools to WRITTEN only; deduplicate)
            val displayedAllocs = if (spool.status == SpoolStatus.ACTIVE) {
                item.record.allocations
                    .filter { it.state == AllocationState.WRITTEN }
                    .sortedBy { it.side }
                    .distinctBy { it.side to it.uidHex.uppercase() }
            } else {
                item.record.allocations
                    .sortedBy { it.side }
                    .distinctBy { it.side to it.uidHex.uppercase() }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                displayedAllocs.forEach { alloc ->
                    StatusPill(
                        text = "面${alloc.side}: ${alloc.uidHex}${if (alloc.isMirroredSameUid) "(镜像)" else ""}",
                        tone = if (spool.status == SpoolStatus.ACTIVE) BadgeTone.INFO else BadgeTone.NEUTRAL,
                    )
                }
            }

            // Actions for ACTIVE spools (concise 4-char labels guaranteed non-wrapping on 360dp!)
            if (spool.status == SpoolStatus.ACTIVE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HarmonyOutlineButton(
                        text = "标记用完",
                        onClick = onMarkEmpty,
                        modifier = Modifier.weight(1f),
                    )
                    if (variant != null) {
                        HarmonySecondaryButton(
                            text = "再写一卷",
                            onClick = onWriteAnother,
                            tinted = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (item.canAddSecondTag) {
                    HarmonyPrimaryButton(
                        text = if (item.hasFactorySiblingForSecondTag) {
                            "补写第 2 片标签（同原厂配对）"
                        } else {
                            "补写第 2 片标签（独立新 UID）"
                        },
                        onClick = onTopUpSecond,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                spool.emptiedAt?.let { emptied ->
                    Text(
                        text = "已于 ${formatTime(emptied)} 回收 UID",
                        style = MaterialTheme.typography.labelSmall.tabular(monospace = true),
                        color = colors.textTertiary,
                    )
                }
            }
        }
    }
}
