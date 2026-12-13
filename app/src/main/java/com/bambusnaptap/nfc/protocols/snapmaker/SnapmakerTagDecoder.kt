// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.snapmaker

import com.bambusnaptap.nfc.MifareTagIo
import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException

/** Exact 48 data blocks, including manufacturer block, reserved bytes and signature tail. */
class SnapmakerBackup(data48: ByteArray) {
    init {
        require(data48.size == 768) { "Expected 48 U1 data blocks" }
    }

    private val bytes = data48.copyOf()
    fun data48(): ByteArray = bytes.copyOf()
    fun signatureBytes(): ByteArray = bytes.copyOfRange(480, 480 + 256)

    /**
     * Mirrors fm175xx_reader.py. Trailer keys are unreadable over RF. This is the
     * reconstructed image used by U1 for signature checks, not a raw trailer capture.
     */
    fun firmwareDump(): ByteArray {
        val keys = SnapmakerHkdf.deriveKeys(bytes.copyOf(4))
        val dump = ByteArray(1024)
        for (s in 0..15) {
            val start = s * 64
            bytes.copyInto(dump, start, s * 48, s * 48 + 48)
            keys.keyA(s).copyInto(dump, start + 48)
            byteArrayOf(0x87.toByte(), 0x87.toByte(), 0x87.toByte(), 0x69).copyInto(dump, start + 54)
            keys.keyB(s).copyInto(dump, start + 58)
        }
        return dump
    }

    companion object {
        fun fromSectorDump(dump: ByteArray): SnapmakerBackup {
            require(dump.size == 1024)
            val bytes = ByteArray(768)
            for (s in 0..15) dump.copyInto(bytes, s * 48, s * 64, s * 64 + 48)
            return SnapmakerBackup(bytes)
        }
    }
}

data class SnapmakerTagData(
    val uidHex: String,
    val vendor: String,
    val manufacturer: String,
    val version: Int,
    val mainTypeCode: Int,
    val subTypeCode: Int,
    val tray: Int,
    val colorsRgb: List<String>,
    val alpha: Int,
    val sku: Long,
    val diameterMm: Double,
    val weightG: Int,
    val lengthMeters: Int,
    val dryingTempC: Int,
    val dryingTimeHours: Int,
    val maxHotendC: Int,
    val minHotendC: Int,
    val bedType: Int,
    val bedTempC: Int,
    val firstLayerTempC: Int,
    val otherLayerTempC: Int,
    val manufactureDate: String,
    val rsaKeyVersion: Int,
    val signature: SnapmakerSignature,
) {
    val mainType: String get() = when (mainTypeCode) {
        1 -> "PLA"
        2 -> "PETG"
        3 -> "ABS"
        4 -> "TPU"
        5 -> "PVA"
        else -> "Unknown ($mainTypeCode)"
    }

    val subType: String get() = when (subTypeCode) {
        0 -> "Reserved"
        1 -> "Basic"
        2 -> "Matte"
        3 -> "SnapSpeed"
        4 -> "Silk"
        5 -> "Support"
        6 -> "HF"
        7 -> "95A"
        8 -> "95A HF"
        else -> "Unknown ($subTypeCode)"
    }

    val stockFirmwareReadOnly: Boolean get() = true
}

enum class SnapmakerFailure { UNSUPPORTED, AUTH_FAILED, INVALID_DATA, IO, CRYPTO }

sealed interface SnapmakerReadResult {
    data class Success(
        val data: SnapmakerTagData,
        val backup: SnapmakerBackup,
        val usesDerivedKeys: Boolean,
    ) : SnapmakerReadResult

    data class Error(
        val reason: SnapmakerFailure,
        val cause: Exception? = null,
        val sector: Int? = null,
        val backup: SnapmakerBackup? = null,
    ) : SnapmakerReadResult
}

