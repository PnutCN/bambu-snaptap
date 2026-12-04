package com.bambusnaptap.ui.ledger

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LedgerScreen(
    viewModel: LedgerViewModel,
    onWriteAnotherSpool: (FilamentVariant) -> Unit,
    onTopUpSecondTag: (spoolId: String, variant: FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var pendingReclaimItem by remember { mutableStateOf<LedgerSpoolItem?>(null) }
    var editingNoteItem by remember { mutableStateOf<LedgerSpoolItem?>(null) }
    var noteDraft by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(2.dp))

        // Summary Bar
        Surface(
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("料卷与 UID 台账", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = "在用 ${state.activeSpoolCount} 卷 · 占用 ${state.activeUidCount} 个 UID · 已回收 ${state.emptySpoolCount} 卷",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = SnapTapIcons.SpoolLedger,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        // Active / Empty Segmented Toggle
        SegmentedPillToggle(
            options = listOf(
                LedgerFilter.ACTIVE to "在用料卷 (${state.activeSpoolCount})",
                LedgerFilter.EMPTY to "已用完/已回收 (${state.emptySpoolCount})",
            ),
            selected = state.filter,
            onSelect = viewModel::setFilter,
        )

        // Search
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = viewModel::setSearchQuery,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("搜色名 / UID / 备注（如 eSUN、槽位2）") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { viewModel.setSearchQuery("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "清空")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )

        if (state.items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (state.filter == LedgerFilter.ACTIVE) {
                        "暂无在用料卷记录，去「一拍」或「色卡」写第一卷标签吧"
                    } else {
                        "暂无已回收的空料卷记录"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(
                    items = state.items,
                    key = { it.record.spool.spoolId },
                ) { item ->
                    SpoolLedgerCard(
                        item = item,
                        onMarkEmpty = { pendingReclaimItem = item },
                        onEditNote = {
                            noteDraft = item.record.spool.note.orEmpty()
                            editingNoteItem = item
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

    // Reclaim Confirmation Dialog (with physical FUID/locked sticker conflict warning!)
    pendingReclaimItem?.let { target ->
        val mode = target.record.spool.accessMode
        val isLockedSticker = mode == "878787" || mode == "07878F"
        AlertDialog(
            onDismissRequest = { pendingReclaimItem = null },
            title = { Text("标记已用完并回收 UID？") },
            text = {
                Text(
                    text = buildString {
                        append("回收后，该料卷占用的 ${target.record.allocations.size} 个 UID 将归还可用池供新卷使用。")
                        if (isLockedSticker) {
                            append("\n\n⚠️ 提醒（$mode 锁卡）：若旧标签仍贴在废弃料盘上，请撕除或切勿再将该料盘装入 AMS，以免与新料卷发生 UID 冲突！")
                        }
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.markSpoolEmptyAndReclaim(target.record.spool.spoolId)
                        pendingReclaimItem = null
                    },
                ) {
                    Text("确认回收")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingReclaimItem = null }) {
                    Text("取消")
                }
            },
        )
    }

    // Edit Note Dialog
    editingNoteItem?.let { target ->
        AlertDialog(
            onDismissRequest = { editingNoteItem = null },
            title = { Text("编辑料卷备注") },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = { Text("例如：eSUN 哑光黑 / AMS 槽位 2") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateNote(target.record.spool.spoolId, noteDraft)
                        editingNoteItem = null
                    },
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteItem = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SpoolLedgerCard(
    item: LedgerSpoolItem,
    onMarkEmpty: () -> Unit,
    onEditNote: () -> Unit,
    onWriteAnother: () -> Unit,
    onTopUpSecond: () -> Unit,
) {
    val spool = item.record.spool
    val variant = item.variant
    val dateFormatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    ElevatedCard(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SwatchPreview(
                    colorsRgba = variant?.colorsRgba ?: listOf("9CA3AFFF"),
                    colorType = variant?.colorType?.name ?: "SOLID",
                    finish = variant?.finish?.name ?: "BASIC",
                    alpha = variant?.alpha ?: 255,
                    size = 44.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = variant?.let { "${it.material} · ${it.nameZh.ifBlank { it.nameEn }}" }
                            ?: spool.variantId,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${dateFormatter.format(Date(spool.createdAt))} · 模式 ${spool.accessMode}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onEditNote) {
                    Icon(Icons.Default.Edit, contentDescription = "编辑备注", modifier = Modifier.size(18.dp))
                }
            }

            if (!spool.note.isNullOrBlank()) {
                Text(
                    text = "备注：${spool.note}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // UID chips for Side 1 & Side 2
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item.record.allocations.sortedBy { it.side }.forEach { alloc ->
                    StatusPill(
                        text = "面${alloc.side}: ${alloc.uidHex}${if (alloc.isMirroredSameUid) "(镜像)" else ""}",
                        tone = if (spool.status == SpoolStatus.ACTIVE) BadgeTone.INFO else BadgeTone.NEUTRAL,
                    )
                }
            }

            // Actions for ACTIVE spools
            if (spool.status == SpoolStatus.ACTIVE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onMarkEmpty,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(SnapTapIcons.RecycleReclaim, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("标记用完 · 回收")
                    }
                    if (variant != null) {
                        FilledTonalButton(
                            onClick = onWriteAnother,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("再写一卷同色")
                        }
                    }
                }

                if (item.canAddSecondTag) {
                    Button(
                        onClick = onTopUpSecond,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (item.hasFactorySiblingForSecondTag) {
                                "补写第 2 片标签（同原厂 tray_uid 配对）"
                            } else {
                                "补写第 2 片标签（独立新 UID）"
                            },
                        )
                    }
                }
            } else {
                spool.emptiedAt?.let { emptied ->
                    Text(
                        text = "已于 ${dateFormatter.format(Date(emptied))} 回收 UID",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
