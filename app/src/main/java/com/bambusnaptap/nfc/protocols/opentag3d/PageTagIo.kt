// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.opentag3d

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.nfc.hexToBytes
import java.io.IOException

/** Four-byte pages. Capacity excludes pages 0..3, configuration and lock pages. */
interface PageTagIo {
    fun readPage(page: Int): ByteArray
    fun writePage(page: Int, data: ByteArray)
    fun maxUserBytes(): Int
    fun checkWritable(pages: IntRange) = Unit
}

internal fun PageTagIo.readUser(size: Int = maxUserBytes()): ByteArray {
    require(size in 4..maxUserBytes() && size % 4 == 0)
    val bytes = ByteArray(size)
    repeat(size / 4) {
        val page = readPage(4 + it)
        if (page.size != 4) throw IOException("Expected a four-byte page")
        page.copyInto(bytes, it * 4)
    }
    return bytes
}

internal fun PageTagIo.writeVerified(bytes: ByteArray) {
    val padded = bytes.copyOf((bytes.size + 3) / 4 * 4)
    require(padded.size <= maxUserBytes()) { "Tag capacity exceeded" }
    if (padded.isNotEmpty()) checkWritable(4 until 4 + padded.size / 4)
    for (i in padded.size / 4 - 1 downTo 0) {
        writePage(4 + i, padded.copyOfRange(i * 4, i * 4 + 4))
    }
    if (!readUser(padded.size).contentEquals(padded)) throw IOException("Page verification failed")
}

internal fun String.rgbaBytes(): ByteArray {
    require(matches(Regex("[0-9a-fA-F]{8}")))
    return hexToBytes()
}

internal fun String.fitUtf8(limit: Int): String {
    var result = this
    while (result.encodeToByteArray().size > limit) {
        result = result.dropLast(if (result.last().isLowSurrogate()) 2 else 1)
    }
    return result
}

internal val FilamentVariant.defaultWeightG: Int
    get() = dumps.firstOrNull { it.weightG > 0 }?.weightG ?: 1000

internal val FilamentVariant.baseMaterial: String
    get() = when {
        material == "PVA" -> "PVA"
        material.startsWith("PPA-") -> "PPA"
        material.startsWith("PA6-") -> "PA6"
        category == "Support Material" -> "SUPP"
        else -> category
    }
