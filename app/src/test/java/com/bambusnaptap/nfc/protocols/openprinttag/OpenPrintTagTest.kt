// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openprinttag

import com.bambusnaptap.nfc.hexToBytes
import com.bambusnaptap.nfc.protocols.nfcv.FakeNfcVTagIo
import com.bambusnaptap.nfc.protocols.nfcv.Ndef
import com.bambusnaptap.nfc.protocols.opentag3d.sampleVariant
import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class OpenPrintTagTest {
    private val engine = OpenPrintTagEngine
    private val codec = OpenPrintTagCodec
    private val io = FakeNfcVTagIo().apply { connect() }

    @Test fun allFieldsThroughType5AndWeightTracking() {
        val data = engine.fromFilamentVariant(sampleVariant).copy(
            actualWeightG = 755.5f, emptyContainerWeightG = 141f,
            density = 1.24f, transmissionDistance = 2.7f, gtin = 12345678901234L,
        )
        assertEquals("PLA", data.materialAbbreviation)
        assertEquals(0, data.materialType)
        assertEquals("Bambu Lab", data.brandName)
        assertEquals(listOf(17), data.tags)
        assertEquals(750f, data.nominalWeightG)
        assertEquals(listOf("AA5544FF"), data.secondaryRgbaHex)
        assertEquals(data, codec.decodePayload(codec.encodePayload(data)))
        engine.writeTag(io, data)
        assertEquals("E140270003", io.memory.copyOfRange(0, 5).toHexUpper())
        assertEquals(data, engine.probeAndRead(io))
        io.writes.clear()
        val updated = engine.updateRemainingWeight(io, 110.25f)
        assertEquals(data.copy(consumedGrams = 110.25f), updated)
        assertEquals(645.25f, updated.remainingWeightG)
        assertEquals(updated, engine.probeAndRead(io))
        assertTrue(io.writes.size in 1..2)
        assertEquals(0f, engine.updateRemainingWeight(io, 800f).remainingWeightG)
        assertThrows(IllegalArgumentException::class.java) { engine.updateRemainingWeight(io, -1f) }
    }

    @Test fun longRecordWithReferenceLayoutAndHalfPrecision() {
        // Layout of OpenPrintTag docs_src/sample_data/sample_tag.bin with selected main keys.
        val payload = ByteArray(261)
        "A10218E2BF08000900101903E8111903F413433D3E3D181BF93266181C9F17FFFF"
            .hexToBytes().copyInto(payload)
        payload[226] = 0xa0.toByte()
        io.writeNdef(Ndef.mime(codec.MIME, payload))
        io.memory[2] = 0x28 // reference writer includes CC in MLEN
        assertEquals("03FF0127C21C00000105", io.memory.copyOfRange(4, 14).toHexUpper())
        val before = io.memory.copyOf()
        val data = engine.updateRemainingWeight(io, 12f)
        assertEquals("PLA", data.materialAbbreviation)
        assertEquals("3D3E3DFF", data.primaryRgbaHex)
        assertEquals(listOf(23), data.tags)
        assertEquals(0.2f, data.transmissionDistance!!, 0.001f)
        assertEquals(1000f, data.remainingWeightG)
        assertArrayEquals(before.copyOf(268), io.memory.copyOf(268))
    }

    @Test fun auxBeforeMainAndOtherRecordsSurviveUpdate() {
        val payload = ByteArray(64)
        "A20018200206".hexToBytes().copyInto(payload)
        "BF0163414243188061781881F93E00FF".hexToBytes().copyInto(payload, 6)
        "A308000901186318FF".hexToBytes().copyInto(payload, 32)
        val prefix = "9101015400".hexToBytes()
        val record = Ndef.mime(codec.MIME, payload).apply { this[0] = 0x52 }
        io.writeNdef(prefix + record)
        val updated = engine.updateRemainingWeight(io, 22f)
        assertEquals("PETG", updated.materialAbbreviation)
        val bytes = io.readNdef()
        assertArrayEquals(prefix, bytes.copyOf(prefix.size))
        val result = bytes.takeLast(payload.size).toByteArray()
        assertArrayEquals(payload.copyOfRange(32, 64), result.copyOfRange(32, 64))
        assertEquals(mapOf(1 to "ABC", 128 to "x", 129 to 1.5f, 0 to 22), MinimalCbor.Reader(result, 6).read())
        assertArrayEquals(payload.copyOf(21), result.copyOf(21))
    }

    @Test fun optionalAuxAndUnknownMaterialType() {
        val payload = "A0A208000919FFFF".hexToBytes()
        io.writeNdef(Ndef.mime(codec.MIME, payload))
        assertEquals(65535, engine.probeAndRead(io).materialType)
        assertThrows(IllegalArgumentException::class.java) { engine.updateRemainingWeight(io, 1f) }
        for (material in listOf("PLA", "PETG", "ABS", "ASA", "TPU", "PA", "PC")) {
            val data = OpenPrintTagData(material)
            assertEquals(data, codec.decodeNdef(codec.encodeNdef(data)))
        }
    }

    @Test fun rejectsBadRegionsMissingClassTruncationAndBadReadback() {
        listOf("A0A0", "A10000A10800", "A10218FFA10800", "A201050203A10800",
            "A0A20800134300", "A0A20800134100").forEach {
            assertThrows(IllegalArgumentException::class.java) { codec.decodePayload(it.hexToBytes()) }
        }
        engine.writeTag(io, OpenPrintTagData("PA"))
        io.dropWrites = true
        assertThrows(IOException::class.java) { engine.updateRemainingWeight(io, 17f) }
    }
}
