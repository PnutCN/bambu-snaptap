package com.bambusnaptap.ui.inspector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.CuidBlock0SelfTestResult
import com.bambusnaptap.nfc.SectorHealth
import com.bambusnaptap.nfc.TagClassification
import com.bambusnaptap.nfc.TagProbeResult
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonyHairlineDivider
import com.bambusnaptap.ui.components.HarmonyOutlineButton
import com.bambusnaptap.ui.components.HarmonyPrimaryButton
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.HarmonySubHeader
import com.bambusnaptap.ui.components.HarmonyWarningButton
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Tag Inspector & CUID Eraser:
 * - `16dp` outer margins, external `HarmonySubHeader`, flat `16dp` cards, `0.5dp` hairlines
 * - Crisp 4×4 `S00`–`S15` Sector Health grid (`8dp` rounded cells, `11sp`–`12sp` `tnum` monospace)
 * - 1-tap `导入为本地可用固件` CTA when scanning an uncatalogued genuine Bambu spool
 * - Bugs #6, #8, #15, #19 Fixes: theme-aware colors, `weight(1f)` on Switch row, hide `热床 0°C`
 *   when `bedTempC <= 0`, no trailing `" · "` on blank production date, show `armedUidHex` on restore.
 */
@Composable
fun InspectorScreen(
    viewModel: InspectorViewModel,
    onCloneVariantToNewTag: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = HarmonyTheme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Live Tap Header / Armed Action Card
        HarmonyCard(contentPadding = PaddingValues(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val isArmed = state.pendingAction != PendingInspectorAction.INSPECT_ONLY
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (isArmed) colors.alertTint else colors.brandTint),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isBusy) {
                            CircularProgressIndicator(
                                color = if (isArmed) colors.alert else colors.brand,
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp,
                            )
                        } else {
                            Icon(
                                imageVector = SnapTapIcons.NfcWave,
                                contentDescription = null,
                                tint = if (isArmed) colors.alert else colors.brand,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = when (state.pendingAction) {
                                PendingInspectorAction.WIPE_TO_BLANK -> "等待贴卡擦除 (${state.armedUidHex.orEmpty()})"
                                PendingInspectorAction.RESTORE_UNLOCKED_878787 ->
                                    "等待贴卡恢复 87 87 87 (${state.armedUidHex.orEmpty()})"
                                PendingInspectorAction.INSPECT_ONLY -> "贴近任意拓竹/空白 NFC 标签查验"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "自动解码 UID、耗材颜色/温度、16 扇区权限位及 AMS 防改写状态",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }

                HarmonyHairlineDivider(horizontalInset = 0.dp)

                if (state.pendingAction != PendingInspectorAction.INSPECT_ONLY) {
                    HarmonyOutlineButton(
                        text = "取消待执行操作，返回普通读卡",
                        onClick = viewModel::cancelPendingAction,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .toggleable(
                                value = state.runBlock0SelfTestOnScan,
                                role = Role.Switch,
                                onValueChange = viewModel::setRunBlock0SelfTestOnScan,
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "读卡时执行无损 Block-0 防改写自检",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = state.runBlock0SelfTestOnScan,
                            onCheckedChange = null,
                        )
                    }
                }
            }
        }

        // 2. Action Outcome Banner
        state.banner?.let { banner ->
            val (accent, borderAccent, bg) = when {
                banner.isError -> Triple(colors.warningText, colors.warning, colors.warningTint)
                banner.isSafe -> Triple(colors.confirmText, colors.confirm, colors.confirmTint)
                else -> Triple(colors.infoText, colors.info, colors.infoTint)
            }
            HarmonyCard(
                containerColor = bg,
                border = BorderStroke(0.5.dp, borderAccent.copy(alpha = 0.5f)),
                contentPadding = PaddingValues(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = banner.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = banner.body,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                    )
                    if (state.reclaimableWipedUid != null) {
                        HarmonyPrimaryButton(
                            text = "同步回收台账中的旧 UID (${state.reclaimableWipedUid})",
                            onClick = viewModel::reclaimWipedUidInLedger,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // 3. Decoded Tag Details
        val probe = state.probe
        if (probe != null) {
            Column {
                HarmonySubHeader("标签解析详情")
                TagProbeDetailCard(
                    probe = probe,
                    selfTest = state.selfTest,
                    matchedVariant = state.matchedVariant,
                    matchedVariantWritable = state.matchedVariantWritable,
                    canImportGenuineDump = state.canImportGenuineDump,
                    isAlreadyInDumpPool = state.isAlreadyInDumpPool,
                    isImportingDump = state.isImportingDump,
                    ledgerSummary = state.ledgerMatch?.let { (spool, alloc) ->
                        "本机台账: ${if (spool.status == "ACTIVE") "在用" else "已回收"} · 第 ${alloc.side} 面 (${spool.accessMode})"
                    },
                    canWipe = viewModel.isWipable(probe.classification),
                    onImportGenuineDump = viewModel::importCurrentGenuineTag,
                    onWipeToBlank = viewModel::armWipeToBlank,
                    onRestoreUnlocked = viewModel::armRestoreUnlockedTag,
                    onCloneVariant = { state.matchedVariant?.let(onCloneVariantToNewTag) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagProbeDetailCard(
    probe: TagProbeResult,
    selfTest: CuidBlock0SelfTestResult,
    matchedVariant: FilamentVariant?,
    matchedVariantWritable: Boolean,
    canImportGenuineDump: Boolean,
    isAlreadyInDumpPool: Boolean,
    isImportingDump: Boolean,
    ledgerSummary: String?,
    canWipe: Boolean,
    onImportGenuineDump: () -> Unit,
    onWipeToBlank: () -> Unit,
    onRestoreUnlocked: () -> Unit,
    onCloneVariant: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    val (classLabel, classTone) = when (probe.classification) {
        TagClassification.BLANK_FACTORY -> "出厂空白卡 (FF..FF)" to BadgeTone.SAFE
        TagClassification.BAMBU_ORIGINAL_878787 -> "拓竹原厂 / FUID / CUID (87 87 87)" to BadgeTone.SAFE
        TagClassification.BAMBU_REUSABLE_8F0787 -> "可复写 CUID (8F 07 87)" to BadgeTone.WARN
        TagClassification.BAMBU_LOCKED_07878F -> "已逻辑全锁 CUID (07 87 8F)" to BadgeTone.DANGER
        TagClassification.BAMBU_UNLOCKED_RECOVERY -> "扇区 0 未锁恢复态 (FF 07 80)" to BadgeTone.WARN
        TagClassification.PARTIAL_TEAR -> "写入中断残卡 (部分扇区)" to BadgeTone.WARN
        TagClassification.FOREIGN_OR_LOCKED -> "未知密钥 / 非拓竹卡片" to BadgeTone.DANGER
        TagClassification.UNSUPPORTED_TAG_TYPE -> "非 1K 标签" to BadgeTone.DANGER
    }

    HarmonyCard(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Identity Row
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "UID: ${probe.uidHex}",
                    style = MaterialTheme.typography.titleMedium.tabular(monospace = true),
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                )
                Text(
                    text = "ATQA ${probe.atqaHex} · SAK ${probe.sakHex}",
                    style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                    color = colors.textSecondary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(text = classLabel, tone = classTone)
                    if (isAlreadyInDumpPool) {
                        StatusPill(text = "✓ 已收录于本机固件库", tone = BadgeTone.SAFE)
                    }
                    ledgerSummary?.let {
                        StatusPill(text = it, tone = BadgeTone.INFO)
                    }
                }
            }

            // CUID Block-0 Self-Test Verdict
            when (selfTest) {
                CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> {
                    StatusPill(text = "✅ Block-0 防改写自检通过（只读 / AMS 安全）", tone = BadgeTone.SAFE)
                }
                CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> {
                    StatusPill(
                        text = "⚠️ 危险：Block-0 可改写（漏写 CUID，装入 AMS 有砖卡风险）",
                        tone = BadgeTone.DANGER,
                    )
                }
                CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR -> {
                    StatusPill(text = "⚠️ Block-0 自检通信波动，请贴稳重试", tone = BadgeTone.WARN)
                }
                CuidBlock0SelfTestResult.NOT_APPLICABLE -> Unit
            }

            // Decoded Filament Card
            val info = probe.decodedInfo
            if (info != null || matchedVariant != null) {
                HarmonyHairlineDivider(horizontalInset = 0.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val colorsHex = matchedVariant?.colorsRgba ?: info?.allColorsHex.orEmpty()
                    SwatchPreview(
                        colorsRgba = colorsHex,
                        colorType = matchedVariant?.colorType?.name ?: if (colorsHex.size > 1) "MULTI" else "SOLID",
                        finish = matchedVariant?.finish?.name ?: "BASIC",
                        alpha = matchedVariant?.alpha ?: 255,
                        size = 52.dp,
                        cornerRadius = 8.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = matchedVariant?.let { "${it.material} · ${it.nameZh.ifBlank { it.nameEn }}" }
                                ?: "${info?.detailedType.orEmpty()} (${info?.variantId.orEmpty()})",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (info != null) {
                            // Bug #19 Fix: Hide "热床 0°C" when bedTempC <= 0 and omit blank fields cleanly
                            val thermalSpec = buildList {
                                if (info.minHotendC > 0 && info.maxHotendC > 0) {
                                    add("喷嘴 ${info.minHotendC}-${info.maxHotendC}°C")
                                }
                                if (info.bedTempC > 0) {
                                    add("热床 ${info.bedTempC}°C")
                                }
                                if (info.spoolWeightG > 0) add("${info.spoolWeightG}g")
                                if (info.filamentLengthM > 0) add("${info.filamentLengthM}m")
                            }.joinToString(" · ")
                            if (thermalSpec.isNotEmpty()) {
                                Text(
                                    text = thermalSpec,
                                    style = MaterialTheme.typography.bodySmall.tabular(),
                                    color = colors.textSecondary,
                                )
                            }

                            val metaLine = listOfNotNull(
                                info.materialId.takeIf { it.isNotBlank() }?.let { "Material $it" },
                                info.variantId.takeIf { it.isNotBlank() }?.let { "Variant $it" },
                                info.productionDate.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (metaLine.isNotEmpty()) {
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.labelSmall.tabular(monospace = true),
                                    color = colors.textTertiary,
                                )
                            }
                            if (info.trayUidHex.isNotBlank()) {
                                Text(
                                    text = "tray_uid: ${info.trayUidHex}",
                                    style = MaterialTheme.typography.labelSmall.tabular(monospace = true),
                                    color = colors.textTertiary,
                                )
                            }
                        }
                    }
                }
            }

            // 16-Sector Health Grid (HarmonyOS clean 4×4 matrix, 8dp rounded cells, 11–12sp tnum!)
            if (probe.sectorHealth.isNotEmpty()) {
                HarmonyHairlineDivider(horizontalInset = 0.dp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "16 扇区健康度与权限位 (S00–S15)",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    if (probe.primaryAccessMode == AccessBitMode.CUID_REUSABLE_8F0787) {
                        val keyBPlaintextOk = probe.sectorHealth.all { it.keyBReadableMatch == true }
                        Text(
                            text = if (keyBPlaintextOk) {
                                "8F 07 87 说明：NXP 规范下 Key B 鉴权已禁用（正常）；已通过 Key A 读取全部 16 扇区明文 Key B 校验通过 ✓"
                            } else {
                                "8F 07 87 说明：Key B 鉴权硬件禁用，请检查下方异常扇区。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }

                    val rows = probe.sectorHealth.chunked(4)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        rows.forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                rowItems.forEach { sh ->
                                    SectorGridCell(
                                        sh = sh,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(4 - rowItems.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // Contextual Action Buttons
            HarmonyHairlineDivider(horizontalInset = 0.dp)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // 1-tap Local Genuine Dump Import CTA (unlocks official variants with 0 bundled dumps!)
                if (canImportGenuineDump && matchedVariant != null) {
                    HarmonyPrimaryButton(
                        text = if (isImportingDump) "正在导入本机固件库…" else "导入为本地可用固件（解锁复刻）",
                        onClick = onImportGenuineDump,
                        enabled = !isImportingDump,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (matchedVariant != null && matchedVariantWritable) {
                    if (canImportGenuineDump) {
                        HarmonySecondaryButton(
                            text = "复刻此耗材到新标签（分配新 UID）",
                            onClick = onCloneVariant,
                            tinted = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        HarmonyPrimaryButton(
                            text = "复刻此耗材到新标签（分配新 UID）",
                            onClick = onCloneVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (probe.classification == TagClassification.BAMBU_UNLOCKED_RECOVERY) {
                    HarmonyWarningButton(
                        text = "一键恢复扇区 0 权限位至 87 87 87",
                        onClick = onRestoreUnlocked,
                        isAlertTone = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (canWipe) {
                    HarmonyOutlineButton(
                        text = "擦除并还原为空白卡（仅 CUID · 含只读保护）",
                        onClick = onWipeToBlank,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (probe.classification == TagClassification.BAMBU_LOCKED_07878F) {
                    StatusPill(text = "该标签已逻辑全锁 (07 87 8F)，不可擦除", tone = BadgeTone.DANGER)
                }
            }
        }
    }
}

@Composable
private fun SectorGridCell(
    sh: SectorHealth,
    modifier: Modifier = Modifier,
) {
    val colors = HarmonyTheme.colors
    val isHealthy = sh.authKeyAOk && when (sh.accessMode) {
        AccessBitMode.CUID_REUSABLE_8F0787 -> sh.keyBReadableMatch != false
        AccessBitMode.BAMBU_ORIGINAL_878787, AccessBitMode.CUID_FULL_LOCK_07878F -> sh.authKeyBOk != false
        else -> true
    }
    val (bg, fg) = when {
        !sh.authKeyAOk -> colors.warningTint to colors.warningText
        !isHealthy -> colors.alertTint to colors.alertText
        else -> colors.confirmTint to colors.confirmText
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "S%02d".format(sh.sector),
            style = MaterialTheme.typography.labelMedium.tabular(monospace = true),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
        )
        Text(
            text = sh.rawAccessHex.replace(" ", "").take(6),
            style = MaterialTheme.typography.labelSmall.tabular(monospace = true),
            fontSize = 11.sp,
            color = fg,
            maxLines = 1,
        )
    }
}
