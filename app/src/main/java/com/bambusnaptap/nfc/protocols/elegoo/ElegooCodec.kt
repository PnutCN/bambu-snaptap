// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.elegoo

import com.bambusnaptap.nfc.protocols.ntag.NdefTlvCodec
import java.nio.ByteBuffer
import java.time.YearMonth
import kotlin.math.PI
import kotlin.math.roundToInt

enum class ElegooFormat { CANVAS, EPC_256 }

data class ElegooTagData(
    val material: String,
    /** CANVAS display name (e.g. RAPID PLA+), or a literal EPC supplement (e.g. CF20). */
    val subtype: String,
    val rgbaHex: String,
    val nozzleMinC: Int = 0,
    val nozzleMaxC: Int = 0,
    val bedMinC: Int = 0,
    val bedMaxC: Int = 0,
    val diameterMm: Double = 1.75,
    val weightG: Int = 1000,
    val productionDate: YearMonth? = null,
    val filamentCode: Int = 0,
    val format: ElegooFormat = ElegooFormat.CANVAS,
    /** Keep non-date production words from factory spools, e.g. 00 36 C8 00. */
    val productionWord: Int = 0x0036,
    val productionSuffix: Int = 0xC800,
) {
    init {
        require(material.isNotBlank() && material.length <= 4 && material.all { it in '!'..'~' })
        require(rgbaHex.matches(Regex("[0-9a-fA-F]{8}")))
        require(nozzleMinC in 0..nozzleMaxC && nozzleMaxC <= 65535)
        require(bedMinC in 0..bedMaxC && bedMaxC <= 65535)
        require(diameterMm in 0.01..655.35 && weightG in 0..65535)
        require(filamentCode in 0..65535 && productionWord in 0..65535 && productionSuffix in 0..65535)
        require(productionDate == null || productionDate.year in 2000..2099)
        if (format == ElegooFormat.EPC_256) {
            require(subtype.length <= 4 && subtype.all { it in ' '..'~' })
            require(rgbaHex.endsWith("FF", true) && nozzleMaxC == 0 && bedMaxC == 0) {
                "EPC-256 has RGB only and no temperature fields"
            }
        } else {
            require(ElegooMaterialCatalog.subtypeCode(material, subtype) != null)
        }
    }

    /** No independent length field is documented. Supply the spool's density in g/cm³. */
    fun estimatedLengthM(density: Double): Int {
        require(density.isFinite() && density > 0)
        return (weightG / (density * PI * diameterMm * diameterMm / 4)).roundToInt()
    }
}

/**
 * User memory starts at page 4. CANVAS (DnG-Crafts/ELG-RFID, OpenCentauri dumps)
 * uses pages 16..24. The official ELEGOO-RFID-Tag-Guide §4 example is instead
 * a packed 32-byte EPC with ASCII at page 4. All numeric fields are big-endian.
 */
object ElegooCodec {
    const val BYTE_COUNT = 144
    const val EPC_BYTES = 32
    const val MANUFACTURER = 0xEEEEEEEE.toInt()
    private const val CANVAS = (16 - 4) * 4
    private const val HEADER: Byte = 0x36
    private val lockTlv213 = byteArrayOf(1, 3, 0xA0.toByte(), 0x0C, 0x34)
    private val uri = NdefTlvCodec.encode(listOf(
        NdefTlvCodec.Record(NdefTlvCodec.TNF_WELL_KNOWN, "U", byteArrayOf(2) + "elegoo.com".toByteArray()),
    ))

