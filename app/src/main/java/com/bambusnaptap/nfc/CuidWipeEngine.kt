package com.bambusnaptap.nfc

import java.io.IOException

/**
 * Safe CUID Gen2 wipe & direct-overwrite unlock engine.
 *
 * Implements the P0-audited **Sector-0-Only Non-Destructive Block-0 Mutability Probe + NAK-Reconnect Rollback**:
 * - NEVER touches Sectors 1..15 or alters any data block before proving Block 0 is writable!
 * - If the user accidentally taps a genuine Bambu spool tag or a fused FUID, the probe unlocks ONLY
 *   Sector 0's ACL (`FF 07 80` while preserving `derivedA[0]/derivedB[0]`), attempts a non-destructive
 *   `writeBlock(0, exactOrigBlock0)`, catches the hardware NAK/IOException, reconnects, and immediately
 *   rolls Sector 0's trailer back to its original ACL (`87 87 87` or `8F 07 87`) — **ZERO data loss**.
 */
class CuidWipeEngine {

    internal sealed class UnlockResult {
        data class UnlockedToFactoryKeys(
            val oldUidHex: String,
            val previousMode: AccessBitMode,
        ) : UnlockResult()

        data class ReadOnlyBlock0AbortedSafely(
            val uidHex: String,
            val restoredAcl: AccessBitMode,
            val message: String,
            val rollbackSucceeded: Boolean = true,
        ) : UnlockResult()

        data class Error(
            val code: NfcErrorCode,
            val message: String,
            val cause: Throwable? = null,
            val detail: NfcErrorDetail = NfcErrorDetail.GENERIC,
            val sector: Int? = null,
            val blockInSector: Int? = null,
            val expectedMode: AccessBitMode? = null,
        ) : UnlockResult()
    }

