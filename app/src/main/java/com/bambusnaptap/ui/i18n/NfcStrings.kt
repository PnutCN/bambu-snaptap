package com.bambusnaptap.ui.i18n

import androidx.annotation.StringRes
import com.bambusnaptap.R
import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.NfcErrorCode
import com.bambusnaptap.nfc.NfcErrorDetail
import com.bambusnaptap.nfc.NfcHardwareSupport
import com.bambusnaptap.nfc.TagClassification
import com.bambusnaptap.nfc.TagTargetType
import com.bambusnaptap.nfc.WriteOutcome
import com.bambusnaptap.nfc.WritePhase
import com.bambusnaptap.nfc.WriteProgress
import com.bambusnaptap.ui.components.BadgeTone

/**
 * Maps all structured `com.bambusnaptap.nfc` enums and outcomes to localized `R.string.*` resources,
 * ensuring English/Chinese UI NEVER interpolates raw internal diagnostic messages from `com.bambusnaptap.nfc`.
 */
object NfcStrings {

    @StringRes
    fun accessModeShortLabelRes(tagType: TagTargetType, mode: AccessBitMode): Int = when {
        tagType == TagTargetType.FUID -> R.string.mode_short_fuid_878787
        mode == AccessBitMode.CUID_REUSABLE_8F0787 -> R.string.mode_short_cuid_8f0787
        mode == AccessBitMode.CUID_FULL_LOCK_07878F -> R.string.mode_short_cuid_07878f
        else -> R.string.mode_short_cuid_878787
    }

    fun hardwareStatusBadge(support: NfcHardwareSupport): Pair<Int, BadgeTone> = when (support) {
        NfcHardwareSupport.CONFIRMED_MIFARE -> R.string.settings_hw_confirmed to BadgeTone.SAFE
        NfcHardwareSupport.UNCONFIRMED_UNTIL_TAP -> R.string.settings_hw_unconfirmed to BadgeTone.INFO
        NfcHardwareSupport.NFC_DISABLED -> R.string.settings_hw_disabled to BadgeTone.WARN
        NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE -> R.string.settings_hw_unsupported to BadgeTone.DANGER
        NfcHardwareSupport.NO_NFC_HARDWARE -> R.string.settings_hw_no_nfc to BadgeTone.DANGER
    }

    fun tagClassificationBadge(classification: TagClassification): Pair<Int, BadgeTone> = when (classification) {
        TagClassification.BLANK_FACTORY -> R.string.tag_class_blank to BadgeTone.SAFE
        TagClassification.BAMBU_ORIGINAL_878787 -> R.string.tag_class_bambu_878787 to BadgeTone.SAFE
        TagClassification.BAMBU_REUSABLE_8F0787 -> R.string.tag_class_cuid_8f0787 to BadgeTone.WARN
        TagClassification.BAMBU_LOCKED_07878F -> R.string.tag_class_cuid_07878f to BadgeTone.DANGER
        TagClassification.BAMBU_UNLOCKED_RECOVERY -> R.string.tag_class_unlocked_recovery to BadgeTone.WARN
        TagClassification.PARTIAL_TEAR -> R.string.tag_class_partial_tear to BadgeTone.WARN
        TagClassification.FOREIGN_OR_LOCKED -> R.string.tag_class_foreign to BadgeTone.DANGER
        TagClassification.UNSUPPORTED_TAG_TYPE -> R.string.tag_class_unsupported to BadgeTone.DANGER
    }

