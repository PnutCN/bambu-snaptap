// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openspool

import com.bambusnaptap.nfc.protocols.nfcv.Ndef
import com.bambusnaptap.nfc.protocols.opentag3d.FakePageTagIo
import com.bambusnaptap.nfc.protocols.opentag3d.sampleVariant
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class OpenSpoolTest {
    private val engine = OpenSpoolTagEngine
    private val codec = OpenSpoolCodec
    private val data = engine.fromFilamentVariant(sampleVariant, "Generic")
    private val json = """{"protocol":"openspool","version":"1.0","type":"PLA","color_hex":"0078BF","brand":"Generic","min_temp":"190","max_temp":"230"}"""

    @Test fun canonicalJsonAndTextAndMimeRecords() {
        assertEquals(json, codec.encodePayload(data).decodeToString())
        val mime = codec.encodeNdef(data)
        assertEquals(0xd2, mime[0].toInt() and 255)
        assertEquals("application/json", mime.decodeToString(3, 19))
        assertEquals(json, mime.decodeToString(19))
        val text = codec.encodeNdef(data, true)
        assertArrayEquals(byteArrayOf(84, 2, 101, 110), text.copyOfRange(3, 7))
        for (asText in listOf(true, false)) {
            val io = FakePageTagIo()
            engine.writeTag(io, data, asText)
            assertEquals(data, engine.probeAndRead(io))
            val tlv = codec.encodeTlv(data, asText)
            assertArrayEquals(tlv, io.bytes.copyOf(tlv.size))
            assertEquals(254, tlv.last().toInt() and 255)
        }
    }

    @Test fun acceptsUtf16AndExtraPropertiesAndNumericTemps() {
        val text = json.replace("\"190\"", "190").dropLast(1) + ""","extra":true}"""
        val utf16 = text.toByteArray(Charsets.UTF_16)
        assertEquals(data, codec.decodeNdef(Ndef.record(1, "T", byteArrayOf(-126, 101, 110) + utf16)))
    }

    @Test fun extendedTlvAndCapacityAndVerification() {
        val long = data.copy(brand = "蓝".repeat(60))
        val tlv = codec.encodeTlv(long)
        assertEquals(255, tlv[1].toInt() and 255)
        assertEquals(194, tlv[4].toInt() and 255)
        assertEquals(long, codec.decodeTlv(tlv))
        val io = FakePageTagIo(144)
        engine.writeTag(io, data)
        assertEquals(0xd1, io.bytes[2].toInt() and 255)
        assertEquals(data, engine.probeAndRead(io))
        assertThrows(IllegalArgumentException::class.java) { engine.writeTag(io, long) }
        io.dropWrites = true
        assertThrows(IOException::class.java) { engine.writeTag(io, data.copy(maxTemp = 250), true) }
    }

    @Test fun rejectsMalformed() {
        listOf(json.dropLast(1), json.replace("openspool", "other"), json.replace("1.0", "2.0"),
            json.replace("0078BF", "0078BG"), json.replace("190", "240")).forEach {
            assertThrows(IllegalArgumentException::class.java) { codec.decodePayload(it.encodeToByteArray()) }
        }
        assertThrows(IllegalArgumentException::class.java) { codec.decodeNdef(Ndef.record(1, "T", byteArrayOf(5))) }
        assertThrows(IllegalArgumentException::class.java) { codec.decodeTlv(codec.encodeTlv(data).copyOf(30)) }
    }
}
