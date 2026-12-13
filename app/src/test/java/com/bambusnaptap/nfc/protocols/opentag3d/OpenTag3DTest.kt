// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.opentag3d

import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class OpenTag3DTest {
    private val engine = OpenTag3DTagEngine
    private val codec = OpenTag3DCodec
    private val data = engine.fromFilamentVariant(sampleVariant).copy(
        transmissionDistance = 11.8f, minBedC = 40, maxBedC = 60, chamberTempC = 35,
    )

    @Test fun knownCoreOffsetsAndUnits() {
        val bytes = codec.encodePayload(data)
        assertEquals(224, bytes.size)
        assertEquals("07D4504C41000053696C6B00", bytes.copyOf(12).toHexUpper())
        assertEquals("Bambu Lab", bytes.decodeToString(12, 21))
        assertEquals("Blue", bytes.decodeToString(28, 32))
        assertEquals("0078BFAAAA5544FF", bytes.copyOfRange(60, 68).toHexUpper())
        assertEquals("06D600002A262E070B080C", bytes.copyOfRange(140, 151).toHexUpper())
        assertEquals("04D802EE", bytes.copyOfRange(156, 160).toHexUpper())
        assertEquals(118, bytes[167].toInt())
        assertEquals(data, codec.decodePayload(bytes))
        assertEquals(data.copy(transmissionDistance = 0f), codec.decodePayload(bytes.copyOf(160)))
    }

    @Test fun ndefTlvAndVerifiedPageWrite() {
        val io = FakePageTagIo()
        engine.writeTag(io, data)
        assertEquals("03F8D215E0", io.bytes.copyOf(5).toHexUpper())
        assertEquals(codec.MIME, io.bytes.decodeToString(5, 26))
        assertEquals(254, io.bytes[250].toInt() and 255)
        assertEquals(data, engine.probeAndRead(io))
        io.dropWrites = true
        assertThrows(IOException::class.java) { engine.writeTag(io, data.copy(weightG = 751)) }
    }

    @Test fun utf8FitsAndTemperaturesRoundToFiveDegrees() {
        val variant = sampleVariant.copy(nameEn = "蓝".repeat(9) + "🧵🧵", minHotendC = 193)
        val converted = engine.fromFilamentVariant(variant)
        assertEquals("蓝".repeat(9) + "🧵", converted.colorName)
        assertEquals(195, codec.decodeNdef(codec.encodeNdef(converted)).minHotendC)
    }

    @Test fun malformedAndUndersized() {
        val io = FakePageTagIo(144)
        assertThrows(IllegalArgumentException::class.java) { engine.writeTag(io, data) }
        assertTrue(io.bytes.all { it.toInt() == 0 })
        assertThrows(IllegalArgumentException::class.java) { codec.decodePayload(ByteArray(224)) }
        assertThrows(IllegalArgumentException::class.java) { codec.decodePayload(codec.encodePayload(data).copyOf(159)) }
        assertThrows(IllegalArgumentException::class.java) { codec.decodeTlv(codec.encodeTlv(data).copyOf(249)) }
        assertThrows(IllegalArgumentException::class.java) { codec.encodePayload(data.copy(material = "TOOLONG")) }
    }
}
