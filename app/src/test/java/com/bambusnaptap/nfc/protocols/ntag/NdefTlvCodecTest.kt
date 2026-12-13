// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

import com.bambusnaptap.nfc.protocols.ntag.NdefTlvCodec.Record
import org.junit.Assert.*
import org.junit.Test

class NdefTlvCodecTest {
    @Test fun shortMimeMatchesIndependentNdefVector() {
        val bytes = NdefTlvCodec.encodeMime("text/plain", "abc".toByteArray())
        val expected = byteArrayOf(3, 16, 0xD2.toByte(), 10, 3) + "text/plainabc".toByteArray() + 0xFE.toByte()
        assertArrayEquals(expected, bytes)
        val prefix = byteArrayOf(0, 1, 3, 0xA0.toByte(), 12, 52)
        val record = NdefTlvCodec.decode(prefix + bytes + ByteArray(80)).single()
        assertEquals(Record(2, "text/plain", "abc".toByteArray()), record)
        assertEquals("text/plain", record.type)
        assertEquals(2, record.tnf)
        assertArrayEquals("abc".toByteArray(), record.payload)
    }

    @Test fun exact254And255ByteBoundaryUsesIndependentTlvAndRecordLengthRules() {
        for (length in listOf(254, 255, 269, 512, 65534)) {
            val message = ByteArray(length) { it.toByte() }
            val bytes = NdefTlvCodec.wrap(message)
            assertEquals(minOf(length, 255), bytes[1].toInt() and 255)
            if (length >= 255) {
                assertEquals(length ushr 8, bytes[2].toInt() and 255)
                assertEquals(length and 255, bytes[3].toInt() and 255)
            }
            assertArrayEquals(message, NdefTlvCodec.unwrap(bytes))
            assertEquals(0xFE.toByte(), bytes.last())
        }
        assertThrows(IllegalArgumentException::class.java) { NdefTlvCodec.wrap(ByteArray(65535)) }
        for (size in listOf(255, 256)) {
            val payload = ByteArray(size) { (it + 9).toByte() }
            val bytes = NdefTlvCodec.encodeMime("application/opentag3d", payload)
            assertEquals(if (size == 255) 0xD2 else 0xC2, bytes[4].toInt() and 255)
            assertArrayEquals(payload, NdefTlvCodec.decode(bytes).single().payload)
        }
    }

    @Test fun multiRecordIdAndLongPayloadThroughTagMemory() {
        val payload = ByteArray(324) { it.toByte() }
        val bytes = NdefTlvCodec.encode(listOf(
            Record(2, "application/json", "{}".toByteArray(), byteArrayOf(7)),
            Record(2, "application/opentag3d", payload),
        ))
        val io = FakeNtagTagIo(NtagChipType.NTAG215)
        io.connect()
        io.writeUserMemory(4, bytes)
        val records = NdefTlvCodec.decode(io.readUserMemory(4, 504))
        assertEquals(2, records.size)
        assertEquals("application/json", records.first().type)
        assertArrayEquals(byteArrayOf(7), records.first().id)
        assertArrayEquals(payload, records.last().payload)
    }

    @Test fun noMessageTruncationAndHostileLengths() {
        assertTrue(NdefTlvCodec.decode(byteArrayOf(0, -2, 3, 5)).isEmpty())
        assertTrue(NdefTlvCodec.decode(byteArrayOf(3, 0, -2)).isEmpty())
        for (bad in listOf(
            byteArrayOf(3, -1, 1), byteArrayOf(3, -1, 0, 2, 1, 2),
            byteArrayOf(3, 1), byteArrayOf(3, 3, 0x50, 0, 0), byteArrayOf(3, 3, 0x90.toByte(), 0, 0),
            byteArrayOf(3, 6, 0xC2.toByte(), 0, -1, -1, -1, -1),
            byteArrayOf(3, 6, 0xC2.toByte(), 0, 127, -1, -1, -1),
            byteArrayOf(3, 3, 0xF0.toByte(), 0, 0),
        )) assertThrows(IllegalArgumentException::class.java) { NdefTlvCodec.decode(bad) }
    }
}
