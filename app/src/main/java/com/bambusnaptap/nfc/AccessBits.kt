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

    data class Data48Validation(val valid: Boolean, val reason: String)

    /**
     * Required non-zero core MIFARE blocks `(0, 1, 2, 4, 5, 6, 9, 12)` mapped to `Data48` slot indices
     * `(sector * 3 + blockInSector)` -> `(0, 1, 2, 3, 4, 5, 7, 9)`.
     * Matches `scripts/sync_rfid_library.py` `REQUIRED_NON_BLANK_BLOCKS` verbatim
     * (optional blocks 8, 10, 13, 14 may legitimately be all-zero on authentic older spools).
     */
    private val REQUIRED_CORE_DATA48_SLOTS: List<Pair<Int, Int>> = listOf(
        0 to 0,   // MIFARE Block 0  (UID/Mfr)
        1 to 1,   // MIFARE Block 1  (Variant ID / Material ID)
        2 to 2,   // MIFARE Block 2  (Filament Type)
        4 to 3,   // MIFARE Block 4  (Detailed Filament Type)
        5 to 4,   // MIFARE Block 5  (Primary RGBA / Weight / Diameter)
        6 to 5,   // MIFARE Block 6  (Temps / Drying)
        9 to 7,   // MIFARE Block 9  (Tray UID)
        12 to 9,  // MIFARE Block 12 (Production Date)
    )

    private const val RSA_REGION_START_BYTE = 30 * 16 // Sectors 10..15 data blocks (slots 30..47)
    private const val RSA_REGION_END_BYTE = 48 * 16

    /**
     * Full integrity check for a 768-byte `Data48` payload before accepting a genuine tag readback
     * for local dump import: verifies length, Block 0 (BCC/SAK/ATQA), non-all-zero core blocks
     * `(0, 1, 2, 4, 5, 6, 9, 12)`, and non-all-zero RSA-2048 signature sectors `10..15`.
     */
    fun validateData48Payload(data48: ByteArray): Data48Validation {
        if (data48.size != WritePayload.DATA48_BYTE_SIZE) {
            return Data48Validation(false, "Data48 length must be ${WritePayload.DATA48_BYTE_SIZE} bytes, got ${data48.size}")
        }
        val b0 = validateBlock0(data48.copyOfRange(0, 16))
        if (!b0.valid) {
            return Data48Validation(false, b0.reason)
        }
        for ((mifareBlock, slot) in REQUIRED_CORE_DATA48_SLOTS) {
            val start = slot * 16
            var anyNonZero = false
            for (i in start until start + 16) {
                if (data48[i] != 0.toByte()) {
                    anyNonZero = true
                    break
                }
            }
            if (!anyNonZero) {
                return Data48Validation(false, "Required core block $mifareBlock is all-zero")
            }
        }
        var sigNonZero = false
        for (i in RSA_REGION_START_BYTE until RSA_REGION_END_BYTE) {
            if (data48[i] != 0.toByte()) {
                sigNonZero = true
                break
            }
        }
        if (!sigNonZero) {
            return Data48Validation(false, "RSA-2048 signature region (sectors 10..15) is all-zero")
        }
        return Data48Validation(true, "OK")
    }
}
