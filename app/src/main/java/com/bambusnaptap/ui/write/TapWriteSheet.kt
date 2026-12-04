package com.bambusnaptap.ui.write

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.accessModeShortLabel
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.CuidBlock0SelfTestResult
import com.bambusnaptap.nfc.TagTargetType
import com.bambusnaptap.nfc.WritePhase
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.DualTagPlacementGraphic
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.theme.DangerRed
import com.bambusnaptap.ui.theme.InfoBlue
import com.bambusnaptap.ui.theme.SafeGreen
import com.bambusnaptap.ui.theme.WarnAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TapWriteSheet(
    viewModel: TapWriteViewModel,
    onGoToLedger: () -> Unit,
    onSnapNextSpool: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val variant = state.variant ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showQuickModePicker by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = { viewModel.dismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Selected Filament Header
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
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${variant.material} · ${variant.nameZh.ifBlank { variant.nameEn }}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = buildString {
                            append(variant.nameEn)
                            variant.filamentCode?.let { append(" · #$it") }
                            if (state.isSampleWeightFallback) append(" · ${state.weightTierG}g样品")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { viewModel.dismiss() }) {
                    Icon(Icons.Default.Close, contentDescription = "关闭")
                }
            }

            // 2. Mode & Tag-Count Bar (editable before Tag 1 is written)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val modeTone = when {
                    state.effectiveTagType == TagTargetType.FUID -> BadgeTone.SAFE
                    state.effectiveAccessMode == AccessBitMode.CUID_FULL_LOCK_07878F -> BadgeTone.DANGER
                    else -> BadgeTone.WARN
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = state.canSwitchConfigBeforeFirstWrite) {
                            showQuickModePicker = !showQuickModePicker
                        },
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
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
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

            // 4. Contextual Notice Banner (Double-tap debounce, read-only rollback, errors, warnings)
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
                        CircularProgressIndicator()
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
                        isUpstreamOnlyOne = exhausted?.isUpstreamOnlyOne == true,
                        hasActiveSpools = exhausted?.oldestActiveSpool != null,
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
                        )

                        if (state.writtenTags.size == 1 && state.plannedTags.size == 2) {
                            TextButton(
                                onClick = viewModel::finishEarlyAfterTag1,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            ) {
                                Text("只贴 1 片，提前完成并释放第 2 片 UID")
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
                        onDone = viewModel::dismiss,
                    )
                }

                TapWriteStage.CLOSED -> Unit
            }
        }
    }
}