    /**
     * Erases a reusable Bambu-keyed CUID (`8F 07 87`, `87 87 87`, or `BAMBU_UNLOCKED_RECOVERY`)
     * back to a clean blank factory tag (`FF..FF`, `FF 07 80 69`, clean zeroed data blocks, valid dummy Block 0).
     */
    fun wipeToBlank(
        io: MifareTagIo,
        onProgress: (WriteProgress) -> Unit = {},
    ): WipeOutcome {
        return try {
            io.connect()
            val probe = TagProbe.probeForWrite(io)
            when (probe.classification) {
                TagClassification.UNSUPPORTED_TAG_TYPE -> return WipeOutcome.Error(
                    code = NfcErrorCode.UNSUPPORTED_TAG_TYPE,
                    message = "不支持的标签类型（需 MIFARE Classic 1K，ATQA=04 00，SAK=08）",
                    detail = NfcErrorDetail.UNSUPPORTED_TAG_TYPE,
                )
                TagClassification.FOREIGN_OR_LOCKED -> return WipeOutcome.Error(
                    code = NfcErrorCode.FOREIGN_OR_LOCKED_TAG,
                    message = "非拓竹密钥标签（可能是门禁卡或公交卡），已拒绝擦除以防误损",
                    detail = NfcErrorDetail.FOREIGN_OR_LOCKED_TAG,
                )
                TagClassification.BAMBU_LOCKED_07878F -> return WipeOutcome.Error(
                    code = NfcErrorCode.PERMANENTLY_LOCKED_07878F,
                    message = "此标签已处于 07 87 8F 永久软件锁死状态，无法擦除或复写",
                    detail = NfcErrorDetail.PERMANENTLY_LOCKED_07878F,
                )
                TagClassification.BLANK_FACTORY -> return WipeOutcome.Success(
                    oldUidHex = probe.uidHex,
                    newUidHex = probe.uidHex,
                    previousMode = AccessBitMode.FACTORY_BLANK_FF0780,
                )
                TagClassification.BAMBU_REUSABLE_8F0787,
                TagClassification.BAMBU_ORIGINAL_878787,
                TagClassification.BAMBU_UNLOCKED_RECOVERY,
                TagClassification.PARTIAL_TEAR,
                -> {
                    val origMode = probe.primaryAccessMode ?: AccessBitMode.BAMBU_ORIGINAL_878787
                    when (val unlock = unlockAllSectorsSafely(io, io.uid, origMode, onProgress)) {
                        is UnlockResult.ReadOnlyBlock0AbortedSafely ->
                            WipeOutcome.ReadOnlyBlock0AbortedSafely(
                                uidHex = unlock.uidHex,
                                restoredAcl = unlock.restoredAcl,
                                message = unlock.message,
                                rollbackSucceeded = unlock.rollbackSucceeded,
                            )
                        is UnlockResult.Error ->
                            WipeOutcome.Error(
                                code = unlock.code,
                                message = unlock.message,
                                cause = unlock.cause,
                                detail = unlock.detail,
                                sector = unlock.sector,
                                blockInSector = unlock.blockInSector,
                                expectedMode = unlock.expectedMode,
                            )
                        is UnlockResult.UnlockedToFactoryKeys -> {
                            // Clear all 47 data blocks and write a clean, BCC-valid dummy Block 0
                            val zeroBlock = ByteArray(16)
                            val dummyBlock0 = SectorTrailerBuilder.buildBlankDummyBlock0()
                            onProgress(WriteProgress(WritePhase.WIPING_CUID, 16, 20, "正在清空数据块并重置空白 UID..."))
                            for (s in 1..15) {
                                if (!io.authenticateSectorWithKeyA(s, AccessBitMode.KEY_DEFAULT_FF)) {
                                    return WipeOutcome.Error(
                                        code = NfcErrorCode.RF_IO_ERROR,
                                        message = "清空扇区 $s 密钥认证失败",
                                        detail = NfcErrorDetail.WIPE_CLEAR_SECTOR_AUTH_FAILED,
                                        sector = s,
                                    )
                                }
                                for (b in 0..2) {
                                    io.writeBlock(s * 4 + b, zeroBlock)
                                }
                            }
                            if (!io.authenticateSectorWithKeyA(0, AccessBitMode.KEY_DEFAULT_FF)) {
                                return WipeOutcome.Error(
                                    code = NfcErrorCode.RF_IO_ERROR,
                                    message = "清空扇区 0 密钥认证失败",
                                    detail = NfcErrorDetail.WIPE_CLEAR_SECTOR_AUTH_FAILED,
                                    sector = 0,
                                )
                            }
                            io.writeBlock(1, zeroBlock)
                            io.writeBlock(2, zeroBlock)
                            io.writeBlock(0, dummyBlock0)
                            onProgress(WriteProgress(WritePhase.COMPLETED, 20, 20, "CUID 标签已擦除为空白卡"))
                            WipeOutcome.Success(
                                oldUidHex = unlock.oldUidHex,
                                newUidHex = dummyBlock0.copyOfRange(0, 4).toHexUpper(),
                                previousMode = unlock.previousMode,
                            )
                        }
                    }
                }
            }
        } catch (e: IOException) {
            WipeOutcome.Error(
                code = NfcErrorCode.RF_IO_ERROR,
                message = "擦除过程中通信中断：${e.message ?: "请重新贴卡"}",
                cause = e,
                detail = NfcErrorDetail.RF_IO_INTERRUPTED,
            )
        } catch (e: IllegalStateException) {
            WipeOutcome.Error(
                code = NfcErrorCode.RF_IO_ERROR,
                message = "NFC 连接状态异常：${e.message ?: "请重新贴卡"}",
                cause = e,
                detail = NfcErrorDetail.NFC_STATE_INVALID,
            )
        } finally {
            io.close()
        }
    }

    /**
     * One-tap recovery for a tag left in `BAMBU_UNLOCKED_RECOVERY` (`derivedA[0]` + `FF 07 80` on Sector 0)
     * in the rare event RF tore right during the ~15 ms probe rollback window.
     */
    fun restoreUnlockedRecoveryTag(
        io: MifareTagIo,
        restoreMode: AccessBitMode = AccessBitMode.BAMBU_ORIGINAL_878787,
    ): WipeOutcome {
        return try {
            io.connect()
            val uid = io.uid
            val uidHex = uid.toHexUpper()
            val derived = BambuHkdf.deriveKeys(uid)
            if (!io.authenticateSectorWithKeyA(0, derived.keyA(0))) {
                return WipeOutcome.Error(
                    code = NfcErrorCode.FOREIGN_OR_LOCKED_TAG,
                    message = "无法使用拓竹派生 Key A 认证扇区 0",
                    detail = NfcErrorDetail.SECTOR0_BAMBU_AUTH_FAILED,
                    sector = 0,
                )
            }
            val trailer = SectorTrailerBuilder.build(
                keyA = derived.keyA(0),
                mode = restoreMode,
                keyB = derived.keyB(0),
                gpb = AccessBitMode.GPB_BAMBU,
            )
            io.writeBlock(3, trailer)
            WipeOutcome.RestoredUnlockedTag(uidHex = uidHex, restoredAcl = restoreMode)
        } catch (e: IOException) {
            WipeOutcome.Error(
                code = NfcErrorCode.RF_IO_ERROR,
                message = "恢复扇区 0 权限位失败：${e.message}",
                cause = e,
                detail = NfcErrorDetail.RESTORE_SECTOR0_FAILED,
                sector = 0,
            )
        } catch (e: IllegalStateException) {
            WipeOutcome.Error(
                code = NfcErrorCode.RF_IO_ERROR,
                message = "NFC 连接状态异常：${e.message}",
                cause = e,
                detail = NfcErrorDetail.NFC_STATE_INVALID,
            )
        } finally {
            io.close()
        }
    }

