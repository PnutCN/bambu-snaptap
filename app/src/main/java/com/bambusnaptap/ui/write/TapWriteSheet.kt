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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.R
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.domain.AllocationPlan
import com.bambusnaptap.domain.PlannedTag
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.CuidBlock0SelfTestResult
import com.bambusnaptap.nfc.TagTargetType
import com.bambusnaptap.nfc.WritePhase
import com.bambusnaptap.nfc.WriteProgress
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.EcosystemChip
import com.bambusnaptap.ui.components.EcosystemPicker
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
import com.bambusnaptap.ui.i18n.NfcStrings
import com.bambusnaptap.ui.i18n.asString
import com.bambusnaptap.ui.i18n.bilingualTitle
import com.bambusnaptap.ui.i18n.isChineseLocale
import com.bambusnaptap.ui.theme.HarmonyColors
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Tap-to-Write Modal Sheet (`32dp` top corners, flat `16dp` cards, 100% localized EN/ZH).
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
    val isZh = isChineseLocale()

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
            // 1. Selected Filament Header
            val sampleSuffix = if (state.isSampleWeightFallback) {
                stringResource(R.string.write_sample_suffix, state.weightTierG)
            } else {
                ""
            }
            val subtitle = buildString {
                if (isZh) {
                    append(variant.nameEn)
                    variant.filamentCode?.let { append(" · #$it") }
                } else {
                    variant.filamentCode?.let { append("#$it") }
                    if (variant.minHotendC > 0 && variant.maxHotendC > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${variant.minHotendC}–${variant.maxHotendC}°C")
                    }
                }
                append(sampleSuffix)
            }
            HarmonySheetHeader(
                title = variant.bilingualTitle(isZh = isZh, colorFirst = true),
                subtitle = subtitle.ifBlank { null },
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

            val chooseProtocol: (() -> Unit)? = if (state.canSwitchConfigBeforeFirstWrite) {
                {
                    showQuickModePicker = false
                    viewModel.showEcosystemPicker(true)
                }
            } else null
            if (state.settings.selectedEcosystem != PrinterEcosystem.AMS_COMPATIBLE) {
                EcosystemChip(state.settings.selectedEcosystem, chooseProtocol)
                ProtocolWriteCard(state, viewModel::editProtocolWrite, viewModel::decideProtocolOverwrite, handleDismissAttempt)
                return@Column
            }

            // 2. Mode & Tag-Count Bar (editable before Tag 1 is written)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EcosystemChip(state.settings.selectedEcosystem, chooseProtocol)
                val modeTone = when {
                    state.hasAnyLeakyCuid -> BadgeTone.DANGER
                    state.effectiveTagType == TagTargetType.FUID -> BadgeTone.SAFE
                    state.effectiveAccessMode == AccessBitMode.CUID_FULL_LOCK_07878F -> BadgeTone.DANGER
                    else -> BadgeTone.WARN
                }
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(enabled = state.canSwitchConfigBeforeFirstWrite) {
                            showQuickModePicker = !showQuickModePicker
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(
                        text = stringResource(
                            NfcStrings.accessModeShortLabelRes(state.effectiveTagType, state.effectiveAccessMode),
                        ),
                        tone = modeTone,
                        modifier = if (!colors.isDark && modeTone == BadgeTone.DANGER) {
                            Modifier.background(colors.card, RoundedCornerShape(6.dp))
                        } else {
                            Modifier
                        },
                    )
                    if (state.canSwitchConfigBeforeFirstWrite) {
                        Text(
                            text = stringResource(
                                if (showQuickModePicker) R.string.write_quick_mode_collapse
                                else R.string.write_quick_mode_switch,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = colors.brand,
                        )
                    }
                }

                if (state.isNaturalFactoryPair && state.plannedTags.size == 2) {
                    StatusPill(
                        text = stringResource(R.string.write_badge_factory_pair),
                        tone = BadgeTone.INFO,
                    )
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
                    options = listOf(
                        2 to stringResource(R.string.write_tag_count_dual),
                        1 to stringResource(R.string.write_tag_count_single),
                    ),
                    selected = state.requestedTagCount,
                    onSelect = viewModel::selectTagCount,
                )
            }

            // 3. 2-Step Distinct-UID Progress Stepper
            if (state.plannedTags.isNotEmpty() && state.stage !in setOf(
                    TapWriteStage.SPOOL_COMPLETE,
                    TapWriteStage.LEAKY_CUID_WIPE_READY,
                    TapWriteStage.LEAKY_CUID_WIPED,
                )
            ) {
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
                        val stepLabel = when {
                            state.plannedTags.size == 2 ->
                                stringResource(R.string.write_step_label_dual, state.currentTagIndex + 1)
                            state.isSecondTagTopUpMode ->
                                stringResource(R.string.write_step_label_topup)
                            else ->
                                stringResource(R.string.write_step_label_single)
                        }
                        WaitingForTapPanel(
                            stepLabel = stepLabel,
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
                                    text = stringResource(R.string.write_finish_early_after_tag1),
                                    color = colors.brand,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                TapWriteStage.WRITING -> {
                    WritingProgressPanel(
                        progress = state.progress,
                        isErasingLeakyTag = state.leakyWipeTargetUidHex != null &&
                            state.progress?.phase == WritePhase.WIPING_CUID,
                    )
                }

                TapWriteStage.PENDING_RE_TAP_FINISH -> {
                    RecoveryPanel(
                        isBlueReTap = true,
                        title = stringResource(R.string.write_retap_title),
                        body = state.tearBannerMessage?.asString() ?: stringResource(R.string.write_retap_default_body),
                        onAbandon = viewModel::abandonTearRecoveryForNewTag,
                    )
                }

                TapWriteStage.TEAR_RECOVERY -> {
                    RecoveryPanel(
                        isBlueReTap = false,
                        title = stringResource(R.string.write_tear_title),
                        body = state.tearBannerMessage?.asString() ?: stringResource(R.string.write_tear_default_body),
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

                TapWriteStage.LEAKY_CUID_STOPPED -> {
                    LeakyCuidStoppedCard(
                        uidHex = state.lastLeakyTagUidHex ?: state.writtenTags.lastOrNull()?.uidHex.orEmpty(),
                        accessMode = state.lastLeakyTagAccessMode ?: state.effectiveAccessMode,
                        canWipe = state.canWipeLastLeakyTag,
                        onWipeTagAndStop = viewModel::startWipeLeakyTagAndStop,
                        onStopAndSkipTag2 = viewModel::stopAfterLeakyTag1,
                        onContinueToTag2 = viewModel::overrideLeakyCuidAndContinueToTag2,
                    )
                }

                TapWriteStage.LEAKY_CUID_WIPE_READY -> {
                    LeakyCuidWipeReadyPanel(
                        targetUidHex = state.leakyWipeTargetUidHex ?: state.lastLeakyTagUidHex.orEmpty(),
                        onSkipWipeAndStop = viewModel::skipLeakyWipeAndStop,
                    )
                }

                TapWriteStage.LEAKY_CUID_WIPED -> {
                    LeakyCuidWipedPanel(
                        oldUidHex = state.lastLeakyTagUidHex ?: state.leakyWipeTargetUidHex.orEmpty(),
                        newUidHex = state.leakyWipeCompletedNewUidHex.orEmpty(),
                        uidReclaimed = state.leakyWipeUidReclaimed,
                        onDone = handleDismissAttempt,
                    )
                }

                TapWriteStage.SPOOL_COMPLETE -> {
                    SpoolCompletePanel(
                        writtenTags = state.writtenTags,
                        hasAnyLeakyCuid = state.hasAnyLeakyCuid,
                        canWipeSingleLeakyTag = state.hasAnyLeakyCuid &&
                            state.writtenTags.size == 1 &&
                            state.canWipeLastLeakyTag,
                        remainingDualSpools = state.capacity?.maxNewDualTagSpools ?: 0,
                        remainingSingleSpools = state.capacity?.maxNewSingleTagSpools ?: 0,
                        onWriteAnotherSameColor = viewModel::writeAnotherSameColorSpool,
                        onSnapNext = {
                            viewModel.dismiss()
                            onSnapNextSpool()
                        },
                        onStartWipeLeakyTag = viewModel::startWipeLeakyTagAndStop,
                        onDone = handleDismissAttempt,
                    )
                }

                TapWriteStage.CLOSED -> Unit
            }
        }
    }

    if (state.choosingEcosystem) {
        EcosystemPicker(
            selected = state.settings.selectedEcosystem,
            onSelect = viewModel::selectEcosystem,
            onDismiss = { viewModel.showEcosystemPicker(false) },
        )
    }

    // Bug #4 Fix: Explicit 32dp HarmonyOS confirmation AlertDialog before abandoning tear/re-tap recovery
    if (showAbandonConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showAbandonConfirmDialog = false },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.card,
            title = {
                HarmonySheetHeader(
                    title = stringResource(R.string.write_abandon_dialog_title),
                    onClose = { showAbandonConfirmDialog = false },
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.write_abandon_dialog_body),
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
                    Text(
                        text = stringResource(R.string.write_abandon_dialog_confirm),
                        color = colors.warningText,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showAbandonConfirmDialog = false }) {
                    Text(
                        text = stringResource(R.string.write_abandon_dialog_keep),
                        color = colors.brand,
                        fontWeight = FontWeight.SemiBold,
                    )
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
            text = stringResource(R.string.write_quick_mode_title),
            style = MaterialTheme.typography.titleSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ModeQuickOption(
                title = stringResource(R.string.write_mode_fuid_title),
                subtitle = stringResource(R.string.write_mode_fuid_sub),
                selected = currentTagType == TargetTagType.FUID,
                onClick = { onSelect(TargetTagType.FUID, null) },
            )
            HarmonyHairlineDivider(horizontalInset = 8.dp)
            ModeQuickOption(
                title = stringResource(R.string.write_mode_cuid_8f_title),
                subtitle = stringResource(R.string.write_mode_cuid_8f_sub),
                selected = currentTagType == TargetTagType.CUID && currentCuidMode == CuidAccessMode.REUSABLE_8F0787,
                onClick = { onSelect(TargetTagType.CUID, CuidAccessMode.REUSABLE_8F0787) },
            )
            HarmonyHairlineDivider(horizontalInset = 8.dp)
            ModeQuickOption(
                title = stringResource(R.string.write_mode_cuid_07_title),
                subtitle = stringResource(R.string.write_mode_cuid_07_sub),
                selected = currentTagType == TargetTagType.CUID && currentCuidMode == CuidAccessMode.FULL_LOCK_07878F,
                onClick = { onSelect(TargetTagType.CUID, CuidAccessMode.FULL_LOCK_07878F) },
            )
            HarmonyHairlineDivider(horizontalInset = 8.dp)
            ModeQuickOption(
                title = stringResource(R.string.write_mode_cuid_87_title),
                subtitle = stringResource(R.string.write_mode_cuid_87_sub),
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
            val written = writtenTags.firstOrNull { it.side == tag.side }
            val done = written != null
            val isLeaky = written?.isLeakyCuid == true
            val active = idx == currentIndex && !done
            val borderColor = when {
                isLeaky -> colors.warning
                done -> colors.confirm
                active -> colors.brand
                else -> colors.divider
            }
            val bgColor = when {
                isLeaky -> colors.warningTint
                done -> colors.confirmTint
                active -> colors.brandTint
                else -> colors.card
            }
            val lightOpaqueBackplate = if (isLeaky && !colors.isDark) {
                Modifier.background(colors.card, RoundedCornerShape(14.dp))
            } else {
                Modifier
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(lightOpaqueBackplate)
                    .clip(RoundedCornerShape(14.dp))
                    .border(if (done || active) 1.dp else 0.5.dp, borderColor, RoundedCornerShape(14.dp))
                    .background(bgColor)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = when {
                        isLeaky -> stringResource(R.string.write_step_leaky, tag.side, totalDisplay)
                        done -> stringResource(R.string.write_step_done, tag.side, totalDisplay)
                        tag.side == 1 -> stringResource(R.string.write_step_front, tag.side, totalDisplay)
                        else -> stringResource(R.string.write_step_back, tag.side, totalDisplay)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        isLeaky -> colors.warningText
                        done -> colors.confirmText
                        else -> colors.textPrimary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.write_uid_prefix, tag.dump.uidHex),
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
                    stringResource(R.string.write_wait_arm_overwrite, armedOverwriteUid, armedSecondsLeft)
                } else {
                    stringResource(R.string.write_wait_tap_tag, stepLabel)
                },
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = colors.textPrimary,
            )
            Text(
                text = stringResource(R.string.write_wait_target_uid, targetUidHex),
                style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                color = colors.textSecondary,
            )
            if (isCuid) {
                Text(
                    text = stringResource(R.string.write_wait_cuid_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.alertText,
                )
            }
        }
    }
}

@Composable
private fun WritingProgressPanel(
    progress: WriteProgress?,
    isErasingLeakyTag: Boolean = false,
) {
    val colors = HarmonyTheme.colors
    val phaseIndex = when (progress?.phase) {
        WritePhase.PRECHECK, WritePhase.WIPING_CUID -> "1/4"
        WritePhase.WRITING_DATA_BLOCKS -> "2/4"
        WritePhase.WRITING_BLOCK_0 -> "3/4"
        WritePhase.LOCKING_TRAILERS, WritePhase.VERIFYING_AND_SELF_TEST, WritePhase.COMPLETED -> "4/4"
        else -> "1/4"
    }
    val accent = if (isErasingLeakyTag) colors.warning else colors.brand
    val titleColor = if (isErasingLeakyTag) colors.warningText else colors.brand
    val container = if (isErasingLeakyTag) colors.warningTint else colors.brandTint
    HarmonyCard(
        modifier = if (isErasingLeakyTag && !colors.isDark) {
            Modifier.background(colors.card, RoundedCornerShape(16.dp))
        } else {
            Modifier
        },
        containerColor = container,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(20.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    if (isErasingLeakyTag) R.string.write_erasing_leaky_title
                    else R.string.write_writing_title,
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = titleColor,
            )
            val fraction = if (progress != null && progress.totalUnits > 0) {
                (progress.completedUnits.toFloat() / progress.totalUnits.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    color = accent,
                    trackColor = colors.controlFill,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            } else {
                LinearProgressIndicator(
                    color = accent,
                    trackColor = colors.controlFill,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
            }
            Text(
                text = stringResource(
                    R.string.write_writing_phase_fmt,
                    phaseIndex,
                    NfcStrings.writeProgressMessage(progress).asString(),
                ),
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
                text = stringResource(R.string.write_abandon_new_tag),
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
    val matchedLabel = prompt.matchedVariantName?.asString()
    val aclSuffix = prompt.probe.primaryAccessMode?.let {
        stringResource(R.string.write_overwrite_perm_suffix, it.hexCode)
    }.orEmpty()
    HarmonyCard(
        containerColor = colors.alertTint,
        border = BorderStroke(1.dp, colors.alert.copy(alpha = 0.55f)),
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = colors.alert)
                Text(
                    text = stringResource(R.string.write_overwrite_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = buildString {
                    append("UID: ${prompt.probe.uidHex}")
                    if (!matchedLabel.isNullOrBlank()) append(" · $matchedLabel")
                    append(aclSuffix)
                },
                style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                color = colors.textPrimary,
            )
            Text(
                text = stringResource(R.string.write_overwrite_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                HarmonyOutlineButton(
                    text = stringResource(R.string.write_overwrite_use_blank),
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                )
                HarmonyWarningButton(
                    text = stringResource(R.string.write_overwrite_confirm_arm),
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
                text = stringResource(R.string.write_fulllock_title),
                style = MaterialTheme.typography.titleSmall,
                color = colors.warningText,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.write_fulllock_body),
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
                    text = stringResource(R.string.write_fulllock_checkbox),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            HarmonyWarningButton(
                text = stringResource(R.string.write_fulllock_unlock),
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
                text = stringResource(
                    if (scarce.isUpstreamOnlyOne) R.string.write_scarce_upstream_one
                    else R.string.write_scarce_one_free,
                ),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.write_scarce_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            HarmonyPrimaryButton(
                text = stringResource(R.string.write_scarce_single_cta, scarce.onlyDump.uidHex),
                onClick = onUseSingleTag,
                modifier = Modifier.fillMaxWidth(),
            )
            if (scarce.canMirrorSameSpool) {
                HarmonyOutlineButton(
                    text = stringResource(R.string.write_scarce_mirror_cta),
                    onClick = onUseSameSpoolMirror,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (!scarce.isUpstreamOnlyOne) {
                TextButton(
                    onClick = onGoToLedger,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(stringResource(R.string.write_go_ledger_reclaim_link), color = colors.brand)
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
                text = stringResource(
                    if (isSecondTagTopUpMode) R.string.write_exhausted_topup_title
                    else R.string.write_exhausted_pool_title,
                ),
                style = MaterialTheme.typography.titleMedium,
                color = colors.warningText,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(
                    when {
                        isSecondTagTopUpMode -> R.string.write_exhausted_topup_body
                        isUpstreamOnlyOne -> R.string.write_exhausted_upstream_one_body
                        else -> R.string.write_exhausted_pool_body
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            HarmonyPrimaryButton(
                text = stringResource(R.string.write_go_ledger_reclaim_btn),
                onClick = onGoToLedger,
                modifier = Modifier.fillMaxWidth(),
            )
            if (hasActiveSpools) {
                HarmonyOutlineButton(
                    text = stringResource(R.string.write_force_reuse_btn),
                    onClick = onForceReuse,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * WCAG-AA (`>= 4.8:1`) crimson container fill for solid danger buttons with `contentColor = Color.White`:
 * - Light: warningText with White
 * - Dark: `#D13222` -> 5.01:1 with White (and >= 3.49:1 against dark sheet/card surfaces)
 */
private fun dangerFilledButtonColor(colors: HarmonyColors): Color =
    if (colors.isDark) Color(0xFFD13222) else colors.warningText

@Composable
private fun LeakyCuidStoppedCard(
    uidHex: String,
    accessMode: AccessBitMode,
    canWipe: Boolean,
    onWipeTagAndStop: () -> Unit,
    onStopAndSkipTag2: () -> Unit,
    onContinueToTag2: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HarmonyCard(
            modifier = if (colors.isDark) Modifier else Modifier.background(colors.card, RoundedCornerShape(16.dp)),
            containerColor = colors.warningTint,
            border = BorderStroke(1.5.dp, colors.warning),
            contentPadding = PaddingValues(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = colors.warningText,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = stringResource(R.string.write_leaky_stop_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.warningText,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Opaque card-backed pill avoids double-tinting so text keeps >= 5.69:1 contrast
                Text(
                    text = stringResource(R.string.write_leaky_stop_tag_badge, uidHex, accessMode.hexCode),
                    style = MaterialTheme.typography.labelMedium.tabular(monospace = true),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.warningText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.card)
                        .border(0.75.dp, colors.warning.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )

                Text(
                    text = stringResource(R.string.write_leaky_stop_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                )

                if (!canWipe) {
                    Text(
                        text = stringResource(R.string.write_leaky_stop_locked_note),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.warningText,
                    )
                }
            }
        }

        if (canWipe) {
            HarmonyPrimaryButton(
                text = stringResource(R.string.write_leaky_stop_wipe_cta),
                onClick = onWipeTagAndStop,
                containerColor = dangerFilledButtonColor(colors),
                contentColor = Color.White,
                modifier = Modifier.fillMaxWidth(),
            )
            HarmonyOutlineButton(
                text = stringResource(R.string.write_leaky_stop_skip2_cta),
                onClick = onStopAndSkipTag2,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            HarmonyPrimaryButton(
                text = stringResource(R.string.write_leaky_stop_skip2_cta),
                onClick = onStopAndSkipTag2,
                containerColor = dangerFilledButtonColor(colors),
                contentColor = Color.White,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        TextButton(
            onClick = onContinueToTag2,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(
                text = stringResource(R.string.write_leaky_stop_override_cta),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun LeakyCuidWipeReadyPanel(
    targetUidHex: String,
    onSkipWipeAndStop: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HarmonyCard(
            modifier = if (colors.isDark) Modifier else Modifier.background(colors.card, RoundedCornerShape(16.dp)),
            containerColor = colors.warningTint,
            border = BorderStroke(1.5.dp, colors.warning),
            contentPadding = PaddingValues(vertical = 22.dp, horizontal = 16.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(colors.card)
                        .border(1.dp, colors.warning.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SnapTapIcons.NfcWave,
                        contentDescription = null,
                        tint = colors.warningText,
                        modifier = Modifier.size(32.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.write_leaky_wipe_ready_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.warningText,
                )
                Text(
                    text = stringResource(R.string.write_leaky_wipe_ready_uid, targetUidHex),
                    style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                    color = colors.textPrimary,
                )
                Text(
                    text = stringResource(R.string.write_leaky_wipe_ready_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        HarmonyOutlineButton(
            text = stringResource(R.string.write_leaky_wipe_skip_cta),
            onClick = onSkipWipeAndStop,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LeakyCuidWipedPanel(
    oldUidHex: String,
    newUidHex: String,
    uidReclaimed: Boolean,
    onDone: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HarmonyCard(
            modifier = if (colors.isDark) Modifier else Modifier.background(colors.card, RoundedCornerShape(16.dp)),
            containerColor = colors.confirmTint,
            border = BorderStroke(1.dp, colors.confirm.copy(alpha = 0.6f)),
            contentPadding = PaddingValues(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = colors.confirm,
                        modifier = Modifier.size(26.dp),
                    )
                    Text(
                        text = stringResource(R.string.write_leaky_wiped_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.confirmText,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = stringResource(
                        if (uidReclaimed) R.string.write_leaky_wiped_body_reclaimed
                        else R.string.write_leaky_wiped_body_only,
                        oldUidHex,
                        newUidHex,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                )
            }
        }

        HarmonyPrimaryButton(
            text = stringResource(R.string.common_done),
            onClick = onDone,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpoolCompletePanel(
    writtenTags: List<WrittenTagRecord>,
    hasAnyLeakyCuid: Boolean,
    canWipeSingleLeakyTag: Boolean,
    remainingDualSpools: Int,
    remainingSingleSpools: Int,
    onWriteAnotherSameColor: () -> Unit,
    onSnapNext: () -> Unit,
    onStartWipeLeakyTag: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (hasAnyLeakyCuid) {
            // Unmistakable RED Danger Completion Card — NEVER show green CheckCircle or "写入完成"!
            HarmonyCard(
                modifier = if (colors.isDark) Modifier else Modifier.background(colors.card, RoundedCornerShape(16.dp)),
                containerColor = colors.warningTint,
                border = BorderStroke(1.5.dp, colors.warning),
                contentPadding = PaddingValues(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = colors.warningText,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(R.string.write_complete_leaky_danger_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.warningText,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = stringResource(R.string.write_complete_leaky_danger_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                    )
                }
            }
        } else {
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
                    text = stringResource(R.string.write_complete_title, writtenTags.size),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.confirmText,
                    fontWeight = FontWeight.Bold,
                )
            }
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
                            text = stringResource(R.string.write_complete_tag_row, tag.side, tag.uidHex),
                            style = MaterialTheme.typography.labelLarge.tabular(monospace = true),
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        StatusPill(
                            text = stringResource(
                                if (tag.isLeakyCuid) R.string.write_complete_tag_mode_leaky
                                else R.string.write_complete_tag_mode_safe,
                                tag.tagType.name,
                                tag.accessMode.hexCode,
                            ),
                            tone = if (tag.isLeakyCuid) BadgeTone.DANGER else BadgeTone.SAFE,
                        )
                    }
                    when (tag.selfTest) {
                        CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> {
                            StatusPill(text = stringResource(R.string.write_selftest_passed), tone = BadgeTone.SAFE)
                        }
                        CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> {
                            StatusPill(text = stringResource(R.string.write_selftest_leaky), tone = BadgeTone.DANGER)
                        }
                        CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR -> {
                            StatusPill(text = stringResource(R.string.write_selftest_inconclusive), tone = BadgeTone.WARN)
                        }
                        CuidBlock0SelfTestResult.NOT_APPLICABLE -> Unit
                    }
                }
            }
        }

        if (hasAnyLeakyCuid) {
            // Primary safe acknowledgment CTA (no hero "Write Another Spool" encouragement!)
            HarmonyPrimaryButton(
                text = stringResource(R.string.write_complete_leaky_close_cta),
                onClick = onDone,
                containerColor = dangerFilledButtonColor(colors),
                contentColor = Color.White,
                modifier = Modifier.fillMaxWidth(),
            )

            if (canWipeSingleLeakyTag) {
                HarmonyOutlineButton(
                    text = stringResource(R.string.write_complete_leaky_wipe_cta),
                    onClick = onStartWipeLeakyTag,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val allPermanentlyLocked = writtenTags.isNotEmpty() &&
                writtenTags.all { it.accessMode == AccessBitMode.CUID_FULL_LOCK_07878F }
            Text(
                text = stringResource(
                    if (allPermanentlyLocked) R.string.write_complete_leaky_locked_hint
                    else R.string.write_complete_leaky_inspect_hint,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        } else {
            if (writtenTags.size >= 2) {
                DualTagPlacementGraphic(modifier = Modifier.fillMaxWidth())
            }

            // Hero Multi-Spool AMS Auto-Refill CTA
            val stockHint = when {
                remainingDualSpools > 0 -> stringResource(R.string.write_stock_dual_left, remainingDualSpools)
                remainingSingleSpools > 0 -> stringResource(R.string.write_stock_single_left, remainingSingleSpools)
                else -> stringResource(R.string.write_stock_need_reclaim)
            }
            HarmonyPrimaryButton(
                text = stringResource(R.string.write_another_same_color, stockHint),
                onClick = onWriteAnotherSameColor,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HarmonySecondaryButton(
                    text = stringResource(R.string.write_snap_next),
                    onClick = onSnapNext,
                    tinted = true,
                    modifier = Modifier.weight(1f),
                )
                HarmonyOutlineButton(
                    text = stringResource(R.string.common_done),
                    onClick = onDone,
                    modifier = Modifier.weight(1f),
                )
            }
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
    val baseMod = if (notice.tone == TapNoticeTone.DANGER && !colors.isDark) {
        Modifier.background(colors.card, RoundedCornerShape(14.dp))
    } else {
        Modifier
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(baseMod)
            .clip(RoundedCornerShape(14.dp))
            .border(0.5.dp, borderAccent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = notice.title.asString(),
            style = MaterialTheme.typography.titleSmall,
            color = accent,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = notice.body.asString(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
        )
    }
}
