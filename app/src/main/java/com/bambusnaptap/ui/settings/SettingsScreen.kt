package com.bambusnaptap.ui.settings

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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.R
import com.bambusnaptap.data.CuidAccessMode
import com.bambusnaptap.data.TargetTagType
import com.bambusnaptap.nfc.NfcHardwareSupport
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.ui.components.EcosystemPicker
import com.bambusnaptap.ui.components.EcosystemSetting
import com.bambusnaptap.ui.components.BadgeTone
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonySheetHeader
import com.bambusnaptap.ui.components.HarmonyHairlineDivider
import com.bambusnaptap.ui.components.HarmonySecondaryButton
import com.bambusnaptap.ui.components.HarmonySubHeader
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.components.StatusPill
import com.bambusnaptap.ui.i18n.NfcStrings
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * Iconic HarmonyOS NEXT Grouped Settings layout (100% localized via `R.string.*`):
 * - External `HarmonySubHeader` (`14sp Medium`, `12dp` offset) above each flat `16dp` grouped card
 * - `56dp+` rows separated strictly by `0.5dp` inset `HarmonyHairlineDivider` (never top/bottom)
 * - TalkBack-clean `selectable`/`toggleable` rows, `rememberSaveable` legal dialog + `LazyColumn`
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
    val ams = s.selectedEcosystem == PrinterEcosystem.AMS_COMPATIBLE
    var choosingProtocol by rememberSaveable { mutableStateOf(false) }
    if (choosingProtocol) {
        EcosystemPicker(
            selected = s.selectedEcosystem,
            onSelect = {
                viewModel.setSelectedEcosystem(it)
                choosingProtocol = false
            },
            onDismiss = { choosingProtocol = false },
        )
    }
    var legalDialogKind by rememberSaveable { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        EcosystemSetting(s.selectedEcosystem) { choosingProtocol = true }
        if (ams) {
            // Section 1: NFC Tag Target & Access-Bit Mode
            Column {
                HarmonySubHeader(stringResource(R.string.settings_section_tag_type))
                HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                    TagTypeSettingRow(
                        selected = s.tagType == TargetTagType.FUID,
                        title = stringResource(R.string.settings_fuid_title),
                        badgeText = stringResource(R.string.settings_fuid_badge),
                        badgeTone = BadgeTone.SAFE,
                        subtitle = stringResource(R.string.settings_fuid_sub),
                        onClick = { viewModel.setTagType(TargetTagType.FUID) },
                    )
                    HarmonyHairlineDivider()
                    TagTypeSettingRow(
                        selected = s.tagType == TargetTagType.CUID,
                        title = stringResource(R.string.settings_cuid_title),
                        badgeText = stringResource(R.string.settings_cuid_badge),
                        badgeTone = BadgeTone.WARN,
                        subtitle = stringResource(R.string.settings_cuid_sub),
                        onClick = { viewModel.setTagType(TargetTagType.CUID) },
                    )
                }
            }

            if (s.tagType == TargetTagType.CUID) {
                Column {
                    HarmonySubHeader(stringResource(R.string.settings_section_cuid_acl))
                    HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                        CuidModeRow(
                            selected = s.cuidAccessMode == CuidAccessMode.REUSABLE_8F0787,
                            title = stringResource(R.string.settings_cuid_8f_title),
                            subtitle = stringResource(R.string.settings_cuid_8f_sub),
                            accent = colors.alertText,
                            onClick = { viewModel.setCuidAccessMode(CuidAccessMode.REUSABLE_8F0787) },
                        )
                        HarmonyHairlineDivider()
                        CuidModeRow(
                            selected = s.cuidAccessMode == CuidAccessMode.FULL_LOCK_07878F,
                            title = stringResource(R.string.settings_cuid_07_title),
                            subtitle = stringResource(R.string.settings_cuid_07_sub),
                            accent = colors.warningText,
                            onClick = { viewModel.setCuidAccessMode(CuidAccessMode.FULL_LOCK_07878F) },
                        )
                        HarmonyHairlineDivider()
                        CuidModeRow(
                            selected = s.cuidAccessMode == CuidAccessMode.ORIGINAL_878787,
                            title = stringResource(R.string.settings_cuid_87_title),
                            subtitle = stringResource(R.string.settings_cuid_87_sub),
                            accent = colors.confirmText,
                            onClick = { viewModel.setCuidAccessMode(CuidAccessMode.ORIGINAL_878787) },
                        )
                        if (s.cuidAccessMode == CuidAccessMode.FULL_LOCK_07878F) {
                            HarmonyHairlineDivider()
                            HarmonySwitchRow(
                                title = stringResource(R.string.settings_cuid_07_guard_title),
                                subtitle = stringResource(R.string.settings_cuid_07_guard_sub),
                                checked = s.confirmFullLockCuid,
                                onCheckedChange = viewModel::setConfirmFullLockCuid,
                            )
                        }
                    }
                }
            }
        }

        // Section 2: Workflow Preferences
        Column {
            HarmonySubHeader(stringResource(R.string.settings_section_workflow))
            HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                if (ams) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_default_tag_count),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        SegmentedPillToggle(
                            options = listOf(
                                2 to stringResource(R.string.settings_tag_count_dual),
                                1 to stringResource(R.string.settings_tag_count_single),
                            ),
                            selected = s.defaultTagCount,
                            onSelect = viewModel::setDefaultTagCount,
                        )
                    }
                    HarmonyHairlineDivider()
                    HarmonySwitchRow(
                        title = stringResource(R.string.settings_mirror_title),
                        subtitle = stringResource(R.string.settings_mirror_sub),
                        checked = s.allowSameSpoolMirror,
                        onCheckedChange = viewModel::setAllowSameSpoolMirror,
                    )
                    HarmonyHairlineDivider()
                }
                HarmonySwitchRow(
                    title = stringResource(R.string.settings_haptics_title),
                    subtitle = stringResource(R.string.settings_haptics_sub),
                    checked = s.hapticsEnabled,
                    onCheckedChange = viewModel::setHapticsEnabled,
                )
                HarmonyHairlineDivider()
                HarmonySwitchRow(
                    title = stringResource(R.string.settings_sound_title),
                    subtitle = stringResource(R.string.settings_sound_sub),
                    checked = s.soundEnabled,
                    onCheckedChange = viewModel::setSoundEnabled,
                )
                HarmonyHairlineDivider()
                HarmonySwitchRow(
                    title = stringResource(R.string.settings_torch_title),
                    subtitle = stringResource(R.string.settings_torch_sub),
                    checked = s.torchDefaultOn,
                    onCheckedChange = viewModel::setTorchDefaultOn,
                )
            }
        }

        // Section 3: Diagnostics, Official Catalog Stats & Legal Notices
        Column {
            HarmonySubHeader(stringResource(R.string.settings_section_diag))
            HarmonyCard(contentPadding = PaddingValues(16.dp)) {
                val (hwLabelRes, hwTone) = if (!s.selectedEcosystem.requiresMifareClassic &&
                    nfcHardwareSupport != NfcHardwareSupport.NO_NFC_HARDWARE &&
                    nfcHardwareSupport != NfcHardwareSupport.NFC_DISABLED
                ) R.string.protocol_nfc_ready to BadgeTone.SAFE else NfcStrings.hardwareStatusBadge(nfcHardwareSupport)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_nfc_hw_status),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    StatusPill(text = stringResource(hwLabelRes), tone = hwTone)
                }

                if (s.unsupportedMifareHardware) {
                    Spacer(Modifier.height(10.dp))
                    HarmonySecondaryButton(
                        text = stringResource(R.string.settings_clear_hw_cache),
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
                    val statsText = if (state.importedDumpCount > 0) {
                        stringResource(
                            R.string.settings_catalog_stats_with_import,
                            st.variantCount,
                            st.dumpCount,
                            state.importedDumpCount,
                            st.totalNaturalPairs,
                        )
                    } else {
                        stringResource(
                            R.string.settings_catalog_stats,
                            st.variantCount,
                            st.dumpCount,
                            st.totalNaturalPairs,
                        )
                    }
                    Text(
                        text = statsText,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.settings_catalog_commit, st.upstreamCommit, st.builtAt),
                        style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Text(
                    text = stringResource(R.string.settings_license_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HarmonySecondaryButton(
                        text = stringResource(R.string.settings_btn_upstream_notice),
                        onClick = { legalDialogKind = "notice" },
                        modifier = Modifier.weight(1f),
                    )
                    HarmonySecondaryButton(
                        text = stringResource(R.string.settings_btn_gpl_license),
                        onClick = { legalDialogKind = "gpl" },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    // Bug #22 Fix: rememberSaveable + 32dp HarmonyOS AlertDialog + LazyColumn paragraph viewer
    legalDialogKind?.let { kind ->
        val title = stringResource(
            if (kind == "notice") R.string.settings_dialog_notice_title
            else R.string.settings_dialog_gpl_title,
        )
        val body = if (kind == "notice") {
            // Older generated datasets embed the previous application name in the notice.
            state.upstreamNotice.replace("Bambu SnapTap", stringResource(R.string.app_name))
                .ifBlank { stringResource(R.string.settings_license_summary) }
        } else {
            state.rfidLicenseText.ifBlank { stringResource(R.string.settings_dialog_gpl_title) }
        }
        val paragraphs = remember(body) {
            body.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
        }
        AlertDialog(
            onDismissRequest = { legalDialogKind = null },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.card,
            title = {
                HarmonySheetHeader(
                    title = title,
                    onClose = { legalDialogKind = null },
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
                    Text(
                        text = stringResource(R.string.common_close),
                        color = colors.brand,
                        fontWeight = FontWeight.SemiBold,
                    )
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
