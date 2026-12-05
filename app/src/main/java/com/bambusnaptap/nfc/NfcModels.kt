package com.bambusnaptap.nfc

/**
 * Target physical RFID tag family selected by the user.
 * App default is [FUID] (community-proven hardware OTP Block 0 with official `87 87 87`).
 * [CUID] is labeled experimental and supports switchable access-bit modes plus post-write Block-0 self-test.
 */
enum class TagTargetType {
    FUID,
    CUID,
}

/**
 * Whitelisted MIFARE Classic 1K Sector Trailer access-bit presets (Bytes 6..8, GPB Byte 9 = 0x69).
 * All presets have mathematically verified complement nibbles (`(C_i ^ ~C_i) == 0xF`) to prevent bricking.
 */
enum class AccessBitMode(
    private val bytes: ByteArray,
    val hexCode: String,
    val keyBAuthSupported: Boolean,
    val isPermanentLock: Boolean,
    val isReusableOnSpecCuid: Boolean,
) {
    /** Official Bambu Lab trailer: Data (0,1,0) RO A|B; Trailer (1,0,1) ACL write by Key B, Key B auth enabled. */
    BAMBU_ORIGINAL_878787(
        bytes = byteArrayOf(0x87.toByte(), 0x87.toByte(), 0x87.toByte()),
        hexCode = "87 87 87",
        keyBAuthSupported = true,
        isPermanentLock = false,
        isReusableOnSpecCuid = true,
    ),

    /**
     * Experimental reusable CUID mode (Bambu-Lab-RFID-Tag-Guide#21):
     * Data (0,1,0) RO; Trailer (0,0,1) Key A writes keys & ACL, Key B readable by A (Key B auth disabled per NXP spec).
     */
    CUID_REUSABLE_8F0787(
        bytes = byteArrayOf(0x8F.toByte(), 0x07.toByte(), 0x87.toByte()),
        hexCode = "8F 07 87",
        keyBAuthSupported = false,
        isPermanentLock = false,
        isReusableOnSpecCuid = true,
    ),

    /**
     * Software full-lock CUID mode:
     * Data (0,1,0) RO A|B; Trailer (1,1,1) all writes never, Key B auth enabled. Permanent lock on spec-compliant CUID.
     */
    CUID_FULL_LOCK_07878F(
        bytes = byteArrayOf(0x07.toByte(), 0x87.toByte(), 0x8F.toByte()),
        hexCode = "07 87 8F",
        keyBAuthSupported = true,
        isPermanentLock = true,
        isReusableOnSpecCuid = false,
    ),

    /** Factory blank transport configuration: Data (0,0,0) R/W A|B; Trailer (0,0,1) Key A writes all. */
    FACTORY_BLANK_FF0780(
        bytes = byteArrayOf(0xFF.toByte(), 0x07.toByte(), 0x80.toByte()),
        hexCode = "FF 07 80",
        keyBAuthSupported = false,
        isPermanentLock = false,
        isReusableOnSpecCuid = true,
    );

    fun accessBytesCopy(): ByteArray = bytes.copyOf()

    companion object {
        const val GPB_BAMBU: Byte = 0x69
        val KEY_DEFAULT_FF: ByteArray = ByteArray(6) { 0xFF.toByte() }
        val WRITABLE_CUID_MODES: List<AccessBitMode> = listOf(
            CUID_REUSABLE_8F0787,
            CUID_FULL_LOCK_07878F,
            BAMBU_ORIGINAL_878787,
        )

        fun effectiveMode(tagType: TagTargetType, cuidMode: AccessBitMode): AccessBitMode =
            when (tagType) {
                TagTargetType.FUID -> BAMBU_ORIGINAL_878787
                TagTargetType.CUID -> if (cuidMode == FACTORY_BLANK_FF0780) CUID_REUSABLE_8F0787 else cuidMode
            }

        fun fromAccessBytes(b6: Byte, b7: Byte, b8: Byte): AccessBitMode? =
            entries.firstOrNull { mode ->
                mode.bytes[0] == b6 && mode.bytes[1] == b7 && mode.bytes[2] == b8
            }
    }
}

