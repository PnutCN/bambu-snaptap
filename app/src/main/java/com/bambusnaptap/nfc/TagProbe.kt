package com.bambusnaptap.nfc

import java.io.IOException

/**
 * Probes MIFARE Classic 1K tags to classify state (Blank / Partial Tear / Bambu 87 87 87 /
 * Bambu 8F 07 87 / Bambu 07 87 8F / Unlocked Recovery / Foreign / Unsupported) and performs
 * full 16-sector readback & Bambu payload decoding for Tag Inspector.
 */
object TagProbe {

    private val PAYLOAD_DECODE_BLOCKS = listOf(0, 1, 2, 4, 5, 6, 8, 9, 12, 14, 16)

    fun isValidClassic1KMeta(io: MifareTagIo): Boolean {
        if (!io.isClassic1K || io.uid.size != 4) return false
        val atqa = io.atqa
        val atqaOk = atqa.size == 2 && atqa[0] == 0x04.toByte() && atqa[1] == 0x00.toByte()
        val sakInt = io.sak.toInt() and 0xFF
        val sakOk = sakInt == 0x08 || sakInt == 0x88
        return atqaOk && sakOk
    }

    /**
     * Fast probe used before write operations. Does not write any bytes to the tag.
     */
    @Throws(IOException::class)
    fun probeForWrite(
        io: MifareTagIo,
        activeSession: WriteSession? = null,
    ): TagProbeResult = probeInternal(io = io, fullInspect = false, activeSession = activeSession)

    data class TagInspectOutcome(
        val probe: TagProbeResult,
        val block0SelfTest: CuidBlock0SelfTestResult,
    ) {
        val rawData48: ByteArray? get() = probe.rawData48
    }

    /**
     * One-shot lifecycle-managed inspection for Tag Inspector (handles `io.connect()` & `finally { io.close() }`).
     * When [runBlock0SelfTest] is true on a Bambu-keyed tag (`87 87 87` / `8F 07 87` / `07 87 8F`),
     * also executes the non-destructive identical-bytes Block-0 ACL write test in the same RF session.
     */
    @Throws(IOException::class)
    fun inspectTag(
        io: MifareTagIo,
        runBlock0SelfTest: Boolean = false,
    ): TagInspectOutcome {
        return try {
            io.connect()
            val probe = inspectFull(io)
            val selfTest = if (
                runBlock0SelfTest &&
                probe.block0Hex != null &&
                probe.primaryAccessMode != null &&
                probe.classification in setOf(
                    TagClassification.BAMBU_ORIGINAL_878787,
                    TagClassification.BAMBU_REUSABLE_8F0787,
                    TagClassification.BAMBU_LOCKED_07878F,
                )
            ) {
                val block0 = probe.block0Hex.hexToBytes()
                val keys = BambuHkdf.deriveKeys(block0.copyOfRange(0, 4))
                runNonDestructiveBlock0SelfTest(io, block0, keys, probe.primaryAccessMode)
            } else {
                CuidBlock0SelfTestResult.NOT_APPLICABLE
            }
            TagInspectOutcome(probe = probe, block0SelfTest = selfTest)
        } finally {
            io.close()
        }
    }

    /**
     * Non-destructive Block-0 ACL self-test (writes exact identical Block 0 bytes).
     * Expects `io` already connected. Used by both [MifareWriteEngine] and [inspectTag].
     */
    internal fun runNonDestructiveBlock0SelfTest(
        io: MifareTagIo,
        targetBlock0: ByteArray,
        targetKeys: BambuHkdf.DerivedKeySet,
        effectiveMode: AccessBitMode,
    ): CuidBlock0SelfTestResult {
        return try {
            if (!safeAuthA(io, 0, targetKeys.keyA(0))) {
                return CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR
            }
            val keyAWriteSucceeded = try {
                io.writeBlock(0, targetBlock0)
                true
            } catch (_: IOException) {
                false
            }
            if (keyAWriteSucceeded) {
                return CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING
            }

            io.reconnect()

            if (effectiveMode.keyBAuthSupported) {
                if (!safeAuthB(io, 0, targetKeys.keyB(0))) {
                    return CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR
                }
                val keyBWriteSucceeded = try {
                    io.writeBlock(0, targetBlock0)
                    true
                } catch (_: IOException) {
                    false
                }
                if (keyBWriteSucceeded) {
                    return CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING
                }
            } else {
                val quirkyKeyBAuthed = io.authenticateSectorWithKeyB(0, targetKeys.keyB(0))
                if (quirkyKeyBAuthed) {
                    val keyBWriteSucceeded = try {
                        io.writeBlock(0, targetBlock0)
                        true
                    } catch (_: IOException) {
                        false
                    }
                    if (keyBWriteSucceeded) {
                        return CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING
                    }
                }
            }

            CuidBlock0SelfTestResult.PASSED_AMS_SAFE
        } catch (_: IOException) {
            CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR
        }
    }

