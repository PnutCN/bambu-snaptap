package com.bambusnaptap.nfc

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes official Bambu Lab MIFARE Classic 1K data blocks (verified against `BambuLabRfid.md` & live dumps)
 * for Tag Inspector display — works even on genuine spools not present in the local catalog.
 */
object BambuTagDecoder {

    /**
     * Decodes from a map of `blockIndex (0..63) -> 16-byte block`. Requires at least blocks 0, 1, 2, 4, 5, 6, 8, 9, 12, 14, 16.
     */
    fun decode(blocksByIndex: Map<Int, ByteArray>): DecodedBambuTagInfo? {
        val b0 = blocksByIndex[0] ?: return null
        val b1 = blocksByIndex[1] ?: return null
        val b2 = blocksByIndex[2] ?: return null
        val b4 = blocksByIndex[4] ?: return null
        val b5 = blocksByIndex[5] ?: return null
        val b6 = blocksByIndex[6] ?: return null
        val b8 = blocksByIndex[8]
        val b9 = blocksByIndex[9]
        val b12 = blocksByIndex[12]
        val b14 = blocksByIndex[14]
        val b16 = blocksByIndex[16]

        val uidHex = b0.copyOfRange(0, 4).toHexUpper()
        val variantId = readNullPaddedAscii(b1, 0, 8)
        val materialId = readNullPaddedAscii(b1, 8, 8)
        val filamentType = readNullPaddedAscii(b2, 0, 16)
        val detailedType = readNullPaddedAscii(b4, 0, 16)

        val primaryColorHex = "#%02X%02X%02X%02X".format(
            b5[0].toInt() and 0xFF,
            b5[1].toInt() and 0xFF,
            b5[2].toInt() and 0xFF,
            b5[3].toInt() and 0xFF,
        )

        val allColors = mutableListOf(primaryColorHex)
        if (b16 != null && b16.size == 16) {
            val formatId = readUInt16Le(b16, 0)
            val colorCount = readUInt16Le(b16, 2)
            if (formatId == 0x0002 && colorCount in 2..4) {
                for (i in 1 until colorCount) {
                    val off = 4 + (i - 1) * 4
                    if (off + 4 <= 16) {
                        // Extra colors in Block 16 are stored reversed as ABGR -> convert to #RRGGBBAA
                        // Skip empty 00000000 slots (matching sync_rfid_library.py)
                        val a = b16[off].toInt() and 0xFF
                        val b = b16[off + 1].toInt() and 0xFF
                        val g = b16[off + 2].toInt() and 0xFF
                        val r = b16[off + 3].toInt() and 0xFF
                        if (a != 0 || b != 0 || g != 0 || r != 0) {
                            allColors.add("#%02X%02X%02X%02X".format(r, g, b, a))
                        }
                    }
                }
            }
        }

        val spoolWeightG = readUInt16Le(b5, 4)
        val rawFilamentDia = readFloat32Le(b5, 8)
        val filamentDiameterMm = if (rawFilamentDia.isFinite() && rawFilamentDia in 0.5f..4.0f) rawFilamentDia else 0f

        val dryingTempC = readUInt16Le(b6, 0)
        val dryingTimeH = readUInt16Le(b6, 2)
        val bedTempC = readUInt16Le(b6, 6)
        val maxHotendC = readUInt16Le(b6, 8)
        val minHotendC = readUInt16Le(b6, 10)

        val rawNozzleDia = if (b8 != null && b8.size == 16) readFloat32Le(b8, 12) else 0f
        val nozzleDiameterMm = if (rawNozzleDia.isFinite() && rawNozzleDia in 0.1f..2.0f) rawNozzleDia else 0f
        val trayUidHex = if (b9 != null && b9.size == 16) b9.toHexUpper() else ""
        val productionDate = if (b12 != null && b12.size == 16) readNullPaddedAscii(b12, 0, 16) else ""
        val filamentLengthM = if (b14 != null && b14.size == 16) readUInt16Le(b14, 4) else 0

        return DecodedBambuTagInfo(
            uidHex = uidHex,
            variantId = variantId,
            materialId = materialId,
            filamentType = filamentType,
            detailedType = detailedType.ifBlank { filamentType },
            primaryColorHex = primaryColorHex,
            allColorsHex = allColors,
            spoolWeightG = spoolWeightG,
            filamentDiameterMm = filamentDiameterMm,
            dryingTempC = dryingTempC,
            dryingTimeH = dryingTimeH,
            bedTempC = bedTempC,
            minHotendC = minHotendC,
            maxHotendC = maxHotendC,
            nozzleDiameterMm = nozzleDiameterMm,
            trayUidHex = trayUidHex,
            productionDate = productionDate,
            filamentLengthM = filamentLengthM,
        )
    }

    private fun readNullPaddedAscii(src: ByteArray, offset: Int, maxLen: Int): String {
        val end = (offset until minOf(src.size, offset + maxLen)).firstOrNull { src[it] == 0.toByte() }
            ?: minOf(src.size, offset + maxLen)
        return String(src, offset, end - offset, Charsets.US_ASCII).trim()
    }

    private fun readUInt16Le(src: ByteArray, offset: Int): Int =
        (src[offset].toInt() and 0xFF) or ((src[offset + 1].toInt() and 0xFF) shl 8)

    private fun readFloat32Le(src: ByteArray, offset: Int): Float =
        ByteBuffer.wrap(src, offset, 4).order(ByteOrder.LITTLE_ENDIAN).float
}