@Composable
private fun QuickModeSelectorCard(
    currentTagType: TargetTagType,
    currentCuidMode: CuidAccessMode,
    onSelect: (TargetTagType, CuidAccessMode?) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("快捷切换标签模式", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            ModeQuickOption(
                title = "FUID · 87 87 87（默认推荐）",
                subtitle = "硬件写死 UID + 拓竹原厂权限位，AMS 最稳定",
                selected = currentTagType == TargetTagType.FUID,
                onClick = { onSelect(TargetTagType.FUID, null) },
            )
            ModeQuickOption(
                title = "CUID · 8F 07 87（实验可复写）",
                subtitle = "实验性 · 建议先用单卡实测 AMS，支持擦除复用",
                selected = currentTagType == TargetTagType.CUID && currentCuidMode == CuidAccessMode.REUSABLE_8F0787,
                onClick = { onSelect(TargetTagType.CUID, CuidAccessMode.REUSABLE_8F0787) },
            )
            ModeQuickOption(
                title = "CUID · 07 87 8F（逻辑全锁 · 不可逆）",
                subtitle = "合规 CUID 芯片上等效一次性锁死，无法擦除",
                selected = currentTagType == TargetTagType.CUID && currentCuidMode == CuidAccessMode.FULL_LOCK_07878F,
                onClick = { onSelect(TargetTagType.CUID, CuidAccessMode.FULL_LOCK_07878F) },
            )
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.surface,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) {
            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun TagStepperRow(
    plannedTags: List<com.bambusnaptap.domain.PlannedTag>,
    writtenTags: List<WrittenTagRecord>,
    currentIndex: Int,
    isSecondTagTopUpMode: Boolean,
) {
    val totalDisplay = if (isSecondTagTopUpMode) 2 else plannedTags.size
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        plannedTags.forEachIndexed { idx, tag ->
            val done = writtenTags.any { it.side == tag.side }
            val active = idx == currentIndex && !done
            val borderColor = when {
                done -> SafeGreen
                active -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.5.dp, borderColor, RoundedCornerShape(10.dp))
                    .background(
                        when {
                            done -> SafeGreen.copy(alpha = 0.08f)
                            active -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                            else -> MaterialTheme.colorScheme.surface
                        },
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = when {
                        done -> "✓ ${tag.side}/$totalDisplay 已写入"
                        tag.side == 1 -> "${tag.side}/$totalDisplay 正面标签"
                        else -> "${tag.side}/$totalDisplay 背面标签"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (done) SafeGreen else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "UID: ${tag.dump.uidHex}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(vertical = 22.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = SnapTapIcons.NfcWave,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
            )
        }
        Text(
            text = if (armedOverwriteUid != null) {
                "请重贴 CUID ($armedOverwriteUid) 执行擦除覆盖"
            } else {
                "请将 $stepLabel 贴近手机 NFC 感应区"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = "目标 UID: $targetUidHex · 贴稳保持约 0.8–1.5 秒",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isCuid) {
            Text(
                text = "CUID 实验模式：写入后将自动执行无损 Block-0 防改写自检",
                style = MaterialTheme.typography.labelSmall,
                color = WarnAmber,
            )
        }
    }
}

@Composable
private fun WritingProgressPanel(progress: com.bambusnaptap.nfc.WriteProgress?) {
    val phaseIndex = when (progress?.phase) {
        WritePhase.PRECHECK, WritePhase.WIPING_CUID -> "1/4"
        WritePhase.WRITING_DATA_BLOCKS -> "2/4"
        WritePhase.WRITING_BLOCK_0 -> "3/4"
        WritePhase.LOCKING_TRAILERS, WritePhase.VERIFYING_AND_SELF_TEST, WritePhase.COMPLETED -> "4/4"
        else -> "1/4"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "写入中 · 请勿移开标签！",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        val fraction = if (progress != null && progress.totalUnits > 0) {
            (progress.completedUnits.toFloat() / progress.totalUnits.toFloat()).coerceIn(0f, 1f)
        } else null
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            )
        }
        Text(
            text = "阶段 $phaseIndex · ${progress?.message ?: "正在通信…"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RecoveryPanel(
    isBlueReTap: Boolean,
    title: String,
    body: String,
    onAbandon: () -> Unit,
) {
    val tint = if (isBlueReTap) InfoBlue else WarnAmber
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.5.dp, tint, RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.1f))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = tint, fontWeight = FontWeight.Bold)
        Text(body, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = onAbandon, modifier = Modifier.fillMaxWidth()) {
            Text("放弃当前标签，换新空白卡重试")
        }
    }
}

@Composable
private fun UsedTagOverwriteCard(
    prompt: OverwritePromptInfo,
    onArmOverwrite: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.5.dp, WarnAmber, RoundedCornerShape(14.dp))
            .background(WarnAmber.copy(alpha = 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = WarnAmber)
            Text("检测到已写入的标签", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Text(
            text = buildString {
                append("UID: ${prompt.probe.uidHex}")
                prompt.matchedVariantName?.let { append(" · $it") }
                prompt.probe.primaryAccessMode?.let { append(" · 权限 ${it.hexCode}") }
            },
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = "确认后将先对扇区 0 执行无损 Block 0 探测；若该卡为拓竹原厂标签或已锁 FUID，将自动回滚原权限位，零损保留原卡。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("换空白卡")
            }
            Button(
                onClick = onArmOverwrite,
                modifier = Modifier.weight(1.4f),
                colors = ButtonDefaults.buttonColors(containerColor = WarnAmber),
            ) {
                Text("确认擦除覆盖 (10秒内重贴)")
            }
        }
    }
}

@Composable
private fun FullLockConfirmationGuard(onConfirm: () -> Unit) {
    var checked by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.5.dp, DangerRed, RoundedCornerShape(14.dp))
            .background(DangerRed.copy(alpha = 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "高危不可逆模式：CUID 逻辑全锁 (07 87 8F)",
            style = MaterialTheme.typography.titleSmall,
            color = DangerRed,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "在合规 CUID 芯片上写入 07 87 8F 后将永久锁死所有扇区与控制位，无法再次擦除复用。请先确认色卡无误并已用 8F 07 87 实测通过 AMS！",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { checked = !checked },
        ) {
            Checkbox(checked = checked, onCheckedChange = { checked = it })
            Text("我已确认色卡正确，了解 07 87 8F 不可擦除", style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = onConfirm,
            enabled = checked,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
        ) {
            Text("解锁监听 · 开始贴卡写入")
        }
    }
}