/**
 * Two-layer Android OEM NFC capability classification (no false hard-blocks on `com.nxp.mifare == false`).
 */
enum class NfcHardwareSupport {
    NO_NFC_HARDWARE,
    NFC_DISABLED,
    CONFIRMED_MIFARE,
    UNCONFIRMED_UNTIL_TAP,
    UNSUPPORTED_MIFARE_HARDWARE,
}

enum class TagClassification {
    BLANK_FACTORY,
    PARTIAL_TEAR,
    BAMBU_REUSABLE_8F0787,
    BAMBU_ORIGINAL_878787,
    BAMBU_LOCKED_07878F,
    BAMBU_UNLOCKED_RECOVERY,
    FOREIGN_OR_LOCKED,
    UNSUPPORTED_TAG_TYPE,
}

data class SectorHealth(
    val sector: Int,
    val authKeyAOk: Boolean,
    val authKeyBOk: Boolean?,
    val accessMode: AccessBitMode?,
    val rawAccessHex: String,
    val gpb: Byte,
    /** Non-null when `8F 07 87` or `FF 07 80` makes Key B readable in plaintext via Key A. */
    val keyBReadableMatch: Boolean? = null,
)

data class DecodedBambuTagInfo(
    val uidHex: String,
    val variantId: String,
    val materialId: String,
    val filamentType: String,
    val detailedType: String,
    val primaryColorHex: String,
    val allColorsHex: List<String>,
    val spoolWeightG: Int,
    val filamentDiameterMm: Float,
    val dryingTempC: Int,
    val dryingTimeH: Int,
    val bedTempC: Int,
    val minHotendC: Int,
    val maxHotendC: Int,
    val nozzleDiameterMm: Float,
    val trayUidHex: String,
    val productionDate: String,
    val filamentLengthM: Int,
)

data class TagProbeResult(
    val uidHex: String,
    val atqaHex: String,
    val sakHex: String,
    val classification: TagClassification,
    val primaryAccessMode: AccessBitMode?,
    val sectorHealth: List<SectorHealth>,
    val decodedInfo: DecodedBambuTagInfo?,
    val block0Hex: String?,
    /**
     * Full lossless 768-byte `Data48` payload (48 data blocks × 16 B, including RSA-2048 signature blocks
     * 40..62) populated during full Tag Inspector reads of complete Bambu tags (`87 87 87`, `8F 07 87`,
     * or `07 87 8F`) so users can import genuine spools into the local dump pool.
     */
    val rawData48: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TagProbeResult) return false
        return uidHex == other.uidHex &&
            atqaHex == other.atqaHex &&
            sakHex == other.sakHex &&
            classification == other.classification &&
            primaryAccessMode == other.primaryAccessMode &&
            sectorHealth == other.sectorHealth &&
            decodedInfo == other.decodedInfo &&
            block0Hex == other.block0Hex &&
            (rawData48 contentEquals other.rawData48)
    }

    override fun hashCode(): Int {
        var result = uidHex.hashCode()
        result = 31 * result + atqaHex.hashCode()
        result = 31 * result + sakHex.hashCode()
        result = 31 * result + classification.hashCode()
        result = 31 * result + (primaryAccessMode?.hashCode() ?: 0)
        result = 31 * result + sectorHealth.hashCode()
        result = 31 * result + (decodedInfo?.hashCode() ?: 0)
        result = 31 * result + (block0Hex?.hashCode() ?: 0)
        result = 31 * result + (rawData48?.contentHashCode() ?: 0)
        return result
    }
}

typealias TagInspectionResult = TagProbe.TagInspectOutcome