    /**
     * Full 16-sector audit & payload decode for Tag Inspector.
     * Correctly accounts for NXP MF1S50 Table 6 Note 1: under `8F 07 87` (010/001), Key B auth is
     * disabled by spec-compliant silicon, so Key B is verified via plaintext bytes `[10..15]` read by Key A.
     */
    @Throws(IOException::class)
    fun inspectFull(io: MifareTagIo): TagProbeResult =
        probeInternal(io = io, fullInspect = true, activeSession = null)

    @Throws(IOException::class)
    private fun probeInternal(
        io: MifareTagIo,
        fullInspect: Boolean,
        activeSession: WriteSession?,
    ): TagProbeResult {
        val uid = io.uid
        val uidHex = uid.toHexUpper()
        val atqaHex = io.atqa.toHexUpper(" ")
        val sakHex = "%02X".format(io.sak.toInt() and 0xFF)

        if (!isValidClassic1KMeta(io)) {
            return TagProbeResult(
                uidHex = uidHex,
                atqaHex = atqaHex,
                sakHex = sakHex,
                classification = TagClassification.UNSUPPORTED_TAG_TYPE,
                primaryAccessMode = null,
                sectorHealth = emptyList(),
                decodedInfo = null,
                block0Hex = null,
            )
        }

        val derived = BambuHkdf.deriveKeys(uid)
        val targetUidMatches = activeSession != null && activeSession.payload.uidHex() == uidHex

        // Step 1: Probe Sector 0 with FF..FF first, then Bambu derived Key A
        val s0BlankAuth = safeAuthA(io, 0, AccessBitMode.KEY_DEFAULT_FF)
        if (s0BlankAuth) {
            val block0 = io.readBlock(0)
            val trailer0 = io.readBlock(3)
            val mode0 = AccessBitMode.fromAccessBytes(trailer0[6], trailer0[7], trailer0[8])

            // Check if any higher sector already carries Bambu derived keys (tear mid-Step 4)
            // or if Sector 0 already holds target UID while still unlocked (tear between Step 3 and Step 4).
            val sectorsToScan = if (fullInspect) (0..15).toList() else (0..15).toList()
            val health = mutableListOf<SectorHealth>()
            var blankCount = 0
            var bambuCount = 0

            for (s in sectorsToScan) {
                if (safeAuthA(io, s, AccessBitMode.KEY_DEFAULT_FF)) {
                    val tr = io.readBlock(s * 4 + 3)
                    val m = AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8])
                    blankCount++
                    health.add(
                        SectorHealth(
                            sector = s,
                            authKeyAOk = true,
                            authKeyBOk = null,
                            accessMode = m,
                            rawAccessHex = tr.copyOfRange(6, 9).toHexUpper(" "),
                            gpb = tr[9],
                            keyBReadableMatch = tr.copyOfRange(10, 16).contentEquals(AccessBitMode.KEY_DEFAULT_FF),
                        ),
                    )
                } else if (safeAuthA(io, s, derived.keyA(s))) {
                    val tr = io.readBlock(s * 4 + 3)
                    val m = AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8])
                    bambuCount++
                    health.add(
                        SectorHealth(
                            sector = s,
                            authKeyAOk = true,
                            authKeyBOk = probeKeyBIfSupported(io, s, m, derived.keyB(s)),
                            accessMode = m,
                            rawAccessHex = tr.copyOfRange(6, 9).toHexUpper(" "),
                            gpb = tr[9],
                            keyBReadableMatch = checkPlaintextKeyB(tr, m, derived.keyB(s)),
                        ),
                    )
                } else {
                    health.add(
                        SectorHealth(
                            sector = s,
                            authKeyAOk = false,
                            authKeyBOk = false,
                            accessMode = null,
                            rawAccessHex = "?? ?? ??",
                            gpb = 0,
                            keyBReadableMatch = null,
                        ),
                    )
                }
            }

            val classification = when {
                bambuCount > 0 || targetUidMatches -> TagClassification.PARTIAL_TEAR
                blankCount == 16 && mode0 == AccessBitMode.FACTORY_BLANK_FF0780 -> TagClassification.BLANK_FACTORY
                else -> TagClassification.FOREIGN_OR_LOCKED
            }

            return TagProbeResult(
                uidHex = uidHex,
                atqaHex = atqaHex,
                sakHex = sakHex,
                classification = classification,
                primaryAccessMode = mode0,
                sectorHealth = health,
                decodedInfo = null,
                block0Hex = block0.toHexUpper(),
            )
        }

        // Step 2: Try Bambu derived Key A on Sector 0
        val s0BambuAuth = safeAuthA(io, 0, derived.keyA(0))
        if (!s0BambuAuth) {
            return TagProbeResult(
                uidHex = uidHex,
                atqaHex = atqaHex,
                sakHex = sakHex,
                classification = TagClassification.FOREIGN_OR_LOCKED,
                primaryAccessMode = null,
                sectorHealth = emptyList(),
                decodedInfo = null,
                block0Hex = null,
            )
        }

        val block0 = io.readBlock(0)
        val trailer0 = io.readBlock(3)
        val primaryMode = AccessBitMode.fromAccessBytes(trailer0[6], trailer0[7], trailer0[8])
        val blocksForDecode = mutableMapOf<Int, ByteArray>()
        blocksForDecode[0] = block0
        val capturedData48 = if (fullInspect) ByteArray(WritePayload.DATA48_BYTE_SIZE) else null
        if (capturedData48 != null) {
            System.arraycopy(block0, 0, capturedData48, 0, 16)
        }

        val health = mutableListOf<SectorHealth>()
        val sectorsToInspect = if (fullInspect) (0..15).toList() else listOf(0, 1, 2, 3, 4, 15)
        var anyBlankSector = false
        var all16SectorsRead = fullInspect

        for (s in sectorsToInspect) {
            val authA = safeAuthA(io, s, derived.keyA(s))
            if (authA) {
                val tr = io.readBlock(s * 4 + 3)
                val m = AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8])
                // Read data blocks while authenticated with Key A:
                // Full inspect reads all 48 data blocks (for lossless Data48 local dump import);
                // fast write probe reads only decode metadata blocks.
                for (b in 0..2) {
                    val absBlk = s * 4 + b
                    val needBlock = fullInspect || (absBlk in PAYLOAD_DECODE_BLOCKS && absBlk !in blocksForDecode)
                    if (needBlock) {
                        val blkBytes = if (absBlk == 0) block0 else io.readBlock(absBlk)
                        if (absBlk in PAYLOAD_DECODE_BLOCKS) {
                            blocksForDecode[absBlk] = blkBytes
                        }
                        if (capturedData48 != null) {
                            System.arraycopy(blkBytes, 0, capturedData48, (s * 3 + b) * 16, 16)
                        }
                    }
                }
                val keyBMatch = checkPlaintextKeyB(tr, m, derived.keyB(s))
                val authB = if (fullInspect || s == 0) {
                    probeKeyBIfSupported(io, s, m, derived.keyB(s))
                } else {
                    null
                }
                health.add(
                    SectorHealth(
                        sector = s,
                        authKeyAOk = true,
                        authKeyBOk = authB,
                        accessMode = m,
                        rawAccessHex = tr.copyOfRange(6, 9).toHexUpper(" "),
                        gpb = tr[9],
                        keyBReadableMatch = keyBMatch,
                    ),
                )
            } else if (safeAuthA(io, s, AccessBitMode.KEY_DEFAULT_FF)) {
                anyBlankSector = true
                all16SectorsRead = false
                val tr = io.readBlock(s * 4 + 3)
                health.add(
                    SectorHealth(
                        sector = s,
                        authKeyAOk = false,
                        authKeyBOk = null,
                        accessMode = AccessBitMode.fromAccessBytes(tr[6], tr[7], tr[8]),
                        rawAccessHex = tr.copyOfRange(6, 9).toHexUpper(" "),
                        gpb = tr[9],
                        keyBReadableMatch = null,
                    ),
                )
            } else {
                all16SectorsRead = false
                health.add(
                    SectorHealth(
                        sector = s,
                        authKeyAOk = false,
                        authKeyBOk = false,
                        accessMode = null,
                        rawAccessHex = "?? ?? ??",
                        gpb = 0,
                        keyBReadableMatch = null,
                    ),
                )
            }
        }

        val classification = when {
            anyBlankSector -> TagClassification.PARTIAL_TEAR
            primaryMode == AccessBitMode.CUID_REUSABLE_8F0787 -> TagClassification.BAMBU_REUSABLE_8F0787
            primaryMode == AccessBitMode.BAMBU_ORIGINAL_878787 -> TagClassification.BAMBU_ORIGINAL_878787
            primaryMode == AccessBitMode.CUID_FULL_LOCK_07878F -> TagClassification.BAMBU_LOCKED_07878F
            primaryMode == AccessBitMode.FACTORY_BLANK_FF0780 -> TagClassification.BAMBU_UNLOCKED_RECOVERY
            else -> TagClassification.FOREIGN_OR_LOCKED
        }

        val exportableData48 = if (
            capturedData48 != null &&
            all16SectorsRead &&
            classification in setOf(
                TagClassification.BAMBU_ORIGINAL_878787,
                TagClassification.BAMBU_REUSABLE_8F0787,
                TagClassification.BAMBU_LOCKED_07878F,
            ) &&
            AccessBits.validateBlock0(capturedData48.copyOfRange(0, 16)).valid
        ) {
            capturedData48
        } else {
            null
        }

        return TagProbeResult(
            uidHex = uidHex,
            atqaHex = atqaHex,
            sakHex = sakHex,
            classification = classification,
            primaryAccessMode = primaryMode,
            sectorHealth = health,
            decodedInfo = BambuTagDecoder.decode(blocksForDecode),
            block0Hex = block0.toHexUpper(),
            rawData48 = exportableData48,
        )
    }

    private fun checkPlaintextKeyB(trailer: ByteArray, mode: AccessBitMode?, expectedKeyB: ByteArray): Boolean? {
        if (mode == null || mode.keyBAuthSupported) return null
        // Under 8F 07 87 or FF 07 80, Key B is readable in plaintext via Key A (bytes 10..15)
        return trailer.copyOfRange(10, 16).contentEquals(expectedKeyB)
    }

    @Throws(IOException::class)
    private fun probeKeyBIfSupported(
        io: MifareTagIo,
        sector: Int,
        mode: AccessBitMode?,
        keyB: ByteArray,
    ): Boolean? {
        if (mode == null || !mode.keyBAuthSupported) {
            // Per NXP MF1S50 Table 6 Note 1, Key B auth is disabled when Key B is readable (e.g. 8F 07 87).
            return null
        }
        // safeAuthB already reconnects on failed auth (and propagates IOException if RF dropped)
        return safeAuthB(io, sector, keyB)
    }

    @Throws(IOException::class)
    internal fun safeAuthA(io: MifareTagIo, sector: Int, key: ByteArray): Boolean {
        val ok = io.authenticateSectorWithKeyA(sector, key)
        if (!ok) {
            // Propagate IOException on reconnect failure rather than leaving mfc disconnected (Bug #2)
            io.reconnect()
        }
        return ok
    }

    @Throws(IOException::class)
    internal fun safeAuthB(io: MifareTagIo, sector: Int, key: ByteArray): Boolean {
        val ok = io.authenticateSectorWithKeyB(sector, key)
        if (!ok) {
            // Propagate IOException on reconnect failure rather than leaving mfc disconnected (Bug #2)
            io.reconnect()
        }
        return ok
    }
}