@Composable
private fun ScarceSingleDumpCard(
    scarce: com.bambusnaptap.domain.AllocationPlan.ScarceSingleDump,
    onUseSingleTag: () -> Unit,
    onUseSameSpoolMirror: () -> Unit,
    onGoToLedger: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.5.dp, WarnAmber, RoundedCornerShape(14.dp))
            .background(WarnAmber.copy(alpha = 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (scarce.isUpstreamOnlyOne) "该色卡上游库仅收录 1 个原始 UID" else "当前仅余 1 个空闲 UID",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "无法分配 2 个独立 UID。推荐改写「单标 (1片)」；若已用完旧料卷可先去台账回收 UID。",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onUseSingleTag, modifier = Modifier.fillMaxWidth()) {
            Text("改写单标 (1片 · UID ${scarce.onlyDump.uidHex})")
        }
        if (scarce.canMirrorSameSpool) {
            OutlinedButton(onClick = onUseSameSpoolMirror, modifier = Modifier.fillMaxWidth()) {
                Text("同卷双面镜像同一 UID（严禁用于第 2 卷续打）")
            }
        }
        if (!scarce.isUpstreamOnlyOne) {
            TextButton(onClick = onGoToLedger, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("去台账回收已用完料卷 UID →")
            }
        }
    }
}

@Composable
private fun ExhaustedPoolCard(
    isUpstreamOnlyOne: Boolean,
    hasActiveSpools: Boolean,
    onGoToLedger: () -> Unit,
    onForceReuse: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.5.dp, DangerRed, RoundedCornerShape(14.dp))
            .background(DangerRed.copy(alpha = 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("该色卡可用 UID 已全部分配给在用料卷", style = MaterialTheme.typography.titleMedium, color = DangerRed)
        Text(
            text = if (isUpstreamOnlyOne) {
                "上游开源库中此色卡仅收录 1 个原始 UID，已被在用料卷占用，无法为第 2 卷续打分配不冲突的新 UID。"
            } else {
                "请先在「台账」中将已用完的同色料卷标记为空卷，即可立即回收 UID 供新卷使用。"
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onGoToLedger, modifier = Modifier.fillMaxWidth()) {
            Text("去台账回收空卷 UID")
        }
        if (hasActiveSpools) {
            OutlinedButton(onClick = onForceReuse, modifier = Modifier.fillMaxWidth()) {
                Text("强制复用最旧卷 UID（警告：切勿同时装入 AMS）")
            }
        }
    }
}

@Composable
private fun SpoolCompletePanel(
    writtenTags: List<WrittenTagRecord>,
    remainingDualSpools: Int,
    remainingSingleSpools: Int,
    onWriteAnotherSameColor: () -> Unit,
    onSnapNext: () -> Unit,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SafeGreen, modifier = Modifier.size(28.dp))
            Text(
                text = "整卷写入完成！已绑定 ${writtenTags.size} 片标签",
                style = MaterialTheme.typography.titleMedium,
                color = SafeGreen,
                fontWeight = FontWeight.Bold,
            )
        }

        // Per-tag summary + Post-Write Block-0 ACL Self-Test Verdict!
        writtenTags.forEach { tag ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "标签 ${tag.side} · UID ${tag.uidHex}",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        )
                        StatusPill(
                            text = "${tag.tagType.name} · ${tag.accessMode.hexCode} ✓",
                            tone = BadgeTone.SAFE,
                        )
                    }
                    when (tag.selfTest) {
                        CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> {
                            StatusPill(text = "✅ CUID Block-0 防改写自检通过（AMS 安全硅片）", tone = BadgeTone.SAFE)
                        }
                        CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> {
                            StatusPill(
                                text = "⚠️ 漏写 CUID 批次警告：此卡未锁 Block 0，装入 AMS 极可能被写坏！",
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

        HorizontalDivider()

        // Hero Multi-Spool AMS Auto-Refill CTA
        Button(
            onClick = onWriteAnotherSameColor,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val stockHint = when {
                remainingDualSpools > 0 -> "剩余可写 $remainingDualSpools 卷双标"
                remainingSingleSpools > 0 -> "剩余可写 $remainingSingleSpools 卷单标"
                else -> "需先回收空卷"
            }
            Text("再写一卷同色（续打专用 · $stockHint）")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(onClick = onSnapNext, modifier = Modifier.weight(1f)) {
                Text("拍下一卷新耗材")
            }
            OutlinedButton(onClick = onDone, modifier = Modifier.weight(1f)) {
                Text("完成")
            }
        }
    }
}

@Composable
private fun NoticeCard(notice: TapNotice) {
    val accent = when (notice.tone) {
        TapNoticeTone.SAFE -> SafeGreen
        TapNoticeTone.INFO -> InfoBlue
        TapNoticeTone.WARN -> WarnAmber
        TapNoticeTone.DANGER -> DangerRed
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.09f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(notice.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = accent)
        Text(notice.body, style = MaterialTheme.typography.bodySmall, fontSize = 12.sp)
    }
}
