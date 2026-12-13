// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** NFC Forum Type 2 TLVs and unchunked NDEF messages. All lengths are big-endian. */
object NdefTlvCodec {
    const val TNF_WELL_KNOWN = 1
    const val TNF_MIME_MEDIA = 2

    data class Record(
        val tnf: Int,
        val type: String,
        val payload: ByteArray,
        val id: ByteArray = byteArrayOf(),
    ) {
        init {
            require(tnf in 0..5 && type.length <= 255 && type.all { it.code <= 255 } && id.size <= 255)
            require(if (tnf == 0 || tnf == 5) type.isEmpty() else type.isNotEmpty())
            require(tnf != 0 || (payload.isEmpty() && id.isEmpty()))
        }

        override fun equals(other: Any?): Boolean = other is Record &&
            tnf == other.tnf && type == other.type &&
            payload.contentEquals(other.payload) && id.contentEquals(other.id)

        override fun hashCode(): Int =
            ((31 * tnf + type.hashCode()) * 31 + payload.contentHashCode()) * 31 + id.contentHashCode()
    }

    fun encodeMime(mimeType: String, payload: ByteArray): ByteArray =
        encode(listOf(Record(TNF_MIME_MEDIA, mimeType, payload)))

    fun encode(records: List<Record>): ByteArray = wrap(encodeMessage(records))

    /** Return an empty list for an initialized tag with no NDEF message. */
    fun decode(userMemory: ByteArray): List<Record> {
        val message = unwrap(userMemory) ?: return emptyList()
        return if (message.isEmpty()) emptyList() else decodeMessage(message)
    }

    fun wrap(message: ByteArray): ByteArray {
        require(message.size <= 0xFFFE)
        val result = ByteBuffer.allocate(message.size + if (message.size < 255) 3 else 5)
        result.put(0x03)
        if (message.size < 255) result.put(message.size.toByte())
        else result.put(0xFF.toByte()).putShort(message.size.toShort())
        return result.put(message).put(0xFE.toByte()).array()
    }

    /** Skip NULL, lock, memory control and proprietary TLVs. FE is optional at capacity. */
    fun unwrap(userMemory: ByteArray): ByteArray? {
        val input = ByteBuffer.wrap(userMemory)
        while (input.hasRemaining()) {
            val tag = input.u8()
            when (tag) {
                0 -> continue
                0xFE -> return null
            }
            var size = input.u8()
            if (size == 255) {
                size = input.u8() * 256 + input.u8()
                require(size in 255..0xFFFE) { "Invalid extended TLV length" }
            }
            require(size <= input.remaining()) { "Truncated TLV" }
            if (tag == 3) return input.bytes(size)
            input.position(input.position() + size)
        }
        return null
    }

    fun encodeMessage(records: List<Record>): ByteArray {
        require(records.isNotEmpty())
        val out = ByteArrayOutputStream()
        for ((index, record) in records.withIndex()) {
            val length = record.payload.size
            var flags = record.tnf
            if (index == 0) flags = flags or 0x80
            if (index == records.lastIndex) flags = flags or 0x40
            if (length <= 255) flags = flags or 0x10
            if (record.id.isNotEmpty()) flags = flags or 0x08
            out.write(flags)
            out.write(record.type.length)
            if (length > 255) {
                out.write(length ushr 24)
                out.write(length ushr 16)
                out.write(length ushr 8)
            }
            out.write(length)
            if (record.id.isNotEmpty()) out.write(record.id.size)
            out.write(record.type.toByteArray(Charsets.ISO_8859_1))
            out.write(record.id)
            out.write(record.payload)
        }
        return out.toByteArray()
    }

    fun decodeMessage(message: ByteArray): List<Record> {
        val input = ByteBuffer.wrap(message)
        val result = mutableListOf<Record>()
        while (input.hasRemaining()) {
            val flags = input.u8()
            require((flags and 0x80 != 0) == result.isEmpty()) { "Invalid MB flag" }
            require(flags and 0x20 == 0) { "Chunked NDEF is unsupported" }
            require(flags and 7 != 0 || flags and 8 == 0) { "Empty NDEF record cannot carry an ID" }
            val typeLength = input.u8()
            val payloadLength = if (flags and 0x10 != 0) input.u8() else {
                require(input.remaining() >= 4)
                input.int
            }
            val idLength = if (flags and 8 != 0) input.u8() else 0
            val type = input.bytes(typeLength).toString(Charsets.ISO_8859_1)
            val id = input.bytes(idLength)
            result += Record(flags and 7, type, input.bytes(payloadLength), id)
            require((flags and 0x40 != 0) == !input.hasRemaining()) { "Invalid ME flag" }
        }
        require(result.isNotEmpty())
        return result
    }

    private fun ByteBuffer.u8(): Int {
        require(hasRemaining()) { "Truncated header" }
        return get().toInt() and 0xFF
    }

    private fun ByteBuffer.bytes(size: Int): ByteArray {
        require(size in 0..remaining()) { "Invalid NDEF length" }
        return ByteArray(size).also { get(it) }
    }
}