enum class CuidBlock0SelfTestResult {
    NOT_APPLICABLE,
    PASSED_AMS_SAFE,
    FAILED_LEAKY_CUID_WARNING,
    INCONCLUSIVE_RF_ERROR,
}

/**
 * Lossless 768-byte `Data48` payload (48 data blocks × 16 bytes; all 16 sector trailers synthesized at write time).
 * Block mapping: sector `s in 0..15`, blockInSector `b in 0..2` -> record index `s * 3 + b`, byte offset `(s * 3 + b) * 16`.
 */
data class WritePayload(
    val dumpIndex: Int,
    val data48Blocks: ByteArray,
) {
    init {
        require(data48Blocks.size == DATA48_BYTE_SIZE) {
            "Expected $DATA48_BYTE_SIZE bytes for Data48 payload, got ${data48Blocks.size}"
        }
    }

    fun dataBlock(sector: Int, blockInSector: Int): ByteArray {
        require(sector in 0..15) { "Invalid sector $sector" }
        require(blockInSector in 0..2) { "Invalid data block $blockInSector" }
        val offset = (sector * 3 + blockInSector) * 16
        return data48Blocks.copyOfRange(offset, offset + 16)
    }

    fun block0(): ByteArray = data48Blocks.copyOfRange(0, 16)

    fun uidBytes(): ByteArray = data48Blocks.copyOfRange(0, 4)

    fun uidHex(): String = uidBytes().toHexUpper()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WritePayload) return false
        return dumpIndex == other.dumpIndex && data48Blocks.contentEquals(other.data48Blocks)
    }

    override fun hashCode(): Int = 31 * dumpIndex + data48Blocks.contentHashCode()

    companion object {
        const val DATA48_BYTE_SIZE = 48 * 16 // 768 bytes
    }
}

enum class WritePhase {
    IDLE,
    PRECHECK,
    WIPING_CUID,
    WRITING_DATA_BLOCKS,
    WRITING_BLOCK_0,
    PENDING_RE_TAP_FINISH,
    LOCKING_TRAILERS,
    VERIFYING_AND_SELF_TEST,
    COMPLETED,
}

data class WriteProgress(
    val phase: WritePhase,
    val completedUnits: Int,
    val totalUnits: Int,
    val message: String,
    val targetUidHex: String? = null,
)

data class WriteSession(
    val payload: WritePayload,
    val tagType: TagTargetType,
    val accessMode: AccessBitMode,
    val allowOverwriteUsedCuid: Boolean = false,
    val phaseReached: WritePhase = WritePhase.IDLE,
    val uidAlreadyWritten: Boolean = false,
)

enum class NfcErrorCode {
    UNSUPPORTED_MIFARE_HARDWARE,
    UNSUPPORTED_TAG_TYPE,
    FOREIGN_OR_LOCKED_TAG,
    PERMANENTLY_LOCKED_07878F,
    GENUINE_READONLY_BLOCK0,
    INVALID_DUMP_BCC_OR_HEADER,
    VERIFY_MISMATCH,
    RF_IO_ERROR,
}

/**
 * Fine-grained structured reason for [WriteOutcome.Error] and [WipeOutcome.Error], enabling
 * 100% reactive localized UI strings without relying on hardcoded [WriteOutcome.Error.message].
 */
enum class NfcErrorDetail {
    GENERIC,
    INVALID_BLOCK0_HEADER,
    INVALID_TRAILER_ACL,
    UNSUPPORTED_TAG_TYPE,
    FOREIGN_OR_LOCKED_TAG,
    PRECHECK_SECTOR_AUTH_FAILED,
    SECTOR0_BAMBU_AUTH_FAILED,
    PERMANENTLY_LOCKED_07878F,
    GENUINE_READONLY_BLOCK0,
    TEAR_RESUME_DATA_MISMATCH,
    SECTOR0_BLOCK0_MISMATCH,
    VERIFY_KEY_A_AUTH_FAILED,
    VERIFY_DATA_BLOCK_MISMATCH,
    VERIFY_TRAILER_ACL_MISMATCH,
    VERIFY_KEY_B_AUTH_FAILED,
    VERIFY_KEY_B_FIELD_MISMATCH,
    WIPE_UNLOCK_SECTOR_FAILED,
    WIPE_UNKNOWN_SECTOR_ACL,
    WIPE_CLEAR_SECTOR_AUTH_FAILED,
    RESTORE_SECTOR0_FAILED,
    RF_IO_INTERRUPTED,
    NFC_STATE_INVALID,
}

