// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openprinttag

import java.io.ByteArrayOutputStream
import java.math.BigInteger

/** RFC 8949 subset for tag data. Integers decode to Int, Long or BigInteger by magnitude. */
object MinimalCbor {
    data class Tagged(val tag: ULong, val value: Any?)
    private const val MAX_DEPTH = 32

    fun encode(value: Any?): ByteArray = Writer().apply { put(value, 0) }.toByteArray()

    fun decode(bytes: ByteArray): Any? = Reader(bytes).run {
        read().also { require(pos == bytes.size) { "Trailing CBOR data" } }
    }

    private class Writer : ByteArrayOutputStream() {
        private fun bits(n: Long, count: Int) {
            for (i in count - 1 downTo 0) write((n ushr (8 * i)).toInt())
        }

        fun header(major: Int, n: ULong) {
            val width = when {
                n < 24u -> return write(major * 32 + n.toInt())
                n <= 255u -> 1
                n <= 65535u -> 2
                n <= UInt.MAX_VALUE.toULong() -> 4
                else -> 8
            }
            write(major * 32 + 24 + width.countTrailingZeroBits())
            bits(n.toLong(), width)
        }

        fun put(value: Any?, depth: Int) {
            require(depth <= MAX_DEPTH)
            when (value) {
                null -> write(0xf6)
                is Boolean -> write(if (value) 0xf5 else 0xf4)
                is Byte, is Short, is Int, is Long -> {
                    val n = (value as Number).toLong()
                    if (n < 0) header(1, n.inv().toULong()) else header(0, n.toULong())
                }
                is BigInteger -> {
                    require(value.bitLength() <= 64)
                    if (value.signum() < 0) header(1, value.not().toLong().toULong())
                    else header(0, value.toLong().toULong())
                }
                is ULong -> header(0, value)
                is UInt -> header(0, value.toULong())
                is Float -> { write(0xfa); bits(value.toRawBits().toLong(), 4) }
                is Double -> { write(0xfb); bits(value.toRawBits(), 8) }
                is String, is ByteArray -> {
                    val bytes = if (value is String) value.encodeToByteArray(throwOnInvalidSequence = true)
                    else value as ByteArray
                    header(if (value is String) 3 else 2, bytes.size.toULong())
                    write(bytes)
                }
                is List<*> -> {
                    header(4, value.size.toULong())
                    value.forEach { put(it, depth + 1) }
                }
                is Map<*, *> -> {
                    header(5, value.size.toULong())
                    value.forEach { (k, v) -> put(k, depth + 1); put(v, depth + 1) }
                }
                is Tagged -> { header(6, value.tag); put(value.value, depth + 1) }
                else -> throw IllegalArgumentException("Unsupported CBOR type")
            }
        }
    }

    internal class Reader(private val bytes: ByteArray, start: Int = 0, private val end: Int = bytes.size) {
        var pos = start
            private set

        init { require(start in 0..end && end <= bytes.size) }

        private fun peek(): Int {
            require(pos < end) { "Truncated CBOR" }
            return bytes[pos].toInt() and 255
        }

        private fun byte() = peek().also { pos++ }

        private fun argument(ai: Int): Long {
            if (ai < 24) return ai.toLong()
            require(ai in 24..27)
            var n = 0L
            repeat(1 shl (ai - 24)) { n = (n shl 8) or byte().toLong() }
            return n
        }

        private fun integer(n: Long, negative: Boolean): Number {
            if (n < 0) {
                val big = BigInteger(n.toULong().toString())
                return if (negative) big.not() else big
            }
            val value = if (negative) n.inv() else n
            return if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else value
        }

        private fun half(bits: Int): Float {
            val exponent = (bits shr 10) and 31
            val fraction = bits and 1023
            val magnitude = when (exponent) {
                0 -> Math.scalb(fraction.toFloat(), -24)
                31 -> if (fraction == 0) Float.POSITIVE_INFINITY else Float.NaN
                else -> Math.scalb((1024 + fraction).toFloat(), exponent - 25)
            }
            return if (bits and 32768 == 0) magnitude else -magnitude
        }

        private fun items(ai: Int, consume: () -> Unit) {
            if (ai == 31) {
                while (peek() != 255) consume()
                pos++
            } else {
                val count = argument(ai)
                require(count in 0..(end - pos).toLong())
                repeat(count.toInt()) { consume() }
            }
        }

        /** Preserve original encodings of other entries (including half floats and tags). */
        fun replaceMapValue(key: Int, value: Any?): ByteArray {
            val head = byte()
            require(head shr 5 == 5)
            val ai = head and 31
            val entries = Writer()
            var replaced = false
            var count = 0
            items(ai) {
                val start = pos
                val current = read(1)
                val valueStart = pos
                read(1)
                if (current == key) {
                    require(!replaced)
                    entries.write(bytes, start, valueStart - start)
                    entries.put(value, 1)
                    replaced = true
                } else {
                    entries.write(bytes, start, pos - start)
                }
                count++
            }
            if (!replaced) {
                entries.put(key, 1)
                entries.put(value, 1)
                count++
            }
            val out = Writer()
            if (ai == 31) out.write(0xbf) else out.header(5, count.toULong())
            entries.writeTo(out)
            if (ai == 31) out.write(0xff)
            return out.toByteArray()
        }

        private fun string(major: Int, ai: Int): Any {
            if (ai == 31) {
                val out = ByteArrayOutputStream()
                items(ai) {
                    val head = byte()
                    require(head shr 5 == major && head and 31 != 31)
                    val part = string(major, head and 31)
                    out.write(if (part is String) part.encodeToByteArray() else part as ByteArray)
                }
                return if (major == 2) out.toByteArray() else out.toByteArray().decodeToString()
            }
            val count = argument(ai)
            require(count in 0..(end - pos).toLong())
            val start = pos
            pos += count.toInt()
            if (major == 2) return bytes.copyOfRange(start, pos)
            return bytes.decodeToString(start, pos, throwOnInvalidSequence = true)
        }

        fun read(depth: Int = 0): Any? {
            require(depth <= MAX_DEPTH)
            val head = byte()
            val major = head shr 5
            val ai = head and 31
            return when (major) {
                0, 1 -> integer(argument(ai), major == 1)
                2, 3 -> string(major, ai)
                4 -> buildList { items(ai) { add(read(depth + 1)) } }
                5 -> buildMap {
                    items(ai) {
                        val key = read(depth + 1)
                        require(key is Number || key is String)
                        require(!containsKey(key)) { "Duplicate map key" }
                        put(key, read(depth + 1))
                    }
                }
                6 -> Tagged(argument(ai).toULong(), read(depth + 1))
                else -> when (ai) {
                    20 -> false
                    21 -> true
                    22 -> null
                    25 -> half(argument(ai).toInt())
                    26 -> Float.fromBits(argument(ai).toInt())
                    27 -> Double.fromBits(argument(ai))
                    else -> throw IllegalArgumentException("Unsupported CBOR simple value")
                }
            }
        }
    }
}
