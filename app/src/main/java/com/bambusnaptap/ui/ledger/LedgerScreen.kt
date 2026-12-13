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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.R
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.HarmonyCapsuleSearchBar
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonySheetHeader
import com.bambusnaptap.ui.components.HarmonyCircularIconButton
import com.bambusnaptap.ui.components.HarmonyOutlineButton
import com.bambusnaptap.ui.components.HarmonyPrimaryButton
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.i18n.asString
import com.bambusnaptap.ui.i18n.bilingualTitle
import com.bambusnaptap.ui.i18n.currentAppLocale
import com.bambusnaptap.ui.i18n.isChineseLocale
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date

/**
 * HarmonyOS NEXT Spool & UID Ledger (100% localized EN/ZH):
 * - `16dp` outer margins, 3-column tabular KPI card, locale-aware date formatter
 * - Concise non-wrapping `Mark Empty` / `Write Again` (`标记用完` / `再写一卷`) capsules
 * - `rememberSaveable` `32dp` HarmonyOS `AlertDialog`s
 */
@Composable
fun LedgerScreen(
    viewModel: LedgerViewModel,
    onWriteAnotherSpool: (FilamentVariant, PrinterEcosystem) -> Unit,
    onTopUpSecondTag: (spoolId: String, variant: FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = HarmonyTheme.colors
    val isZh = isChineseLocale()
    val appLocale = currentAppLocale()

    var pendingReclaimSpoolId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingNoteSpoolId by rememberSaveable { mutableStateOf<String?>(null) }
    var noteDraft by rememberSaveable { mutableStateOf("") }

    // Locale-aware single shared date formatter (`MM-dd HH:mm` in ZH, `MMM d, HH:mm` in EN)
    val datePattern = if (isZh) "MM-dd HH:mm" else "MMM d, HH:mm"
    val dateFormatter = remember(appLocale, datePattern) { SimpleDateFormat(datePattern, appLocale) }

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

        // HarmonyOS 3-Column Tabular KPI Summary Card
        HarmonyCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LedgerMetricColumn(
                    value = state.activeSpoolCount.toString(),
                    label = stringResource(R.string.ledger_metric_active_spools),
                    highlight = true,
                    modifier = Modifier.weight(1f),
                )
                LedgerMetricColumn(
                    value = state.activeUidCount.toString(),
                    label = stringResource(R.string.ledger_metric_active_uids),
                    highlight = false,
                    modifier = Modifier.weight(1f),
                )
                LedgerMetricColumn(
                    value = state.emptySpoolCount.toString(),
                    label = stringResource(R.string.ledger_metric_reclaimed_spools),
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
                        text = err.asString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warningText,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = viewModel::retryLoadCatalog) {
                        Text(
                            text = stringResource(R.string.common_retry),
                            color = colors.warningText,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // Active / Empty Segmented Toggle
        SegmentedPillToggle(
            options = listOf(
                LedgerFilter.ACTIVE to stringResource(R.string.ledger_filter_active, state.activeSpoolCount),
                LedgerFilter.EMPTY to stringResource(R.string.ledger_filter_empty, state.emptySpoolCount),
            ),
            selected = state.filter,
            onSelect = viewModel::setFilter,
        )

        // Capsule Search Bar
        HarmonyCapsuleSearchBar(
            query = state.searchQuery,
            onQueryChange = viewModel::setSearchQuery,
            placeholder = stringResource(R.string.ledger_search_placeholder),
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
                            stringResource(R.string.ledger_empty_search, state.searchQuery.trim())
                        state.filter == LedgerFilter.ACTIVE ->
                            stringResource(R.string.ledger_empty_active)
                        else ->
                            stringResource(R.string.ledger_empty_reclaimed)
                    }
                    Text(
                        text = emptyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    if (state.searchQuery.isNotBlank()) {
                        HarmonySecondaryButton(
                            text = stringResource(R.string.ledger_clear_search),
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
                        isZh = isZh,
                        formatTime = { ts -> dateFormatter.format(Date(ts)) },
                        onMarkEmpty = { pendingReclaimSpoolId = item.record.spool.spoolId },
                        onEditNote = {
                            noteDraft = item.record.spool.note.orEmpty()
                            editingNoteSpoolId = item.record.spool.spoolId
                        },
                        onWriteAnother = {
                            item.variant?.let { onWriteAnotherSpool(it, PrinterEcosystem.fromId(item.record.spool.protocolId)) }
                        },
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
        val activeDistinctUidCount = target.record.allocations
            .filter { it.state == AllocationState.WRITTEN || it.state == AllocationState.RESERVED }
            .map { it.uidHex.uppercase() }
            .distinct()
            .size
        val baseBody = if (target.record.spool.protocolId == PrinterEcosystem.AMS_COMPATIBLE.id) {
            stringResource(R.string.ledger_reclaim_dialog_body, activeDistinctUidCount)
        } else {
            stringResource(R.string.protocol_ledger_empty)
        }
        val lockWarn = if (isLockedSticker) {
            stringResource(R.string.ledger_reclaim_dialog_locked_warn, mode)
        } else {
            ""
        }
        AlertDialog(
            onDismissRequest = { pendingReclaimSpoolId = null },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.card,
            title = {
                HarmonySheetHeader(
                    title = stringResource(R.string.ledger_reclaim_dialog_title),
                    onClose = { pendingReclaimSpoolId = null },
                )
            },
            text = {
                Text(
                    text = baseBody + lockWarn,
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
                    Text(
                        text = stringResource(R.string.ledger_reclaim_dialog_confirm),
                        color = colors.brand,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingReclaimSpoolId = null }) {
                    Text(stringResource(R.string.common_cancel), color = colors.textSecondary)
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
                HarmonySheetHeader(
                    title = stringResource(R.string.ledger_note_dialog_title),
                    onClose = { editingNoteSpoolId = null },
                )
            },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = { Text(stringResource(R.string.ledger_note_dialog_placeholder)) },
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
                    Text(
                        text = stringResource(R.string.common_save),
                        color = colors.brand,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteSpoolId = null }) {
                    Text(stringResource(R.string.common_cancel), color = colors.textSecondary)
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
    isZh: Boolean,
    formatTime: (Long) -> String,
    onMarkEmpty: () -> Unit,
    onEditNote: () -> Unit,
    onWriteAnother: () -> Unit,
    onTopUpSecond: () -> Unit,
) {
    val spool = item.record.spool
    val protocol = PrinterEcosystem.fromId(spool.protocolId)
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
                        text = variant?.bilingualTitle(isZh) ?: spool.variantId,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (protocol != PrinterEcosystem.AMS_COMPATIBLE) formatTime(spool.createdAt) else stringResource(
                            R.string.ledger_card_meta,
                            formatTime(spool.createdAt),
                            spool.accessMode,
                        ),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HarmonyCircularIconButton(
                    icon = Icons.Default.Edit,
                    contentDescription = stringResource(R.string.cd_edit_note),
                    onClick = onEditNote,
                )
            }

            if (!spool.note.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.ledger_card_note, spool.note),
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
                StatusPill(stringResource(protocol.badgeRes), BadgeTone.SAFE)
                displayedAllocs.forEach { alloc ->
                    val pillText = if (alloc.isMirroredSameUid) {
                        stringResource(R.string.ledger_uid_pill_mirror, alloc.side, alloc.uidHex)
                    } else {
                        stringResource(R.string.ledger_uid_pill, alloc.side, alloc.uidHex)
                    }
                    StatusPill(
                        text = pillText,
                        tone = if (spool.status == SpoolStatus.ACTIVE) BadgeTone.INFO else BadgeTone.NEUTRAL,
                    )
                }
            }

            // Actions for ACTIVE spools (concise non-wrapping labels on 360–392dp!)
            if (spool.status == SpoolStatus.ACTIVE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HarmonyOutlineButton(
                        text = stringResource(R.string.ledger_btn_mark_empty),
                        onClick = onMarkEmpty,
                        modifier = Modifier.weight(1f),
                    )
                    if (variant != null) {
                        HarmonySecondaryButton(
                            text = stringResource(R.string.ledger_btn_write_again),
                            onClick = onWriteAnother,
                            tinted = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (item.canAddSecondTag) {
                    HarmonyPrimaryButton(
                        text = stringResource(
                            if (item.hasFactorySiblingForSecondTag) R.string.ledger_btn_topup_pair
                            else R.string.ledger_btn_topup_new,
                        ),
                        onClick = onTopUpSecond,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                spool.emptiedAt?.let { emptied ->
                    Text(
                        text = stringResource(R.string.ledger_reclaimed_at, formatTime(emptied)),
                        style = MaterialTheme.typography.labelSmall.tabular(monospace = true),
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}