sealed class WriteOutcome {
    data class Success(
        val uidHex: String,
        val accessMode: AccessBitMode,
        val tagType: TagTargetType,
        val selfTest: CuidBlock0SelfTestResult,
        val recoveredFromTear: Boolean,
    ) : WriteOutcome()

    data class PendingReTapFinish(
        val uidHex: String,
        val updatedSession: WriteSession,
        val reason: String,
    ) : WriteOutcome()

    data class TearInterrupted(
        val phase: WritePhase,
        val completedUnits: Int,
        val totalUnits: Int,
        val uidAlreadyWritten: Boolean,
        val updatedSession: WriteSession,
        val reason: String,
    ) : WriteOutcome()

    data class RequiresOverwriteConfirmation(
        val probe: TagProbeResult,
    ) : WriteOutcome()

    data class ReadOnlyBlock0AbortedSafely(
        val uidHex: String,
        val restoredAcl: AccessBitMode,
        val message: String,
        val rollbackSucceeded: Boolean = true,
    ) : WriteOutcome()

    data class Error(
        val code: NfcErrorCode,
        val message: String,
        val cause: Throwable? = null,
        val detail: NfcErrorDetail = NfcErrorDetail.GENERIC,
        val sector: Int? = null,
        val blockInSector: Int? = null,
        val expectedMode: AccessBitMode? = null,
    ) : WriteOutcome()
}

sealed class WipeOutcome {
    data class Success(
        val oldUidHex: String,
        val newUidHex: String,
        val previousMode: AccessBitMode,
    ) : WipeOutcome()

    data class ReadOnlyBlock0AbortedSafely(
        val uidHex: String,
        val restoredAcl: AccessBitMode,
        val message: String,
        val rollbackSucceeded: Boolean = true,
    ) : WipeOutcome()

    data class RestoredUnlockedTag(
        val uidHex: String,
        val restoredAcl: AccessBitMode,
    ) : WipeOutcome()

    data class Error(
        val code: NfcErrorCode,
        val message: String,
        val cause: Throwable? = null,
        val detail: NfcErrorDetail = NfcErrorDetail.GENERIC,
        val sector: Int? = null,
        val blockInSector: Int? = null,
        val expectedMode: AccessBitMode? = null,
    ) : WipeOutcome()
}

sealed class NfcTagEvent {
    data class MifareTagDiscovered(
        val io: MifareTagIo,
        val uidHex: String,
        val atqaHex: String,
        val sakHex: String,
    ) : NfcTagEvent()

    /**
     * Definitive Layer 2 OEM detection: `NfcA` sees MIFARE Classic 1K (`ATQA=04 00`, `SAK=08`)
     * while `MifareClassic.get(tag) == null`.
     */
    data class UnsupportedMifareHardwareDetected(
        val uidHex: String,
        val atqaHex: String,
        val sakHex: String,
    ) : NfcTagEvent()

    data class UnsupportedTagDetected(
        val uidHex: String,
        val techList: List<String>,
    ) : NfcTagEvent()
}

fun ByteArray.toHexUpper(separator: String = ""): String =
    joinToString(separator) { b -> "%02X".format(b.toInt() and 0xFF) }

fun String.hexToBytes(): ByteArray {
    val clean = replace(" ", "").replace(":", "").trim()
    require(clean.length % 2 == 0) { "Hex string must have even length: $this" }
    return ByteArray(clean.length / 2) { i ->
        clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}
