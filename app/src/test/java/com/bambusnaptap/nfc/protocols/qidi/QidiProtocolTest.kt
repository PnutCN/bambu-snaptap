// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.qidi

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.nfc.FakeMifareTagIo
import com.bambusnaptap.nfc.MifareTagIo
import com.bambusnaptap.nfc.hexToBytes
import org.junit.Assert.*
import org.junit.Test

class QidiProtocolTest {
    private val codec = QidiBoxCodec
    private val engine = QidiBoxTagEngine
    private val catalog = QidiMaterialCatalog
    private val data = QidiTagData(11, 18)
    private val raw = "0B120100000000000000000000000000".hexToBytes()

    private fun blank() = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.STANDARD_BLANK_READONLY_BLOCK0)

    private fun variant(category: String, material: String, finish: FinishType = FinishType.BASIC) =
        FilamentVariant("id", category, material, nameEn = material, nameZh = material,
            colorsRgba = listOf("FF362DFF"), colorsLab = emptyList(), finish = finish)

    @Test fun binaryLayoutAndPaletteRoundTrips() {
        assertArrayEquals(raw, codec.encode(data))
        assertEquals(data, codec.decode(raw))
        assertEquals("ABS", data.material?.nameEn)
        assertEquals("红色", data.color?.nameZh)
        assertEquals("QIDI（默认）", data.manufacturer.nameZh)
        assertEquals(24, catalog.colors.size)
        assertEquals(35, catalog.materials.size)
        for (color in catalog.colors) {
            assertEquals(color, catalog.closestColor("#" + color.rgbHex.lowercase() + "88"))
            for (material in catalog.materials) {
                val record = QidiTagData(material.code, color.code, 255)
                assertEquals(record, codec.decode(codec.encode(record)))
                assertEquals(material, record.material)
                assertEquals(color, record.color)
                assertEquals(255, record.manufacturer.code)
            }
        }
    }

    @Test fun rejectsReservedCodesAndNonzeroTail() {
        for (bad in listOf(
            data.copy(materialCode = 0), data.copy(materialCode = 9), data.copy(materialCode = 51),
            data.copy(colorCode = 0), data.copy(colorCode = 25),
            data.copy(manufacturerCode = -1), data.copy(manufacturerCode = 256),
        )) assertThrows(IllegalArgumentException::class.java) { codec.encode(bad) }
        for (size in listOf(0, 15, 17)) assertThrows(IllegalArgumentException::class.java) { codec.decode(raw.copyOf(size)) }
        for (offset in 3..15) {
            assertThrows(IllegalArgumentException::class.java) { codec.decode(raw.copyOf().also { it[offset] = 1 }) }
        }
        assertThrows(IllegalArgumentException::class.java) { codec.decode(ByteArray(16)) }
        assertThrows(IllegalArgumentException::class.java) { catalog.closestColor("00123Z") }
    }

    @Test fun materialAndReverseVariantMatching() {
        for ((v, code) in listOf(
            variant("PLA", "PLA") to 1, variant("PLA", "PLA Basic") to 7,
            variant("PLA", "PLA", FinishType.MATTE) to 2,
            variant("PLA", "PLA", FinishType.SILK) to 4,
            variant("PLA", "PLA", FinishType.CF) to 5,
            variant("PETG", "PETG Basic") to 39, variant("PETG", "PETG HF") to 41,
            variant("PETG", "PETG CF") to 42, variant("PETG", "PETG Translucent") to 45,
            variant("ABS", "ABS") to 11, variant("ABS", "ABS-GF") to 12,
            variant("ASA", "ASA") to 18, variant("TPU", "TPU 95A") to 50,
            variant("PA", "PA") to 24, variant("PA", "PA6-CF") to 25,
            variant("PA", "PAHT-CF") to 30, variant("Support Material", "PVA") to 47,
        )) {
            val tag = catalog.fromVariant(v)
            assertEquals(QidiTagData(code, 18), tag)
            assertEquals(v, catalog.closestVariant(tag, listOf(v.copy(colorsRgba = listOf("000000FF")), v)))
        }
        assertNull(catalog.closestMaterial(variant("PC", "PC")))
        assertEquals(1, catalog.closestColor("FFFFFF").code)
        assertEquals(2, catalog.closestColor("000000").code)
    }

    @Test fun writeReadAndReusePreserveAllOtherBlocks() {
        val io = blank()
        val expected = io.snapshotAllBytes()
        assertEquals(QidiReadResult.Blank, engine.probeAndRead(io))
        assertTrue(engine.writeTag(io, data) is QidiWriteResult.Success)
        raw.copyInto(expected, 64)
        assertArrayEquals(expected, io.snapshotAllBytes())
        assertEquals(data, (engine.probeAndRead(io) as QidiReadResult.Success).data)
        val next = QidiTagData(50, 24, 222)
        assertTrue(engine.writeTag(io, next, allowOverwriteNonBlank = true) is QidiWriteResult.Success)
        assertEquals(next, (engine.probeAndRead(io) as QidiReadResult.Success).data)
        assertEquals(listOf(4, 4), io.writeHistory)
    }

    @Test fun authFallbackReconnectAndUnsupportedCard() {
        val io = blank()
        io.preloadForeignKeys("D3F7D3F7D3F7".hexToBytes())
        assertTrue(engine.writeTag(io, data) is QidiWriteResult.Success)
        assertEquals(1, io.reconnectCallCount)
        assertEquals(data, (engine.probeAndRead(io) as QidiReadResult.Success).data)
        io.preloadForeignKeys()
        assertEquals(QidiFailure.AUTH_FAILED, (engine.writeTag(io, data) as QidiError).reason)
        val unsupported = object : MifareTagIo by io { override val isClassic1K = false }
        assertEquals(QidiFailure.UNSUPPORTED, (engine.probeAndRead(unsupported) as QidiError).reason)
        assertEquals(listOf(4), io.writeHistory)
    }

    @Test fun errorsDoNotReportSuccessOrOverwriteForeignData() {
        val io = blank()
        io.failWriteOnAttemptNumber = 1
        assertEquals(QidiFailure.IO, (engine.writeTag(io, data) as QidiError).reason)
        io.clearHistoryAndFaults()
        val corrupt = object : MifareTagIo by io {
            override fun readBlock(blockIndex: Int) = io.readBlock(blockIndex).also {
                if (io.writeAttemptCount > 0) it[15] = 1
            }
        }
        assertEquals(QidiFailure.VERIFY_FAILED, (engine.writeTag(corrupt, data) as QidiError).reason)
        assertTrue(engine.writeTag(corrupt, data) is QidiWriteResult.RequiresOverwriteConfirmation)
        assertEquals(listOf(4), io.writeHistory)
    }
}
