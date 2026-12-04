package com.bambusnaptap.nfc

/**
 * Bit-level encoder/decoder and anti-brick complement-nibble validator for MIFARE Classic 1K
 * Sector Trailer bytes 6, 7, 8 (NXP MF1S50YYX_V1 §8.7.1, Tables 6 & 7).
 *
 * Byte 6: [ ~C2_3 ~C2_2 ~C2_1 ~C2_0 | ~C1_3 ~C1_2 ~C1_1 ~C1_0 ]
 * Byte 7: [  C1_3  C1_2  C1_1  C1_0 | ~C3_3 ~C3_2 ~C3_1 ~C3_0 ]
 * Byte 8: [  C3_3  C3_2  C3_1  C3_0 |  C2_3  C2_2  C2_1  C2_0 ]
 */
object AccessBits {

    data class BlockBits(val c1: Int, val c2: Int, val c3: Int) {
        val code: String get() = "$c1$c2$c3"
    }

    data class DecodedAccessBits(
        val validChecksum: Boolean,
        val c1Nibble: Int,
        val c2Nibble: Int,
        val c3Nibble: Int,
        val dataBlock0: BlockBits,
        val dataBlock1: BlockBits,
        val dataBlock2: BlockBits,
        val trailerBlock3: BlockBits,
        val keyBAuthAllowed: Boolean,
        val knownMode: AccessBitMode?,
    )

    fun decode(b6: Byte, b7: Byte, b8: Byte): DecodedAccessBits {
        val u6 = b6.toInt() and 0xFF
        val u7 = b7.toInt() and 0xFF
        val u8 = b8.toInt() and 0xFF

        val invC2 = (u6 ushr 4) and 0x0F
        val invC1 = u6 and 0x0F
        val c1 = (u7 ushr 4) and 0x0F
        val invC3 = u7 and 0x0F
        val c3 = (u8 ushr 4) and 0x0F
        val c2 = u8 and 0x0F

        val valid = ((c1 xor invC1) == 0x0F) &&
            ((c2 xor invC2) == 0x0F) &&
            ((c3 xor invC3) == 0x0F)

        fun blockBits(bit: Int) = BlockBits(
            c1 = (c1 ushr bit) and 1,
            c2 = (c2 ushr bit) and 1,
            c3 = (c3 ushr bit) and 1,
        )

        val t = blockBits(3)
        // NXP MF1S50 Table 6 Note 1: Key B cannot authenticate when Key B is readable by Key A:
        // (0,0,0), (0,1,0), (0,0,1) -> readable; (1,0,0), (1,1,0), (0,1,1), (1,0,1), (1,1,1) -> auth allowed.
        val keyBReadable = (t.c1 == 0 && t.c2 == 0 && t.c3 == 0) ||
            (t.c1 == 0 && t.c2 == 1 && t.c3 == 0) ||
            (t.c1 == 0 && t.c2 == 0 && t.c3 == 1)

        return DecodedAccessBits(
            validChecksum = valid,
            c1Nibble = c1,
            c2Nibble = c2,
            c3Nibble = c3,
            dataBlock0 = blockBits(0),
            dataBlock1 = blockBits(1),
            dataBlock2 = blockBits(2),
            trailerBlock3 = t,
            keyBAuthAllowed = valid && !keyBReadable,
            knownMode = if (valid) AccessBitMode.fromAccessBytes(b6, b7, b8) else null,
        )
    }

    fun isValidChecksum(b6: Byte, b7: Byte, b8: Byte): Boolean = decode(b6, b7, b8).validChecksum

    fun isWhitelistedValidTrailer(trailer16: ByteArray): Boolean {
        if (trailer16.size != 16) return false
        val decoded = decode(trailer16[6], trailer16[7], trailer16[8])
        return decoded.validChecksum && decoded.knownMode != null
    }

    /**
     * Hard pre-flight Block 0 guard: verifies 16-byte length, valid XOR BCC at byte 4,
     * MIFARE Classic 1K SAK (`0x08`) at byte 5, and ATQA (`04 00`) at bytes 6..7.
     */
    fun validateBlock0(block0: ByteArray): Block0Validation {
        if (block0.size != 16) {
            return Block0Validation(false, "Block 0 must be 16 bytes, got ${block0.size}")
        }
        val expectedBcc = (block0[0].toInt() xor block0[1].toInt() xor block0[2].toInt() xor block0[3].toInt()).toByte()
        if (block0[4] != expectedBcc) {
            return Block0Validation(
                false,
                "Invalid BCC: got %02X, expected %02X".format(block0[4].toInt() and 0xFF, expectedBcc.toInt() and 0xFF),
            )
        }
        val sak = block0[5].toInt() and 0xFF
        if (sak != 0x08 && sak != 0x88) {
            return Block0Validation(false, "Unexpected SAK %02X in Block 0 (expected 08)".format(sak))
        }
        val atqa0 = block0[6].toInt() and 0xFF
        val atqa1 = block0[7].toInt() and 0xFF
        if (atqa0 != 0x04 || atqa1 != 0x00) {
            return Block0Validation(false, "Unexpected ATQA %02X %02X in Block 0 (expected 04 00)".format(atqa0, atqa1))
        }
        return Block0Validation(true, "OK")
    }

    data class Block0Validation(val valid: Boolean, val reason: String)
}
