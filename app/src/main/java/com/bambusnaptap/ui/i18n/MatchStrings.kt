package com.bambusnaptap.ui.i18n

import com.bambusnaptap.R
import com.bambusnaptap.domain.ImportDumpErrorKind
import com.bambusnaptap.domain.MatchCandidate
import com.bambusnaptap.domain.MatchReasonKind
import com.bambusnaptap.domain.StickyToken

/**
 * Maps pure-JVM domain enums (`MatchReasonKind`, `ImportDumpErrorKind`) and bilingual
 * `StickyToken` labels to reactive Android `R.string.*` resources.
 */
object MatchStrings {

    fun pillLabel(pill: StickyToken, isZh: Boolean): String =
        if (isZh) pill.displayLabel else pill.displayLabelEn

    fun matchReason(candidate: MatchCandidate): UiText {
        val de = candidate.deltaE ?: 0.0
        return when (candidate.reasonKind) {
            MatchReasonKind.EXACT_CODE -> UiText.Res(R.string.match_reason_exact_code)
            MatchReasonKind.OCR_ONLY_MAT_COLOR -> UiText.Res(R.string.match_reason_ocr_only_mat_color)
            MatchReasonKind.OCR_ONLY_MAT -> UiText.Res(R.string.match_reason_ocr_only_mat)
            MatchReasonKind.OCR_ONLY_GENERIC -> UiText.Res(R.string.match_reason_ocr_only_generic)
            MatchReasonKind.STICKER_PRIORITY_MAT_COLOR -> UiText.Res(R.string.match_reason_sticker_mat_color)
            MatchReasonKind.STICKER_PRIORITY_MAT -> UiText.Res(R.string.match_reason_sticker_mat)
            MatchReasonKind.STICKER_PRIORITY_COLOR -> UiText.Res(R.string.match_reason_sticker_color)
            MatchReasonKind.COLOR_ONLY_DUAL -> UiText.Res(R.string.match_reason_color_only_dual, de)
            MatchReasonKind.COLOR_ONLY -> UiText.Res(R.string.match_reason_color_only, de)
            MatchReasonKind.FUSION_DUAL_MAT -> UiText.Res(R.string.match_reason_fusion_dual_mat, de)
            MatchReasonKind.FUSION_DUAL -> UiText.Res(R.string.match_reason_fusion_dual, de)
            MatchReasonKind.FUSION_MAT_COLOR -> UiText.Res(R.string.match_reason_fusion_mat_color, de)
            MatchReasonKind.FUSION_MAT -> UiText.Res(R.string.match_reason_fusion_mat, de)
            MatchReasonKind.FUSION_COLOR -> UiText.Res(R.string.match_reason_fusion_color, de)
            MatchReasonKind.FUSION_GENERIC -> UiText.Res(R.string.match_reason_fusion_generic, de)
            MatchReasonKind.FALLBACK -> UiText.Res(R.string.match_reason_fallback)
        }
    }

    fun importErrorBody(kind: ImportDumpErrorKind): UiText = when (kind) {
        ImportDumpErrorKind.STORAGE_NOT_INITIALIZED -> UiText.Res(R.string.import_err_storage_uninit)
        ImportDumpErrorKind.INVALID_LENGTH -> UiText.Res(R.string.import_err_invalid_length)
        ImportDumpErrorKind.INVALID_BCC -> UiText.Res(R.string.import_err_invalid_bcc)
        ImportDumpErrorKind.INVALID_SAK -> UiText.Res(R.string.import_err_invalid_sak)
        ImportDumpErrorKind.INVALID_ATQA -> UiText.Res(R.string.import_err_invalid_atqa)
        ImportDumpErrorKind.BLANK_CORE_BLOCK -> UiText.Res(R.string.import_err_blank_core)
        ImportDumpErrorKind.BLANK_RSA_SIGNATURE -> UiText.Res(R.string.import_err_blank_rsa)
    }
}
