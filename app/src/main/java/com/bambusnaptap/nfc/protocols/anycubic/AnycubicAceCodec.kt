// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.anycubic

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class AnycubicTagData(
    val sku: String,
    val material: String,
    val rgbaHex: String,
    val nozzleMinC: Int,
    val nozzleMaxC: Int,
    val bedMinC: Int,
    val bedMaxC: Int,
    val diameterMm: Double = 1.75,
    val weightG: Int = 1000,
    val lengthM: Int = weightG * 330 / 1000,
    val brand: String = "AC",
) {
    init {
        require(material.isNotBlank() && brand.isNotBlank())
        require(listOf(sku, material, brand).all { field ->
            field.length <= 20 && field.all { it in ' '..'~' }
        }) { "ACE fields must fit 20 ASCII bytes" }
        require(rgbaHex.matches(Regex("[0-9a-fA-F]{8}")))
        require(nozzleMinC in 0..nozzleMaxC && nozzleMaxC <= 65535)
        require(bedMinC in 0..bedMaxC && bedMaxC <= 65535)
        require(diameterMm in 0.01..655.35 && weightG in 0..65535 && lengthM in 0..65535)
    }
}

/**
 * DnG-Crafts/ACE-RFID page map, verified against the ASA dump in
 * mrRobot62/Anycubic-NFC-Tagger-QT5. Input and output begin at physical page 4.
 */
object AnycubicAceCodec {
    const val BYTE_COUNT = 144
    private val magic = byteArrayOf(0x7B, 0, 0x65, 0)
    private fun offset(page: Int) = (page - 4) * 4

    fun encode(data: AnycubicTagData): ByteArray {
        val bytes = ByteArray(BYTE_COUNT)
        magic.copyInto(bytes)
        data.sku.toByteArray(Charsets.US_ASCII).copyInto(bytes, offset(5))
        data.brand.toByteArray(Charsets.US_ASCII).copyInto(bytes, offset(10))
        data.material.toByteArray(Charsets.US_ASCII).copyInto(bytes, offset(15))
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        // Little-endian RRGGBBAA gives A B G R, including transparent and translucent tags.
        buffer.putInt(offset(20), data.rgbaHex.toLong(16).toInt())
        fun pair(page: Int, first: Int, second: Int) {
            buffer.putShort(offset(page), first.toShort())
            buffer.putShort(offset(page) + 2, second.toShort())
        }
        pair(24, data.nozzleMinC, data.nozzleMaxC)
        pair(29, data.bedMinC, data.bedMaxC)
        pair(30, (data.diameterMm * 100).roundToInt(), data.lengthM)
        pair(31, data.weightG, 0)
        return bytes
    }

    /** Unknown SKU and non-AC brand strings are legal on community-written tags. */
    fun decode(bytes: ByteArray): AnycubicTagData? {
        if (bytes.size < BYTE_COUNT || !magic.indices.all { bytes[it] == magic[it] }) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun field(page: Int) = String(bytes, offset(page), 20, Charsets.US_ASCII)
            .substringBefore('\u0000').trimEnd()
        fun u16(page: Int, index: Int = 0) = buffer.getShort(offset(page) + index * 2).toInt() and 0xFFFF
        return try {
            AnycubicTagData(
                sku = field(5),
                brand = field(10),
                material = field(15),
                rgbaHex = "%08X".format(buffer.getInt(offset(20))),
                nozzleMinC = u16(24),
                nozzleMaxC = u16(24, 1),
                bedMinC = u16(29),
                bedMaxC = u16(29, 1),
                diameterMm = u16(30) / 100.0,
                lengthM = u16(30, 1),
                weightG = u16(31),
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
