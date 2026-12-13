// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.ui.write

import android.nfc.Tag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bambusnaptap.AppContainer
import com.bambusnaptap.R
import com.bambusnaptap.data.db.AllocationState
import com.bambusnaptap.data.db.SpoolRecordEntity
import com.bambusnaptap.data.db.SpoolStatus
import com.bambusnaptap.data.db.TagAllocationEntity
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.ProtocolAdapterRegistry
import com.bambusnaptap.nfc.toHexUpper
import com.bambusnaptap.ui.components.HarmonyCard
import com.bambusnaptap.ui.components.HarmonyPrimaryButton
import com.bambusnaptap.ui.components.HarmonySubHeader
import com.bambusnaptap.ui.components.SegmentedPillToggle
import com.bambusnaptap.ui.i18n.UiText
import com.bambusnaptap.ui.i18n.asString
import com.bambusnaptap.ui.theme.HarmonyTheme
import com.bambusnaptap.ui.theme.tabular
import java.util.UUID
import kotlinx.coroutines.CancellationException

/** The optional remaining amount may be zero. A blank value leaves it unspecified. */
data class ProtocolWrite(
    val spoolId: String = UUID.randomUUID().toString(),
    val generation: Long = 0,
    val weight: String = "1000",
    val remaining: String = "",
    val count: Int = 1,
    val uids: List<String> = emptyList(),
    val error: UiText? = null,
    val overwrite: MultiProtocolWriteOutcome.RequiresOverwriteConfirmation? = null,
    val armedAtNanos: Long? = null,
) {
    fun clearOverwrite() = copy(overwrite = null, armedAtNanos = null)

    val validWeight: Boolean
        get() {
            val full = weight.toIntOrNull() ?: return false
            return full > 0 && (remaining.isEmpty() || remaining.toIntOrNull()?.let { it in 0..full } == true)
        }
}