/** Read only. Stock U1 requires an RSA signature over sectors 0..9 including the UID. */
object SnapmakerTagDecoder {
    fun probeAndRead(io: MifareTagIo): SnapmakerReadResult = try {
        io.use {
            if (!io.isClassic1K || io.uid.size != 4) return SnapmakerReadResult.Error(SnapmakerFailure.UNSUPPORTED)
            io.connect()
            val uid = io.uid
            val keys = SnapmakerHkdf.deriveKeys(uid)
            val bytes = ByteArray(768)
            val factory = ByteArray(6) { -1 }
            val derived = io.authenticateSectorWithKeyA(0, keys.keyA(0))
            if (!derived) {
                io.reconnect()
                if (!io.uid.contentEquals(uid)) return SnapmakerReadResult.Error(SnapmakerFailure.IO)
            }
            for (sector in 0..15) {
                val key = if (derived) keys.keyA(sector) else factory
                if ((sector != 0 || !derived) && !io.authenticateSectorWithKeyA(sector, key)) {
                    return SnapmakerReadResult.Error(SnapmakerFailure.AUTH_FAILED, sector = sector)
                }
                for (block in 0..2) {
                    val raw = io.readBlock(sector * 4 + block)
                    if (raw.size != 16) throw IOException("Short U1 block")
                    raw.copyInto(bytes, sector * 48 + block * 16)
                }
            }
            val backup = SnapmakerBackup(bytes)
            try {
                require(bytes.copyOf(4).contentEquals(uid)) { "UID mismatch" }
                SnapmakerReadResult.Success(decode(backup), backup, derived)
            } catch (e: IllegalArgumentException) {
                SnapmakerReadResult.Error(SnapmakerFailure.INVALID_DATA, e, backup = if (derived) backup else null)
            }
        }
    } catch (e: IOException) {
        SnapmakerReadResult.Error(SnapmakerFailure.IO, e)
    } catch (e: IllegalStateException) {
        SnapmakerReadResult.Error(SnapmakerFailure.IO, e)
    } catch (e: GeneralSecurityException) {
        SnapmakerReadResult.Error(SnapmakerFailure.CRYPTO, e)
    }

    fun decode(data48: ByteArray): SnapmakerTagData = decode(SnapmakerBackup(data48))

    // Offsets use the trailer-free 48-byte sectors. See DnG-Crafts/U1-RFID docs/filament_protocol.py.
    private fun decode(backup: SnapmakerBackup): SnapmakerTagData {
        val raw = backup.data48()
        val buffer = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        fun u8(pos: Int) = raw[pos].toInt() and 255
        fun u16(pos: Int) = buffer.getShort(pos).toInt() and 65535
        fun ascii(pos: Int, size: Int): String {
            val text = String(raw, pos, size, Charsets.US_ASCII).trimEnd('\u0000')
            require(text.all { it in ' '..'~' }) { "Invalid U1 ASCII field" }
            return text
        }

        val count = u8(56)
        require(count in 1..5) { "Invalid U1 color count" }
        val vendor = ascii(16, 16)
        val manufacturer = ascii(32, 16)
        require(vendor.isNotBlank() || manufacturer.isNotBlank()) { "Missing U1 identification" }
        val date = ascii(128, 8)
        require(date.isEmpty() || date.matches(Regex("[0-9]{8}"))) { "Invalid U1 manufacturing date" }
        val rsaVersion = u16(136)
        return SnapmakerTagData(
            uidHex = raw.copyOf(4).toHexUpper(),
            vendor = vendor,
            manufacturer = manufacturer,
            version = u16(48),
            mainTypeCode = u16(50),
            subTypeCode = u16(52),
            tray = u16(54),
            colorsRgb = List(count) { raw.copyOfRange(64 + it * 3, 67 + it * 3).toHexUpper() },
            alpha = 255 - u8(57),
            sku = buffer.getInt(80).toLong() and 0xFFFFFFFFL,
            diameterMm = u16(96) / 100.0,
            weightG = u16(98),
            lengthMeters = u16(100),
            dryingTempC = u16(112),
            dryingTimeHours = u16(114),
            maxHotendC = u16(116),
            minHotendC = u16(118),
            bedType = u16(120),
            bedTempC = u16(122),
            firstLayerTempC = u16(124),
            otherLayerTempC = u16(126),
            manufactureDate = date,
            rsaKeyVersion = rsaVersion,
            signature = SnapmakerVerifier.verify(rsaVersion, backup),
        )
    }
}