    fun writeProgressMessage(progress: WriteProgress?): UiText {
        if (progress == null) return UiText.Res(R.string.write_phase_communicating)
        return when (progress.phase) {
            WritePhase.IDLE -> UiText.Res(R.string.write_phase_communicating)
            WritePhase.PRECHECK -> UiText.Res(R.string.write_phase_precheck)
            WritePhase.WIPING_CUID -> UiText.Res(R.string.write_phase_wiping, progress.completedUnits, progress.totalUnits)
            WritePhase.WRITING_DATA_BLOCKS -> UiText.Res(R.string.write_phase_data_blocks, progress.completedUnits, progress.totalUnits)
            WritePhase.WRITING_BLOCK_0 -> {
                val uid = progress.targetUidHex
                if (!uid.isNullOrBlank()) UiText.Res(R.string.write_phase_block0, uid)
                else UiText.Res(R.string.write_phase_block0_generic)
            }
            WritePhase.PENDING_RE_TAP_FINISH -> UiText.Res(R.string.write_retap_title)
            WritePhase.LOCKING_TRAILERS -> UiText.Res(R.string.write_phase_locking, progress.completedUnits, progress.totalUnits)
            WritePhase.VERIFYING_AND_SELF_TEST -> UiText.Res(R.string.write_phase_verifying)
            WritePhase.COMPLETED -> UiText.Res(R.string.write_phase_completed)
        }
    }

    fun tearMessage(outcome: WriteOutcome.TearInterrupted): UiText = when (outcome.phase) {
        WritePhase.WRITING_DATA_BLOCKS -> UiText.Res(
            R.string.write_tear_data_blocks,
            outcome.completedUnits,
            outcome.totalUnits,
        )
        WritePhase.WRITING_BLOCK_0 -> UiText.Res(R.string.write_tear_block0)
        WritePhase.LOCKING_TRAILERS -> UiText.Res(
            R.string.write_tear_locking,
            outcome.completedUnits,
            outcome.totalUnits,
        )
        WritePhase.VERIFYING_AND_SELF_TEST -> UiText.Res(R.string.write_tear_verifying)
        else -> UiText.Res(R.string.write_tear_generic)
    }

    fun errorTitle(code: NfcErrorCode): UiText = when (code) {
        NfcErrorCode.PERMANENTLY_LOCKED_07878F -> UiText.Res(R.string.nfc_err_title_perm_locked)
        NfcErrorCode.FOREIGN_OR_LOCKED_TAG -> UiText.Res(R.string.nfc_err_title_foreign)
        NfcErrorCode.GENUINE_READONLY_BLOCK0 -> UiText.Res(R.string.nfc_err_title_readonly_b0)
        NfcErrorCode.VERIFY_MISMATCH -> UiText.Res(R.string.nfc_err_title_verify_mismatch)
        NfcErrorCode.RF_IO_ERROR -> UiText.Res(R.string.nfc_err_title_rf_io)
        NfcErrorCode.UNSUPPORTED_TAG_TYPE -> UiText.Res(R.string.nfc_err_title_unsupported_tag)
        NfcErrorCode.UNSUPPORTED_MIFARE_HARDWARE -> UiText.Res(R.string.nfc_err_title_unsupported_hw)
        NfcErrorCode.INVALID_DUMP_BCC_OR_HEADER -> UiText.Res(R.string.nfc_err_title_invalid_payload)
    }

