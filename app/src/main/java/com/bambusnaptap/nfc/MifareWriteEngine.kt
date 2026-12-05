package com.bambusnaptap.nfc

import java.io.IOException

/**
 * Anti-brick MIFARE Classic 1K write state machine for Bambu Lab filament RFID tags.
 *
 * Enforced write order:
 * - **Step 0 (In-Memory Pre-Flight Guards)**: Validate Block 0 BCC/SAK/ATQA; synthesize all 16 trailers
 *   via HKDF-SHA256 (`RFID-A\0` / `RFID-B\0`) + whitelisted checksum-verified ACL + GPB `0x69`.
 * - **Step 1 (Pre-Auth Scan S0..S15)**: Zero RF writes; verify every sector is writable (`FF..FF`) or
 *   matches expected tear-resume state before modifying a single byte.
 * - **Step 2 (47 Non-Block-0 Data Blocks)**: Write S1..S15 blocks 0..2, then S0 blocks 1..2 while keys
 *   are still `FF..FF` (FUID OTP Block 0 untouched!).
 * - **Step 3 (Block 0 — UID & Mfr Data)**: Skip if already identical (FUID tear recovery!). Handle
 *   RF drop immediately on UID change via [WriteOutcome.PendingReTapFinish].
 * - **Step 4 (Sector Trailers LAST)**: Write S1..S15 trailers FIRST, then **Sector 0 Trailer (Block 3) VERY LAST**
 *   as the atomic commit marker.
 * - **Step 5 (Full Readback + Automatic CUID Block-0 ACL Self-Test)**: Verify all 48 data blocks + 16 trailers,
 *   and on CUID run non-destructive `writeBlock(0, targetBlock0)` to prove AMS-safe silicon vs leaky CUID batch!
 */