    fun encode(data: ElegooTagData): ByteArray {
        val epc = data.format == ElegooFormat.EPC_256
        val out = ByteBuffer.allocate(if (epc) EPC_BYTES else BYTE_COUNT)
        if (!epc) {
            out.put(lockTlv213).put(uri)
            out.position(CANVAS)
        }
        out.put(HEADER).putInt(MANUFACTURER).putShort(data.filamentCode.toShort())
        val rgba = data.rgbaHex.toLong(16).toInt()
        val date = data.productionDate?.let { it.year % 100 * 100 + it.monthValue }
        val diameter = (data.diameterMm * 100).roundToInt().toShort()
        if (epc) {
            out.put(data.material.padEnd(4).toByteArray(Charsets.US_ASCII))
            out.put(data.subtype.padEnd(4).toByteArray(Charsets.US_ASCII))
            out.put((rgba ushr 24).toByte()).put((rgba ushr 16).toByte()).put((rgba ushr 8).toByte())
            out.putShort(diameter).putShort(data.weightG.toShort()).putShort((date ?: 0).toShort())
        } else {
            out.put(0) // page 17 alignment
            out.putInt(materialWord(data.material))
            val code = requireNotNull(ElegooMaterialCatalog.subtypeCode(data.material, data.subtype))
            out.putShort(code.toShort()).putShort(0)
            out.putInt(rgba)
            out.putShort(data.nozzleMinC.toShort()).putShort(data.nozzleMaxC.toShort())
            // Page 22 is zero in factory dumps. Bed min/max is a community convention only.
            out.putShort(data.bedMinC.toShort()).putShort(data.bedMaxC.toShort())
            out.putShort(diameter).putShort(data.weightG.toShort())
            // Savion/elegoo-rfid-editor uses BCD YY MM. Leave unidentified codes intact.
            out.putShort((date?.toString()?.toInt(16) ?: data.productionWord).toShort())
            out.putShort(data.productionSuffix.toShort())
        }
        return out.array()
    }

    fun decode(bytes: ByteArray): ElegooTagData? {
        val input = ByteBuffer.wrap(bytes)
        fun signature(at: Int) = input.get(at) == HEADER && input.getInt(at + 1) == MANUFACTURER
        return try {
            when {
                bytes.size >= EPC_BYTES && signature(0) -> decodeEpc(input)
                bytes.size >= CANVAS + 36 && signature(CANVAS) -> decodeCanvas(input)
                else -> null
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun decodeEpc(input: ByteBuffer): ElegooTagData {
        fun ascii(at: Int) = String(input.array(), at, 4, Charsets.US_ASCII).trim(' ', '\u0000')
        val date = input.u16(22)
        return ElegooTagData(
            material = ascii(7),
            subtype = ascii(11),
            rgbaHex = "%06XFF".format(input.getInt(15) ushr 8),
            diameterMm = input.u16(18) / 100.0,
            weightG = input.u16(20),
            productionDate = if (date == 0) null else requireNotNull(yearMonth(date)),
            filamentCode = input.u16(5),
            format = ElegooFormat.EPC_256,
        )
    }

    private fun decodeCanvas(input: ByteBuffer): ElegooTagData? {
        val code = input.u16(CANVAS + 12)
        val subtype = ElegooMaterialCatalog.subtypes[code] ?: return null
        val material = ElegooMaterialCatalog.subtypes[code and 0xFF00] ?: return null
        if (input.getInt(CANVAS + 8) != materialWord(material)) return null
        val production = input.u16(CANVAS + 32)
        val date = production.toString(16).toIntOrNull()?.let(::yearMonth)
        return ElegooTagData(
            material = material,
            subtype = subtype,
            rgbaHex = "%08X".format(input.getInt(CANVAS + 16)),
            nozzleMinC = input.u16(CANVAS + 20),
            nozzleMaxC = input.u16(CANVAS + 22),
            bedMinC = input.u16(CANVAS + 24),
            bedMaxC = input.u16(CANVAS + 26),
            diameterMm = input.u16(CANVAS + 28) / 100.0,
            weightG = input.u16(CANVAS + 30),
            productionDate = date,
            filamentCode = input.u16(CANVAS + 5),
            productionWord = if (date == null) production else 0x0036,
            productionSuffix = input.u16(CANVAS + 34),
        )
    }

    // Original nine families encode decimal ASCII as BCD (P = 80 -> 0x80).
    // The later CANVAS families use ordinary right-aligned ASCII instead.
    private fun materialWord(material: String): Int {
        val bcd = material in setOf("PLA", "PETG", "ABS", "TPU", "PA", "CPE", "PC", "PVA", "ASA")
        return material.fold(0) { word, c ->
            val value = if (bcd) (c.code / 10) * 16 + c.code % 10 else c.code
            (word shl 8) or value
        }
    }

    private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 65535

    private fun yearMonth(yymm: Int): YearMonth? =
        if (yymm in 1..9912 && yymm % 100 in 1..12) YearMonth.of(2000 + yymm / 100, yymm % 100)
        else null
}
