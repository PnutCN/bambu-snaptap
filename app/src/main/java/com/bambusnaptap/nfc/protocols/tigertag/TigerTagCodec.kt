// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.tigertag

import com.bambusnaptap.nfc.hexToBytes
import com.bambusnaptap.nfc.protocols.opentag3d.rgbaBytes
import com.bambusnaptap.nfc.toHexUpper
import kotlin.math.roundToInt

data class TigerTagData(
    val materialId: Int,
    val primaryRgbaHex: String,
    val measure: Int,
    val unitId: Int = 21,
    val available: Int = measure,
    val productId: Long = 0xffffffffL,
    val brandId: Int = 65535,
    val aspect1: Int = 104,
    val aspect2: Int = 0,
    val diameterMm: Float = 1.75f,
    val minHotendC: Int = 0,
    val maxHotendC: Int = 0,
    val minBedC: Int = 0,
    val maxBedC: Int = 0,
    val dryingTempC: Int = 0,
    val dryingTimeH: Int = 0,
    val timestamp: Long = 0,
    val secondRgbHex: String = "000000",
    val thirdRgbHex: String = "000000",
    val indexAndCount: Int = 0,
    val transmissionDistance: Float = 0f,
    val message: String = "",
    /** Presence only. No certificate or authenticity claim. */
    val hasSignature: Boolean = false,
) {
    val material get() = TigerTagCodec.materials[materialId]
    val weightG get() = when (unitId) {
        10 -> measure / 1000.0
        21 -> measure.toDouble()
        35 -> measure * 1000.0
        else -> null
    }
    val lengthM get() = when (unitId) {
        112 -> measure / 1000.0
        130 -> measure / 100.0
        149 -> measure.toDouble()
        else -> null
    }

    init {
        require(productId in 1..0xffffffffL && materialId in 1..65535)
        require(measure in 0..0xffffff && available in 0..0xffffff)
        require(minHotendC in 0..65535 && maxHotendC in 0..65535)
        require(maxHotendC == 0 || minHotendC <= maxHotendC)
        require(maxBedC == 0 || minBedC <= maxBedC)
        require(transmissionDistance in 0f..100f)
    }
}

object TigerTagCodec {
    const val SIZE = 144
    private const val STANDARD = 0x5bf59264L
    private const val PLUS = 0xbc0fcb97L

    // Filament IDs and labels extracted from TigerTag Project, CC BY 4.0
    // https://github.com/TigerTag-Project/TigerTag-RFID-Guide/blob/main/database/id_material.json
    // https://creativecommons.org/licenses/by/4.0/
    val materials = mapOf(
         20562 to "ABS", 735 to "ABS-AF", 425 to "ABS-CF", 49074 to "ABS-GF", 12844 to "ASA",
         31011 to "ASA-AERO", 49804 to "ASA-AF", 27676 to "ASA-CF", 35100 to "ASA-GF",
         54568 to "ASA+", 51007 to "Biopolymer", 34049 to "BVOH", 10478 to "Castable Filament",
         12878 to "CoPE", 9691 to "EVA", 26029 to "HIPS", 65535 to "None", 59328 to "PA",
         39944 to "PA-CF", 30594 to "PA-GF", 29272 to "PA11", 18451 to "PA11-CF",
         6605 to "PA11-GF", 55796 to "PA12", 39667 to "PA12-CF", 2053 to "PA12-GF",
         56666 to "PA6", 12264 to "PA6-CF", 1173 to "PA6-GF", 23080 to "PAHT",
         48815 to "PAHT-CF", 22652 to "PAHT-GF", 55279 to "PBT", 30458 to "PC",
         3368 to "PC-ABS", 20588 to "PC-CF", 4587 to "PC-PBT", 47651 to "PC-PBT-CF",
         61563 to "PC-PBT-GF", 10738 to "PC-PTFE", 59849 to "PCL", 15041 to "PCTG",
         53890 to "PCTG-CF", 3481 to "PCTG-GF", 27268 to "PCTPE", 27635 to "PE",
         18775 to "PE-CF", 1680 to "PE-GF", 58498 to "PEBA", 29815 to "PEEK",
         48469 to "PEEK-CF", 12216 to "PEEK-GF", 56527 to "PEI-1010", 62335 to "PEI-1010-CF",
         38250 to "PEI-1010-GF", 14508 to "PEI-9085", 41134 to "PEI-9085-CF",
         35377 to "PEI-9085-GF", 53970 to "PEKK", 10122 to "PEKK-CF", 51636 to "PES",
         52077 to "PET", 11053 to "PET-CF", 22678 to "PET-GF", 38256 to "PETG",
         57469 to "PETG HF", 7649 to "PETG HS", 55418 to "PETG-CF", 51861 to "PETG-ESD",
         34944 to "PETG-GF", 5238 to "PETG-PTFE", 7951 to "PETG-rCF", 18703 to "PETP",
         10187 to "PHA", 38219 to "PLA", 24629 to "PLA High Speed", 9456 to "PLA Marble",
         10602 to "PLA Silk", 48001 to "PLA Wood", 11506 to "PLA-AERO", 48310 to "PLA-CF",
         18922 to "PLA-ESD", 46591 to "PLA+", 8345 to "PLA+ Silk", 42623 to "PMMA",
         50206 to "POM", 30884 to "PP", 50497 to "PP-CF", 42962 to "PP-GF", 13850 to "PPA",
         8504 to "PPA-CF", 46276 to "PPA-GF", 46154 to "PPS", 24270 to "PPS-CF",
         49152 to "PPSU", 18130 to "PS", 10272 to "PSU", 9483 to "PVA", 45962 to "PVB",
         20073 to "PVC", 61048 to "PVDF", 28110 to "SBC", 21307 to "SBS", 24115 to "SEBS",
         24116 to "TPC", 33958 to "TPE", 63946 to "TPI", 34409 to "TPS", 43518 to "TPU",
         48047 to "TPU High Speed", 5733 to "TPU-AMS", 58142 to "TPU-GF",
    )