    fun errorBody(
        code: NfcErrorCode,
        detail: NfcErrorDetail,
        sector: Int? = null,
        blockInSector: Int? = null,
        expectedMode: AccessBitMode? = null,
    ): UiText = when (detail) {
        NfcErrorDetail.INVALID_BLOCK0_HEADER -> UiText.Res(R.string.nfc_err_detail_invalid_block0)
        NfcErrorDetail.INVALID_TRAILER_ACL -> UiText.Res(R.string.nfc_err_detail_invalid_trailer)
        NfcErrorDetail.UNSUPPORTED_TAG_TYPE -> UiText.Res(R.string.nfc_err_body_unsupported_tag)
        NfcErrorDetail.FOREIGN_OR_LOCKED_TAG -> UiText.Res(R.string.nfc_err_body_foreign)
        NfcErrorDetail.PRECHECK_SECTOR_AUTH_FAILED ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_precheck_sector_auth, sector)
            else UiText.Res(R.string.nfc_err_body_foreign)
        NfcErrorDetail.SECTOR0_BAMBU_AUTH_FAILED -> UiText.Res(R.string.nfc_err_detail_sector0_bambu_auth)
        NfcErrorDetail.PERMANENTLY_LOCKED_07878F ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_perm_locked_sector, sector)
            else UiText.Res(R.string.nfc_err_body_perm_locked)
        NfcErrorDetail.GENUINE_READONLY_BLOCK0 -> UiText.Res(R.string.nfc_err_body_readonly_b0)
        NfcErrorDetail.TEAR_RESUME_DATA_MISMATCH ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_tear_data_mismatch, sector)
            else UiText.Res(R.string.nfc_err_body_verify_mismatch)
        NfcErrorDetail.SECTOR0_BLOCK0_MISMATCH -> UiText.Res(R.string.nfc_err_detail_sector0_block0_mismatch)
        NfcErrorDetail.VERIFY_KEY_A_AUTH_FAILED ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_verify_key_a, sector)
            else UiText.Res(R.string.nfc_err_body_verify_mismatch)
        NfcErrorDetail.VERIFY_DATA_BLOCK_MISMATCH ->
            if (sector != null && blockInSector != null) {
                UiText.Res(R.string.nfc_err_detail_verify_data, sector, blockInSector)
            } else {
                UiText.Res(R.string.nfc_err_body_verify_mismatch)
            }
        NfcErrorDetail.VERIFY_TRAILER_ACL_MISMATCH ->
            if (sector != null && expectedMode != null) {
                UiText.Res(R.string.nfc_err_detail_verify_acl, sector, expectedMode.hexCode)
            } else {
                UiText.Res(R.string.nfc_err_body_verify_mismatch)
            }
        NfcErrorDetail.VERIFY_KEY_B_AUTH_FAILED ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_verify_key_b_auth, sector)
            else UiText.Res(R.string.nfc_err_body_verify_mismatch)
        NfcErrorDetail.VERIFY_KEY_B_FIELD_MISMATCH ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_verify_key_b_field, sector)
            else UiText.Res(R.string.nfc_err_body_verify_mismatch)
        NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_wipe_unlock, sector)
            else UiText.Res(R.string.nfc_err_body_wipe_not_allowed)
        NfcErrorDetail.WIPE_UNKNOWN_SECTOR_ACL ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_wipe_unknown_acl, sector)
            else UiText.Res(R.string.nfc_err_body_wipe_not_allowed)
        NfcErrorDetail.WIPE_CLEAR_SECTOR_AUTH_FAILED ->
            if (sector != null) UiText.Res(R.string.nfc_err_detail_wipe_clear_auth, sector)
            else UiText.Res(R.string.nfc_err_body_rf_io)
        NfcErrorDetail.RESTORE_SECTOR0_FAILED -> UiText.Res(R.string.nfc_err_detail_restore_s0)
        NfcErrorDetail.RF_IO_INTERRUPTED -> UiText.Res(R.string.nfc_err_body_rf_io)
        NfcErrorDetail.NFC_STATE_INVALID -> UiText.Res(R.string.nfc_err_detail_nfc_state)
        NfcErrorDetail.GENERIC -> fallbackErrorBody(code)
    }

    private fun fallbackErrorBody(code: NfcErrorCode): UiText = when (code) {
        NfcErrorCode.PERMANENTLY_LOCKED_07878F -> UiText.Res(R.string.nfc_err_body_perm_locked)
        NfcErrorCode.FOREIGN_OR_LOCKED_TAG -> UiText.Res(R.string.nfc_err_body_foreign)
        NfcErrorCode.GENUINE_READONLY_BLOCK0 -> UiText.Res(R.string.nfc_err_body_readonly_b0)
        NfcErrorCode.VERIFY_MISMATCH -> UiText.Res(R.string.nfc_err_body_verify_mismatch)
        NfcErrorCode.RF_IO_ERROR -> UiText.Res(R.string.nfc_err_body_rf_io)
        NfcErrorCode.UNSUPPORTED_TAG_TYPE -> UiText.Res(R.string.nfc_err_body_unsupported_tag)
        NfcErrorCode.UNSUPPORTED_MIFARE_HARDWARE -> UiText.Res(R.string.nfc_err_body_unsupported_hw)
        NfcErrorCode.INVALID_DUMP_BCC_OR_HEADER -> UiText.Res(R.string.nfc_err_body_invalid_payload)
    }
}
