// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.anycubic

import com.bambusnaptap.data.DumpEntry
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.nfc.protocols.ntag.FakeNtagTagIo
import com.bambusnaptap.nfc.protocols.ntag.NtagChipType
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AnycubicAceTest {
    private val data = AnycubicTagData(
        "AHPLLB-103", "PLA", "1267B4A3", 200, 260, 50, 60,
    )

    @Test fun exactPagesIncludeAlphaFirstBgrLittleEndianAndZeroPadding() {
        val bytes = AnycubicAceCodec.encode(data)
        val expected = ByteArray(144)
        byteArrayOf(0x7B, 0, 0x65, 0).copyInto(expected)
        "AHPLLB-103".toByteArray().copyInto(expected, 4)
        "AC".toByteArray().copyInto(expected, 24)
        "PLA".toByteArray().copyInto(expected, 44)
        byteArrayOf(0xA3.toByte(), 0xB4.toByte(), 0x67, 0x12).copyInto(expected, 64)
        byteArrayOf(0xC8.toByte(), 0, 4, 1).copyInto(expected, 80)
        byteArrayOf(50, 0, 60, 0, 0xAF.toByte(), 0, 0x4A, 1, 0xE8.toByte(), 3, 0, 0)
            .copyInto(expected, 100)
        assertArrayEquals(expected, bytes)
        assertEquals(data, AnycubicAceCodec.decode(bytes))
        for (rgba in listOf("00000000", "000000FF", "FFFFFFFF", "12345600", "FF00FFD4")) {
            val item = data.copy(rgbaHex = rgba)
            assertEquals(item, AnycubicAceCodec.decode(AnycubicAceCodec.encode(item)))
        }
    }

    @Test fun readsMrRobotAsaSpoolWithNonzeroTail() {
        // mrRobot62/Anycubic-NFC-Tagger-QT5 README, pages 4..39.
        val hex = """
            7B006500 48415347 462D3130 36000000 00000000 00000000
            41430000 00000000 00000000 00000000 00000000 41534100
            00000000 00000000 00000000 00000000 FF008000 00000000
            00000000 00000000 F0001801 00000000 00000000 00000000
            00000000 5A006E00 AF004A01 E8030000 00000000 00000000
            00000000 00000000 00000000 00000000 00000000 0000004D
        """.filterNot(Char::isWhitespace)
        val dump = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val asa = AnycubicTagData("HASGF-106", "ASA", "008000FF", 240, 280, 90, 110)
        assertEquals(asa, AnycubicAceCodec.decode(dump))
    }

    @Test fun corruptTagsAndInvalidInputAreRejected() {
        val bytes = AnycubicAceCodec.encode(data)
        assertNull(AnycubicAceCodec.decode(bytes.copyOf(143)))
        for (i in 0..3) assertNull(AnycubicAceCodec.decode(bytes.copyOf().apply { this[i]++ }))
        assertThrows(IllegalArgumentException::class.java) { data.copy(material = "X".repeat(21)) }
        assertThrows(IllegalArgumentException::class.java) { data.copy(weightG = -1) }
        assertThrows(IllegalArgumentException::class.java) { data.copy(nozzleMinC = 270) }
        assertThrows(IllegalArgumentException::class.java) { data.copy(rgbaHex = "123456") }
    }

    @Test fun exactCapacityAndCrossChipReadback() {
        for (chip in listOf(NtagChipType.NTAG213, NtagChipType.NTAG215, NtagChipType.NTAG216)) {
            val io = FakeNtagTagIo(chip)
            assertNull(AnycubicAceTagEngine.probeAndRead(io))
            AnycubicAceTagEngine.writeTag(io, data)
            assertEquals((4..39).toList(), io.writtenPages)
            assertEquals(data, AnycubicAceTagEngine.probeAndRead(io))
            assertThrows(IllegalStateException::class.java) { io.readPages(4) }
        }
        val small = FakeNtagTagIo(NtagChipType.ULTRALIGHT_EV1_128)
        assertNull(AnycubicAceTagEngine.probeAndRead(small))
        assertThrows(IllegalArgumentException::class.java) { AnycubicAceTagEngine.writeTag(small, data) }
        assertEquals(0, small.writeCount)
    }

    @Test fun evenReservedLastByteMustVerify() {
        val io = FakeNtagTagIo().apply { corruptPage = 39 }
        val error = assertThrows(IOException::class.java) { AnycubicAceTagEngine.writeTag(io, data) }
        assertTrue(error.message.orEmpty().contains("39"))
        assertThrows(IllegalStateException::class.java) { io.readPages(4) }
    }

    @Test fun catalogMatchesFinishAndNearestColorWithoutChangingSpoolValues() {
        val variant = FilamentVariant(
            id = "test", category = "PLA", material = "PLA Matte", finish = FinishType.MATTE,
            nameEn = "Red", nameZh = "红", colorsRgba = listOf("FE0203FF"), colorsLab = emptyList(),
            bedTempC = 52, minHotendC = 198, maxHotendC = 226,
            dumps = listOf(DumpEntry(1, "AA", 1, 750)),
        )
        val mapped = AnycubicSkuCatalog.fromVariant(variant)
        assertEquals(AnycubicTagData("HYGRE-102", "PLA Matte", "FE0203FF", 198, 226, 52, 52,
            weightG = 750, lengthM = 247), mapped)
        val silk = variant.copy(material = "PLA Silk+", finish = FinishType.SILK)
        assertEquals("AHSCWH-102", AnycubicSkuCatalog.fromVariant(silk, 250, "#FFFFFFFF").sku)
        val petg = variant.copy(category = "PETG", material = "PETG", finish = FinishType.TRANSLUCENT)
        assertEquals("AHPECL-101", AnycubicSkuCatalog.fromVariant(petg, rgbaHex = "00000000").sku)
        assertTrue(AnycubicSkuCatalog.entries.size >= 190)
        for (entry in AnycubicSkuCatalog.entries) {
            val item = data.copy(sku = entry.sku, material = entry.material)
            assertEquals(item, AnycubicAceCodec.decode(AnycubicAceCodec.encode(item)))
        }
    }
}
