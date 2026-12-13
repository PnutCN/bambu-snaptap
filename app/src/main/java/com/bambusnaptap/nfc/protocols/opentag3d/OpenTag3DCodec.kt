// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.opentag3d

import com.bambusnaptap.nfc.protocols.nfcv.Ndef
import com.bambusnaptap.nfc.toHexUpper
import java.nio.ByteBuffer
import kotlin.math.roundToInt

data class OpenTag3DData(
    val material: String,
    val manufacturer: String,
    val primaryRgbaHex: String,
    val density: Float,
    val weightG: Int,
    val printTempC: Int,
    val bedTempC: Int,
    val version: Int = 2004,
    val modifiers: String = "",
    val colorName: String = "",
    val secondaryRgbaHex: List<String> = emptyList(),
    val diameterMm: Float = 1.75f,
    val minHotendC: Int = 0,
    val maxHotendC: Int = 0,
    val chamberTempC: Int = 0,
    val minBedC: Int = 0,
    val maxBedC: Int = 0,
    val transmissionDistance: Float = 0f,
) {
    init {
        require(version in 1000..2999 && material.isNotBlank() && manufacturer.isNotBlank())
        require(secondaryRgbaHex.size <= 3)
        require(weightG in 1..65535 && diameterMm in 0.001f..65.535f && density in 0.001f..65.535f)
        require(printTempC > 0 && transmissionDistance in 0f..25.5f)
        require(maxHotendC == 0 || minHotendC <= maxHotendC)
        require(maxBedC == 0 || minBedC <= maxBedC)
    }
}

/** Core offsets and scales from https://opentag3d.info/spec.json (2.004). */
object OpenTag3DCodec {
    const val MIME = "application/opentag3d"
    private const val CORE_SIZE = 0xe0

    fun encodePayload(data: OpenTag3DData): ByteArray = with(data) {
        val bytes = ByteArray(CORE_SIZE)
        val buffer = ByteBuffer.wrap(bytes)
        fun text(offset: Int, size: Int, value: String) {
            val encoded = value.encodeToByteArray(throwOnInvalidSequence = true)
            require(encoded.size <= size && '\u0000' !in value)
            encoded.copyInto(bytes, offset)
        }
        buffer.putShort(0, version.toShort())
        text(2, 5, material)
        text(7, 5, modifiers)
        text(0x0c, 16, manufacturer)
        text(0x1c, 32, colorName)
        (listOf(primaryRgbaHex) + secondaryRgbaHex).forEachIndexed { i, color ->
            color.rgbaBytes().copyInto(bytes, 0x3c + i * 4)
        }
        buffer.putShort(0x8c, (diameterMm * 1000).roundToInt().toShort())
        listOf(printTempC, minHotendC, maxHotendC, chamberTempC, bedTempC, minBedC, maxBedC)
            .forEachIndexed { i, temp ->
                require(temp in 0..1275)
                bytes[0x90 + i] = (temp / 5f).roundToInt().toByte()
            }
        buffer.putShort(0x9c, (density * 1000).roundToInt().toShort())
        buffer.putShort(0x9e, weightG.toShort())
        bytes[0xa7] = (transmissionDistance * 10).roundToInt().toByte()
        bytes
    }

    fun decodePayload(payload: ByteArray): OpenTag3DData {
        require(payload.size >= 0xa0) { "Missing required OpenTag3D fields" }
        // The standard treats absent trailing optional fields as zero.
        val bytes = payload.copyOf(CORE_SIZE)
        val buffer = ByteBuffer.wrap(bytes)
        fun ushort(offset: Int) = buffer.getShort(offset).toInt() and 65535
        fun text(offset: Int, length: Int) = bytes.decodeToString(offset, offset + length,
            throwOnInvalidSequence = true).trimEnd('\u0000', ' ')
        fun color(offset: Int) = bytes.copyOfRange(offset, offset + 4).toHexUpper()
        fun temp(offset: Int) = (bytes[offset].toInt() and 255) * 5
        return OpenTag3DData(
            version = ushort(0), material = text(2, 5), modifiers = text(7, 5),
            manufacturer = text(0x0c, 16), colorName = text(0x1c, 32),
            primaryRgbaHex = color(0x3c),
            secondaryRgbaHex = (0x40..0x48 step 4).map(::color).dropLastWhile { it == "00000000" },
            diameterMm = ushort(0x8c) / 1000f, printTempC = temp(0x90),
            minHotendC = temp(0x91), maxHotendC = temp(0x92), chamberTempC = temp(0x93),
            bedTempC = temp(0x94), minBedC = temp(0x95), maxBedC = temp(0x96),
            density = ushort(0x9c) / 1000f, weightG = ushort(0x9e),
            transmissionDistance = (bytes[0xa7].toInt() and 255) / 10f,
        )
    }

    fun encodeNdef(data: OpenTag3DData) = Ndef.mime(MIME, encodePayload(data))
    fun decodeNdef(message: ByteArray) = decodePayload(message.sliceArray(Ndef.find(message, MIME).range))
    fun encodeTlv(data: OpenTag3DData) = Ndef.tlv(encodeNdef(data))
    fun decodeTlv(bytes: ByteArray) = decodeNdef(bytes.sliceArray(Ndef.messageRange(bytes)))
}
