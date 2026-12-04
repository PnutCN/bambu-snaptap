package com.bambusnaptap.nfc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MifareWriteEngineTest {

    private val engine = MifareWriteEngine()

    @Test
    fun fuidBlankWrite_enforcesExactAntiBrickOrdering_andFusesBlock0() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.FUID_BLANK)
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        val session = WriteSession(
            payload = payload,
            tagType = TagTargetType.FUID,
            accessMode = AccessBitMode.BAMBU_ORIGINAL_878787,
        )

        val outcome = engine.executeWrite(tag, session)
        assertTrue("Expected Success, got $outcome", outcome is WriteOutcome.Success)
        val success = outcome as WriteOutcome.Success
        assertEquals("0A8BD1F2", success.uidHex)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, success.accessMode)
        assertEquals(CuidBlock0SelfTestResult.NOT_APPLICABLE, success.selfTest)
        assertFalse(success.recoveredFromTear)

        // Verify exact 64-block anti-brick write order:
        // [0..46] = 47 non-Block-0 data blocks (S1..S15 blocks 0..2, then S0 blocks 1..2)
        // [47]    = Block 0 (UID + mfr data)
        // [48..62]= Sector Trailers S1..S15 (blocks 7, 11, ..., 63)
        // [63]    = Sector 0 Trailer (Block 3) VERY LAST!
        assertEquals(64, tag.writeHistory.size)
        val first47 = tag.writeHistory.subList(0, 47)
        assertTrue("First 47 writes must be non-Block-0 data blocks", first47.all { it != 0 && it % 4 != 3 })
        assertEquals("Write #48 (index 47) must be Block 0", 0, tag.writeHistory[47])
        val trailers1to15 = tag.writeHistory.subList(48, 63)
        assertEquals((1..15).map { it * 4 + 3 }, trailers1to15)
        assertEquals("Final write must be Sector 0 Trailer (Block 3)", 3, tag.writeHistory[63])
    }

    @Test
    fun cuidSpecCompliant_8F0787_writesAndPassesBlock0SelfTest() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "5CC2BF3D")
        val session = WriteSession(
            payload = payload,
            tagType = TagTargetType.CUID,
            accessMode = AccessBitMode.CUID_REUSABLE_8F0787,
        )

        val outcome = engine.executeWrite(tag, session)
        assertTrue("Expected Success, got $outcome", outcome is WriteOutcome.Success)
        val success = outcome as WriteOutcome.Success
        assertEquals(AccessBitMode.CUID_REUSABLE_8F0787, success.accessMode)
        assertEquals(CuidBlock0SelfTestResult.PASSED_AMS_SAFE, success.selfTest)
    }

    @Test
    fun cuidSpecCompliant_07878F_fullLock_passesSelfTestAndRefusesOverwrite() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val payload1 = FakeMifareTagIo.createTestPayload(uidHex = "1C1D5CB9")
        val session1 = WriteSession(
            payload = payload1,
            tagType = TagTargetType.CUID,
            accessMode = AccessBitMode.CUID_FULL_LOCK_07878F,
        )

        val outcome1 = engine.executeWrite(tag, session1) as WriteOutcome.Success
        assertEquals(AccessBitMode.CUID_FULL_LOCK_07878F, outcome1.accessMode)
        assertEquals(CuidBlock0SelfTestResult.PASSED_AMS_SAFE, outcome1.selfTest)

        // Subsequent write attempt must be rejected as permanently locked
        tag.simulateNewTap()
        val payload2 = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        val outcome2 = engine.executeWrite(
            tag,
            WriteSession(payload2, TagTargetType.CUID, AccessBitMode.CUID_REUSABLE_8F0787, allowOverwriteUsedCuid = true),
        )
        assertTrue(outcome2 is WriteOutcome.Error)
        assertEquals(NfcErrorCode.PERMANENTLY_LOCKED_07878F, (outcome2 as WriteOutcome.Error).code)
    }

    @Test
    fun cuidLeakySilicon_flagsFailedLeakyCuidWarning() {
        val leakyTag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_LEAKY_IGNORES_BLOCK0_ACL)
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "5CC2BF3D")
        val session = WriteSession(
            payload = payload,
            tagType = TagTargetType.CUID,
            accessMode = AccessBitMode.CUID_REUSABLE_8F0787,
        )

        val outcome = engine.executeWrite(leakyTag, session) as WriteOutcome.Success
        assertEquals(CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING, outcome.selfTest)
    }

    @Test
    fun genuineReadOnlyBlankCard_abortsCleanlyWithZeroTrailersModified() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.STANDARD_BLANK_READONLY_BLOCK0)
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        val session = WriteSession(payload, TagTargetType.FUID, AccessBitMode.BAMBU_ORIGINAL_878787)

        val outcome = engine.executeWrite(tag, session)
        assertTrue("Expected GENUINE_READONLY_BLOCK0 error, got $outcome", outcome is WriteOutcome.Error)
        assertEquals(NfcErrorCode.GENUINE_READONLY_BLOCK0, (outcome as WriteOutcome.Error).code)
        // None of the 16 sector trailers were modified — all still factory blank FF..FF
        assertTrue(tag.writeHistory.none { it % 4 == 3 })
    }

    @Test
    fun fuidTearRecovery_pendingReTapAfterBlock0AndMidTrailerTear_completesWithoutRewritingBlock0() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.FUID_BLANK)
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        val initialSession = WriteSession(payload, TagTargetType.FUID, AccessBitMode.BAMBU_ORIGINAL_878787)

        // Tap 1: Drop RF right when S1 trailer auth begins after Block 0 has fused!
        tag.dropRfOnFirstAuthAfterBlock0Write = true
        val tap1 = engine.executeWrite(tag, initialSession)
        assertTrue("Expected PendingReTapFinish, got $tap1", tap1 is WriteOutcome.PendingReTapFinish)
        val sessionAfterTap1 = (tap1 as WriteOutcome.PendingReTapFinish).updatedSession
        assertTrue(sessionAfterTap1.uidAlreadyWritten)

        // Tap 2: Fail halfway through Step 4 trailers (after 47 data rewrites + 6 trailers -> fail on attempt 54)
        tag.simulateNewTap()
        tag.clearHistoryAndFaults()
        tag.failWriteOnAttemptNumber = 54
        val tap2 = engine.executeWrite(tag, sessionAfterTap1)
        assertTrue("Expected TearInterrupted mid-trailers, got $tap2", tap2 is WriteOutcome.TearInterrupted)
        val tear = tap2 as WriteOutcome.TearInterrupted
        assertEquals(WritePhase.LOCKING_TRAILERS, tear.phase)
        assertFalse("FUID Block 0 must be SKIPPED on resume!", tag.writeHistory.contains(0))

        // Tap 3: Finish cleanly!
        tag.simulateNewTap()
        tag.clearHistoryAndFaults()
        val tap3 = engine.executeWrite(tag, tear.updatedSession)
        assertTrue("Expected recovery Success, got $tap3", tap3 is WriteOutcome.Success)
        val success = tap3 as WriteOutcome.Success
        assertTrue(success.recoveredFromTear)
        assertFalse("FUID Block 0 must be SKIPPED on Tap 3 resume too!", tag.writeHistory.contains(0))
    }

    @Test
    fun usedCuid_requiresConfirmationThenOverwritesCleanly() {
        val tag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.CUID_SPEC_COMPLIANT)
        val dumpA = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        val dumpB = FakeMifareTagIo.createTestPayload(uidHex = "ACB5BB39")
        tag.preloadBambuDump(dumpA, AccessBitMode.CUID_REUSABLE_8F0787)

        // Tap 1 without overwrite confirmation -> RequiresOverwriteConfirmation
        val unconfirmed = engine.executeWrite(
            tag,
            WriteSession(dumpB, TagTargetType.CUID, AccessBitMode.CUID_REUSABLE_8F0787, allowOverwriteUsedCuid = false),
        )
        assertTrue(unconfirmed is WriteOutcome.RequiresOverwriteConfirmation)

        // Tap 2 with confirmation -> unlocks & writes dumpB cleanly!
        tag.simulateNewTap()
        val confirmed = engine.executeWrite(
            tag,
            WriteSession(dumpB, TagTargetType.CUID, AccessBitMode.CUID_REUSABLE_8F0787, allowOverwriteUsedCuid = true),
        )
        assertTrue("Expected overwrite Success, got $confirmed", confirmed is WriteOutcome.Success)
        val ok = confirmed as WriteOutcome.Success
        assertEquals("ACB5BB39", ok.uidHex)
        assertEquals(CuidBlock0SelfTestResult.PASSED_AMS_SAFE, ok.selfTest)
    }

    @Test
    fun accidentallyTappedGenuineBambuTag_duringCuidOverwrite_rollsBackWithZeroDataLoss() {
        val genuineTag = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0)
        val originalDump = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")
        genuineTag.preloadBambuDump(originalDump, AccessBitMode.BAMBU_ORIGINAL_878787, fuseBlock0 = true)
        val beforeBytes = genuineTag.snapshotAllBytes()

        val newDump = FakeMifareTagIo.createTestPayload(uidHex = "ACB5BB39")
        val outcome = engine.executeWrite(
            genuineTag,
            WriteSession(newDump, TagTargetType.CUID, AccessBitMode.CUID_REUSABLE_8F0787, allowOverwriteUsedCuid = true),
        )
        assertTrue("Expected ReadOnlyBlock0AbortedSafely, got $outcome", outcome is WriteOutcome.ReadOnlyBlock0AbortedSafely)
        val aborted = outcome as WriteOutcome.ReadOnlyBlock0AbortedSafely
        assertEquals("0A8BD1F2", aborted.uidHex)
        assertEquals(AccessBitMode.BAMBU_ORIGINAL_878787, aborted.restoredAcl)

        // CRITICAL P0 INVARIANT: Sectors 1..15 were NEVER touched, and all 1,024 bytes match original!
        assertTrue("Only Block 3 (S0 trailer) may be written for probe+rollback", genuineTag.writeHistory.all { it == 3 })
        assertArrayEquals("Genuine Bambu tag memory must be 100% byte-identical after safe abort!", beforeBytes, genuineTag.snapshotAllBytes())
    }

    @Test
    fun foreignCard_abortsWithZeroWrites() {
        val transitCard = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.STANDARD_BLANK_READONLY_BLOCK0)
        transitCard.preloadForeignKeys()
        val payload = FakeMifareTagIo.createTestPayload(uidHex = "0A8BD1F2")

        val outcome = engine.executeWrite(
            transitCard,
            WriteSession(payload, TagTargetType.CUID, AccessBitMode.CUID_REUSABLE_8F0787, allowOverwriteUsedCuid = true),
        )
        assertTrue(outcome is WriteOutcome.Error)
        assertEquals(NfcErrorCode.FOREIGN_OR_LOCKED_TAG, (outcome as WriteOutcome.Error).code)
        assertTrue("Zero writes permitted on foreign cards", transitCard.writeHistory.isEmpty())
    }
}
