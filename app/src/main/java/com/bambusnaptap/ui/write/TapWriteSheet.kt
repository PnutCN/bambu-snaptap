package com.bambusnaptap.ui.write

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.accessModeShortLabel
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.domain.AllocationPlan
import com.bambusnaptap.domain.PlannedTag
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.CuidBlock0SelfTestResult
import com.bambusnaptap.nfc.TagTargetType
import com.bambusnaptap.nfc.WritePhase
import com.bambusnaptap.nfc.WriteProgress
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.DualTagPlacementGraphic
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonyHairlineDivider
import com.bambusnaptap.ui.components.HarmonyOutlineButton
import com.bambusnaptap.ui.components.HarmonyPrimaryButton
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.HarmonySheetHeader
import com.bambusnaptap.ui.components.HarmonyWarningButton
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Tap-to-Write Modal Sheet (`32dp` top corners, flat `16dp` cards, `44dp` capsules):
 * - Bug #4 Fix: Blocks accidental dismissal during `WRITING`; requires explicit `32dp` confirmation
 *   `AlertDialog` before abandoning `PENDING_RE_TAP_FINISH` or `TEAR_RECOVERY`
 * - Bug #6 Fix: 100% theme-aware Light/Dark `HarmonyTheme.colors.*`, explicit white text on danger/alert CTAs
 * - Bug #8 Fix: `FlowRow` badge wrapping & concise non-wrapping paired buttons
 * - Bug #10 Fix: Relies on `ModalBottomSheet` inset handling (no duplicate `.navigationBarsPadding()`)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TapWriteSheet(
    viewModel: TapWriteViewModel,
    onGoToLedger: () -> Unit,
    onSnapNextSpool: () -> Unit,
    onCompletedSpoolClosed: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val variant = state.variant ?: return
    val colors = HarmonyTheme.colors

    var showQuickModePicker by rememberSaveable { mutableStateOf(false) }
    var showAbandonConfirmDialog by rememberSaveable { mutableStateOf(false) }

    val handleDismissAttempt: () -> Unit = {
        when {
            state.isWriteLocked -> Unit
            state.needsAbandonConfirmationToDismiss -> showAbandonConfirmDialog = true
            else -> {
                val wasCompleted = state.stage == TapWriteStage.SPOOL_COMPLETE
                viewModel.dismiss()
                if (wasCompleted) onCompletedSpoolClosed()
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden) {
                when {
                    state.isWriteLocked -> false
                    state.needsAbandonConfirmationToDismiss -> {
                        showAbandonConfirmDialog = true
                        false
                    }
                    else -> true
                }
            } else {
                true
            }
        },
    )

    ModalBottomSheet(
        onDismissRequest = handleDismissAttempt,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = colors.sheet,
        contentColor = colors.textPrimary,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !state.isWriteLocked,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Selected Filament Header (HarmonyOS bindsheet header with 48dp circular close button)
            val subtitle = buildString {
                append(variant.nameEn)
                variant.filamentCode?.let { append(" · #$it") }
                if (state.isSampleWeightFallback) append(" · ${state.weightTierG}g样品")
            }
            HarmonySheetHeader(
                title = "${variant.nameZh.ifBlank { variant.nameEn }} · ${variant.material}",
                subtitle = subtitle,
                onClose = handleDismissAttempt,
                closeEnabled = !state.isWriteLocked,
                leading = {
                    SwatchPreview(
                        colorsRgba = variant.colorsRgba,
                        colorType = variant.colorType.name,
                        finish = variant.finish.name,
                        alpha = variant.alpha,
                        size = 48.dp,
                        cornerRadius = 8.dp,
                    )
                },
            )

            // 2. Mode & Tag-Count Bar (editable before Tag 1 is written)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val modeTone = when {
                    state.effectiveTagType == TagTargetType.FUID -> BadgeTone.SAFE
                    state.effectiveAccessMode == AccessBitMode.CUID_FULL_LOCK_07878F -> BadgeTone.DANGER
                    else -> BadgeTone.WARN
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = state.canSwitchConfigBeforeFirstWrite) {
                            showQuickModePicker = !showQuickModePicker
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(
                        text = accessModeShortLabel(state.effectiveTagType, state.effectiveAccessMode),
                        tone = modeTone,
                    )
                    if (state.canSwitchConfigBeforeFirstWrite) {
                        Text(
                            text = if (showQuickModePicker) "收起" else "切换模式",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.brand,
                        )
                    }
                }

                if (state.isNaturalFactoryPair && state.plannedTags.size == 2) {
                    StatusPill(text = "原厂同卷双UID配对", tone = BadgeTone.INFO)
                }
            }

            if (showQuickModePicker && state.canSwitchConfigBeforeFirstWrite) {
                QuickModeSelectorCard(
                    currentTagType = state.settings.tagType,
                    currentCuidMode = state.settings.cuidAccessMode,
                    onSelect = { tagType, cuidMode ->
                        viewModel.selectTagTypeAndMode(tagType, cuidMode)
                        showQuickModePicker = false
                    },
                )
            }

            if (state.canSwitchConfigBeforeFirstWrite) {
                SegmentedPillToggle(
                    options = listOf(2 to "一卷双标 (2片 · 推荐)", 1 to "单标 (1片)"),
                    selected = state.requestedTagCount,
                    onSelect = viewModel::selectTagCount,
                )
            }

            // 3. 2-Step Distinct-UID Progress Stepper
            if (state.plannedTags.isNotEmpty() && state.stage != TapWriteStage.SPOOL_COMPLETE) {
                TagStepperRow(
                    plannedTags = state.plannedTags,
                    writtenTags = state.writtenTags,
                    currentIndex = state.currentTagIndex,
                    isSecondTagTopUpMode = state.isSecondTagTopUpMode,
                )
            }

            // 4. Contextual Notice Banner
            state.notice?.let { notice ->
                NoticeCard(notice)
            }

            // 5. Stage-specific Main Panel
            when (state.stage) {
                TapWriteStage.PLANNING -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = colors.brand)
                    }
                }

                TapWriteStage.SCARCE_SINGLE_DUMP -> {
                    val scarce = state.scarcePlan
                    if (scarce != null) {
                        ScarceSingleDumpCard(
                            scarce = scarce,
                            onUseSingleTag = viewModel::proceedSingleTagFromScarce,
                            onUseSameSpoolMirror = viewModel::proceedSameSpoolMirrorFromScarce,
                            onGoToLedger = {
                                viewModel.dismiss()
                                onGoToLedger()
                            },
                        )
                    }
                }

                TapWriteStage.EXHAUSTED -> {
                    val exhausted = state.exhaustedPlan
                    ExhaustedPoolCard(
                        isSecondTagTopUpMode = state.isSecondTagTopUpMode,
                        isUpstreamOnlyOne = exhausted?.isUpstreamOnlyOne == true,
                        hasActiveSpools = !state.isSecondTagTopUpMode && exhausted?.oldestActiveSpool != null,
                        onGoToLedger = {
                            viewModel.dismiss()
                            onGoToLedger()
                        },
                        onForceReuse = viewModel::proceedForceReuseFromExhausted,
                    )
                }

                TapWriteStage.READY_TO_TAP -> {
                    if (state.needsFullLockGuard) {
                        FullLockConfirmationGuard(
                            onConfirm = viewModel::confirmFullLockGuard,
                        )
                    } else {
                        WaitingForTapPanel(
                            stepLabel = if (state.plannedTags.size == 2) {
                                "第 ${state.currentTagIndex + 1}/2 片标签"
                            } else if (state.isSecondTagTopUpMode) {
                                "背面补标 (2/2)"
                            } else {
                                "单标 (1/1)"
                            },
                            targetUidHex = state.currentPlannedTag?.dump?.uidHex.orEmpty(),
                            isCuid = state.effectiveTagType == TagTargetType.CUID,
                            armedOverwriteUid = state.armedOverwriteUid,
                            armedSecondsLeft = state.armedOverwriteSecondsLeft,
                        )

                        if (state.writtenTags.size == 1 && state.plannedTags.size == 2) {
                            TextButton(
                                onClick = viewModel::finishEarlyAfterTag1,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            ) {
                                Text(
                                    text = "只贴 1 片，提前完成并释放第 2 片 UID",
                                    color = colors.brand,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                TapWriteStage.WRITING -> {
                    WritingProgressPanel(progress = state.progress)
                }

                TapWriteStage.PENDING_RE_TAP_FINISH -> {
                    RecoveryPanel(
                        isBlueReTap = true,
                        title = "UID 已写入 · 请重新轻贴完成锁定",
                        body = state.tearBannerMessage ?: "请把同一片标签重新贴近 NFC 感应区，应用将自动跳过 Block 0 并完成 16 扇区锁定。",
                        onAbandon = viewModel::abandonTearRecoveryForNewTag,
                    )
                }

                TapWriteStage.TEAR_RECOVERY -> {
                    RecoveryPanel(
                        isBlueReTap = false,
                        title = "写入中断 · 请勿丢弃标签！",
                        body = state.tearBannerMessage ?: "请把同一片标签重新贴回手机，将自动续写剩余扇区。",
                        onAbandon = viewModel::abandonTearRecoveryForNewTag,
                    )
                }

                TapWriteStage.OVERWRITE_PROMPT -> {
                    val prompt = state.overwritePrompt
                    if (prompt != null) {
                        UsedTagOverwriteCard(
                            prompt = prompt,
                            onArmOverwrite = viewModel::armOverwriteForCurrentPrompt,
                            onCancel = viewModel::cancelOverwritePrompt,
                        )
                    }
                }

                TapWriteStage.SPOOL_COMPLETE -> {
                    SpoolCompletePanel(
                        writtenTags = state.writtenTags,
                        remainingDualSpools = state.capacity?.maxNewDualTagSpools ?: 0,
                        remainingSingleSpools = state.capacity?.maxNewSingleTagSpools ?: 0,
                        onWriteAnotherSameColor = viewModel::writeAnotherSameColorSpool,
                        onSnapNext = {
                            viewModel.dismiss()
                            onSnapNextSpool()
                        },
                        onDone = handleDismissAttempt,
                    )
                }

                TapWriteStage.CLOSED -> Unit
            }
        }
    }

    // Bug #4 Fix: Explicit 32dp HarmonyOS confirmation AlertDialog before abandoning tear/re-tap recovery
    if (showAbandonConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showAbandonConfirmDialog = false },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.card,
            title = {
                Text(
                    text = "标签尚未完成锁定，确认离开？",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                )
            },
            text = {
                Text(
                    text = "当前标签已写入部分扇区（或 UID 已写入）。直接关闭会导致本次续写进度丢失，建议重新轻贴同一片标签完成锁定。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAbandonConfirmDialog = false
                        viewModel.dismiss()
                    },
                ) {
                    Text("确认放弃并关闭", color = colors.warningText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAbandonConfirmDialog = false }) {
                    Text("继续贴回续写", color = colors.brand, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}

@Composable
private fun QuickModeSelectorCard(
    currentTagType: TargetTagType,
    currentCuidMode: CuidAccessMode,
    onSelect: (TargetTagType, CuidAccessMode?) -> Unit,
) {
    val colors = HarmonyTheme.colors
    HarmonyCard(
        containerColor = colors.card,
        contentPadding = PaddingValues(12.dp),
    ) {
        Text(
            text = "快捷切换标签模式",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ModeQuickOption(
                title = "FUID · 87 87 87（默认推荐）",
                subtitle = "硬件写死 UID + 拓竹原厂权限位，AMS 最稳定",
                selected = currentTagType == TargetTagType.FUID,
                onClick = { onSelect(TargetTagType.FUID, null) },
            )
            HarmonyHairlineDivider(horizontalInset = 8.dp)
            ModeQuickOption(
                title = "CUID · 8F 07 87（实验可复写）",
                subtitle = "实验性 · 建议先用单卡实测 AMS，支持擦除复用",
                selected = currentTagType == TargetTagType.CUID && currentCuidMode == CuidAccessMode.REUSABLE_8F0787,
                onClick = { onSelect(TargetTagType.CUID, CuidAccessMode.REUSABLE_8F0787) },
            )
            HarmonyHairlineDivider(horizontalInset = 8.dp)
            ModeQuickOption(
                title = "CUID · 07 87 8F（逻辑全锁 · 不可逆）",
                subtitle = "合规 CUID 芯片上等效一次性锁死，无法擦除",
                selected = currentTagType == TargetTagType.CUID && currentCuidMode == CuidAccessMode.FULL_LOCK_07878F,
                onClick = { onSelect(TargetTagType.CUID, CuidAccessMode.FULL_LOCK_07878F) },
            )
            HarmonyHairlineDivider(horizontalInset = 8.dp)
            ModeQuickOption(
                title = "CUID · 87 87 87（原厂权限位 · 对照测试）",
                subtitle = "Key B 鉴权完整保留，需结合写后自检观察 AMS 是否覆写",
                selected = currentTagType == TargetTagType.CUID && currentCuidMode == CuidAccessMode.ORIGINAL_878787,
                onClick = { onSelect(TargetTagType.CUID, CuidAccessMode.ORIGINAL_878787) },
            )
        }
    }
}

@Composable
private fun ModeQuickOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.brandTint else colors.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) colors.brand else colors.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = colors.brand,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun TagStepperRow(
    plannedTags: List<PlannedTag>,
    writtenTags: List<WrittenTagRecord>,
    currentIndex: Int,
    isSecondTagTopUpMode: Boolean,
) {
    val colors = HarmonyTheme.colors
    val totalDisplay = if (isSecondTagTopUpMode) 2 else plannedTags.size
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        plannedTags.forEachIndexed { idx, tag ->
            val done = writtenTags.any { it.side == tag.side }
            val active = idx == currentIndex && !done
            val borderColor = when {
                done -> colors.confirm
                active -> colors.brand
                else -> colors.divider
            }
            val bgColor = when {
                done -> colors.confirmTint
                active -> colors.brandTint
                else -> colors.card
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .border(if (done || active) 1.dp else 0.5.dp, borderColor, RoundedCornerShape(14.dp))
                    .background(bgColor)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = when {
                        done -> "✓ ${tag.side}/$totalDisplay 已写入"
                        tag.side == 1 -> "${tag.side}/$totalDisplay 正面标签"
                        else -> "${tag.side}/$totalDisplay 背面标签"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (done) colors.confirmText else colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "UID ${tag.dump.uidHex}",
                    style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun WaitingForTapPanel(
    stepLabel: String,
    targetUidHex: String,
    isCuid: Boolean,
    armedOverwriteUid: String?,
    armedSecondsLeft: Int,
) {
    val colors = HarmonyTheme.colors
    HarmonyCard(
        containerColor = colors.card,
        contentPadding = PaddingValues(vertical = 24.dp, horizontal = 16.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(if (armedOverwriteUid != null) colors.alertTint else colors.brandTint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SnapTapIcons.NfcWave,
                    contentDescription = null,
                    tint = if (armedOverwriteUid != null) colors.alert else colors.brand,
                    modifier = Modifier.size(34.dp),
                )
            }
            Text(
                text = if (armedOverwriteUid != null) {
                    "请重贴 CUID ($armedOverwriteUid) 擦除覆盖 · ${armedSecondsLeft}s"
                } else {
                    "请将 $stepLabel 贴近手机 NFC 感应区"
                },
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = colors.textPrimary,
            )
            Text(
                text = "目标 UID: $targetUidHex · 贴稳保持约 0.8–1.5 秒",
                style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                color = colors.textSecondary,
            )
            if (isCuid) {
                Text(
                    text = "CUID 实验模式：写入后将自动执行无损 Block-0 防改写自检",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.alertText,
                )
            }
        }
    }
}

@Composable
private fun WritingProgressPanel(progress: WriteProgress?) {
    val colors = HarmonyTheme.colors
    val phaseIndex = when (progress?.phase) {
        WritePhase.PRECHECK, WritePhase.WIPING_CUID -> "1/4"
        WritePhase.WRITING_DATA_BLOCKS -> "2/4"
        WritePhase.WRITING_BLOCK_0 -> "3/4"
        WritePhase.LOCKING_TRAILERS, WritePhase.VERIFYING_AND_SELF_TEST, WritePhase.COMPLETED -> "4/4"
        else -> "1/4"
    }
    HarmonyCard(
        containerColor = colors.brandTint,
        border = BorderStroke(1.dp, colors.brand.copy(alpha = 0.45f)),
        contentPadding = PaddingValues(20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "写入中 · 请勿移开标签！",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.brand,
            )
            val fraction = if (progress != null && progress.totalUnits > 0) {
                (progress.completedUnits.toFloat() / progress.totalUnits.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    color = colors.brand,
                    trackColor = colors.controlFill,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            } else {
                LinearProgressIndicator(
                    color = colors.brand,
                    trackColor = colors.controlFill,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            }
            Text(
                text = "阶段 $phaseIndex · ${progress?.message ?: "正在通信…"}",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun RecoveryPanel(
    isBlueReTap: Boolean,
    title: String,
    body: String,
    onAbandon: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    val accent = if (isBlueReTap) colors.infoText else colors.alertText
    val borderAccent = if (isBlueReTap) colors.info else colors.alert
    val bg = if (isBlueReTap) colors.infoTint else colors.alertTint
    HarmonyCard(
        containerColor = bg,
        border = BorderStroke(1.dp, borderAccent.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = accent, fontWeight = FontWeight.Bold)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
            HarmonyOutlineButton(
                text = "放弃当前标签，换新空白卡重试",
                onClick = onAbandon,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun UsedTagOverwriteCard(
    prompt: OverwritePromptInfo,
    onArmOverwrite: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    HarmonyCard(
        containerColor = colors.alertTint,
        border = BorderStroke(1.dp, colors.alert.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = colors.alert)
                Text(
                    text = "检测到已写入的标签",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = buildString {
                    append("UID: ${prompt.probe.uidHex}")
                    prompt.matchedVariantName?.let { append(" · $it") }
                    prompt.probe.primaryAccessMode?.let { append(" · 权限 ${it.hexCode}") }
                },
                style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                color = colors.textPrimary,
            )
            Text(
                text = "确认后将先对扇区 0 执行无损 Block 0 探测；若该卡为拓竹原厂标签或已锁 FUID，将自动回滚原权限位，零损保留原卡。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                HarmonyOutlineButton(
                    text = "换空白卡",
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                )
                HarmonyWarningButton(
                    text = "擦除覆盖 (10秒)",
                    onClick = onArmOverwrite,
                    isAlertTone = true,
                    modifier = Modifier.weight(1.3f),
                )
            }
        }
    }
}

@Composable
private fun FullLockConfirmationGuard(onConfirm: () -> Unit) {
    val colors = HarmonyTheme.colors
    var checked by remember { mutableStateOf(false) }
    HarmonyCard(
        containerColor = colors.warningTint,
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "高危不可逆模式：CUID 逻辑全锁 (07 87 8F)",
                style = MaterialTheme.typography.titleSmall,
                color = colors.warningText,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "在合规 CUID 芯片上写入 07 87 8F 后将永久锁死所有扇区与控制位，无法再次擦除复用。请先确认色卡无误并已用 8F 07 87 实测通过 AMS！",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .clickable { checked = !checked },
            ) {
                Checkbox(checked = checked, onCheckedChange = { checked = it })
                Text(
                    text = "我已确认色卡正确，了解 07 87 8F 不可擦除",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            HarmonyWarningButton(
                text = "解锁监听 · 开始贴卡写入",
                onClick = onConfirm,
                enabled = checked,
                isAlertTone = false,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ScarceSingleDumpCard(
    scarce: AllocationPlan.ScarceSingleDump,
    onUseSingleTag: () -> Unit,
    onUseSameSpoolMirror: () -> Unit,
    onGoToLedger: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    HarmonyCard(
        containerColor = colors.alertTint,
        border = BorderStroke(1.dp, colors.alert.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (scarce.isUpstreamOnlyOne) "该色卡上游库仅收录 1 个原始 UID" else "当前仅余 1 个空闲 UID",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "无法分配 2 个独立 UID。推荐改写「单标 (1片)」；若已用完旧料卷可先去台账回收 UID。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            HarmonyPrimaryButton(
                text = "改写单标 (1片 · ${scarce.onlyDump.uidHex})",
                onClick = onUseSingleTag,
                modifier = Modifier.fillMaxWidth(),
            )
            if (scarce.canMirrorSameSpool) {
                HarmonyOutlineButton(
                    text = "同卷双面镜像同一 UID（严禁第 2 卷续打）",
                    onClick = onUseSameSpoolMirror,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (!scarce.isUpstreamOnlyOne) {
                TextButton(
                    onClick = onGoToLedger,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("去台账回收已用完料卷 UID →", color = colors.brand)
                }
            }
        }
    }
}

@Composable
private fun ExhaustedPoolCard(
    isSecondTagTopUpMode: Boolean,
    isUpstreamOnlyOne: Boolean,
    hasActiveSpools: Boolean,
    onGoToLedger: () -> Unit,
    onForceReuse: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    HarmonyCard(
        containerColor = colors.warningTint,
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (isSecondTagTopUpMode) {
                    "暂无空闲 UID 可补写第 2 片"
                } else {
                    "该色卡可用 UID 已全部分配给在用料卷"
                },
                style = MaterialTheme.typography.titleMedium,
                color = colors.warningText,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = when {
                    isSecondTagTopUpMode ->
                        "当前色卡的其余 UID 均已被在用料卷占用，请先在「台账」回收已用完的同色空卷，再回来补写第 2 片。"
                    isUpstreamOnlyOne ->
                        "上游开源库中此色卡仅收录 1 个原始 UID，已被在用料卷占用，无法为第 2 卷续打分配不冲突的新 UID。"
                    else ->
                        "请先在「台账」中将已用完的同色料卷标记为空卷，即可立即回收 UID 供新卷使用。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            HarmonyPrimaryButton(
                text = "去台账回收空卷 UID",
                onClick = onGoToLedger,
                modifier = Modifier.fillMaxWidth(),
            )
            if (hasActiveSpools) {
                HarmonyOutlineButton(
                    text = "强制复用最旧卷 UID（切勿同时装入 AMS）",
                    onClick = onForceReuse,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpoolCompletePanel(
    writtenTags: List<WrittenTagRecord>,
    remainingDualSpools: Int,
    remainingSingleSpools: Int,
    onWriteAnotherSameColor: () -> Unit,
    onSnapNext: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = colors.confirm,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = "整卷写入完成！已绑定 ${writtenTags.size} 片标签",
                style = MaterialTheme.typography.titleMedium,
                color = colors.confirmText,
                fontWeight = FontWeight.Bold,
            )
        }

        // Per-tag summary + Post-Write Block-0 ACL Self-Test Verdict
        HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
            writtenTags.forEachIndexed { idx, tag ->
                if (idx > 0) HarmonyHairlineDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "标签 ${tag.side} · UID ${tag.uidHex}",
                            style = MaterialTheme.typography.labelLarge.tabular(monospace = true),
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        StatusPill(
                            text = "${tag.tagType.name} · ${tag.accessMode.hexCode} ✓",
                            tone = BadgeTone.SAFE,
                        )
                    }
                    when (tag.selfTest) {
                        CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> {
                            StatusPill(text = "✅ CUID Block-0 防改写自检通过（AMS 安全）", tone = BadgeTone.SAFE)
                        }
                        CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> {
                            StatusPill(
                                text = "⚠️ 漏写 CUID 批次：未锁 Block 0，装入 AMS 有砖卡风险",
                                tone = BadgeTone.DANGER,
                            )
                        }
                        CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR -> {
                            StatusPill(text = "⚠️ Block-0 自检通信波动，建议用读卡器复查", tone = BadgeTone.WARN)
                        }
                        CuidBlock0SelfTestResult.NOT_APPLICABLE -> Unit
                    }
                }
            }
        }

        if (writtenTags.size >= 2) {
            DualTagPlacementGraphic(modifier = Modifier.fillMaxWidth())
        }

        // Hero Multi-Spool AMS Auto-Refill CTA
        val stockHint = when {
            remainingDualSpools > 0 -> "余 $remainingDualSpools 卷双标"
            remainingSingleSpools > 0 -> "余 $remainingSingleSpools 卷单标"
            else -> "需先回收空卷"
        }
        HarmonyPrimaryButton(
            text = "再写一卷同色（续打 · $stockHint）",
            onClick = onWriteAnotherSameColor,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HarmonySecondaryButton(
                text = "拍下一卷",
                onClick = onSnapNext,
                tinted = true,
                modifier = Modifier.weight(1f),
            )
            HarmonyOutlineButton(
                text = "完成",
                onClick = onDone,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NoticeCard(notice: TapNotice) {
    val colors = HarmonyTheme.colors
    val (accent, borderAccent, bg) = when (notice.tone) {
        TapNoticeTone.SAFE -> Triple(colors.confirmText, colors.confirm, colors.confirmTint)
        TapNoticeTone.INFO -> Triple(colors.infoText, colors.info, colors.infoTint)
        TapNoticeTone.WARN -> Triple(colors.alertText, colors.alert, colors.alertTint)
        TapNoticeTone.DANGER -> Triple(colors.warningText, colors.warning, colors.warningTint)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(0.5.dp, borderAccent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = notice.title,
            style = MaterialTheme.typography.titleSmall,
            color = accent,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = notice.body,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
        )
    }
}
