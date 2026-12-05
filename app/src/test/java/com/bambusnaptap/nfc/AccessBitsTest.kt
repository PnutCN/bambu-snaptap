package com.bambusnaptap.nfc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessBitsTest {

    @Test
    fun decode_bambuOriginal_878787() {
        val d = AccessBits.decode(0x87.toByte(), 0x87.toByte(), 0x87.toByte())
        assertTrue(d.validChecksum)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, d.knownMode)
        assertEquals("010", d.dataBlock0.code)
        assertEquals("010", d.dataBlock1.code)
        assertEquals("010", d.dataBlock2.code)
        assertEquals("101", d.trailerBlock3.code)
        assertTrue(d.keyBAuthAllowed)
    }

    @Test
    fun decode_cuidReusable_8F0787() {
        val d = AccessBits.decode(0x8F.toByte(), 0x07.toByte(), 0x87.toByte())
        assertTrue(d.validChecksum)
        assertEquals(AccessBitMode.CUID_REUSABLE_8F0787, d.knownMode)
        assertEquals("010", d.dataBlock0.code)
        assertEquals("010", d.dataBlock1.code)
        assertEquals("010", d.dataBlock2.code)
        assertEquals("001", d.trailerBlock3.code)
        // NXP MF1S50 Table 6 Note 1: Key B is readable by Key A under 001 -> Key B auth disabled
        assertFalse(d.keyBAuthAllowed)
    }

    @Test
    fun decode_cuidFullLock_07878F() {
        val d = AccessBits.decode(0x07.toByte(), 0x87.toByte(), 0x8F.toByte())
        assertTrue(d.validChecksum)
        assertEquals(AccessBitMode.CUID_FULL_LOCK_07878F, d.knownMode)
        assertEquals("010", d.dataBlock0.code)
        assertEquals("010", d.dataBlock1.code)
        assertEquals("010", d.dataBlock2.code)
        assertEquals("111", d.trailerBlock3.code)
        assertTrue(d.keyBAuthAllowed)
    }

    @Test
    fun decode_factoryBlank_FF0780() {
        val d = AccessBits.decode(0xFF.toByte(), 0x07.toByte(), 0x80.toByte())
        assertTrue(d.validChecksum)
        assertEquals(AccessBitMode.FACTORY_BLANK_FF0780, d.knownMode)
        assertEquals("000", d.dataBlock0.code)
        assertEquals("000", d.dataBlock1.code)
        assertEquals("000", d.dataBlock2.code)
        assertEquals("001", d.trailerBlock3.code)
        assertFalse(d.keyBAuthAllowed)
    }

    @Test
    fun decode_rejectsInvalidComplementBytesToPreventBricking() {
        // 87 87 8F has ~C2 = 1000 vs C2 = 1111 -> complement mismatch -> would permanently brick sector!
        val invalid1 = AccessBits.decode(0x87.toByte(), 0x87.toByte(), 0x8F.toByte())
        assertFalse(invalid1.validChecksum)
        assertNull(invalid1.knownMode)

        val invalid2 = AccessBits.decode(0x00, 0x00, 0x00)
        assertFalse(invalid2.validChecksum)
        assertFalse(AccessBits.isValidChecksum(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
    }

    @Test
    fun sectorTrailerBuilder_producesValidWhitelistedTrailersWithGpb69() {
        val uid = "0A8BD1F2".hexToBytes()
        for (mode in AccessBitMode.entries) {
            val trailers = SectorTrailerBuilder.buildAllForUid(uid, mode)
            assertEquals(16, trailers.size)
            for (tr in trailers) {
                assertTrue(AccessBits.isWhitelistedValidTrailer(tr))
                assertEquals(AccessBitMode.GPB_BAMBU, tr[9])
            }
        }
    }

    @Test
    fun validateBlock0_enforcesBccSakAtqa() {
        val valid = SectorTrailerBuilder.buildBlankDummyBlock0()
        assertTrue(AccessBits.validateBlock0(valid).valid)

        val badBcc = valid.copyOf().apply { this[4] = (this[4].toInt() xor 0x01).toByte() }
        assertFalse(AccessBits.validateBlock0(badBcc).valid)

        val badSak = valid.copyOf().apply { this[5] = 0x20 }
        assertFalse(AccessBits.validateBlock0(badSak).valid)

        val badAtqa = valid.copyOf().apply { this[6] = 0x02 }
        assertFalse(AccessBits.validateBlock0(badAtqa).valid)
    }

    @Test
    fun validateData48Payload_enforcesCoreBlocksAndRsaSignature_whileAllowingOptionalZeroBlocks() {
        val base = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2").data48Blocks

        // Zeroing optional blocks 8 (slot 6), 10 (slot 8), 13 (slot 10), 14 (slot 11) must STILL pass
        val withZeroOptionals = base.copyOf()
        for (optSlot in listOf(6, 8, 10, 11)) {
            withZeroOptionals.fill(0, optSlot * 16, (optSlot + 1) * 16)
        }
        assertTrue(AccessBits.validateData48Payload(withZeroOptionals).valid)

        // Wrong size rejected
        assertFalse(AccessBits.validateData48Payload(ByteArray(100)).valid)

        // Bad BCC rejected
        val badBcc = base.copyOf().apply { this[4] = (this[4].toInt() xor 0xFF).toByte() }
        assertFalse(AccessBits.validateData48Payload(badBcc).valid)

        // Every required core block (1, 2, 4, 5, 6, 9, 12 -> slots 1, 2, 3, 4, 5, 7, 9) must reject all-zero
        for (reqSlot in listOf(1, 2, 3, 4, 5, 7, 9)) {
            val missingCore = base.copyOf().apply { fill(0, reqSlot * 16, (reqSlot + 1) * 16) }
            assertFalse("Blank required slot $reqSlot must be rejected", AccessBits.validateData48Payload(missingCore).valid)
        }

        // All-zero RSA-2048 signature region (sectors 10..15, slots 30..47) must be rejected
        val blankSig = base.copyOf().apply { fill(0, 30 * 16, 48 * 16) }
        val sigRes = AccessBits.validateData48Payload(blankSig)
        assertFalse("Blank RSA signature must be rejected", sigRes.valid)
        assertTrue(sigRes.reason.contains("RSA"))
    }
}
