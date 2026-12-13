// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.qidi

data class QidiTagData(
    val materialCode: Int,
    val colorCode: Int,
    val manufacturerCode: Int = 1,
) {
    val material get() = QidiMaterialCatalog.material(materialCode)
    val color get() = QidiMaterialCatalog.color(colorCode)
    val manufacturer get() = QidiMaterialCatalog.manufacturer(manufacturerCode)
}

/** Absolute block 4. Binary unsigned bytes, no ASCII conversion, BCD or CRC. */
object QidiBoxCodec {
    private fun validate(data: QidiTagData) {
        require(data.material != null) { "Unknown or reserved QIDI material" }
        require(data.color != null) { "Unknown QIDI color" }
        require(data.manufacturerCode in 0..255) { "Expected one manufacturer byte" }
    }

    fun encode(data: QidiTagData): ByteArray {
        validate(data)
        return ByteArray(16).apply {
            this[0] = data.materialCode.toByte()
            this[1] = data.colorCode.toByte()
            this[2] = data.manufacturerCode.toByte()
        }
    }

    fun decode(block: ByteArray): QidiTagData {
        require(block.size == 16) { "Expected a 16-byte QIDI block" }
        require((3..15).all { block[it] == 0.toByte() }) { "Unexpected QIDI padding" }
        fun u8(index: Int) = block[index].toInt() and 255
        return QidiTagData(u8(0), u8(1), u8(2)).also(::validate)
    }
}
