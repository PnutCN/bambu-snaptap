// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openprinttag

import com.bambusnaptap.nfc.hexToBytes
import com.bambusnaptap.nfc.toHexUpper
import java.math.BigInteger
import java.nio.charset.CharacterCodingException
import org.junit.Assert.*
import org.junit.Test

class MinimalCborTest {
    private val codec = MinimalCbor

    @Test fun integerBoundaries() {
        val values = listOf(
            0 to "00", 23 to "17", 24 to "1818", 255 to "18FF", 256 to "190100",
            65535 to "19FFFF", 65536 to "1A00010000", -1 to "20", -25 to "3818",
            Long.MAX_VALUE to "1B7FFFFFFFFFFFFFFF", Long.MIN_VALUE to "3B7FFFFFFFFFFFFFFF",
            BigInteger("18446744073709551615") to "1BFFFFFFFFFFFFFFFF",
            BigInteger("-18446744073709551616") to "3BFFFFFFFFFFFFFFFF",
        )
        for ((n, hex) in values) {
            assertEquals(hex, codec.encode(n).toHexUpper())
            assertEquals(n, codec.decode(hex.hexToBytes()))
        }
    }

    @Test fun textBytesAndCollectionLengths() {
        for (n in listOf(0, 23, 24, 255, 256)) {
            val text = "蓝".repeat(n)
            val bytes = ByteArray(n) { it.toByte() }
            val array = List(n) { it }
            assertEquals(text, codec.decode(codec.encode(text)))
            assertArrayEquals(bytes, codec.decode(codec.encode(bytes)) as ByteArray)
            assertEquals(array, codec.decode(codec.encode(array)))
        }
    }

    @Test fun taggedNestedAndFloatingPoint() {
        val map = mapOf(2 to listOf(mapOf("k" to true), false, null, 1.5f, -2.75),
            "tag" to MinimalCbor.Tagged(1u, 123))
        assertEquals(map, codec.decode(codec.encode(map)))
        assertEquals("FA3FC00000", codec.encode(1.5f).toHexUpper())
        assertEquals("FBC006000000000000", codec.encode(-2.75).toHexUpper())
        assertEquals(1.5f, codec.decode("F93E00".hexToBytes()))
        assertEquals(Float.POSITIVE_INFINITY, codec.decode("F97C00".hexToBytes()))
    }

    @Test fun indefiniteMapsArraysAndStrings() {
        assertEquals(mapOf(1 to listOf("ab", -1)), codec.decode("BF019F7F61616162FF20FFFF".hexToBytes()))
        assertArrayEquals(byteArrayOf(1, 2), codec.decode("5F41014102FF".hexToBytes()) as ByteArray)
    }

    @Test fun rejectsMalformedOversizedDuplicateAndDeepData() {
        for (hex in listOf("", "FF", "00FF", "1C", "18", "BAFFFFFFFF", "5F6100FF",
            "9F01", "BF01FF", "A201020103", "F900", "81".repeat(40) + "00")) {
            assertThrows(hex, IllegalArgumentException::class.java) { codec.decode(hex.hexToBytes()) }
        }
        assertThrows(CharacterCodingException::class.java) { codec.decode("61FF".hexToBytes()) }
    }
}