internal suspend fun writeProtocolTag(
    container: AppContainer,
    tag: Tag,
    state: TapWriteUiState,
    allowOverwrite: Boolean,
    beforeFirstWrite: () -> Unit,
): ProtocolWrite {
    val protocol = state.settings.selectedEcosystem
    val session = checkNotNull(state.protocolWrite)
    val settings = state.settings
    val variant = checkNotNull(state.variant)
    val feedback = container.feedbackController
    fun failure(message: UiText): ProtocolWrite {
        feedback.onWarningOrError(settings.hapticsEnabled, settings.soundEnabled)
        return session.copy(error = message)
    }
    if (session.uids.any { it.equals(tag.id.toHexUpper(), ignoreCase = true) }) {
        return failure(UiText.Res(R.string.protocol_next))
    }
    val config = MultiProtocolWriteConfig(
        ecosystem = protocol,
        variant = variant,
        customWeightG = session.weight.toIntOrNull(),
        remainingWeightG = session.remaining.toIntOrNull(),
        serialNumber = session.spoolId,
        dualTagCount = session.count,
        allowOverwriteNonBlank = allowOverwrite,
        beforeFirstWrite = beforeFirstWrite,
    )
    feedback.onTagContact(settings.hapticsEnabled)
    val result = ProtocolAdapterRegistry.default.write(tag, config)
    when (result) {
        is MultiProtocolWriteOutcome.RequiresOverwriteConfirmation -> {
            feedback.onWarningOrError(settings.hapticsEnabled, settings.soundEnabled)
            return session.copy(overwrite = result, error = null)
        }
        is MultiProtocolWriteOutcome.Error ->
            return failure(result.detail?.let { UiText.Plain(it) } ?: UiText.Res(R.string.protocol_write_failed))
        MultiProtocolWriteOutcome.ReadOnlyStockProtocol -> return failure(UiText.Res(protocol.descriptionRes))
        MultiProtocolWriteOutcome.UnsupportedChipForProtocol ->
            return failure(UiText.Res(R.string.protocol_wrong_chip, UiText.Res(protocol.chipHintRes)))
        is MultiProtocolWriteOutcome.Success -> {
            val now = System.currentTimeMillis()
            val uid = result.uidHex.uppercase()
            val updated = session.copy(uids = session.uids + uid, error = null)
            try {
                container.database.spoolLedgerDao().recordProtocolTag(
                    SpoolRecordEntity(
                        spoolId = session.spoolId,
                        variantId = variant.id,
                        status = SpoolStatus.ACTIVE,
                        tagCount = updated.uids.size,
                        accessMode = "",
                        createdAt = now,
                        protocolId = protocol.id,
                    ),
                    TagAllocationEntity(
                        spoolId = session.spoolId,
                        side = updated.uids.size,
                        dumpIndex = -1,
                        uidHex = uid,
                        trayGroupId = 0,
                        weightG = session.weight.toInt(),
                        state = AllocationState.WRITTEN,
                        writtenAt = now,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Never invite a blind retry after a verified RF write.
                return updated.copy(count = updated.uids.size, error = UiText.Res(R.string.protocol_ledger_failed))
            }
            if (updated.uids.size == session.count) feedback.onSpoolComplete(settings.hapticsEnabled, settings.soundEnabled)
            else feedback.onTag1Success(settings.hapticsEnabled, settings.soundEnabled)
            return updated
        }
    }
}

@Composable
internal fun ProtocolWriteCard(
    state: TapWriteUiState,
    onEdit: (ProtocolWrite) -> Unit,
    onOverwrite: (ProtocolWrite, Boolean) -> Unit,
    onDone: () -> Unit,
) {
    val protocol = state.settings.selectedEcosystem
    val session = state.protocolWrite ?: return
    val colors = HarmonyTheme.colors
    val writable = !protocol.isReadOnlyOnStockFirmware
    val available = ProtocolAdapterRegistry.default.isRegistered(protocol)
    val editable = state.canSwitchConfigBeforeFirstWrite
    val prompt = session.overwrite
    if (prompt != null && session.armedAtNanos == null) {
        AlertDialog(
            onDismissRequest = { onOverwrite(session, false) },
            title = { Text(stringResource(R.string.write_overwrite_title)) },
            text = { Text(stringResource(R.string.protocol_overwrite_body, prompt.uidHex, prompt.existingSummary)) },
            confirmButton = {
                TextButton(onClick = { onOverwrite(session, true) }) {
                    Text(stringResource(R.string.write_overwrite_confirm_arm), color = colors.warningText)
                }
            },
            dismissButton = {
                TextButton(onClick = { onOverwrite(session, false) }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
    Column {
        HarmonySubHeader(stringResource(protocol.displayNameRes))
        HarmonyCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(protocol.chipHintRes), style = MaterialTheme.typography.titleMedium.tabular())
                Text(stringResource(protocol.descriptionRes), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                if (protocol.supportsDualTag && writable) {
                    SegmentedPillToggle(
                        options = listOf(1 to stringResource(R.string.protocol_single), 2 to stringResource(R.string.protocol_dual)),
                        selected = session.count,
                        onSelect = { onEdit(session.copy(count = it)) },
                        enabled = editable,
                    )
                }
                if (protocol.supportsRemainingWeight) {
                    WeightField(R.string.protocol_weight, session.weight, editable) { onEdit(session.copy(weight = it)) }
                    WeightField(R.string.protocol_remaining, session.remaining, editable) { onEdit(session.copy(remaining = it)) }
                    if (!session.validWeight) {
                        Text(stringResource(R.string.protocol_weight_error), color = colors.warningText, style = MaterialTheme.typography.bodySmall)
                    }
                }
                session.uids.forEachIndexed { index, uid ->
                    Text(
                        stringResource(R.string.write_complete_tag_row, index + 1, uid),
                        style = MaterialTheme.typography.bodyMedium.tabular(monospace = true),
                    )
                }
                session.error?.let { Text(it.asString(), color = colors.warningText, style = MaterialTheme.typography.bodyMedium) }
                when {
                    !available -> Text(
                        stringResource(R.string.protocol_unavailable, stringResource(protocol.badgeRes)),
                        color = colors.infoText, style = MaterialTheme.typography.bodyMedium,
                    )
                    state.stage == TapWriteStage.SPOOL_COMPLETE ->
                        HarmonyPrimaryButton(stringResource(R.string.common_done), onDone, Modifier.fillMaxWidth())
                    state.isWriteLocked -> Text(stringResource(R.string.write_writing_title))
                    prompt != null -> {
                        if (session.armedAtNanos != null) {
                            Text(stringResource(R.string.protocol_overwrite_retap, prompt.uidHex), color = colors.warningText)
                            TextButton(onClick = { onOverwrite(session, false) }) { Text(stringResource(R.string.common_cancel)) }
                        }
                    }
                    writable && session.validWeight -> Text(
                        stringResource(R.string.protocol_tap, session.uids.size + 1, session.count),
                        style = MaterialTheme.typography.titleSmall.tabular(), color = colors.infoText,
                    )
                }
            }
        }
    }
}

@Composable
private fun WeightField(label: Int, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { input -> if (input.length <= 9 && input.all { it in '0'..'9' }) onChange(input) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = MaterialTheme.typography.bodyLarge.tabular(),
        shape = RoundedCornerShape(16.dp),
    )
}