    /** Pages 04..27. Always emit unsigned data, clearing any previous spool's signature. */
    fun encode(data: TigerTagData): ByteArray = with(data) {
        val bytes = ByteArray(SIZE)
        fun put(offset: Int, value: Long, width: Int) {
            require(value in 0 until (1L shl (8 * width)))
            repeat(width) { bytes[offset + it] = (value ushr (8 * (width - 1 - it))).toByte() }
        }
        fun byte(offset: Int, value: Int) = put(offset, value.toLong(), 1)
        fun rgb(offset: Int, value: String) {
            require(value.matches(Regex("[A-Fa-f0-9]{6}")))
            value.hexToBytes().copyInto(bytes, offset)
        }

        put(0, if (productId == 0xffffffffL) STANDARD else PLUS, 4)
        put(4, productId, 4)
        put(8, materialId.toLong(), 2)
        byte(10, aspect1)
        byte(11, aspect2)
        byte(12, 0x8e)
        byte(13, when (diameterMm) {
            1.75f -> 0x38
            2.85f -> 0xdd
            else -> throw IllegalArgumentException("Unknown filament diameter")
        })
        put(14, brandId.toLong(), 2)
        primaryRgbaHex.rgbaBytes().copyInto(bytes, 16)
        put(20, measure.toLong(), 3)
        byte(23, unitId)
        put(24, minHotendC.toLong(), 2)
        put(26, maxHotendC.toLong(), 2)
        byte(28, dryingTempC)
        byte(29, dryingTimeH)
        byte(30, minBedC)
        byte(31, maxBedC)
        put(32, timestamp, 4)
        rgb(36, secondRgbHex)
        byte(39, indexAndCount)
        rgb(40, thirdRgbHex)
        put(44, (transmissionDistance * 10).roundToInt().toLong(), 2)
        val text = message.encodeToByteArray(throwOnInvalidSequence = true)
        require(text.size <= 28 && '\u0000' !in message)
        text.copyInto(bytes, 48)
        put(76, available.toLong(), 3)
        bytes
    }

    fun decode(bytes: ByteArray): TigerTagData {
        require(bytes.size >= SIZE)
        fun byte(i: Int) = bytes[i].toInt() and 255
        fun get(offset: Int, width: Int) = (offset until offset + width).fold(0L) { n, i ->
            (n shl 8) or byte(i).toLong()
        }
        fun int(offset: Int, width: Int = 2) = get(offset, width).toInt()
        fun hex(start: Int, length: Int) = bytes.copyOfRange(start, start + length).toHexUpper()
        val id = get(4, 4)
        require(get(0, 4) == (if (id == 0xffffffffL) STANDARD else PLUS) && byte(12) == 0x8e) {
            "Not a TigerTag filament record"
        }
        return TigerTagData(
            productId = id, materialId = int(8), aspect1 = byte(10), aspect2 = byte(11),
            diameterMm = when (byte(13)) {
                0x38 -> 1.75f
                0xdd -> 2.85f
                else -> throw IllegalArgumentException("Unknown filament diameter")
            },
            brandId = int(14), primaryRgbaHex = hex(16, 4), measure = int(20, 3), unitId = byte(23),
            minHotendC = int(24), maxHotendC = int(26), dryingTempC = byte(28), dryingTimeH = byte(29),
            minBedC = byte(30), maxBedC = byte(31), timestamp = get(32, 4), secondRgbHex = hex(36, 3),
            indexAndCount = byte(39), thirdRgbHex = hex(40, 3), transmissionDistance = int(44) / 10f,
            message = bytes.decodeToString(48, 76, throwOnInvalidSequence = true).trimEnd('\u0000'),
            available = int(76, 3), hasSignature = (80 until SIZE).any { byte(it) != 0 },
        )
    }
}
