package com.bambusnaptap.nfc

/**
 * Always synthesizes MIFARE Classic Sector Trailers (16 bytes) from HKDF-derived keys and
 * whitelisted, checksum-verified access bits — never writes raw upstream trailer bytes.
 */
object SectorTrailerBuilder {

    fun build(
        keyA: ByteArray,
        mode: AccessBitMode,
        keyB: ByteArray,
        gpb: Byte = AccessBitMode.GPB_BAMBU,
    ): ByteArray {
        require(keyA.size == 6) { "Key A must be 6 bytes" }
        require(keyB.size == 6) { "Key B must be 6 bytes" }
        val ac = mode.accessBytesCopy()
        require(AccessBits.isValidChecksum(ac[0], ac[1], ac[2])) {
            "Refusing to build sector trailer with invalid access-bit checksum: ${mode.hexCode}"
        }
        val trailer = ByteArray(16)
        System.arraycopy(keyA, 0, trailer, 0, 6)
        trailer[6] = ac[0]
        trailer[7] = ac[1]
        trailer[8] = ac[2]
        trailer[9] = gpb
        System.arraycopy(keyB, 0, trailer, 10, 6)
        check(AccessBits.isWhitelistedValidTrailer(trailer)) {
            "Trailer post-build whitelist validation failed"
        }
        return trailer
    }

    fun buildAllForUid(
        uid: ByteArray,
        mode: AccessBitMode,
        gpb: Byte = AccessBitMode.GPB_BAMBU,
    ): List<ByteArray> {
        val keys = BambuHkdf.deriveKeys(uid)
        return List(16) { sector ->
            build(keyA = keys.keyA(sector), mode = mode, keyB = keys.keyB(sector), gpb = gpb)
        }
    }

    fun buildFactoryBlankTrailer(gpb: Byte = AccessBitMode.GPB_BAMBU): ByteArray =
        build(
            keyA = AccessBitMode.KEY_DEFAULT_FF,
            mode = AccessBitMode.FACTORY_BLANK_FF0780,
            keyB = AccessBitMode.KEY_DEFAULT_FF,
            gpb = gpb,
        )

    /**
     * Clean, BCC-valid dummy Block 0 used only when wiping a CUID tag back to blank state.
     * UID = 11 22 33 44, BCC = 44, SAK = 08, ATQA = 04 00.
     */
    fun buildBlankDummyBlock0(): ByteArray {
        val block0 = byteArrayOf(
            0x11, 0x22, 0x33, 0x44,
            0x44, // BCC = 0x11 ^ 0x22 ^ 0x33 ^ 0x44
            0x08, // SAK = MIFARE Classic 1K
            0x04, 0x00, // ATQA = 00 04 LE
            0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
        )
        check(AccessBits.validateBlock0(block0).valid)
        return block0
    }
}
