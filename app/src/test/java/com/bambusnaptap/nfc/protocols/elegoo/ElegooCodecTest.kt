// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.elegoo

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.nfc.protocols.ntag.FakeNtagTagIo
import com.bambusnaptap.nfc.protocols.ntag.NdefTlvCodec
import com.bambusnaptap.nfc.protocols.ntag.NtagChipType
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.YearMonth

class ElegooCodecTest {
    private fun hex(text: String) = text.filterNot(Char::isWhitespace).chunked(2)
        .map { it.toInt(16).toByte() }.toByteArray()

    private val rapid = ElegooTagData(
        "PLA", "RAPID PLA+", "FF370080", 210, 265, 50, 65, 1.75, 750, YearMonth.of(2025, 2),
    )

    @Test fun canvasFactoryDumpMatchesByteForByte() {
        // DnG-Crafts/ELG-RFID docs/README.md, black 1 kg PLA, user pages only.
        val factory = hex("""
            0103A00C 34030FD1 010B5502 656C6567 6F6F2E63 6F6DFE00
            00000000 00000000 00000000 00000000 00000000 00000000
            36EEEEEE EE000000 00807665 00000000 000000FF 00BE00E6
            00000000 00AF03E8 0036C800
        """).copyOf(144)
        val data = ElegooTagData("PLA", "PLA", "000000FF", 190, 230)
        assertEquals(data, ElegooCodec.decode(factory))
        assertArrayEquals(factory, ElegooCodec.encode(data))
        assertEquals("U", NdefTlvCodec.decode(factory).single().type)
        assertNull(ElegooCodec.decode(factory)?.productionDate)
        assertEquals(335, data.estimatedLengthM(1.24))
    }

    @Test fun rapidPlaUsesNumericSubtypeBigEndianAndRgba() {
        val bytes = ElegooCodec.encode(rapid)
        assertArrayEquals(hex("""
            36EEEEEE EE000000 00807665 000A0000 FF370080 00D20109
            00320041 00AF02EE 2502C800
        """), bytes.copyOfRange(48, 84))
        assertEquals(rapid, ElegooCodec.decode(bytes))
    }

    @Test fun officialGuideExampleIsDistinctFromCanvas() {
        val epc = ElegooTagData(
            "PLA", "CF20", "FF3700FF", productionDate = YearMonth.of(2025, 2),
            filamentCode = 1, format = ElegooFormat.EPC_256,
        )
        val sample = hex("36 EEEEEEEE 0001 504C4120 43463230 FF3700 00AF 03E8 09C6 0000000000000000")
        assertArrayEquals(sample, ElegooCodec.encode(epc))
        assertEquals(epc, ElegooCodec.decode(sample))
        assertNull(ElegooCodec.decode(sample.copyOf(31)))
        assertNull(ElegooCodec.decode(sample.apply { this[23] = 0xFF.toByte() }))
        assertThrows(IllegalArgumentException::class.java) { epc.copy(nozzleMaxC = 240) }
        val io = FakeNtagTagIo()
        ElegooTagEngine.writeTag(io, rapid)
        ElegooTagEngine.writeTag(io, epc)
        assertEquals(epc, ElegooTagEngine.probeAndRead(io))
        assertEquals(0, io.memory[64].toInt())
    }

    @Test fun everyCanvasSubtypeSurvivesRoundTrip() {
        val types = ElegooMaterialCatalog.subtypes
        assertTrue(types.size >= 50)
        for ((code, subtype) in types) {
            val material = types.getValue(code and 0xFF00)
            val data = rapid.copy(material = material, subtype = subtype)
            val bytes = ElegooCodec.encode(data)
            assertEquals(code ushr 8, bytes[60].toInt() and 255)
            assertEquals(code and 255, bytes[61].toInt() and 255)
            assertEquals(data, ElegooCodec.decode(bytes))
        }
    }

    @Test fun corruptMagicVendorMaterialAndTruncatedPayloadsReject() {
        val bytes = ElegooCodec.encode(rapid)
        for (i in listOf(48, 49, 50, 51, 52, 56, 60)) {
            assertNull(ElegooCodec.decode(bytes.copyOf().apply { this[i]++ }))
        }
        assertNull(ElegooCodec.decode(bytes.copyOf(83)))
        assertThrows(IllegalArgumentException::class.java) { rapid.copy(material = "PETG") }
        assertThrows(IllegalArgumentException::class.java) { rapid.copy(bedMinC = 90) }
    }

    @Test fun mapperRecognizesNamedVariantsAndFinishes() {
        val variant = FilamentVariant(
            "test", "PLA", "RAPID PLA+", nameEn = "Orange", nameZh = "橙",
            colorsRgba = listOf("FF370080"), colorsLab = emptyList(),
            minHotendC = 210, maxHotendC = 265, bedTempC = 50,
        )
        assertEquals(rapid.copy(bedMaxC = 50), ElegooMaterialCatalog.fromVariant(
            variant, weightG = 750, productionDate = YearMonth.of(2025, 2)))
        val carbon = variant.copy(material = "PETG CF", category = "PETG", finish = FinishType.CF)
        val mapped = ElegooMaterialCatalog.fromVariant(carbon)
        assertEquals("PETG-CF", mapped.subtype)
        assertArrayEquals(hex("80698471 01010000"), ElegooCodec.encode(mapped).copyOfRange(56, 64))
        val matte = variant.copy(material = "PLA Basic", finish = FinishType.MATTE)
        assertEquals("PLA Matte", ElegooMaterialCatalog.fromVariant(matte).subtype)
        val pet = carbon.copy(category = "PET", material = "PET-CF")
        val fallback = ElegooMaterialCatalog.fromVariant(pet)
        assertEquals(ElegooFormat.EPC_256, fallback.format)
        assertEquals("PET", fallback.material)
        assertEquals("CF", fallback.subtype)
        assertEquals("FF3700FF", fallback.rgbaHex)
        assertEquals(fallback, ElegooCodec.decode(ElegooCodec.encode(fallback)))
    }

    @Test fun engineVerifiesAllChipsAndReportsReadOnlyAndCorruption() {
        for (chip in listOf(NtagChipType.NTAG213, NtagChipType.NTAG215, NtagChipType.NTAG216)) {
            val io = FakeNtagTagIo(chip)
            assertNull(ElegooTagEngine.probeAndRead(io))
            ElegooTagEngine.writeTag(io, rapid)
            assertEquals(rapid, ElegooTagEngine.probeAndRead(io))
            assertEquals((4..39).toList(), io.writtenPages)
            io.corruptPage = 21
            assertThrows(IOException::class.java) { ElegooTagEngine.writeTag(io, rapid) }
            io.readOnly = true
            assertThrows(IOException::class.java) { ElegooTagEngine.writeTag(io, rapid) }
        }
        val small = FakeNtagTagIo(NtagChipType.ULTRALIGHT)
        assertThrows(IllegalArgumentException::class.java) { ElegooTagEngine.writeTag(small, rapid) }
        assertEquals(0, small.writeCount)
    }
}
