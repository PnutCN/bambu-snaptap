package com.bambusnaptap.nfc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
}