    /**
     * Core Sector-0-Only Non-Destructive Block-0 Mutability Probe + Rollback + 16-Sector Unlock.
     * Caller owns [io.connect]/[io.close] lifecycle when invoked from [MifareWriteEngine].
     */
    @Throws(IOException::class)
    internal fun unlockAllSectorsSafely(
        io: MifareTagIo,
        currentUid: ByteArray,
        origMode: AccessBitMode,
        onProgress: (WriteProgress) -> Unit = {},
    ): UnlockResult {
        if (origMode == AccessBitMode.CUID_FULL_LOCK_07878F) {
            return UnlockResult.Error(
                code = NfcErrorCode.PERMANENTLY_LOCKED_07878F,
                message = "此标签为 07 87 8F 永久锁死状态，无法解锁",
                detail = NfcErrorDetail.PERMANENTLY_LOCKED_07878F,
            )
        }

        val uidHex = currentUid.toHexUpper()
        val derived = BambuHkdf.deriveKeys(currentUid)

        // Step W0: Snapshot Sector 0 (ZERO writes)
        // Bug #15 fix: Support PARTIAL_TEAR CUID tags where Sector 0 is still factory FF..FF
        // while Sectors 1..N already hold Bambu derived keys! Still run Block-0 mutability probe FIRST.
        onProgress(WriteProgress(WritePhase.WIPING_CUID, 0, 20, "正在对扇区 0 执行无损 Block 0 探测..."))
        val blankTrailer = SectorTrailerBuilder.buildFactoryBlankTrailer(AccessBitMode.GPB_BAMBU)
        val s0IsFactoryBlank = TagProbe.safeAuthA(io, 0, AccessBitMode.KEY_DEFAULT_FF)
        val actualOrigMode: AccessBitMode

        if (s0IsFactoryBlank) {
            val origBlock0 = io.readBlock(0)
            val origTrailer0 = io.readBlock(3)
            actualOrigMode = AccessBitMode.fromAccessBytes(origTrailer0[6], origTrailer0[7], origTrailer0[8])
                ?: AccessBitMode.FACTORY_BLANK_FF0780

            // Non-destructive Block-0 write probe via FF..FF (protects torn FUID with fused Block 0!)
            val block0Writable = try {
                io.writeBlock(0, origBlock0)
                true
            } catch (_: IOException) {
                false
            }
            if (!block0Writable) {
                try {
                    io.reconnect()
                } catch (_: IOException) {
                    // Card lifted; zero sectors were modified anyway
                }
                return UnlockResult.ReadOnlyBlock0AbortedSafely(
                    uidHex = uidHex,
                    restoredAcl = actualOrigMode,
                    message = "检测到只读 Block 0（已熔断 FUID 或普通只读卡），已安全中止且未修改扇区 1–15 数据",
                    rollbackSucceeded = true,
                )
            }
            if (actualOrigMode != AccessBitMode.FACTORY_BLANK_FF0780) {
                if (!TagProbe.safeAuthA(io, 0, AccessBitMode.KEY_DEFAULT_FF)) {
                    return UnlockResult.Error(
                        code = NfcErrorCode.RF_IO_ERROR,
                        message = "重置扇区 0 权限位失败",
                        detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                        sector = 0,
                    )
                }
                io.writeBlock(3, blankTrailer)
            }
        } else {
            if (!TagProbe.safeAuthA(io, 0, derived.keyA(0))) {
                return UnlockResult.Error(
                    code = NfcErrorCode.FOREIGN_OR_LOCKED_TAG,
                    message = "无法使用拓竹 Key A 认证扇区 0",
                    detail = NfcErrorDetail.SECTOR0_BAMBU_AUTH_FAILED,
                    sector = 0,
                )
            }
            val origBlock0 = io.readBlock(0)
            val origTrailer0 = io.readBlock(3)
            actualOrigMode = AccessBitMode.fromAccessBytes(origTrailer0[6], origTrailer0[7], origTrailer0[8])
                ?: origMode
            val origGpb = origTrailer0[9]

            if (actualOrigMode == AccessBitMode.CUID_FULL_LOCK_07878F) {
                return UnlockResult.Error(
                    code = NfcErrorCode.PERMANENTLY_LOCKED_07878F,
                    message = "此标签扇区 0 为 07 87 8F 永久锁死状态，无法解锁",
                    detail = NfcErrorDetail.PERMANENTLY_LOCKED_07878F,
                    sector = 0,
                )
            }

            // Step W1: Unlock Sector 0 ACL ONLY to FF 07 80 while KEEPING derivedA[0] & derivedB[0] intact!
            val unlockedS0KeepKeys = SectorTrailerBuilder.build(
                keyA = derived.keyA(0),
                mode = AccessBitMode.FACTORY_BLANK_FF0780,
                keyB = derived.keyB(0),
                gpb = origGpb,
            )
            if (actualOrigMode != AccessBitMode.FACTORY_BLANK_FF0780) {
                val s0UnlockAuthed = when (actualOrigMode) {
                    AccessBitMode.BAMBU_ORIGINAL_878787 -> TagProbe.safeAuthB(io, 0, derived.keyB(0))
                    AccessBitMode.CUID_REUSABLE_8F0787 ->
                        TagProbe.safeAuthA(io, 0, derived.keyA(0)) || TagProbe.safeAuthB(io, 0, derived.keyB(0))
                    else -> false
                }
                if (!s0UnlockAuthed) {
                    return UnlockResult.Error(
                        code = NfcErrorCode.RF_IO_ERROR,
                        message = "扇区 0 解锁认证失败（当前权限位 ${actualOrigMode.hexCode}）",
                        detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                        sector = 0,
                        expectedMode = actualOrigMode,
                    )
                }
                io.writeBlock(3, unlockedS0KeepKeys)
            }

            // Step W2: Non-Destructive Block-0 Write Probe (exact identical 16 bytes!)
            // Under FF 07 80, Key A has full R/W access to Block 0 & Trailer 3.
            if (!TagProbe.safeAuthA(io, 0, derived.keyA(0))) {
                return UnlockResult.Error(
                    code = NfcErrorCode.RF_IO_ERROR,
                    message = "扇区 0 解锁后 Key A 重新认证失败",
                    detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                    sector = 0,
                )
            }
            val block0Writable = try {
                io.writeBlock(0, origBlock0)
                true
            } catch (_: IOException) {
                false
            }

            if (!block0Writable) {
                // Genuine Bambu spool tag or fused FUID!
                // MIFARE NAK drops auth / HALTs the card -> MUST reconnect & re-auth before rollback!
                val restoreMode = if (actualOrigMode == AccessBitMode.FACTORY_BLANK_FF0780) {
                    AccessBitMode.BAMBU_ORIGINAL_878787
                } else {
                    actualOrigMode
                }
                val rollbackOk = try {
                    io.reconnect()
                    if (!io.authenticateSectorWithKeyA(0, derived.keyA(0))) {
                        false
                    } else {
                        val restoredTrailer0 = SectorTrailerBuilder.build(
                            keyA = derived.keyA(0),
                            mode = restoreMode,
                            keyB = derived.keyB(0),
                            gpb = origGpb,
                        )
                        io.writeBlock(3, restoredTrailer0)
                        if (!io.authenticateSectorWithKeyA(0, derived.keyA(0))) {
                            false
                        } else {
                            val verifyTr = io.readBlock(3)
                            AccessBitMode.fromAccessBytes(verifyTr[6], verifyTr[7], verifyTr[8]) == restoreMode
                        }
                    }
                } catch (_: IOException) {
                    false
                }

                val msg = if (rollbackOk) {
                    "检测到只读 Block 0（原厂拓竹标签或已锁死 FUID），已自动回滚原权限位 (${restoreMode.hexCode}) 且未修改任何数据，请更换空白卡或可复写 CUID"
                } else {
                    "检测到只读 Block 0（原厂标签或已锁 FUID），回滚时卡片移开；原数据 100% 完整，请在「读卡」页轻贴一键恢复 ${restoreMode.hexCode}"
                }
                return UnlockResult.ReadOnlyBlock0AbortedSafely(
                    uidHex = uidHex,
                    restoredAcl = restoreMode,
                    message = msg,
                    rollbackSucceeded = rollbackOk,
                )
            }

            // Block 0 is CONFIRMED WRITABLE (CUID Gen2)! Reset Sector 0 trailer to FF..FF first.
            if (!TagProbe.safeAuthA(io, 0, derived.keyA(0))) {
                return UnlockResult.Error(
                    code = NfcErrorCode.RF_IO_ERROR,
                    message = "重置扇区 0 密钥失败",
                    detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                    sector = 0,
                )
            }
            io.writeBlock(3, blankTrailer)
        }
        onProgress(WriteProgress(WritePhase.WIPING_CUID, 1, 20, "已确认可复写 CUID，正在解锁扇区 1–15..."))

        for (s in 1..15) {
            if (TagProbe.safeAuthA(io, s, AccessBitMode.KEY_DEFAULT_FF)) {
                // Already unlocked to FF..FF (e.g. partial tear retry)
                val tr = io.readBlock(s * 4 + 3)
                if (AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8]) != AccessBitMode.FACTORY_BLANK_FF0780) {
                    io.writeBlock(s * 4 + 3, blankTrailer)
                }
                onProgress(WriteProgress(WritePhase.WIPING_CUID, s + 1, 20, "正在解锁扇区 $s/15..."))
                continue
            }

