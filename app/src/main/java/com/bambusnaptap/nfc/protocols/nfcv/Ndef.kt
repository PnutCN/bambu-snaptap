// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.nfcv

/** Android-independent framing shared by Type 2 and Type 5 tags. */
internal object Ndef {
    fun mime(type: String, payload: ByteArray) = record(2, type, payload)

    fun record(tnf: Int, type: String, payload: ByteArray): ByteArray {
        val name = type.encodeToByteArray()
        val short = payload.size < 256
        val header = 0xc0 or tnf or (if (short) 0x10 else 0)
        return byteArrayOf(header.toByte(), name.size.toByte()) +
            lengthBytes(payload.size, if (short) 1 else 4) + name + payload
    }

    private fun lengthBytes(size: Int, count: Int) =
        ByteArray(count) { (size ushr (8 * (count - 1 - it))).toByte() }

    fun tlv(message: ByteArray): ByteArray {
        require(message.size in 1..65534)
        val length = if (message.size < 255) lengthBytes(message.size, 1)
        else byteArrayOf(-1) + lengthBytes(message.size, 2)
        return byteArrayOf(3) + length + message + 0xfe.toByte()
    }

    fun messageRange(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): IntRange {
        val cursor = Cursor(bytes, start, end)
        while (cursor.pos < end) {
            val tag = cursor.number(1)
            if (tag == 0) continue
            if (tag == 254) break
            val length = cursor.number(1).let { if (it == 255) cursor.number(2) else it }
            val range = cursor.take(length)
            if (tag == 3) return range
        }
        throw IllegalArgumentException("Missing NDEF TLV")
    }

    data class Record(val tnf: Int, val type: String, val range: IntRange)

    fun find(message: ByteArray, mime: String, allowText: Boolean = false): Record {
        val cursor = Cursor(message, 0, message.size)
        var match: Record? = null
        do {
            val first = cursor.pos == 0
            val flags = cursor.number(1)
            require((flags and 128 != 0) == first && flags and 32 == 0) { "Bad or chunked NDEF" }
            val typeLength = cursor.number(1)
            val size = cursor.number(if (flags and 16 != 0) 1 else 4)
            val idLength = if (flags and 8 != 0) cursor.number(1) else 0
            val type = message.sliceArray(cursor.take(typeLength)).decodeToString()
            cursor.take(idLength)
            val record = Record(flags and 7, type, cursor.take(size))
            if (record.tnf == 2 && type.equals(mime, true)) match = record
            if (allowText && match == null && record.tnf == 1 && type == "T") match = record
        } while (flags and 64 == 0)
        require(cursor.pos == message.size)
        return requireNotNull(match) { "Missing $mime record" }
    }

    private class Cursor(val bytes: ByteArray, var pos: Int, val end: Int) {
        fun take(count: Int): IntRange {
            require(count in 0..(end - pos)) { "Truncated NFC data" }
            val start = pos
            pos += count
            return start until pos
        }

        fun number(count: Int): Int = take(count).fold(0) { value, i ->
            (value shl 8) or (bytes[i].toInt() and 255)
        }
    }
}
