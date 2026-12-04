package com.bambusnaptap.ui.inspector

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import com.bambusnaptap.ui.components.SnapTapIcons
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.components.SwatchPreview
import com.bambusnaptap.ui.theme.DangerRed
import com.bambusnaptap.ui.theme.InfoBlue
import com.bambusnaptap.ui.theme.SafeGreen
import com.bambusnaptap.ui.theme.WarnAmber

@Composable
fun InspectorScreen(
    viewModel: InspectorViewModel,
    onCloneVariantToNewTag: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Live Tap Header / Armed Action Banner
        ElevatedCard(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        } else {
                            Icon(
                                imageVector = SnapTapIcons.NfcWave,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (state.pendingAction) {
                                PendingInspectorAction.WIPE_TO_BLANK -> "等待贴卡擦除 (${state.armedUidHex})"
                                PendingInspectorAction.RESTORE_UNLOCKED_878787 -> "等待贴卡恢复 87 87 87"
                                PendingInspectorAction.INSPECT_ONLY -> "贴近任意拓竹/空白 NFC 标签查验"
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "自动解码 UID、耗材颜色/温度、16 扇区权限位及 AMS 防改写状态",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (state.pendingAction != PendingInspectorAction.INSPECT_ONLY) {
                    OutlinedButton(
                        onClick = viewModel::cancelPendingAction,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("取消待执行操作，返回普通读卡")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "读卡时执行无损 Block-0 防改写自检",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Switch(
                            checked = state.runBlock0SelfTestOnScan,
                            onCheckedChange = viewModel::setRunBlock0SelfTestOnScan,
                        )
                    }
                }
            }
        }

        // 2. Action Outcome Banner
        state.banner?.let { banner ->
            val accent = when {
                banner.isError -> DangerRed
                banner.isSafe -> SafeGreen
                else -> InfoBlue
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.08f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(banner.title, style = MaterialTheme.typography.titleSmall, color = accent, fontWeight = FontWeight.Bold)
                Text(banner.body, style = MaterialTheme.typography.bodySmall)
                if (state.reclaimableWipedUid != null) {
                    Button(
                        onClick = viewModel::reclaimWipedUidInLedger,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("同步回收台账中的旧 UID (${state.reclaimableWipedUid})")
                    }
                }
            }
        }

        // 3. Decoded Tag Details
        val probe = state.probe
        if (probe != null) {
            TagProbeDetailCard(
                probe = probe,
                selfTest = state.selfTest,
                matchedVariant = state.matchedVariant,
                ledgerSummary = state.ledgerMatch?.let { (spool, alloc) ->
                    "本机台账: ${if (spool.status == "ACTIVE") "在用" else "已回收"} · 第 ${alloc.side} 面 (${spool.accessMode})"
                },
                canWipe = viewModel.isWipable(probe.classification),
                onWipeToBlank = viewModel::armWipeToBlank,
                onRestoreUnlocked = viewModel::armRestoreUnlockedTag,
                onCloneVariant = { state.matchedVariant?.let(onCloneVariantToNewTag) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagProbeDetailCard(
    probe: TagProbeResult,
    selfTest: CuidBlock0SelfTestResult,
    matchedVariant: FilamentVariant?,
    ledgerSummary: String?,
    canWipe: Boolean,
    onWipeToBlank: () -> Unit,
    onRestoreUnlocked: () -> Unit,
    onCloneVariant: () -> Unit,
) {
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

    ElevatedCard(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Identity Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "UID: ${probe.uidHex}",
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "ATQA ${probe.atqaHex} · SAK ${probe.sakHex}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusPill(text = classLabel, tone = classTone)
            }

            // CUID Block-0 Self-Test Verdict
            when (selfTest) {
                CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> {
                    StatusPill(text = "✅ Block-0 防改写自检通过（只读 / AMS 安全）", tone = BadgeTone.SAFE)
                }
                CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> {
                    StatusPill(
                        text = "⚠️ 危险：Block-0 可直接改写（漏写 CUID 芯片，装入 AMS 有砖卡风险！）",
                        tone = BadgeTone.DANGER,
                    )
                }
                CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR -> {
                    StatusPill(text = "⚠️ Block-0 自检通信波动，请贴稳重试", tone = BadgeTone.WARN)
                }
                CuidBlock0SelfTestResult.NOT_APPLICABLE -> Unit
            }

            ledgerSummary?.let {
                StatusPill(text = it, tone = BadgeTone.INFO)
            }

            // Decoded Filament Card
            val info = probe.decodedInfo
            if (info != null || matchedVariant != null) {
                HorizontalDivider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val colors = matchedVariant?.colorsRgba ?: info?.allColorsHex.orEmpty()
                    SwatchPreview(
                        colorsRgba = colors,
                        colorType = matchedVariant?.colorType?.name ?: if (colors.size > 1) "MULTI" else "SOLID",
                        finish = matchedVariant?.finish?.name ?: "BASIC",
                        alpha = matchedVariant?.alpha ?: 255,
                        size = 52.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = matchedVariant?.let { "${it.material} · ${it.nameZh.ifBlank { it.nameEn }}" }
                                ?: "${info?.detailedType.orEmpty()} (${info?.variantId.orEmpty()})",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (info != null) {
                            Text(
                                text = "喷嘴 ${info.minHotendC}-${info.maxHotendC}°C · 热床 ${info.bedTempC}°C · ${info.spoolWeightG}g · ${info.filamentLengthM}m",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "Material ${info.materialId} · Variant ${info.variantId} · ${info.productionDate}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "tray_uid: ${info.trayUidHex}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 16-Sector Health Strip (properly reflecting 8F 07 87 Key-B-disabled readback!)
            if (probe.sectorHealth.isNotEmpty()) {
                HorizontalDivider()
                Text("16 扇区健康度与权限位 (S0–S15)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                if (probe.primaryAccessMode == AccessBitMode.CUID_REUSABLE_8F0787) {
                    val keyBPlaintextOk = probe.sectorHealth.all { it.keyBReadableMatch == true }
                    Text(
                        text = if (keyBPlaintextOk) {
                            "8F 07 87 说明：NXP 规范下 Key B 鉴权已禁用（正常）；已通过 Key A 读取全部 16 扇区明文 Key B 校验通过 ✓"
                        } else {
                            "8F 07 87 说明：Key B 鉴权硬件禁用，请检查下方异常扇区。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    probe.sectorHealth.forEach { sh ->
                        SectorBadge(sh)
                    }
                }
            }

            // Contextual Action Buttons
            HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (matchedVariant != null) {
                    Button(
                        onClick = onCloneVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(SnapTapIcons.CopyClone, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("复刻此耗材到新标签（分配新不冲突 UID）")
                    }
                }

                if (probe.classification == TagClassification.BAMBU_UNLOCKED_RECOVERY) {
                    Button(
                        onClick = onRestoreUnlocked,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = WarnAmber),
                    ) {
                        Text("一键恢复扇区 0 权限位至 87 87 87")
                    }
                } else if (canWipe) {
                    OutlinedButton(
                        onClick = onWipeToBlank,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(SnapTapIcons.WipeEraser, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("擦除并还原为空白卡（仅 CUID · 含无损只读探测保护）")
                    }
                } else if (probe.classification == TagClassification.BAMBU_LOCKED_07878F) {
                    StatusPill(text = "该标签已逻辑全锁 (07 87 8F)，不可擦除", tone = BadgeTone.DANGER)
                }
            }
        }
    }
}

@Composable
private fun SectorBadge(sh: SectorHealth) {
    val isHealthy = sh.authKeyAOk && when (sh.accessMode) {
        AccessBitMode.CUID_REUSABLE_8F0787 -> sh.keyBReadableMatch != false
        AccessBitMode.BAMBU_ORIGINAL_878787, AccessBitMode.CUID_FULL_LOCK_07878F -> sh.authKeyBOk != false
        else -> true
    }
    val bg = when {
        !sh.authKeyAOk -> DangerRed.copy(alpha = 0.16f)
        !isHealthy -> WarnAmber.copy(alpha = 0.18f)
        else -> SafeGreen.copy(alpha = 0.14f)
    }
    val fg = when {
        !sh.authKeyAOk -> DangerRed
        !isHealthy -> WarnAmber
        else -> SafeGreen
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "S%02d".format(sh.sector),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = fg,
        )
        Text(
            text = sh.rawAccessHex.replace(" ", "").take(6),
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            color = fg,
        )
    }
}
