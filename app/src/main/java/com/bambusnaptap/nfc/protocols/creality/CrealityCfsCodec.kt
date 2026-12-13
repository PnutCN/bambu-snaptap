// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.creality

import com.bambusnaptap.nfc.hexToBytes
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

data class CrealityTagData(
    val materialId: String,
    val colorCode: String,
    val lengthMeters: Int = 330,
    val serial: String = "000001",
    val dateCode: String = "AB124",
    val vendorId: String = "0276",
    val batch: String = "A2",
    val printerHint: String? = null,
) {
    val rgbHex: String get() = colorCode.drop(1)
    val material: CrealityMaterial? get() = CrealityMaterialCatalog.byId(materialId)
}

/**
 * Sector 1 data blocks, in address order. K2-RFID/Android and cftag use ASCII '0'
 * for the reserved tail. Older dumps can have NUL padding. There is no payload CRC.
 * https://github.com/DnG-Crafts/K2-RFID
 */
object CrealityCfsCodec {
    private val date = Regex("[0-9A-Z]{5}") // opaque lot code, e.g. AB124, 9A224 or YYMDD
    private val vendor = Regex("[0-9]{4}")
    private val batch = Regex("[0-9A-Z]{2}")
    private val material = Regex("[0-9A-Z]{6}")
    private val color = Regex("0[0-9A-Fa-f]{6}")
    private val serial = Regex("[0-9]{6}")
    private val meters = Regex("[0-9]{4}")
    private val printer = Regex("[a-zA-Z][a-zA-Z0-9 _-]{0,7}")

    private fun validate(data: CrealityTagData) = with(data) {
        require(date.matches(dateCode)) { "Invalid CFS date code" }
        require(vendor.matches(vendorId)) { "Invalid CFS vendor" }
        require(CrealityCfsCodec.batch.matches(batch)) { "Invalid CFS batch" }
        require(CrealityCfsCodec.material.matches(materialId)) { "Invalid CFS material ID" }
        require(color.matches(colorCode)) { "Expected 0RRGGBB" }
        require(lengthMeters in 1..9999) { "Expected 1..9999 meters" }
        require(CrealityCfsCodec.serial.matches(serial)) { "Expected six decimal serial digits" }
        require(printerHint == null || (printer.matches(printerHint) && !printerHint.endsWith(' '))) {
            "Invalid CFtag printer hint"
        }
    }

    fun encode(data: CrealityTagData): ByteArray = with(data) {
        validate(data)
        // koen01/cftag appends a space-padded printer name after six reserved zeros.
        val tail = printerHint?.padEnd(8) ?: "00000000"
        (dateCode + vendorId + batch + materialId + colorCode +
            lengthMeters.toString().padStart(4, '0') + serial + "000000" + tail).toByteArray(Charsets.US_ASCII)
    }

    fun decode(payload: ByteArray): CrealityTagData {
        require(payload.size == 48) { "Expected three CFS blocks" }
        val s = payload.toString(Charsets.US_ASCII)
        fun zero(c: Char) = c == '0' || c == '\u0000'
        require(s.substring(34, 40).all(::zero)) { "Invalid CFS padding" }
        val hint = s.substring(40).takeUnless { it.all(::zero) }?.trimEnd(' ')?.ifEmpty { null }
        val length = s.substring(24, 28)
        require(meters.matches(length)) { "Invalid CFS length" }
        return CrealityTagData(
            dateCode = s.substring(0, 5), vendorId = s.substring(5, 9), batch = s.substring(9, 11),
            materialId = s.substring(11, 17), colorCode = s.substring(17, 24),
            lengthMeters = length.toInt(), serial = s.substring(28, 34), printerHint = hint,
        ).also(::validate)
    }

    fun encodeBlocks(data: CrealityTagData): List<ByteArray> {
        val bytes = encode(data)
        return List(3) { bytes.copyOfRange(it * 16, it * 16 + 16) }
    }

    fun decodeBlocks(blocks: List<ByteArray>): CrealityTagData {
        require(blocks.size == 3 && blocks.all { it.size == 16 })
        return decode(blocks[0] + blocks[1] + blocks[2])
    }

    // K2-RFID Utils.createKey and cipherData use separate AES keys. Only the
    // authentication key depends on the UID. ECB is required for interoperability.
    fun deriveSectorKey(uid: ByteArray): ByteArray {
        require(uid.size == 4) { "CFS key derivation requires a four-byte UID" }
        return aes(Cipher.ENCRYPT_MODE, "713362755E74316E71665A2870662431", ByteArray(16) { uid[it % 4] })
            .copyOf(6)
    }

    fun encrypt(payload: ByteArray): ByteArray = transform(Cipher.ENCRYPT_MODE, payload)
    fun decrypt(payload: ByteArray): ByteArray = transform(Cipher.DECRYPT_MODE, payload)

    private fun transform(mode: Int, payload: ByteArray): ByteArray {
        require(payload.size == 48)
        return aes(mode, "484043466B526E7A404B4174424A7032", payload)
    }

    private fun aes(mode: Int, key: String, bytes: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").run {
            init(mode, SecretKeySpec(key.hexToBytes(), "AES"))
            doFinal(bytes)
        }
}
