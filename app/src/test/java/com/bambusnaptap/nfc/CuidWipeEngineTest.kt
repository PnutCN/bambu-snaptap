package com.bambusnaptap.nfc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CuidWipeEngineTest {

    private val wipeEngine = CuidWipeEngine()

    @Test
    fun wipeToBlank_8F0787_specCompliantCuid_resetsToFactoryBlank() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val dump = FakeMifareTagIo.createTestPayload(uidHex = "5CC2BF3D")
        tag.preloadBambuDump(dump, AccessBitMode.CUID_REUSABLE_8F0787)

        val outcome = wipeEngine.wipeToBlank(tag)
        assertTrue("Expected WipeOutcome.Success, got $outcome", outcome is WipeOutcome.Success)
        val ok = outcome as WipeOutcome.Success
        assertEquals("5CC2BF3D", ok.oldUidHex)
        assertEquals("11223344", ok.newUidHex)
        assertEquals(AccessBitMode.CUID_REUSABLE_8F0787, ok.previousMode)

        // Re-tap and inspect -> must be clean BLANK_FACTORY
        tag.simulateNewTap()
        val inspect = TagProbe.inspectTag(tag)
        assertEquals(TagClassification.BLANK_FACTORY, inspect.probe.classification)
        assertEquals(AccessBitMode.FACTORY_BLANK_FF0780, inspect.probe.primaryAccessMode)
        assertEquals(16, inspect.probe.sectorHealth.count { it.authKeyAOk })
    }

    @Test
    fun wipeToBlank_878787_specCompliantCuid_3PassUnlockAndWipeSucceeds() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val dump = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        tag.preloadBambuDump(dump, AccessBitMode.BAMBU_ORIGINAL_878787)

        val outcome = wipeEngine.wipeToBlank(tag)
        assertTrue("Expected WipeOutcome.Success, got $outcome", outcome is WipeOutcome.Success)
        val ok = outcome as WipeOutcome.Success
        assertEquals("0A8BD1F2", ok.oldUidHex)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, ok.previousMode)

        tag.simulateNewTap()
        val inspect = TagProbe.inspectTag(tag)
        assertEquals(TagClassification.BLANK_FACTORY, inspect.probe.classification)
    }

    @Test
    fun wipeToBlank_genuineBambuTag_878787_probesSector0OnlyAndRollsBackWithZeroDamage() {
        val genuine = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        val dump = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        genuine.preloadBambuDump(dump, AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)
        val snapshotBefore = genuine.snapshotAllBytes()

        val outcome = wipeEngine.wipeToBlank(genuine)
        assertTrue("Expected ReadOnlyBlock0AbortedSafely, got $outcome", outcome is WipeOutcome.ReadOnlyBlock0AbortedSafely)
        val aborted = outcome as WipeOutcome.ReadOnlyBlock0AbortedSafely
        assertEquals("0A8BD1F2", aborted.uidHex)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, aborted.restoredAcl)

        // Sectors 1..15 MUST NEVER BE TOUCHED!
        assertTrue("S1..S15 must not be written before Block 0 probe succeeds", genuine.writeHistory.all { it == 3 })
        assertArrayEquals("All 1,024 bytes of genuine tag must be restored verbatim", snapshotBefore, genuine.snapshotAllBytes())
    }

    @Test
    fun wipeToBlank_fusedFuidWrittenWith_8F0787_rollsBackTo_8F0787_withZeroDamage() {
        val fusedFuid = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        val dump = FakeMifareTagIo.createTestPayload(uidHex = "5CC2BF3D")
        fusedFuid.preloadBambuDump(dump, AccessBitMode.CUID_REUSABLE_8F0787, fuseBlock0 = true)
        val snapshotBefore = fusedFuid.snapshotAllBytes()

        val outcome = wipeEngine.wipeToBlank(fusedFuid)
        assertTrue(outcome is WipeOutcome.ReadOnlyBlock0AbortedSafely)
        assertEquals(AccessBitMode.CUID_REUSABLE_8F0787, (outcome as WipeOutcome.ReadOnlyBlock0AbortedSafely).restoredAcl)
        assertTrue(fusedFuid.writeHistory.all { it == 3 })
        assertArrayEquals(snapshotBefore, fusedFuid.snapshotAllBytes())
    }

    @Test
    fun wipeToBlank_07878F_permanentlyLocked_refusedWithZeroWrites() {
        val locked = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val dump = FakeMifareTagIo.createTestPayload(uidHex = "1C1D5CB9")
        locked.preloadBambuDump(dump, AccessBitMode.CUID_FULL_LOCK_07878F)

        val outcome = wipeEngine.wipeToBlank(locked)
        assertTrue(outcome is WipeOutcome.Error)
        assertEquals(NfcErrorCode.PERMANENTLY_LOCKED_07878F, (outcome as WipeOutcome.Error).code)
        assertTrue(locked.writeHistory.isEmpty())
    }

    @Test
    fun tagProbe_inspectTag_handles8F0787KeyBDisabled_decodesMultiColorBlock16_andRestoresRecoveryTag() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val dump = FakeMifareTagIo.createTestPayload(
            uidHex = "064DBCDE",
            detailedType = "PLA Silk",
            primaryRgba = byteArrayOf(0xFF.toByte(), 0x6A, 0x13, 0xFF.toByte()),
            secondRgba = byteArrayOf(0x00, 0x47, 0xBB.toByte(), 0xFF.toByte()),
        )
        tag.preloadBambuDump(dump, AccessBitMode.CUID_REUSABLE_8F0787)

        val inspect = TagProbe.inspectTag(tag, runBlock0SelfTest = true)
        assertEquals(TagClassification.BAMBU_REUSABLE_8F0787, inspect.probe.classification)
        assertEquals(CuidBlock0SelfTestResult.PASSED_AMS_SAFE, inspect.block0SelfTest)
        assertEquals(16, inspect.probe.sectorHealth.size)
        // Under 8F 07 87, Key B auth is N/A (null) and plaintext Key B read via Key A matches derived Key B!
        for (sh in inspect.probe.sectorHealth) {
            assertTrue(sh.authKeyAOk)
            assertNull("Key B auth must be null (disabled by NXP spec) under 8F 07 87", sh.authKeyBOk)
            assertEquals(true, sh.keyBReadableMatch)
        }
        val decoded = inspect.probe.decodedInfo!!
        assertEquals("064DBCDE", decoded.uidHex)
        assertEquals("PLA Silk", decoded.detailedType)
        assertEquals(listOf("#FF6A13FF", "#0047BBFF"), decoded.allColorsHex)
        assertEquals(1000, decoded.spoolWeightG)
        assertEquals(330, decoded.filamentLengthM)

        // Simulate rare BAMBU_UNLOCKED_RECOVERY state (S0 ACL left at FF 07 80 with derived keys)
        val recoveryTag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        recoveryTag.preloadBambuDump(dump, AccessBitMode.FACTORY_BLANK_FF0780, fuseBlock0 = true)
        val probeRecovery = TagProbe.inspectTag(recoveryTag)
        assertEquals(TagClassification.BAMBU_UNLOCKED_RECOVERY, probeRecovery.probe.classification)

        recoveryTag.simulateNewTap()
        val restored = wipeEngine.restoreUnlockedRecoveryTag(recoveryTag, AccessBitMode.BAMBU_ORIGINAL_878787)
        assertTrue(restored is WipeOutcome.RestoredUnlockedTag)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, (restored as WipeOutcome.RestoredUnlockedTag).restoredAcl)

        recoveryTag.simulateNewTap()
        val afterRestore = TagProbe.inspectTag(recoveryTag)
        assertEquals(TagClassification.BAMBU_ORIGINAL_878787, afterRestore.probe.classification)
    }

    @Test
    fun bug15_wipePartialTearCuid_withSector0FactoryBlankAndHigherSectorsKeyed_wipesCleanly() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val dump = FakeMifareTagIo.createTestPayload(uidHex = "5CC2BF3D")
        // Simulate tear mid-Step-4: Sectors 1..15 already locked with 87 87 87, Sector 0 still FF..FF
        tag.preloadBambuDump(dump, AccessBitMode.BAMBU_ORIGINAL_878787)
        tag.preloadSectorFactoryBlank(0)

        val inspectBefore = TagProbe.inspectTag(tag)
        assertEquals(TagClassification.PARTIAL_TEAR, inspectBefore.probe.classification)
        assertNull("Partial tear must not export rawData48", inspectBefore.rawData48)

        tag.simulateNewTap()
        val wipe = wipeEngine.wipeToBlank(tag)
        assertTrue("Expected WipeOutcome.Success on PARTIAL_TEAR CUID, got $wipe", wipe is WipeOutcome.Success)

        tag.simulateNewTap()
        val inspectAfter = TagProbe.inspectTag(tag)
        assertEquals(TagClassification.BLANK_FACTORY, inspectAfter.probe.classification)
        assertEquals(16, inspectAfter.probe.sectorHealth.count { it.authKeyAOk })
    }

    @Test
    fun bug15_wipePartialTearFuid_withSector0FactoryBlankAndFusedBlock0_abortsSafelyWithoutTouchingS1to15() {
        val tornFuid = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        val dump = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        tornFuid.preloadBambuDump(dump, AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)
        tornFuid.preloadSectorFactoryBlank(0)
        val before = tornFuid.snapshotAllBytes()

        val outcome = wipeEngine.wipeToBlank(tornFuid)
        assertTrue("Expected ReadOnlyBlock0AbortedSafely on torn FUID, got $outcome", outcome is WipeOutcome.ReadOnlyBlock0AbortedSafely)
        assertTrue("No writes permitted on torn FUID when Block 0 probe fails", tornFuid.writeHistory.isEmpty())
        assertArrayEquals(before, tornFuid.snapshotAllBytes())
    }

    @Test
    fun rawData48_fullInspectCapturesExact768ByteLosslessPayloadIncludingRsaSignatureBlocks() {
        val genuine = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        val dump = FakeMifareTagIo.createTestPayload(
            uidHex = "0A8BD1F2",
            detailedType = "PETG Matte",
            primaryRgba = byteArrayOf(0xBC.toByte(), 0xE1.toByte(), 0x94.toByte(), 0xFF.toByte()),
            secondRgba = byteArrayOf(0x11, 0x22, 0x33, 0xFF.toByte()),
        )
        genuine.preloadBambuDump(dump, AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)

        val outcome = TagProbe.inspectTag(genuine, runBlock0SelfTest = false)
        assertEquals(TagClassification.BAMBU_ORIGINAL_878787, outcome.probe.classification)
        val captured = outcome.rawData48
        assertTrue("Expected 768-byte rawData48 on full inspect of genuine Bambu tag", captured != null && captured.size == WritePayload.DATA48_BYTE_SIZE)
        assertArrayEquals("Captured Data48 (including Block 0, Block 16, and RSA blocks 40..62) must match verbatim", dump.data48Blocks, captured)

        // Verify blank tag returns null rawData48
        val blank = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val blankOutcome = TagProbe.inspectTag(blank)
        assertEquals(TagClassification.BLANK_FACTORY, blankOutcome.probe.classification)
        assertNull(blankOutcome.rawData48)
    }

    @Test
    fun appP1_9_inspectTag_rejectsRawData48WhenCoreBlockOrRsaSignatureIsBlank() {
        val basePayload = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")

        // Case 1: Blank Block 9 (Tray UID, slot 7) -> rawData48 must be null
        val blankBlock9Bytes = basePayload.data48Blocks.copyOf().apply { fill(0, 7 * 16, 8 * 16) }
        val tagBlankCore = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        tagBlankCore.preloadBambuDump(WritePayload(0, blankBlock9Bytes), AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)
        val coreOutcome = TagProbe.inspectTag(tagBlankCore)
        assertEquals(TagClassification.BAMBU_ORIGINAL_878787, coreOutcome.probe.classification)
        assertNull("Tag with blank core Block 9 must NOT be exportable as rawData48", coreOutcome.rawData48)

        // Case 2: Blank RSA signature sectors 10..15 (slots 30..47) -> rawData48 must be null
        val blankSigBytes = basePayload.data48Blocks.copyOf().apply { fill(0, 30 * 16, 48 * 16) }
        val tagBlankSig = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        tagBlankSig.preloadBambuDump(WritePayload(0, blankSigBytes), AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)
        val sigOutcome = TagProbe.inspectTag(tagBlankSig)
        assertEquals(TagClassification.BAMBU_ORIGINAL_878787, sigOutcome.probe.classification)
        assertNull("Tag with blank RSA signature sectors must NOT be exportable as rawData48", sigOutcome.rawData48)
    }

    @Test
    fun appP2_bambuTagDecoder_skipsZeroBlock16ExtraColorsAndSanitizesMalformedDiameters() {
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        val blocks = mutableMapOf<Int, ByteArray>()
        for (s in 0..4) {
            for (b in 0..2) {
                blocks[s * 4 + b] = payload.dataBlock(s, b)
            }
        }
        // Block 16 claims colorCount = 3, slot 1 is valid ABGR (FF BB 47 00 -> #0047BBFF), slot 2 is empty 00000000!
        blocks[16] = byteArrayOf(
            0x02, 0x00, // formatId = 2
            0x03, 0x00, // colorCount = 3
            0xFF.toByte(), 0xBB.toByte(), 0x47, 0x00, // valid 2nd color #0047BBFF
            0x00, 0x00, 0x00, 0x00, // empty 3rd slot -> MUST be skipped!
            0x00, 0x00, 0x00, 0x00,
        )
        // Corrupt Block 5 filament diameter with IEEE-754 NaN (00 00 C0 7F LE)
        val b5 = blocks[5]!!.copyOf()
        b5[8] = 0x00; b5[9] = 0x00; b5[10] = 0xC0.toByte(); b5[11] = 0x7F
        blocks[5] = b5

        // Corrupt Block 8 nozzle diameter with out-of-range float (99.0f)
        val b8 = ByteArray(16)
        val bits99 = java.lang.Float.floatToRawIntBits(99.0f)
        b8[12] = (bits99 and 0xFF).toByte()
        b8[13] = ((bits99 ushr 8) and 0xFF).toByte()
        b8[14] = ((bits99 ushr 16) and 0xFF).toByte()
        b8[15] = ((bits99 ushr 24) and 0xFF).toByte()
        blocks[8] = b8

        val decoded = BambuTagDecoder.decode(blocks)!!
        assertEquals("Empty 00000000 slot in Block 16 must be skipped", listOf("#FF6A13FF", "#0047BBFF"), decoded.allColorsHex)
        assertEquals("NaN filament diameter must sanitize to 0f", 0f, decoded.filamentDiameterMm, 0.0001f)
        assertEquals("Out-of-range nozzle diameter must sanitize to 0f", 0f, decoded.nozzleDiameterMm, 0.0001f)
    }

    @Test
    fun structuredLocalizationContract_reportsRollbackStatusAndErrorDetails() {
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")

        // 1. Genuine read-only Block 0 with clean rollback -> rollbackSucceeded = true
        val genuine = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        genuine.preloadBambuDump(payload, AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)
        val aborted = wipeEngine.wipeToBlank(genuine) as WipeOutcome.ReadOnlyBlock0AbortedSafely
        assertTrue(aborted.rollbackSucceeded)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, aborted.restoredAcl)

        // 2. Genuine read-only Block 0 where RF drops during rollback -> rollbackSucceeded = false
        val tornRollback = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        tornRollback.preloadBambuDump(payload, AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)
        // Write #1 unlocks S0 ACL, Write #2 is Block-0 probe (NAK -> IOException), Write #3 is rollback!
        tornRollback.failWriteOnAttemptNumber = 3
        val tornAborted = wipeEngine.wipeToBlank(tornRollback) as WipeOutcome.ReadOnlyBlock0AbortedSafely
        assertFalse(tornAborted.rollbackSucceeded)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, tornAborted.restoredAcl)

        // 3. 07 87 8F permanently locked tag emits structured detail
        val locked = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        locked.preloadBambuDump(payload, AccessBitMode.CUID_FULL_LOCK_07878F)
        val err = wipeEngine.wipeToBlank(locked) as WipeOutcome.Error
        assertEquals(NfcErrorCode.PERMANENTLY_LOCKED_07878F, err.code)
        assertEquals(NfcErrorDetail.PERMANENTLY_LOCKED_07878F, err.detail)
    }
}
