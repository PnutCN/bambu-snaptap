// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

/** NXP NTAG213/215/216 data sheet, sections 8.5 and 10.1. CC reports
 * NDEF space, which is smaller than physical user memory on the 215 and 216. */
enum class NtagChipType(val userPages: IntRange, val ccSize: Int, val versionSize: Int) {
    NTAG213(4..39, 0x12, 0x0F),
    NTAG215(4..129, 0x3E, 0x11),
    NTAG216(4..225, 0x6D, 0x13),
    ULTRALIGHT(4..15, 0x06, 0x0B),
    ULTRALIGHT_EV1_128(4..35, 0x10, 0x0E),
    UNKNOWN(IntRange.EMPTY, 0, 0);

    val userBytes: Int get() = userPages.count() * 4
    val ndefBytes: Int get() = ccSize * 8

    companion object {
        fun fromCapabilityContainer(page3: ByteArray): NtagChipType {
            if (page3.size < 4 || page3[0] != 0xE1.toByte() ||
                page3[1].toInt() and 0xF0 != 0x10
            ) return UNKNOWN
            return entries.firstOrNull { it.ccSize == page3[2].toInt() } ?: UNKNOWN
        }

        fun fromVersion(response: ByteArray): NtagChipType {
            if (response.size != 8 || response[0].toInt() != 0 || response[1].toInt() != 4 ||
                response[7].toInt() != 3
            ) return UNKNOWN
            val chip = entries.firstOrNull { it.versionSize == response[6].toInt() } ?: return UNKNOWN
            val product = response[2].toInt()
            return when (chip) {
                ULTRALIGHT, ULTRALIGHT_EV1_128 -> if (product == 3) chip else UNKNOWN
                else -> if (product == 4 && response[3].toInt() == 2) chip else UNKNOWN
            }
        }
    }
}
