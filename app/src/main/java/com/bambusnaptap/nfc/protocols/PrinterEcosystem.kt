// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols

import androidx.annotation.StringRes
import com.bambusnaptap.R

enum class TagChipFamily(@StringRes val badgeRes: Int) {
    MIFARE_CLASSIC_1K(R.string.chip_mifare),
    NTAG_21X(R.string.chip_ntag),
    ISO_15693_NFCV(R.string.chip_nfcv),
}

/** Stable IDs are shared by preferences and Room. Never persist ordinals or localized labels. */
enum class PrinterEcosystem(
    val id: String,
    val chipFamily: TagChipFamily,
    @StringRes val displayNameRes: Int,
    @StringRes val badgeRes: Int,
    @StringRes val chipHintRes: Int,
    @StringRes val descriptionRes: Int,
    val supportsFreeWrite: Boolean = true,
    val supportsDualTag: Boolean = false,
    val requiresUidChange: Boolean = false,
    val supportsRemainingWeight: Boolean = false,
    val isReadOnlyOnStockFirmware: Boolean = false,
    val isOpenStandard: Boolean = false,
) {
    AMS_COMPATIBLE(
        "AMS_COMPATIBLE", TagChipFamily.MIFARE_CLASSIC_1K,
        R.string.protocol_ams, R.string.badge_ams, R.string.media_ams, R.string.desc_ams,
        supportsFreeWrite = false, supportsDualTag = true, requiresUidChange = true,
    ),
    CREALITY_CFS(
        "CREALITY_CFS", TagChipFamily.MIFARE_CLASSIC_1K,
        R.string.protocol_cfs, R.string.badge_cfs, R.string.media_classic, R.string.desc_cfs,
        supportsDualTag = true,
    ),
    ANYCUBIC_ACE(
        "ANYCUBIC_ACE", TagChipFamily.NTAG_21X,
        R.string.protocol_ace, R.string.badge_ace, R.string.media_ntag, R.string.desc_ace,
    ),
    QIDI_BOX(
        "QIDI_BOX", TagChipFamily.MIFARE_CLASSIC_1K,
        R.string.protocol_qidi, R.string.badge_qidi, R.string.media_qidi, R.string.desc_qidi,
    ),
    ELEGOO(
        "ELEGOO", TagChipFamily.NTAG_21X,
        R.string.protocol_elegoo, R.string.protocol_elegoo, R.string.media_elegoo, R.string.desc_elegoo,
    ),
    SNAPMAKER_U1(
        "SNAPMAKER_U1", TagChipFamily.MIFARE_CLASSIC_1K,
        R.string.protocol_u1, R.string.badge_u1, R.string.chip_mifare, R.string.desc_u1,
        supportsFreeWrite = false, isReadOnlyOnStockFirmware = true,
    ),
    OPEN_PRINT_TAG(
        "OPEN_PRINT_TAG", TagChipFamily.ISO_15693_NFCV,
        R.string.protocol_opt, R.string.protocol_opt, R.string.media_nfcv, R.string.desc_opt,
        supportsRemainingWeight = true, isOpenStandard = true,
    ),
    OPEN_TAG_3D(
        "OPEN_TAG_3D", TagChipFamily.NTAG_21X,
        R.string.protocol_ot3d, R.string.protocol_ot3d, R.string.media_ot3d, R.string.desc_ot3d,
        isOpenStandard = true,
    ),
    OPEN_SPOOL(
        "OPEN_SPOOL", TagChipFamily.NTAG_21X,
        R.string.protocol_spool, R.string.protocol_spool, R.string.media_ntag, R.string.desc_spool,
        isOpenStandard = true,
    ),
    TIGER_TAG(
        "TIGER_TAG", TagChipFamily.NTAG_21X,
        R.string.protocol_tiger, R.string.protocol_tiger, R.string.media_ntag, R.string.desc_tiger,
        isOpenStandard = true,
    );

    val requiresMifareClassic get() = chipFamily == TagChipFamily.MIFARE_CLASSIC_1K

    companion object {
        fun fromId(id: String?): PrinterEcosystem = entries.firstOrNull { it.id == id } ?: AMS_COMPATIBLE
    }
}
