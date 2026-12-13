package com.bambusnaptap.ui.inspector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bambusnaptap.R
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.CuidBlock0SelfTestResult
import com.bambusnaptap.nfc.SectorHealth
import com.bambusnaptap.nfc.TagClassification
import com.bambusnaptap.nfc.TagProbeResult
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.ProtocolAdapterRegistry
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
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
import com.bambusnaptap.ui.i18n.NfcStrings
import com.bambusnaptap.ui.i18n.asString
import com.bambusnaptap.ui.i18n.bilingualTitle
import com.bambusnaptap.ui.i18n.isChineseLocale
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular

/**
 * HarmonyOS NEXT Tag Inspector & CUID Eraser (100% localized EN/ZH).
 */
@Composable
fun InspectorScreen(
    viewModel: InspectorViewModel,
    onCloneVariantToNewTag: (FilamentVariant) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = HarmonyTheme.colors
    val isZh = isChineseLocale()
    val protocol = state.ecosystem
    val ams = protocol == PrinterEcosystem.AMS_COMPATIBLE
    val available = ProtocolAdapterRegistry.default.isRegistered(protocol)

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
                                PendingInspectorAction.WIPE_TO_BLANK ->
                                    stringResource(R.string.inspector_wait_wipe, state.armedUidHex.orEmpty())
                                PendingInspectorAction.RESTORE_UNLOCKED_878787 ->
                                    stringResource(R.string.inspector_wait_restore, state.armedUidHex.orEmpty())
                                PendingInspectorAction.INSPECT_ONLY ->
                                    stringResource(if (available) R.string.inspector_wait_scan else protocol.displayNameRes)
                            },
                            style = MaterialTheme.typography.titleMedium.tabular(),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = when {
                                !available -> stringResource(R.string.protocol_unavailable, stringResource(protocol.badgeRes))
                                ams -> stringResource(R.string.inspector_header_subtitle)
                                else -> stringResource(protocol.chipHintRes)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }

                if (!ams) {
                    if (available) StatusPill(stringResource(protocol.badgeRes), BadgeTone.INFO)
                    return@Column
                }
                HarmonyHairlineDivider(horizontalInset = 0.dp)

                if (state.pendingAction != PendingInspectorAction.INSPECT_ONLY) {
                    HarmonyOutlineButton(
                        text = stringResource(R.string.inspector_cancel_pending),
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
                            text = stringResource(R.string.inspector_toggle_selftest),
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
                        text = banner.title.asString(),
                        style = MaterialTheme.typography.titleSmall.tabular(),
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = banner.body.asString(),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = colors.textPrimary,
                    )
                    if (state.reclaimableWipedUid != null) {
                        HarmonyPrimaryButton(
                            text = stringResource(
                                R.string.inspector_reclaim_wiped_btn,
                                state.reclaimableWipedUid!!,
                            ),
                            onClick = viewModel::reclaimWipedUidInLedger,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // 3. Top-Level Leaky-CUID Danger Banner (unmistakable RED alert right above Tag Details / Filament Card)
        state.decodedTag?.let { UnifiedTagDetails(it) }
        val probe = state.probe.takeIf { ams }
        if (probe != null && state.selfTest == CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING) {
            LeakyCuidInspectorBanner(
                canWipe = viewModel.isWipable(probe.classification),
                isLocked07878F = probe.classification == TagClassification.BAMBU_LOCKED_07878F,
                isInspectIdle = state.pendingAction == PendingInspectorAction.INSPECT_ONLY,
                onWipeToBlank = viewModel::armWipeToBlank,
            )
        }

        // 4. Decoded Tag Details
        if (probe != null) {
            val ledgerSummary = state.ledgerMatch?.let { (spool, alloc) ->
                val statusLabel = stringResource(
                    if (spool.status == "ACTIVE") R.string.inspector_ledger_status_active
                    else R.string.inspector_ledger_status_reclaimed,
                )
                stringResource(R.string.inspector_ledger_summary, statusLabel, alloc.side, spool.accessMode)
            }
            Column {
                HarmonySubHeader(stringResource(R.string.inspector_section_details))
                TagProbeDetailCard(
                    probe = probe,
                    isZh = isZh,
                    selfTest = state.selfTest,
                    matchedVariant = state.matchedVariant,
                    matchedVariantWritable = state.matchedVariantWritable,
                    canImportGenuineDump = state.canImportGenuineDump,
                    isAlreadyInDumpPool = state.isAlreadyInDumpPool,
                    isImportingDump = state.isImportingDump,
                    ledgerSummary = ledgerSummary,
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
    isZh: Boolean,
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
    val (classLabelRes, classTone) = NfcStrings.tagClassificationBadge(probe.classification)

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
                    StatusPill(stringResource(PrinterEcosystem.AMS_COMPATIBLE.badgeRes), BadgeTone.INFO)
                    StatusPill(text = stringResource(classLabelRes), tone = classTone)
                    if (isAlreadyInDumpPool) {
                        StatusPill(
                            text = stringResource(R.string.inspector_badge_already_in_pool),
                            tone = BadgeTone.SAFE,
                        )
                    }
                    ledgerSummary?.let {
                        StatusPill(text = it, tone = BadgeTone.INFO)
                    }
                }
            }

            // CUID Block-0 Self-Test Verdict
            when (selfTest) {
                CuidBlock0SelfTestResult.PASSED_AMS_SAFE -> {
                    StatusPill(text = stringResource(R.string.inspector_selftest_passed), tone = BadgeTone.SAFE)
                }
                CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING -> {
                    StatusPill(text = stringResource(R.string.inspector_selftest_leaky), tone = BadgeTone.DANGER)
                }
                CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR -> {
                    StatusPill(text = stringResource(R.string.inspector_selftest_inconclusive), tone = BadgeTone.WARN)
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
                            text = matchedVariant?.bilingualTitle(isZh)
                                ?: "${info?.detailedType.orEmpty()} (${info?.variantId.orEmpty()})",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (info != null) {
                            val nozzlePart = if (info.minHotendC > 0 && info.maxHotendC > 0) {
                                stringResource(R.string.inspector_spec_nozzle, info.minHotendC, info.maxHotendC)
                            } else {
                                null
                            }
                            val bedPart = if (info.bedTempC > 0) {
                                stringResource(R.string.inspector_spec_bed, info.bedTempC)
                            } else {
                                null
                            }
                            val thermalSpec = listOfNotNull(
                                nozzlePart,
                                bedPart,
                                info.spoolWeightG.takeIf { it > 0 }?.let { "${it}g" },
                                info.filamentLengthM.takeIf { it > 0 }?.let { "${it}m" },
                            ).joinToString(" · ")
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
                                    color = colors.textSecondary,
                                )
                            }
                            if (info.trayUidHex.isNotBlank()) {
                                Text(
                                    text = "tray_uid: ${info.trayUidHex}",
                                    style = MaterialTheme.typography.labelSmall.tabular(monospace = true),
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }

            // 16-Sector Health Grid (HarmonyOS clean 4×4 matrix)
            if (probe.sectorHealth.isNotEmpty()) {
                HarmonyHairlineDivider(horizontalInset = 0.dp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.inspector_sector_grid_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                    if (probe.primaryAccessMode == AccessBitMode.CUID_REUSABLE_8F0787) {
                        val keyBPlaintextOk = probe.sectorHealth.all { it.keyBReadableMatch == true }
                        Text(
                            text = stringResource(
                                if (keyBPlaintextOk) R.string.inspector_8f_note_ok
                                else R.string.inspector_8f_note_check,
                            ),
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
                if (canImportGenuineDump && matchedVariant != null) {
                    HarmonyPrimaryButton(
                        text = stringResource(
                            if (isImportingDump) R.string.inspector_import_busy
                            else R.string.inspector_import_cta,
                        ),
                        onClick = onImportGenuineDump,
                        enabled = !isImportingDump,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val isLeakyCuid = selfTest == CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING
                if (matchedVariant != null && matchedVariantWritable) {
                    if (canImportGenuineDump || isLeakyCuid) {
                        HarmonySecondaryButton(
                            text = stringResource(R.string.inspector_clone_cta),
                            onClick = onCloneVariant,
                            tinted = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        HarmonyPrimaryButton(
                            text = stringResource(R.string.inspector_clone_cta),
                            onClick = onCloneVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (probe.classification == TagClassification.BAMBU_UNLOCKED_RECOVERY) {
                    HarmonyWarningButton(
                        text = stringResource(R.string.inspector_restore_87_cta),
                        onClick = onRestoreUnlocked,
                        isAlertTone = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (canWipe) {
                    HarmonyOutlineButton(
                        text = stringResource(R.string.inspector_wipe_cta),
                        onClick = onWipeToBlank,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (probe.classification == TagClassification.BAMBU_LOCKED_07878F) {
                    StatusPill(text = stringResource(R.string.inspector_locked_07_note), tone = BadgeTone.DANGER)
                }
            }
        }
    }
}

@Composable
private fun LeakyCuidInspectorBanner(
    canWipe: Boolean,
    isLocked07878F: Boolean,
    isInspectIdle: Boolean,
    onWipeToBlank: () -> Unit,
) {
    val colors = HarmonyTheme.colors
    // Keep destructive actions legible with white text in both themes.
    val dangerButtonBg = if (colors.isDark) Color(0xFFD13222) else colors.warningText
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
                    text = stringResource(R.string.inspector_leaky_danger_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.warningText,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = stringResource(R.string.inspector_leaky_danger_body),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
            )
            if (canWipe && isInspectIdle) {
                HarmonyPrimaryButton(
                    text = stringResource(R.string.inspector_leaky_danger_wipe_cta),
                    onClick = onWipeToBlank,
                    containerColor = dangerButtonBg,
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (isLocked07878F) {
                Text(
                    text = stringResource(R.string.inspector_leaky_danger_locked_note),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.warningText,
                )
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

internal fun signatureBadge(status: String?) = when (status) {
    "VALID" -> R.string.protocol_rsa_valid to BadgeTone.SAFE
    "INVALID" -> R.string.protocol_rsa_invalid to BadgeTone.DANGER
    "UNSIGNED" -> R.string.protocol_rsa_unsigned to BadgeTone.WARN
    else -> R.string.protocol_rsa_unknown to BadgeTone.NEUTRAL
}

@Composable
internal fun UnifiedTagDetails(tag: UnifiedDecodedTag) {
    val colors = HarmonyTheme.colors
    Column {
        HarmonySubHeader(stringResource(R.string.inspector_section_details))
        HarmonyCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(stringResource(tag.ecosystem.badgeRes), BadgeTone.INFO)
                    StatusPill(tag.techLabel, BadgeTone.NEUTRAL)
                    if (tag.ecosystem.isReadOnlyOnStockFirmware) {
                        StatusPill(stringResource(R.string.protocol_read_only), BadgeTone.NEUTRAL)
                    }
                    if (tag.ecosystem == PrinterEcosystem.SNAPMAKER_U1) {
                        val (label, tone) = signatureBadge(tag.extraFields["rsaSignature"])
                        StatusPill(stringResource(label), tone)
                    }
                }
                Text(
                    stringResource(R.string.write_uid_prefix, tag.uidHex),
                    style = MaterialTheme.typography.titleMedium.tabular(monospace = true),
                )
                val name = listOfNotNull(tag.brandName, tag.materialType, tag.detailedType)
                    .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                if (name.isNotEmpty()) Text(name, style = MaterialTheme.typography.titleMedium)
                if (tag.colorHexes.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SwatchPreview(tag.colorHexes, showFinishTag = false)
                        Text(
                            tag.colorHexes.joinToString(" · "),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall.tabular(monospace = true),
                        )
                    }
                }
            }
        }
    }
    val rows = mutableListOf<Pair<String, String>>()
    tag.spoolWeightG?.let { rows += stringResource(R.string.protocol_weight) to it.toString() }
    tag.remainingWeightG?.let { rows += stringResource(R.string.protocol_remaining) to it.toString() }
    tag.minHotendC?.let { rows += stringResource(R.string.protocol_min_hotend) to "$it °C" }
    tag.maxHotendC?.let { rows += stringResource(R.string.protocol_max_hotend) to "$it °C" }
    tag.bedTempC?.let { rows += stringResource(R.string.protocol_bed) to "$it °C" }
    tag.diameterMm?.let { rows += stringResource(R.string.protocol_diameter) to "$it mm" }
    tag.filamentLengthM?.let { rows += stringResource(R.string.protocol_length) to "$it m" }
    tag.serialOrTrayId?.let { rows += stringResource(R.string.protocol_serial) to it }
    rows += tag.extraFields.filterKeys { it != "rsaSignature" }.toList()
    if (rows.isNotEmpty()) {
        Column {
            HarmonySubHeader(stringResource(R.string.protocol_details))
            HarmonyCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                rows.forEachIndexed { index, (key, value) ->
                    if (index > 0) HarmonyHairlineDivider()
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            key,
                            modifier = Modifier.padding(end = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                        Text(value, style = MaterialTheme.typography.titleSmall.tabular(), color = colors.textPrimary)
                    }
                }
            }
        }
    }
}
