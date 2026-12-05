package com.bambusnaptap.ui.settings

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.nfc.NfcHardwareSupport
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonyHairlineDivider
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.HarmonySubHeader
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * Iconic HarmonyOS NEXT Grouped Settings layout:
 * - External `HarmonySubHeader` (`14sp Medium`, `12dp` offset) above each flat `16dp` grouped card
 * - `56dp+` rows separated strictly by `0.5dp` inset `HarmonyHairlineDivider` (never top/bottom)
 * - Bug #6, #8, #10, #22 Fixes: theme-aware semantic colors, `FlowRow` badge wrapping,
 *   gesture-bar bottom padding, `rememberSaveable` legal dialog state, and `LazyColumn` paragraph
 *   viewer for 35KB GPLv3/AGPLv3 notices (zero open jank!).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    nfcHardwareSupport: NfcHardwareSupport,
    onRefreshNfcSupport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val s = state.settings
    val colors = HarmonyTheme.colors
    var legalDialogKind by rememberSaveable { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Section 1: NFC Tag Target & Access-Bit Mode
        Column {
            HarmonySubHeader("NFC 标签类型与权限位")
            HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                TagTypeSettingRow(
                    selected = s.tagType == TargetTagType.FUID,
                    title = "FUID 标签 · 87 87 87",
                    badgeText = "默认推荐",
                    badgeTone = BadgeTone.SAFE,
                    subtitle = "硬件写死 Block 0 (UID) 并写入拓竹原厂权限位，AMS 兼容性最稳。",
                    onClick = { viewModel.setTagType(TargetTagType.FUID) },
                )
                HarmonyHairlineDivider()
                TagTypeSettingRow(
                    selected = s.tagType == TargetTagType.CUID,
                    title = "CUID (Gen2) 标签",
                    badgeText = "实验性 · 先单卡实测 AMS",
                    badgeTone = BadgeTone.WARN,
                    subtitle = "支持下方 3 种权限位切换；每次写入后自动执行无损 Block-0 防改写自检。",
                    onClick = { viewModel.setTagType(TargetTagType.CUID) },
                )
            }
        }

        if (s.tagType == TargetTagType.CUID) {
            Column {
                HarmonySubHeader("CUID 扇区权限位（Bytes 6–8 · GPB=0x69）")
                HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                    CuidModeRow(
                        selected = s.cuidAccessMode == CuidAccessMode.REUSABLE_8F0787,
                        title = "8F 07 87 · 实验可复写（CUID 默认）",
                        subtitle = "保留 Key A 改写扇区尾，支持本 App 擦除复用；注意硬件禁用 Key B 鉴权，建议先实测 AMS。",
                        accent = colors.alertText,
                        onClick = { viewModel.setCuidAccessMode(CuidAccessMode.REUSABLE_8F0787) },
                    )
                    HarmonyHairlineDivider()
                    CuidModeRow(
                        selected = s.cuidAccessMode == CuidAccessMode.FULL_LOCK_07878F,
                        title = "07 87 8F · 逻辑全锁（不可逆）",
                        subtitle = "合规 CUID 芯片上永久锁死全部扇区与控制位，无法再次擦除复用。",
                        accent = colors.warningText,
                        onClick = { viewModel.setCuidAccessMode(CuidAccessMode.FULL_LOCK_07878F) },
                    )
                    HarmonyHairlineDivider()
                    CuidModeRow(
                        selected = s.cuidAccessMode == CuidAccessMode.ORIGINAL_878787,
                        title = "87 87 87 · 原厂权限位（对照测试）",
                        subtitle = "与原厂完全一致并保留 Key B 鉴权；合规 CUID 可经 Key B 三步擦除，请结合写后自检观察 AMS 是否覆写。",
                        accent = colors.confirmText,
                        onClick = { viewModel.setCuidAccessMode(CuidAccessMode.ORIGINAL_878787) },
                    )
                    if (s.cuidAccessMode == CuidAccessMode.FULL_LOCK_07878F) {
                        HarmonyHairlineDivider()
                        HarmonySwitchRow(
                            title = "07 87 8F 写卡前二次确认保护",
                            subtitle = "避免误将测试 CUID 永久锁死（建议保持开启）",
                            checked = s.confirmFullLockCuid,
                            onCheckedChange = viewModel::setConfirmFullLockCuid,
                        )
                    }
                }
            }
        }

        // Section 2: Workflow Preferences
        Column {
            HarmonySubHeader("写卡与拍摄偏好")
            HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "默认每卷写入标签数",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    SegmentedPillToggle(
                        options = listOf(2 to "双标 (2片 · 正反双面)", 1 to "单标 (1片)"),
                        selected = s.defaultTagCount,
                        onSelect = viewModel::setDefaultTagCount,
                    )
                }
                HarmonyHairlineDivider()
                HarmonySwitchRow(
                    title = "1-Dump 稀缺色卡允许同卷镜像",
                    subtitle = "仅 1 个原始 UID 的色卡默认降级单标；开启后允许单卷正反两面写同一 UID（严禁用于第 2 卷续打）",
                    checked = s.allowSameSpoolMirror,
                    onCheckedChange = viewModel::setAllowSameSpoolMirror,
                )
                HarmonyHairlineDivider()
                HarmonySwitchRow(
                    title = "震动反馈",
                    subtitle = "贴卡接触、第 1 片完成、整卷完成及异常时震动提示",
                    checked = s.hapticsEnabled,
                    onCheckedChange = viewModel::setHapticsEnabled,
                )
                HarmonyHairlineDivider()
                HarmonySwitchRow(
                    title = "音效提示",
                    subtitle = "写卡成功与异常时播放简短提示音（遵循系统静音模式）",
                    checked = s.soundEnabled,
                    onCheckedChange = viewModel::setSoundEnabled,
                )
                HarmonyHairlineDivider()
                HarmonySwitchRow(
                    title = "拍摄界面默认开启补光灯",
                    subtitle = "补光灯可统一色温稳定 CIELAB 取色；拍摄时也可随时切换",
                    checked = s.torchDefaultOn,
                    onCheckedChange = viewModel::setTorchDefaultOn,
                )
            }
        }

        // Section 3: Diagnostics, Official Catalog Stats & Legal Notices
        Column {
            HarmonySubHeader("离线色卡库、NFC 诊断与许可")
            HarmonyCard(contentPadding = PaddingValues(16.dp)) {
                val (hwLabel, hwTone) = when (nfcHardwareSupport) {
                    NfcHardwareSupport.CONFIRMED_MIFARE -> "已声明支持 MIFARE Classic" to BadgeTone.SAFE
                    NfcHardwareSupport.UNCONFIRMED_UNTIL_TAP -> "就绪（首次贴卡自动检测）" to BadgeTone.INFO
                    NfcHardwareSupport.NFC_DISABLED -> "系统 NFC 未开启" to BadgeTone.WARN
                    NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE -> "不支持 MIFARE Classic 1K" to BadgeTone.DANGER
                    NfcHardwareSupport.NO_NFC_HARDWARE -> "设备无 NFC 硬件" to BadgeTone.DANGER
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "NFC 硬件状态",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    StatusPill(text = hwLabel, tone = hwTone)
                }

                if (s.unsupportedMifareHardware) {
                    Spacer(Modifier.height(10.dp))
                    HarmonySecondaryButton(
                        text = "清除不支持缓存并重新检测",
                        onClick = {
                            viewModel.clearCachedUnsupportedMifareFlag()
                            onRefreshNfcSupport()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(12.dp))
                HarmonyHairlineDivider(horizontalInset = 0.dp)
                Spacer(Modifier.height(12.dp))

                state.stats?.let { st ->
                    Text(
                        text = buildString {
                            append("官方色卡库：${st.variantCount} 种色卡 · ${st.dumpCount} 份内置 Dump")
                            if (state.importedDumpCount > 0) {
                                append(" + ${state.importedDumpCount} 份本机导入")
                            }
                            append("（含 ${st.totalNaturalPairs} 对原厂配对）")
                        },
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "上游提交: ${st.upstreamCommit} · 构建时间: ${st.builtAt}",
                        style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                        color = colors.textTertiary,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Text(
                    text = "应用源码采用 Apache-2.0 许可；内置 assets/rfid/ 离线数据融合 Bambu-Lab-RFID-Library（GPLv3）与 BambuStudio 官方色卡表（AGPLv3 构建期数据）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HarmonySecondaryButton(
                        text = "数据源声明",
                        onClick = { legalDialogKind = "notice" },
                        modifier = Modifier.weight(1f),
                    )
                    HarmonySecondaryButton(
                        text = "GPLv3 许可",
                        onClick = { legalDialogKind = "gpl" },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    // Bug #22 Fix: rememberSaveable + 32dp HarmonyOS AlertDialog + LazyColumn paragraph viewer (zero 35KB jank!)
    legalDialogKind?.let { kind ->
        val title = if (kind == "notice") "上游数据源说明" else "GPLv3 RFID 数据集许可"
        val body = if (kind == "notice") {
            state.upstreamNotice.ifBlank { "Data sourced from Bambu-Lab-RFID-Library (GPLv3) and BambuStudio color codes." }
        } else {
            state.rfidLicenseText.ifBlank { "GNU GENERAL PUBLIC LICENSE Version 3 — see upstream repository." }
        }
        val paragraphs = remember(body) {
            body.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
        }
        AlertDialog(
            onDismissRequest = { legalDialogKind = null },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.card,
            title = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(paragraphs) { para ->
                        Text(
                            text = para,
                            style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                            color = colors.textSecondary,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { legalDialogKind = null }) {
                    Text("关闭", color = colors.brand, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagTypeSettingRow(
    selected: Boolean,
    title: String,
    badgeText: String,
    badgeTone: BadgeTone,
    subtitle: String,
    onClick: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                StatusPill(text = badgeText, tone = badgeTone)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun CuidModeRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) accent else colors.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun HarmonySwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = HarmonyTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 58.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