            if (!TagProbe.safeAuthA(io, s, derived.keyA(s))) {
                return UnlockResult.Error(
                    code = NfcErrorCode.RF_IO_ERROR,
                    message = "解锁扇区 $s 失败：Key A 认证未通过",
                    detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                    sector = s,
                )
            }
            val tr = io.readBlock(s * 4 + 3)
            val sMode = AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8])
                ?: return UnlockResult.Error(
                    code = NfcErrorCode.RF_IO_ERROR,
                    message = "扇区 $s 权限位未知，中止解锁",
                    detail = NfcErrorDetail.WIPE_UNKNOWN_SECTOR_ACL,
                    sector = s,
                )

            when (sMode) {
                AccessBitMode.BAMBU_ORIGINAL_878787 -> {
                    // Pass 1: Key B unlocks ACL from 87 87 87 -> FF 07 80 preserving keys
                    if (!TagProbe.safeAuthB(io, s, derived.keyB(s))) {
                        return UnlockResult.Error(
                            code = NfcErrorCode.RF_IO_ERROR,
                            message = "扇区 $s Key B 解锁 87 87 87 失败",
                            detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                            sector = s,
                            expectedMode = sMode,
                        )
                    }
                    io.writeBlock(
                        s * 4 + 3,
                        SectorTrailerBuilder.build(derived.keyA(s), AccessBitMode.FACTORY_BLANK_FF0780, derived.keyB(s), tr[9]),
                    )
                    // Pass 2: Key A resets keys to FF..FF
                    if (!TagProbe.safeAuthA(io, s, derived.keyA(s))) {
                        return UnlockResult.Error(
                            code = NfcErrorCode.RF_IO_ERROR,
                            message = "扇区 $s Key A 重置默认密钥失败",
                            detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                            sector = s,
                        )
                    }
                    io.writeBlock(s * 4 + 3, blankTrailer)
                }
                AccessBitMode.CUID_REUSABLE_8F0787,
                AccessBitMode.FACTORY_BLANK_FF0780,
                -> {
                    val authed = TagProbe.safeAuthA(io, s, derived.keyA(s)) ||
                        TagProbe.safeAuthB(io, s, derived.keyB(s))
                    if (!authed) {
                        return UnlockResult.Error(
                            code = NfcErrorCode.RF_IO_ERROR,
                            message = "扇区 $s 重置密钥认证失败",
                            detail = NfcErrorDetail.WIPE_UNLOCK_SECTOR_FAILED,
                            sector = s,
                        )
                    }
                    io.writeBlock(s * 4 + 3, blankTrailer)
                }
                AccessBitMode.CUID_FULL_LOCK_07878F -> {
                    return UnlockResult.Error(
                        code = NfcErrorCode.PERMANENTLY_LOCKED_07878F,
                        message = "扇区 $s 为 07 87 8F 永久锁死状态，无法解锁",
                        detail = NfcErrorDetail.PERMANENTLY_LOCKED_07878F,
                        sector = s,
                    )
                }
            }
            onProgress(WriteProgress(WritePhase.WIPING_CUID, s + 1, 20, "正在解锁扇区 $s/15..."))
        }

        return UnlockResult.UnlockedToFactoryKeys(
            oldUidHex = uidHex,
            previousMode = actualOrigMode,
        )
    }
}
