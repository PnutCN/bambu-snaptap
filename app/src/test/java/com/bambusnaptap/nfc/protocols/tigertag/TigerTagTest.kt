// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.tigertag

import com.bambusnaptap.nfc.protocols.opentag3d.FakePageTagIo
import com.bambusnaptap.nfc.protocols.opentag3d.sampleVariant
import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class TigerTagTest {
    private val engine = TigerTagEngine
    private val codec = TigerTagCodec
    private val data = engine.fromFilamentVariant(sampleVariant).copy(
        dryingTempC = 50, dryingTimeH = 6, timestamp = 0xabcdef12L, available = 500,
        transmissionDistance = 23f, indexAndCount = 0x12,
    )

    @Test fun registryAndRawPageLayout() {
        assertEquals("PLA", codec.materials[0x954b])
        assertEquals("PLA Silk", data.material)
        assertEquals(750.0, data.weightG)
        assertNull(data.lengthM)
        val bytes = codec.encode(data)
        assertEquals(144, bytes.size)
        assertEquals("5BF59264FFFFFFFF296A5CFC8E388933", bytes.copyOf(16).toHexUpper())
        assertEquals("0078BFAA0002EE1500BE00E632063737", bytes.copyOfRange(16, 32).toHexUpper())
        assertEquals("ABCDEF12AA5544120000000000E60000", bytes.copyOfRange(32, 48).toHexUpper())
        assertEquals("Blue", bytes.decodeToString(48, 52))
        assertEquals("0001F400", bytes.copyOfRange(76, 80).toHexUpper())
        assertTrue(bytes.drop(80).all { it.toInt() == 0 })
        assertEquals(data, codec.decode(bytes))
    }

    @Test fun plusLengthAndUnsigned24BitValues() {
        val plus = data.copy(productId = 0xfedcba98, measure = 0xabcdef, unitId = 149, diameterMm = 2.85f)
        val bytes = codec.encode(plus)
        assertEquals("BC0FCB97FEDCBA98", bytes.copyOf(8).toHexUpper())
        assertEquals(plus, codec.decode(bytes))
        assertNull(plus.weightG)
        assertEquals(0xabcdef.toDouble(), plus.lengthM)
        bytes[83] = 10
        assertTrue(codec.decode(bytes).hasSignature)
    }

    @Test fun verifiedRawWriteClearsStaleSignature() {
        val io = FakePageTagIo(144)
        io.bytes.fill(-1)
        engine.writeTag(io, data)
        assertEquals(data, engine.probeAndRead(io))
        assertArrayEquals(codec.encode(data), io.bytes)
        io.dropWrites = true
        assertThrows(IOException::class.java) { engine.writeTag(io, data.copy(available = 350)) }
    }

    @Test fun malformedAndTruncated() {
        for (index in listOf(0, 4, 12, 13)) {
            val bytes = codec.encode(data)
            bytes[index] = 0
            assertThrows(IllegalArgumentException::class.java) { codec.decode(bytes) }
        }
        assertThrows(IllegalArgumentException::class.java) { codec.decode(codec.encode(data).copyOf(143)) }
        assertThrows(IllegalArgumentException::class.java) { codec.encode(data.copy(brandId = 65536)) }
        assertThrows(IllegalArgumentException::class.java) { codec.encode(data.copy(diameterMm = 3f)) }
        assertThrows(IllegalArgumentException::class.java) { engine.writeTag(FakePageTagIo(140), data) }
    }
}
