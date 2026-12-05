package com.bambusnaptap.nfc

import java.io.IOException

/**
 * High-fidelity NXP MF1S50YYX_V1 MIFARE Classic 1K simulator for JVM unit tests.
 *
 * Accurately enforces:
 * - Sector Trailer access-bit checksum validation (bad complement bricks sector)
 * - Data Block (000 / 010) and Trailer (001 / 101 / 111) read/write rules
 * - NXP Table 6 Note 1: Key B auth disabled when Key B is readable (001), unless quirky clone enabled
 * - Trailer (1,0,1) Key B write updates ONLY Access Bits + GPB while preserving existing Key A & Key B
 * - MIFARE Classic NAK -> HALT state requiring [reconnect] before subsequent commands
 * - Distinct silicon profiles: FUID (OTP Block 0), Genuine Bambu (RO Block 0), Spec-Compliant CUID,
 *   Leaky CUID (ignores Block 0 ACL), and Standard Read-Only Blank Card
 * - Deterministic tear injection & RF-drop-after-Block-0 simulation
 */
class FakeMifareTagIo(
    val profile: SiliconProfile,
    initialUid: ByteArray = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte()),
    private val quirkyCloneAllowsKeyBWhenReadable: Boolean = false,
) : MifareTagIo {

    enum class SiliconProfile {
        FUID_BLANK,
        GENUINE_BAMBU_READONLY_BLOCK0,
        CUID_SPEC_COMPLIANT,
        CUID_LEAKY_IGNORES_BLOCK0_ACL,
        STANDARD_BLANK_READONLY_BLOCK0,
    }

    private val blocks: Array<ByteArray> = Array(64) { ByteArray(16) }
    private val brickedSectors = BooleanArray(16)
    private var fuidBlock0Fused = profile == SiliconProfile.GENUINE_BAMBU_READONLY_BLOCK0 ||
        profile == SiliconProfile.STANDARD_BLANK_READONLY_BLOCK0

    private var connected = false
    private var halted = false
    private var authedSector: Int = -1
    private var authedWithKeyB: Boolean = false
    private var sessionUid: ByteArray = initialUid.copyOf()

    /** Chronological log of absolute block indices successfully written (or attempted). */
    val writeHistory: MutableList<Int> = mutableListOf()
    var writeAttemptCount: Int = 0
        private set

    /** Optional fault injection hooks for tear-recovery and reconnect-failure tests. */
    var failWriteOnAttemptNumber: Int? = null
    var failReadOnAttemptNumber: Int? = null
    var failReconnectOnCallNumber: Int? = null
    var dropRfImmediatelyAfterBlock0Write: Boolean = false
    var dropRfOnFirstAuthAfterBlock0Write: Boolean = false
    private var block0WrittenThisConnection = false
    var readAttemptCount: Int = 0
        private set
    var reconnectCallCount: Int = 0
        private set

    override val uid: ByteArray get() = sessionUid.copyOf()
    override val atqa: ByteArray get() = byteArrayOf(blocks[0][6], blocks[0][7])
    override val sak: Short get() = (blocks[0][5].toInt() and 0xFF).toShort()
    override val sectorCount: Int = 16
    override val blockCount: Int = 64
    override val isClassic1K: Boolean = true

    init {
        require(initialUid.size == 4)
        val bcc = (initialUid[0].toInt() xor initialUid[1].toInt() xor initialUid[2].toInt() xor initialUid[3].toInt()).toByte()
        blocks[0] = byteArrayOf(
            initialUid[0], initialUid[1], initialUid[2], initialUid[3],
            bcc, 0x08, 0x04, 0x00,
            0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
        )
        val blankTrailer = SectorTrailerBuilder.buildFactoryBlankTrailer()
        for (s in 0..15) {
            blocks[s * 4 + 3] = blankTrailer.copyOf()
        }
    }

    fun preloadBambuDump(payload: WritePayload, mode: AccessBitMode, fuseBlock0: Boolean = false) {
        for (s in 0..15) {
            for (b in 0..2) {
                blocks[s * 4 + b] = payload.dataBlock(s, b)
            }
        }
        val trailers = SectorTrailerBuilder.buildAllForUid(payload.uidBytes(), mode)
        for (s in 0..15) {
            blocks[s * 4 + 3] = trailers[s]
        }
        sessionUid = payload.uidBytes()
        if (fuseBlock0) fuidBlock0Fused = true
    }

    fun preloadForeignKeys(keyA: ByteArray = byteArrayOf(0x12, 0x34, 0x56, 0x78, 0x9A.toByte(), 0xBC.toByte())) {
        for (s in 0..15) {
            val tr = blocks[s * 4 + 3]
            System.arraycopy(keyA, 0, tr, 0, 6)
        }
    }

    fun snapshotAllBytes(): ByteArray {
        val out = ByteArray(1024)
        for (i in 0..63) {
            System.arraycopy(blocks[i], 0, out, i * 16, 16)
        }
        return out
    }

    fun rawBlock(absBlock: Int): ByteArray = blocks[absBlock].copyOf()

    fun preloadSectorFactoryBlank(sector: Int) {
        val blankTrailer = SectorTrailerBuilder.buildFactoryBlankTrailer()
        blocks[sector * 4 + 3] = blankTrailer
    }

    fun clearHistoryAndFaults() {
        writeHistory.clear()
        writeAttemptCount = 0
        readAttemptCount = 0
        reconnectCallCount = 0
        failWriteOnAttemptNumber = null
        failReadOnAttemptNumber = null
        failReconnectOnCallNumber = null
        dropRfImmediatelyAfterBlock0Write = false
        dropRfOnFirstAuthAfterBlock0Write = false
    }

    /** Simulates lifting and re-tapping the physical tag (picks up new UID from Block 0). */
    fun simulateNewTap() {
        connected = false
        halted = false
        authedSector = -1
        block0WrittenThisConnection = false
        sessionUid = blocks[0].copyOfRange(0, 4)
    }

    override fun connect() {
        connected = true
        halted = false
        authedSector = -1
        block0WrittenThisConnection = false
        sessionUid = blocks[0].copyOfRange(0, 4)
    }

    override fun reconnect() {
        connected = false
        reconnectCallCount++
        val failAt = failReconnectOnCallNumber
        if (failAt != null && reconnectCallCount == failAt) {
            throw IOException("Simulated reconnect RF drop on call #$reconnectCallCount")
        }
        connect()
    }

    override fun setTimeout(ms: Int) = Unit

    override fun authenticateSectorWithKeyA(sector: Int, key: ByteArray): Boolean {
        checkConnectedAndActive()
        if (dropRfOnFirstAuthAfterBlock0Write && block0WrittenThisConnection) {
            dropRfOnFirstAuthAfterBlock0Write = false
            connected = false
            throw IOException("Simulated TagLost after Block 0 UID switch")
        }
        if (brickedSectors[sector]) {
            halted = true
            return false
        }
        val tr = blocks[sector * 4 + 3]
        if (!AccessBits.isValidChecksum(tr[6], tr[7], tr[8])) {
            brickedSectors[sector] = true
            halted = true
            return false
        }
        val storedKeyA = tr.copyOfRange(0, 6)
        if (!storedKeyA.contentEquals(key)) {
            authedSector = -1
            halted = true
            return false
        }
        authedSector = sector
        authedWithKeyB = false
        return true
    }

    override fun authenticateSectorWithKeyB(sector: Int, key: ByteArray): Boolean {
        checkConnectedAndActive()
        if (brickedSectors[sector]) {
            halted = true
            return false
        }
        val tr = blocks[sector * 4 + 3]
        val decoded = AccessBits.decode(tr[6], tr[7], tr[8])
        if (!decoded.validChecksum) {
            brickedSectors[sector] = true
            halted = true
            return false
        }
        if (!decoded.keyBAuthAllowed && !quirkyCloneAllowsKeyBWhenReadable) {
            authedSector = -1
            halted = true
            return false
        }
        val storedKeyB = tr.copyOfRange(10, 16)
        if (!storedKeyB.contentEquals(key)) {
            authedSector = -1
            halted = true
            return false
        }
        authedSector = sector
        authedWithKeyB = true
        return true
    }

    override fun readBlock(blockIndex: Int): ByteArray {
        checkConnectedAndActive()
        readAttemptCount++
        val failAt = failReadOnAttemptNumber
        if (failAt != null && readAttemptCount == failAt) {
            connected = false
            throw IOException("Simulated RF tear on read attempt #$readAttemptCount (block $blockIndex)")
        }
        val sector = blockIndex / 4
        val blkInSec = blockIndex % 4
        if (authedSector != sector) throw IOException("Not authenticated for sector $sector")

        val tr = blocks[sector * 4 + 3]
        val decoded = AccessBits.decode(tr[6], tr[7], tr[8])
        if (!decoded.validChecksum) throw IOException("Sector $sector bricked (bad access checksum)")

        if (blkInSec < 3) {
            return blocks[blockIndex].copyOf()
        }

        // Reading Sector Trailer: Key A is ALWAYS returned as 00..00; Key B only readable under (0,0,0)/(0,1,0)/(0,0,1)
        val out = ByteArray(16)
        System.arraycopy(tr, 6, out, 6, 4) // Access bits + GPB
        if (!decoded.keyBAuthAllowed) {
            // Key B is readable by Key A
            if (!authedWithKeyB) {
                System.arraycopy(tr, 10, out, 10, 6)
            }
        }
        return out
    }

    override fun writeBlock(blockIndex: Int, data: ByteArray) {
        require(data.size == 16)
        checkConnectedAndActive()
        writeAttemptCount++
        val failAt = failWriteOnAttemptNumber
        if (failAt != null && writeAttemptCount == failAt) {
            connected = false
            throw IOException("Simulated RF tear on write attempt #$writeAttemptCount (block $blockIndex)")
        }

        val sector = blockIndex / 4
        val blkInSec = blockIndex % 4
        if (authedSector != sector) {
            halted = true
            throw IOException("Not authenticated for sector $sector")
        }

        val tr = blocks[sector * 4 + 3]
        val decoded = AccessBits.decode(tr[6], tr[7], tr[8])
        if (!decoded.validChecksum) {
            halted = true
            throw IOException("Sector $sector bricked")
        }

        if (blockIndex == 0) {
            if (fuidBlock0Fused) {
                halted = true
                throw IOException("NAK: Block 0 is hardware OTP read-only")
            }
            val block0Bits = decoded.dataBlock0
            val aclAllowsWrite = block0Bits.code == "000"
            if (!aclAllowsWrite && profile != SiliconProfile.CUID_LEAKY_IGNORES_BLOCK0_ACL) {
                halted = true
                throw IOException("NAK: Block 0 write forbidden by Sector 0 ACL (${block0Bits.code})")
            }
            blocks[0] = data.copyOf()
            writeHistory.add(0)
            block0WrittenThisConnection = true
            if (profile == SiliconProfile.FUID_BLANK) {
                fuidBlock0Fused = true
            }
            if (dropRfImmediatelyAfterBlock0Write) {
                dropRfImmediatelyAfterBlock0Write = false
                connected = false
                throw IOException("Simulated RF drop immediately after Block 0 write")
            }
            return
        }

        if (blkInSec < 3) {
            val bits = when (blkInSec) {
                0 -> decoded.dataBlock0
                1 -> decoded.dataBlock1
                else -> decoded.dataBlock2
            }
            if (bits.code != "000") {
                halted = true
                throw IOException("NAK: Data block $blockIndex is read-only under ACL ${bits.code}")
            }
            blocks[blockIndex] = data.copyOf()
            writeHistory.add(blockIndex)
            return
        }

        // Sector Trailer write (blkInSec == 3)
        val tCode = decoded.trailerBlock3.code
        when (tCode) {
            "001" -> {
                if (authedWithKeyB && !quirkyCloneAllowsKeyBWhenReadable) {
                    halted = true
                    throw IOException("NAK: Trailer (001) only writable by Key A")
                }
                blocks[blockIndex] = data.copyOf()
            }
            "101" -> {
                if (!authedWithKeyB) {
                    halted = true
                    throw IOException("NAK: Trailer (101) ACL only writable by Key B")
                }
                // NXP Table 6: under (1,0,1), Key A & Key B write = never, Access Bits write = Key B.
                // Hardware updates bytes 6..9 (ACL + GPB) while preserving existing Key A & Key B.
                System.arraycopy(data, 6, blocks[blockIndex], 6, 4)
            }
            "111" -> {
                halted = true
                throw IOException("NAK: Trailer (111) permanently write-locked")
            }
            else -> {
                halted = true
                throw IOException("NAK: Unsupported trailer ACL $tCode")
            }
        }
        writeHistory.add(blockIndex)
        if (!AccessBits.isValidChecksum(blocks[blockIndex][6], blocks[blockIndex][7], blocks[blockIndex][8])) {
            brickedSectors[sector] = true
        }
    }

    override fun close() {
        connected = false
        authedSector = -1
    }

    private fun checkConnectedAndActive() {
        if (!connected) throw IOException("Tag is not connected")
        if (halted) throw IOException("Tag is in HALT state; reconnect() required")
    }

    companion object {
        /** Builds a realistic, BCC-valid 768-byte Data48 payload with populated Bambu blocks & Block 16 dual color. */
        fun createTestPayload(
            uidHex: String = "0A8BD1F2",
            dumpIndex: Int = 0,
            detailedType: String = "PLA Basic",
            primaryRgba: ByteArray = byteArrayOf(0xFF.toByte(), 0x6A, 0x13, 0xFF.toByte()),
            secondRgba: ByteArray? = null,
        ): WritePayload {
            val uid = uidHex.hexToBytes()
            require(uid.size == 4)
            val bcc = (uid[0].toInt() xor uid[1].toInt() xor uid[2].toInt() xor uid[3].toInt()).toByte()
            val data48 = ByteArray(WritePayload.DATA48_BYTE_SIZE)

            fun putBlock(sector: Int, blk: Int, content: ByteArray) {
                val offset = (sector * 3 + blk) * 16
                System.arraycopy(content, 0, data48, offset, minOf(16, content.size))
            }

            // Block 0: UID + BCC + SAK=08 + ATQA=04 00 + mfr bytes
            putBlock(
                0, 0,
                byteArrayOf(
                    uid[0], uid[1], uid[2], uid[3], bcc, 0x08, 0x04, 0x00,
                    0x04, 0xE6.toByte(), 0x83.toByte(), 0xEA.toByte(), 0xB0.toByte(), 0x0A, 0xC8.toByte(), 0x90.toByte(),
                ),
            )
            // Block 1: Variant ID + Material ID
            putBlock(0, 1, "A00-A0\u0000\u0000GFA00\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII))
            // Block 2: Filament type
            putBlock(0, 2, "PLA".toByteArray(Charsets.US_ASCII))
            // Block 4: Detailed type
            putBlock(1, 0, detailedType.toByteArray(Charsets.US_ASCII))
            // Block 5: Primary RGBA + 1000g (E8 03) + 1.75f (00 00 E0 3F)
            putBlock(
                1, 1,
                byteArrayOf(
                    primaryRgba[0], primaryRgba[1], primaryRgba[2], primaryRgba[3],
                    0xE8.toByte(), 0x03, 0x00, 0x00,
                    0x00, 0x00, 0xE0.toByte(), 0x3F,
                    0x00, 0x00, 0x00, 0x00,
                ),
            )
            // Block 6: Temps (dry=55C, 8h, bedType=1, bed=55C, max=230C, min=190C)
            putBlock(
                1, 2,
                byteArrayOf(
                    55, 0, 8, 0, 1, 0, 55, 0,
                    230.toByte(), 0, 190.toByte(), 0,
                    0, 0, 0, 0,
                ),
            )
            // Block 9: Tray UID
            putBlock(2, 1, "FAB16037462141379B084A128D9DADA0".hexToBytes())
            // Block 12: Production date
            putBlock(3, 0, "2025_03_15_12_30".toByteArray(Charsets.US_ASCII))
            // Block 14: Filament length = 330m (4A 01 at offset 4)
            putBlock(3, 2, byteArrayOf(0, 0, 0, 0, 0x4A, 0x01))

            // Block 16: Optional 2nd color stored reversed as ABGR
            if (secondRgba != null) {
                putBlock(
                    4, 0,
                    byteArrayOf(
                        0x02, 0x00, // format ID
                        0x02, 0x00, // color count = 2
                        secondRgba[3], secondRgba[2], secondRgba[1], secondRgba[0], // ABGR
                    ),
                )
            }

            // Fill RSA signature region (S10..S15) with deterministic non-zero bytes
            for (s in 10..15) {
                for (b in 0..2) {
                    val sig = ByteArray(16) { i -> ((s * 31 + b * 7 + i + uid[0].toInt()) and 0xFF).toByte() }
                    putBlock(s, b, sig)
                }
            }

            return WritePayload(dumpIndex = dumpIndex, data48Blocks = data48)
        }
    }
}
