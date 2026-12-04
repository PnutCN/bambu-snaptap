package com.bambusnaptap.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.nfc.NfcHardwareSupport
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.theme.DangerRed
import com.bambusnaptap.ui.theme.SafeGreen
import com.bambusnaptap.ui.theme.WarnAmber

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    nfcHardwareSupport: NfcHardwareSupport,
    onRefreshNfcSupport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val s = state.settings
    var legalDialogTitle by remember { mutableStateOf<String?>(null) }
    var legalDialogBody by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. NFC Tag Type & Access-Bit Safety Selector
        ElevatedCard(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("NFC 标签类型与权限位安全模式", style = MaterialTheme.typography.titleMedium)

                TagModeOptionCard(
                    selected = s.tagType == TargetTagType.FUID,
                    title = "FUID 标签 · 87 87 87",
                    badgeText = "默认推荐",
                    badgeTone = BadgeTone.SAFE,
                    description = "硬件写死 Block 0 (UID) 并写入拓竹原厂权限位 87 87 87，AMS 兼容性最稳。",
                    onClick = { viewModel.setTagType(TargetTagType.FUID) },
                )

                TagModeOptionCard(
                    selected = s.tagType == TargetTagType.CUID,
                    title = "CUID (Gen2) 标签",
                    badgeText = "实验性 · 先单卡实测 AMS",
                    badgeTone = BadgeTone.WARN,
                    description = "可切换下方 3 种扇区权限位；每次写入后自动执行无损 Block-0 防改写自检以识别漏写芯片批次。",
                    onClick = { viewModel.setTagType(TargetTagType.CUID) },
                )

                if (s.tagType == TargetTagType.CUID) {
                    HorizontalDivider()
                    Text(
                        text = "CUID 扇区权限位（Bytes 6–8，GPB=0x69）",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )

                    CuidAclRadioRow(
                        selected = s.cuidAccessMode == CuidAccessMode.REUSABLE_8F0787,
                        title = "8F 07 87 · 实验可复写（CUID 默认）",
                        subtitle = "保留 Key A 写扇区尾，支持在本 App 擦除复用；注意硬件禁用 Key B 鉴权，建议先实测目标 AMS。",
                        accent = WarnAmber,
                        onClick = { viewModel.setCuidAccessMode(CuidAccessMode.REUSABLE_8F0787) },
                    )

                    CuidAclRadioRow(
                        selected = s.cuidAccessMode == CuidAccessMode.FULL_LOCK_07878F,
                        title = "07 87 8F · 逻辑全锁（不可逆）",
                        subtitle = "合规 CUID 上永久锁死全部数据块与扇区尾（等效一次性 FUID），无法再次擦除复用。",
                        accent = DangerRed,
                        onClick = { viewModel.setCuidAccessMode(CuidAccessMode.FULL_LOCK_07878F) },
                    )

                    CuidAclRadioRow(
                        selected = s.cuidAccessMode == CuidAccessMode.ORIGINAL_878787,
                        title = "87 87 87 · 原厂权限位（对照测试）",
                        subtitle = "与拓竹原厂完全一致且保留 Key B 鉴权；合规 CUID 可经 Key B 三步擦除，请结合写后自检观察 AMS 是否覆写。",
                        accent = SafeGreen,
                        onClick = { viewModel.setCuidAccessMode(CuidAccessMode.ORIGINAL_878787) },
                    )

                    if (s.cuidAccessMode == CuidAccessMode.FULL_LOCK_07878F) {
                        SettingsSwitchRow(
                            title = "07 87 8F 写卡前二次确认保护",
                            subtitle = "避免误将测试 CUID 永久锁死（强烈建议保持开启）",
                            checked = s.confirmFullLockCuid,
                            onCheckedChange = viewModel::setConfirmFullLockCuid,
                        )
                    }
                }
            }
        }

        // 2. Workflow Preferences
        ElevatedCard(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("写卡与拍摄偏好", style = MaterialTheme.typography.titleMedium)

                Text("默认每卷写入标签数", style = MaterialTheme.typography.labelMedium)
                SegmentedPillToggle(
                    options = listOf(2 to "双标 (2片 · 正反双面)", 1 to "单标 (1片)"),
                    selected = s.defaultTagCount,
                    onSelect = viewModel::setDefaultTagCount,
                )

                HorizontalDivider()

                SettingsSwitchRow(
                    title = "1-Dump 稀缺色卡允许同卷镜像",
                    subtitle = "仅 1 个原始 UID 的色卡默认降级单标；开启后允许在单卷正反两面写同一 UID（严禁用于第 2 卷续打）",
                    checked = s.allowSameSpoolMirror,
                    onCheckedChange = viewModel::setAllowSameSpoolMirror,
                )

                SettingsSwitchRow(
                    title = "震动反馈",
                    subtitle = "贴卡接触、第 1 片完成、整卷完成及异常时震动提示",
                    checked = s.hapticsEnabled,
                    onCheckedChange = viewModel::setHapticsEnabled,
                )

                SettingsSwitchRow(
                    title = "音效提示",
                    subtitle = "写卡成功与异常时播放简短提示音",
                    checked = s.soundEnabled,
                    onCheckedChange = viewModel::setSoundEnabled,
                )

                SettingsSwitchRow(
                    title = "拍摄界面默认开启补光灯",
                    subtitle = "补光灯可统一色温稳定 CIELAB 取色；也可在拍摄界面一键切换",
                    checked = s.torchDefaultOn,
                    onCheckedChange = viewModel::setTorchDefaultOn,
                )
            }
        }

        // 3. Offline Catalog & Hardware Diagnostics & Licenses
        ElevatedCard(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("离线库、NFC 诊断与开源许可", style = MaterialTheme.typography.titleMedium)

                val (hwLabel, hwTone) = when (nfcHardwareSupport) {
                    NfcHardwareSupport.CONFIRMED_MIFARE -> "已声明支持 MIFARE Classic" to BadgeTone.SAFE
                    NfcHardwareSupport.UNCONFIRMED_UNTIL_TAP -> "就绪（首次贴卡时自动检测 MIFARE 能力）" to BadgeTone.INFO
                    NfcHardwareSupport.NFC_DISABLED -> "系统 NFC 当前未开启" to BadgeTone.WARN
                    NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE -> "实测不支持 MIFARE Classic 1K 硬件" to BadgeTone.DANGER
                    NfcHardwareSupport.NO_NFC_HARDWARE -> "本机无 NFC 硬件" to BadgeTone.DANGER
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("NFC 硬件状态", style = MaterialTheme.typography.bodyMedium)
                    StatusPill(text = hwLabel, tone = hwTone)
                }

                if (s.unsupportedMifareHardware) {
                    OutlinedButton(
                        onClick = {
                            viewModel.clearCachedUnsupportedMifareFlag()
                            onRefreshNfcSupport()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("清除硬件不支持缓存并重新检测")
                    }
                }

                HorizontalDivider()

                state.stats?.let { st ->
                    Text(
                        text = "离线色卡库：${st.variantCount} 种官方色卡 · ${st.dumpCount} 份有效 Dump（含 ${st.totalNaturalPairs} 对原厂双标配对，${st.singleDumpVariantCount} 个单卡色卡）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "上游提交: ${st.upstreamCommit} · 构建时间: ${st.builtAt}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Text(
                    text = "应用源码与打包脚本采用 Apache-2.0 许可；内置 assets/rfid/ 离线数据包源于 queengooborg/Bambu-Lab-RFID-Library（GPLv3 独立数据集合）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            legalDialogTitle = "上游数据源说明 (UPSTREAM_NOTICE)"
                            legalDialogBody = state.upstreamNotice.ifBlank {
                                "Data sourced from queengooborg/Bambu-Lab-RFID-Library (GPLv3)."
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("查看数据源声明")
                    }
                    OutlinedButton(
                        onClick = {
                            legalDialogTitle = "GPLv3 RFID 数据集许可"
                            legalDialogBody = state.rfidLicenseText.ifBlank {
                                "GNU GENERAL PUBLIC LICENSE Version 3 — see upstream repository."
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("查看 GPLv3 许可")
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    legalDialogTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { legalDialogTitle = null },
            title = { Text(title) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = legalDialogBody,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { legalDialogTitle = null }) {
                    Text("关闭")
                }
            },
        )
    }
}

@Composable
private fun TagModeOptionCard(
    selected: Boolean,
    title: String,
    badgeText: String,
    badgeTone: BadgeTone,
    description: String,
    onClick: () -> Unit,
) {
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(if (selected) 1.5.dp else 1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                StatusPill(text = badgeText, tone = badgeTone)
            }
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CuidAclRadioRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