class MifareWriteEngine(
    private val cuidWipeEngine: CuidWipeEngine = CuidWipeEngine(),
) {

    private enum class SectorResumeState {
        NEEDS_WRITE_FROM_BLANK,
        ALREADY_LOCKED_TARGET,
    }

    fun executeWrite(
        io: MifareTagIo,
        session: WriteSession,
        onProgress: (WriteProgress) -> Unit = {},
    ): WriteOutcome {
        val effectiveMode = AccessBitMode.effectiveMode(session.tagType, session.accessMode)
        val payload = session.payload
        val targetBlock0 = payload.block0()
        val targetUid = payload.uidBytes()
        val targetUidHex = payload.uidHex()

        // Step 0: Hard In-Memory Pre-Flight Guards (ZERO RF traffic)
        val block0Check = AccessBits.validateBlock0(targetBlock0)
        if (!block0Check.valid) {
            return WriteOutcome.Error(
                code = NfcErrorCode.INVALID_DUMP_BCC_OR_HEADER,
                message = "固件数据包 Block 0 校验失败，已中止写入：${block0Check.reason}",
                detail = NfcErrorDetail.INVALID_BLOCK0_HEADER,
            )
        }
        val targetKeys = BambuHkdf.deriveKeys(targetUid)
        val targetTrailers = SectorTrailerBuilder.buildAllForUid(targetUid, effectiveMode, AccessBitMode.GPB_BAMBU)
        if (targetTrailers.any { !AccessBits.isWhitelistedValidTrailer(it) }) {
            return WriteOutcome.Error(
                code = NfcErrorCode.INVALID_DUMP_BCC_OR_HEADER,
                message = "扇区尾权限位校验异常，已阻止写入以防锁死卡片",
                detail = NfcErrorDetail.INVALID_TRAILER_ACL,
            )
        }

        var workingSession = session.copy(accessMode = effectiveMode)
        var recoveredFromTear = session.phaseReached != WritePhase.IDLE

        return try {
            io.connect()
            onProgress(WriteProgress(WritePhase.PRECHECK, 0, 16, "1/4 正在检测标签类型与 16 扇区状态..."))

            val probe = TagProbe.probeForWrite(io, workingSession)
            when (probe.classification) {
                TagClassification.UNSUPPORTED_TAG_TYPE -> return WriteOutcome.Error(
                    code = NfcErrorCode.UNSUPPORTED_TAG_TYPE,
                    message = "不支持的 NFC 标签（需 MIFARE Classic 1K，ATQA=04 00，SAK=08）",
                    detail = NfcErrorDetail.UNSUPPORTED_TAG_TYPE,
                )
                TagClassification.FOREIGN_OR_LOCKED -> return WriteOutcome.Error(
                    code = NfcErrorCode.FOREIGN_OR_LOCKED_TAG,
                    message = "检测到非空白/非拓竹密钥卡（可能是门禁卡或交通卡），已安全中止",
                    detail = NfcErrorDetail.FOREIGN_OR_LOCKED_TAG,
                )
                TagClassification.BAMBU_LOCKED_07878F -> return WriteOutcome.Error(
                    code = NfcErrorCode.PERMANENTLY_LOCKED_07878F,
                    message = "此标签已为 07 87 8F 永久软件锁死状态，无法覆写，请更换空白卡",
                    detail = NfcErrorDetail.PERMANENTLY_LOCKED_07878F,
                )
                TagClassification.BAMBU_REUSABLE_8F0787,
                TagClassification.BAMBU_ORIGINAL_878787,
                TagClassification.BAMBU_UNLOCKED_RECOVERY,
                -> {
                    // Bug #3 fix: Even if recoveredFromTear == false (e.g. Step 5 dropped RF before
                    // recovery state was persisted, or user re-tapped an already-locked target FUID/CUID),
                    // verify full 64-block readback whenever UID & ACL match the active target dump.
                    val isSameTargetAlreadyDone = probe.uidHex == targetUidHex &&
                        probe.primaryAccessMode == effectiveMode &&
                        probe.classification != TagClassification.BAMBU_UNLOCKED_RECOVERY
                    if (isSameTargetAlreadyDone) {
                        var verifiedSectors = 0
                        val verifySession = workingSession.copy(
                            phaseReached = WritePhase.VERIFYING_AND_SELF_TEST,
                            uidAlreadyWritten = true,
                        )
                        val verifyError = try {
                            verifyFullReadback(io, payload, targetKeys, effectiveMode) { sectorDone ->
                                verifiedSectors = sectorDone
                                onProgress(
                                    WriteProgress(
                                        WritePhase.VERIFYING_AND_SELF_TEST,
                                        sectorDone,
                                        17,
                                        "4/4 回读校验扇区 $sectorDone/16",
                                    ),
                                )
                            }
                        } catch (e: IOException) {
                            return WriteOutcome.TearInterrupted(
                                phase = WritePhase.VERIFYING_AND_SELF_TEST,
                                completedUnits = verifiedSectors,
                                totalUnits = 16,
                                uidAlreadyWritten = true,
                                updatedSession = verifySession,
                                reason = "扇区已锁定但回读校验中断（已校验 $verifiedSectors/16），请轻贴同一标签完成最终验证",
                            )
                        }
                        if (verifyError == null) {
                            val selfTest = runCuidBlock0SelfTest(io, session.tagType, targetBlock0, targetKeys, effectiveMode)
                            onProgress(WriteProgress(WritePhase.COMPLETED, 17, 17, "写入已完成并验证通过"))
                            return WriteOutcome.Success(
                                uidHex = targetUidHex,
                                accessMode = effectiveMode,
                                tagType = session.tagType,
                                selfTest = selfTest,
                                recoveredFromTear = true,
                            )
                        }
                    }

                    if (!workingSession.allowOverwriteUsedCuid) {
                        return WriteOutcome.RequiresOverwriteConfirmation(probe)
                    }

                    // Safe Sector-0-Only non-destructive probe + rollback before unlocking S1..S15
                    val origMode = probe.primaryAccessMode ?: AccessBitMode.BAMBU_ORIGINAL_878787
                    when (val unlock = cuidWipeEngine.unlockAllSectorsSafely(io, io.uid, origMode, onProgress)) {
                        is CuidWipeEngine.UnlockResult.ReadOnlyBlock0AbortedSafely ->
                            return WriteOutcome.ReadOnlyBlock0AbortedSafely(
                                uidHex = unlock.uidHex,
                                restoredAcl = unlock.restoredAcl,
                                message = unlock.message,
                                rollbackSucceeded = unlock.rollbackSucceeded,
                            )
                        is CuidWipeEngine.UnlockResult.Error ->
                            return WriteOutcome.Error(
                                code = unlock.code,
                                message = unlock.message,
                                cause = unlock.cause,
                                detail = unlock.detail,
                                sector = unlock.sector,
                                blockInSector = unlock.blockInSector,
                                expectedMode = unlock.expectedMode,
                            )
                        is CuidWipeEngine.UnlockResult.UnlockedToFactoryKeys -> {
                            // Tag is now unlocked to FF..FF across all 16 sectors; proceed to Step 1
                        }
                    }
                }
                TagClassification.PARTIAL_TEAR -> {
                    recoveredFromTear = true
                }
                TagClassification.BLANK_FACTORY -> {
                    // Ready for Step 1
                }
            }

            // Step 1: Pre-Auth Scan of all 16 sectors (ZERO writes!)
            val sectorStates = Array(16) { SectorResumeState.NEEDS_WRITE_FROM_BLANK }
            var currentBlock0: ByteArray? = null
            for (s in 0..15) {
                if (TagProbe.safeAuthA(io, s, AccessBitMode.KEY_DEFAULT_FF)) {
                    sectorStates[s] = SectorResumeState.NEEDS_WRITE_FROM_BLANK
                    if (s == 0) currentBlock0 = io.readBlock(0)
                } else if (io.uid.toHexUpper() == targetUidHex && TagProbe.safeAuthA(io, s, targetKeys.keyA(s))) {
                    // Sector was already locked with target keys in an earlier torn attempt; verify data integrity!
                    val tr = io.readBlock(s * 4 + 3)
                    val modeMatches = AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8]) == effectiveMode
                    var dataMatches = modeMatches
                    for (b in 0..2) {
                        val actual = io.readBlock(s * 4 + b)
                        if (s == 0 && b == 0) currentBlock0 = actual
                        if (!actual.contentEquals(payload.dataBlock(s, b))) {
                            dataMatches = false
                        }
                    }
                    if (!dataMatches) {
                        return WriteOutcome.Error(
                            code = NfcErrorCode.VERIFY_MISMATCH,
                            message = "断点恢复校验失败：扇区 $s 已锁但数据与目标不一致，已安全中止",
                            detail = NfcErrorDetail.TEAR_RESUME_DATA_MISMATCH,
                            sector = s,
                        )
                    }
                    sectorStates[s] = SectorResumeState.ALREADY_LOCKED_TARGET
                } else {
                    return WriteOutcome.Error(
                        code = NfcErrorCode.FOREIGN_OR_LOCKED_TAG,
                        message = "预检失败：扇区 $s 无法认证，未写入任何数据（卡片完好）",
                        detail = NfcErrorDetail.PRECHECK_SECTOR_AUTH_FAILED,
                        sector = s,
                    )
                }
                onProgress(WriteProgress(WritePhase.PRECHECK, s + 1, 16, "1/4 扇区预检 ${s + 1}/16"))
            }

            val block0AlreadyMatches = currentBlock0 != null && currentBlock0.contentEquals(targetBlock0)
            workingSession = workingSession.copy(uidAlreadyWritten = block0AlreadyMatches)

            // Step 2: Write all 47 non-Block-0 data blocks (S1..S15 blocks 0..2, then S0 blocks 1..2)
            var writtenDataBlocks = 0
            val totalDataBlocks = 47
            workingSession = workingSession.copy(phaseReached = WritePhase.WRITING_DATA_BLOCKS)

            try {
                for (s in 1..15) {
                    if (sectorStates[s] == SectorResumeState.ALREADY_LOCKED_TARGET) {
                        writtenDataBlocks += 3
                        onProgress(
                            WriteProgress(
                                WritePhase.WRITING_DATA_BLOCKS,
                                writtenDataBlocks,
                                totalDataBlocks,
                                "2/4 写入数据块 $writtenDataBlocks/$totalDataBlocks",
                            ),
                        )
                        continue
                    }
                    if (!io.authenticateSectorWithKeyA(s, AccessBitMode.KEY_DEFAULT_FF)) {
                        throw IOException("Sector $s FF..FF auth failed during Step 2")
                    }
                    for (b in 0..2) {
                        io.writeBlock(s * 4 + b, payload.dataBlock(s, b))
                        writtenDataBlocks++
                        onProgress(
                            WriteProgress(
                                WritePhase.WRITING_DATA_BLOCKS,
                                writtenDataBlocks,
                                totalDataBlocks,
                                "2/4 写入数据块 $writtenDataBlocks/$totalDataBlocks",
                            ),
                        )
                    }
                }
                if (sectorStates[0] == SectorResumeState.NEEDS_WRITE_FROM_BLANK) {
                    if (!io.authenticateSectorWithKeyA(0, AccessBitMode.KEY_DEFAULT_FF)) {
                        throw IOException("Sector 0 FF..FF auth failed during Step 2")
                    }
                    for (b in 1..2) {
                        io.writeBlock(b, payload.dataBlock(0, b))
                        writtenDataBlocks++
                        onProgress(
                            WriteProgress(
                                WritePhase.WRITING_DATA_BLOCKS,
                                writtenDataBlocks,
                                totalDataBlocks,
                                "2/4 写入数据块 $writtenDataBlocks/$totalDataBlocks",
                            ),
                        )
                    }
                } else {
                    writtenDataBlocks += 2
                }
            } catch (e: IOException) {
                return WriteOutcome.TearInterrupted(
                    phase = WritePhase.WRITING_DATA_BLOCKS,
                    completedUnits = writtenDataBlocks,
                    totalUnits = totalDataBlocks,
                    uidAlreadyWritten = block0AlreadyMatches,
                    updatedSession = workingSession,
                    reason = "数据写入中断（已完成 $writtenDataBlocks/$totalDataBlocks 块${if (block0AlreadyMatches) "" else " · UID 尚未写入"}），请重新贴回同一标签自动续写",
                )
            }

            // Step 3: Write Block 0 (UID + Mfr Data) — SKIP if already identical (crucial for FUID tear resume!)
            workingSession = workingSession.copy(phaseReached = WritePhase.WRITING_BLOCK_0)
            onProgress(
                WriteProgress(
                    phase = WritePhase.WRITING_BLOCK_0,
                    completedUnits = 0,
                    totalUnits = 1,
                    message = "3/4 正在写入 Block 0 (UID: $targetUidHex)...",
                    targetUidHex = targetUidHex,
                ),
            )
            if (!block0AlreadyMatches) {
                if (sectorStates[0] == SectorResumeState.ALREADY_LOCKED_TARGET) {
                    return WriteOutcome.Error(
                        code = NfcErrorCode.VERIFY_MISMATCH,
                        message = "扇区 0 已锁且 Block 0 与目标不匹配",
                        detail = NfcErrorDetail.SECTOR0_BLOCK0_MISMATCH,
                        sector = 0,
                        blockInSector = 0,
                    )
                }
                if (!io.authenticateSectorWithKeyA(0, AccessBitMode.KEY_DEFAULT_FF)) {
                    return WriteOutcome.TearInterrupted(
                        phase = WritePhase.WRITING_BLOCK_0,
                        completedUnits = 0,
                        totalUnits = 1,
                        uidAlreadyWritten = false,
                        updatedSession = workingSession,
                        reason = "写入 Block 0 前认证中断，请保持标签稳定并重试",
                    )
                }
                try {
                    io.writeBlock(0, targetBlock0)
                } catch (e: IOException) {
                    // Distinguish genuine read-only Block 0 (still old UID after reconnect) from UID-change RF drop!
                    val reconnectedOldUid = try {
                        io.reconnect()
                        if (!io.authenticateSectorWithKeyA(0, AccessBitMode.KEY_DEFAULT_FF)) null
                        else io.readBlock(0)
                    } catch (_: IOException) {
                        null
                    }

                    if (reconnectedOldUid != null && !reconnectedOldUid.contentEquals(targetBlock0)) {
                        return WriteOutcome.Error(
                            code = NfcErrorCode.GENUINE_READONLY_BLOCK0,
                            message = "写入 Block 0 被芯片拒绝（普通只读 MIFARE 卡或已熔断 FUID），所有扇区密钥未改动，请更换空白 FUID/CUID 卡",
                            cause = e,
                            detail = NfcErrorDetail.GENUINE_READONLY_BLOCK0,
                            sector = 0,
                            blockInSector = 0,
                        )
                    }
                    // RF dropped right on Block 0 write (common on some FUID/CUID chips when UID changes)
                    workingSession = workingSession.copy(
                        phaseReached = WritePhase.PENDING_RE_TAP_FINISH,
                        uidAlreadyWritten = true,
                    )
                    return WriteOutcome.PendingReTapFinish(
                        uidHex = targetUidHex,
                        updatedSession = workingSession,
                        reason = "UID 已写入，请抬起再重新轻贴同一标签以完成 16 扇区锁定（自动跳过 Block 0）",
                    )
                }
            }
            workingSession = workingSession.copy(uidAlreadyWritten = true)
            onProgress(
                WriteProgress(
                    phase = WritePhase.WRITING_BLOCK_0,
                    completedUnits = 1,
                    totalUnits = 1,
                    message = "3/4 Block 0 写入完成",
                    targetUidHex = targetUidHex,
                ),
            )

            // Step 4: Write Sector Trailers LAST — S1..S15 FIRST, then Sector 0 Trailer (Block 3) VERY LAST!
            workingSession = workingSession.copy(phaseReached = WritePhase.LOCKING_TRAILERS)
            var lockedSectors = 0
            val trailerWriteOrder = (1..15).toList() + listOf(0)
            try {
                for (s in trailerWriteOrder) {
                    if (sectorStates[s] == SectorResumeState.ALREADY_LOCKED_TARGET) {
                        lockedSectors++
                        onProgress(WriteProgress(WritePhase.LOCKING_TRAILERS, lockedSectors, 16, "4/4 锁定扇区尾 $lockedSectors/16"))
                        continue
                    }
                    if (!io.authenticateSectorWithKeyA(s, AccessBitMode.KEY_DEFAULT_FF)) {
                        throw IOException("Sector $s FF..FF auth failed during Step 4 (after Block 0)")
                    }
                    io.writeBlock(s * 4 + 3, targetTrailers[s])
                    lockedSectors++
                    onProgress(WriteProgress(WritePhase.LOCKING_TRAILERS, lockedSectors, 16, "4/4 锁定扇区尾 $lockedSectors/16"))
                }
            } catch (e: IOException) {
                if (lockedSectors == 0) {
                    // Very first auth right after Block 0 write dropped because chip switched UID mid-session
                    workingSession = workingSession.copy(phaseReached = WritePhase.PENDING_RE_TAP_FINISH)
                    return WriteOutcome.PendingReTapFinish(
                        uidHex = targetUidHex,
                        updatedSession = workingSession,
                        reason = "UID 已写入，芯片切换新 UID 后需重新寻卡；请抬起再轻贴同一标签完成扇区锁定",
                    )
                }
                return WriteOutcome.TearInterrupted(
                    phase = WritePhase.LOCKING_TRAILERS,
                    completedUnits = lockedSectors,
                    totalUnits = 16,
                    uidAlreadyWritten = true,
                    updatedSession = workingSession,
                    reason = "扇区锁定中断（已锁 $lockedSectors/16 扇区），请勿丢弃标签，重新贴回同一标签自动补全剩余扇区",
                )
            }

            // Step 5: Full Readback Verification + Automatic Post-Write CUID Block-0 ACL Self-Test
            workingSession = workingSession.copy(
                phaseReached = WritePhase.VERIFYING_AND_SELF_TEST,
                uidAlreadyWritten = true,
            )
            onProgress(WriteProgress(WritePhase.VERIFYING_AND_SELF_TEST, 0, 17, "4/4 正在全量回读校验 64 块数据..."))

            // Bug #2 & #3 fix: Do NOT swallow reconnect IOException, and wrap Step 5 readback in
            // TearInterrupted recovery so lifting slightly early after Step 4 never locks out an FUID/CUID!
            var verifiedSectors = 0
            val verifyError = try {
                io.reconnect()
                verifyFullReadback(io, payload, targetKeys, effectiveMode) { sectorDone ->
                    verifiedSectors = sectorDone
                    onProgress(
                        WriteProgress(
                            WritePhase.VERIFYING_AND_SELF_TEST,
                            sectorDone,
                            17,
                            "4/4 回读校验扇区 $sectorDone/16",
                        ),
                    )
                }
            } catch (e: IOException) {
                return WriteOutcome.TearInterrupted(
                    phase = WritePhase.VERIFYING_AND_SELF_TEST,
                    completedUnits = verifiedSectors,
                    totalUnits = 16,
                    uidAlreadyWritten = true,
                    updatedSession = workingSession,
                    reason = "16 扇区已锁定，回读校验中断（已校验 $verifiedSectors/16），请轻贴同一标签完成最终验证并记录台账",
                )
            }
            if (verifyError != null) {
                return WriteOutcome.Error(
                    code = NfcErrorCode.VERIFY_MISMATCH,
                    message = verifyError.message,
                    detail = verifyError.detail,
                    sector = verifyError.sector,
                    blockInSector = verifyError.blockInSector,
                    expectedMode = verifyError.expectedMode,
                )
            }

            val selfTest = runCuidBlock0SelfTest(
                io = io,
                tagType = session.tagType,
                targetBlock0 = targetBlock0,
                targetKeys = targetKeys,
                effectiveMode = effectiveMode,
            )
            onProgress(WriteProgress(WritePhase.COMPLETED, 17, 17, "写入与校验全部完成"))

            WriteOutcome.Success(
                uidHex = targetUidHex,
                accessMode = effectiveMode,
                tagType = session.tagType,
                selfTest = selfTest,
                recoveredFromTear = recoveredFromTear,
            )
        } catch (e: IOException) {
            WriteOutcome.Error(
                code = NfcErrorCode.RF_IO_ERROR,
                message = "NFC 通信中断：${e.message ?: "请保持标签紧贴手机背面 NFC 区域"}",
                cause = e,
                detail = NfcErrorDetail.RF_IO_INTERRUPTED,
            )
        } catch (e: IllegalStateException) {
            WriteOutcome.Error(
                code = NfcErrorCode.RF_IO_ERROR,
                message = "NFC 连接状态异常：${e.message ?: "请重新轻贴标签"}",
                cause = e,
                detail = NfcErrorDetail.NFC_STATE_INVALID,
            )
        } finally {
            io.close()
        }
    }

    private data class VerifyMismatch(
        val detail: NfcErrorDetail,
        val sector: Int,
        val blockInSector: Int? = null,
        val expectedMode: AccessBitMode? = null,
        val message: String,
    )

    /**
     * Verifies all 16 sectors authenticate with derived Key A (and Key B when supported), all 48 data
     * blocks match [payload] byte-for-byte, and all 16 trailers carry [effectiveMode] + GPB `0x69`.
     * Returns null on pass, or a structured [VerifyMismatch] on mismatch.
     */
    @Throws(IOException::class)
    private fun verifyFullReadback(
        io: MifareTagIo,
        payload: WritePayload,
        targetKeys: BambuHkdf.DerivedKeySet,
        effectiveMode: AccessBitMode,
        onSectorVerified: (Int) -> Unit = {},
    ): VerifyMismatch? {
        for (s in 0..15) {
            if (!TagProbe.safeAuthA(io, s, targetKeys.keyA(s))) {
                return VerifyMismatch(
                    detail = NfcErrorDetail.VERIFY_KEY_A_AUTH_FAILED,
                    sector = s,
                    message = "回读校验失败：扇区 $s 拓竹 Key A 认证失败",
                )
            }
            for (b in 0..2) {
                val actual = io.readBlock(s * 4 + b)
                if (!actual.contentEquals(payload.dataBlock(s, b))) {
                    return VerifyMismatch(
                        detail = NfcErrorDetail.VERIFY_DATA_BLOCK_MISMATCH,
                        sector = s,
                        blockInSector = b,
                        message = "回读校验失败：扇区 $s 块 $b 数据不匹配",
                    )
                }
            }
            val tr = io.readBlock(s * 4 + 3)
            val actualMode = AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8])
            if (actualMode != effectiveMode || tr[9] != AccessBitMode.GPB_BAMBU) {
                return VerifyMismatch(
                    detail = NfcErrorDetail.VERIFY_TRAILER_ACL_MISMATCH,
                    sector = s,
                    blockInSector = 3,
                    expectedMode = effectiveMode,
                    message = "回读校验失败：扇区 $s 权限位不匹配（期望 ${effectiveMode.hexCode} 69）",
                )
            }
            if (effectiveMode.keyBAuthSupported) {
                if (!TagProbe.safeAuthB(io, s, targetKeys.keyB(s))) {
                    return VerifyMismatch(
                        detail = NfcErrorDetail.VERIFY_KEY_B_AUTH_FAILED,
                        sector = s,
                        message = "回读校验失败：扇区 $s Key B 认证失败",
                    )
                }
            } else {
                // Under 8F 07 87, Key B is readable in plaintext via Key A (NXP Table 6 Note 1)
                if (!tr.copyOfRange(10, 16).contentEquals(targetKeys.keyB(s))) {
                    return VerifyMismatch(
                        detail = NfcErrorDetail.VERIFY_KEY_B_FIELD_MISMATCH,
                        sector = s,
                        blockInSector = 3,
                        message = "回读校验失败：扇区 $s Key B 字段不匹配",
                    )
                }
            }
            onSectorVerified(s + 1)
        }
        return null
    }

    /**
     * Post-Write Non-Destructive Block-0 ACL Self-Test for CUID tags (cf. `RFID-Tag-Guide#41` C19/C21).
     * Attempts to rewrite Block 0 with its exact identical 16 bytes using Sector 0 Key A (and Key B if enabled).
     * - Expected on spec-compliant AMS-safe CUID: BOTH writes FAIL (NAK/IOException).
     * - If EITHER succeeds: silicon ignores Sector 0 `(0,1,0)` Block-0 ACL -> WARN user before AMS use!
     */
    private fun runCuidBlock0SelfTest(
        io: MifareTagIo,
        tagType: TagTargetType,
        targetBlock0: ByteArray,
        targetKeys: BambuHkdf.DerivedKeySet,
        effectiveMode: AccessBitMode,
    ): CuidBlock0SelfTestResult {
        if (tagType != TagTargetType.CUID) return CuidBlock0SelfTestResult.NOT_APPLICABLE
        return TagProbe.runNonDestructiveBlock0SelfTest(io, targetBlock0, targetKeys, effectiveMode)
    }
}
