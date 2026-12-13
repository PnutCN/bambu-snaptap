// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.creality

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.nfc.FakeMifareTagIo
import com.bambusnaptap.nfc.MifareTagIo
import com.bambusnaptap.nfc.hexToBytes
import com.bambusnaptap.nfc.toHexUpper
import org.junit.Assert.*
import org.junit.Test

class CrealityProtocolTest {
    private val codec = CrealityCfsCodec
    private val engine = CrealityCfsTagEngine
    private val catalog = CrealityMaterialCatalog
    private val data = CrealityTagData("101001", "0FFFFFF", 165)
    private val plain = "AB1240276A21010010FFFFFF016500000100000000000000".toByteArray()
    private val cipher = ("57F25B78076D4C1797B1BE35CA269540D80EE25C0E3EDD25A3C1079BC52DD3AC" +
        "FAC8F07509292DF943D4CDF64CBA06A1").hexToBytes()

    private fun blank() = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.STANDARD_BLANK_READONLY_BLOCK0)

    private fun variant(category: String, material: String, finish: FinishType = FinishType.BASIC) =
        FilamentVariant("id", category, material, nameEn = material, nameZh = material,
            colorsRgba = listOf("AB12ef80"), colorsLab = emptyList(), finish = finish)

    @Test fun publishedLayoutAndOpenSslVectors() {
        assertArrayEquals(plain, codec.encode(data))
        assertEquals(data, codec.decode(plain))
        assertEquals(listOf(16, 16, 16), codec.encodeBlocks(data).map { it.size })
        assertEquals(data, codec.decodeBlocks(codec.encodeBlocks(data)))
        assertEquals(data, codec.decode(plain.copyOf().also { it.fill(0, 40) }))
        assertEquals("65945677A7A4", codec.deriveSectorKey("AABBCCDD".hexToBytes()).toHexUpper())
        assertArrayEquals(cipher, codec.encrypt(plain))
        assertArrayEquals(plain, codec.decrypt(cipher))
        val alternate = data.copy(dateCode = "25C31", batch = "01", materialId = "1P0031", lengthMeters = 9999)
        assertEquals(alternate, codec.decode(codec.encode(alternate)))
    }

    @Test fun cfTagPrinterHintFitsInLastEightBytesOnly() {
        val cfTag = plain.copyOf(40) + "k2 plus ".toByteArray()
        val withPrinter = data.copy(printerHint = "k2 plus")
        assertEquals(withPrinter, codec.decode(cfTag))
        assertArrayEquals(cfTag, codec.encode(withPrinter))
        assertThrows(IllegalArgumentException::class.java) { codec.encode(data.copy(printerHint = "k2 plus XL")) }
        assertThrows(IllegalArgumentException::class.java) { codec.decode(cfTag.copyOf().also { it[39] = 1 }) }
    }

    @Test fun malformedFieldsNeverGetTruncatedOrPadded() {
        for (bad in listOf(
            data.copy(dateCode = "A?124"), data.copy(vendorId = "123"), data.copy(batch = "中2"),
            data.copy(materialId = "0000"), data.copy(colorCode = "1FFFFFF"),
            data.copy(colorCode = "0GFFFFF"), data.copy(lengthMeters = 0), data.copy(lengthMeters = 10000),
            data.copy(serial = "99"), data.copy(serial = "12345A"),
        )) assertThrows(IllegalArgumentException::class.java) { codec.encode(bad) }
        for (offset in listOf(0, 5, 9, 11, 17, 24, 28, 47)) {
            assertThrows(IllegalArgumentException::class.java) { codec.decode(plain.copyOf().also { it[offset] = 43 }) }
        }
        assertThrows(IllegalArgumentException::class.java) { codec.decode(plain.copyOf(47)) }
        assertThrows(IllegalArgumentException::class.java) { codec.decodeBlocks(listOf(plain)) }
        assertThrows(IllegalArgumentException::class.java) { codec.encrypt(ByteArray(16)) }
        assertThrows(IllegalArgumentException::class.java) { codec.deriveSectorKey(ByteArray(7)) }
    }

    @Test fun catalogProfilesAndSizes() {
        assertEquals(66, catalog.materials.map { it.id }.distinct().size)
        for (profile in catalog.materials) {
            assertEquals(profile, codec.decode(codec.encode(data.copy(materialId = profile.id))).material)
            assertTrue(profile.nameZh.isNotBlank() && profile.nameEn.isNotBlank())
            assertTrue(profile.minHotendC < profile.maxHotendC)
        }
        assertEquals("Hyper PLA", data.material?.nameEn)
        assertEquals(240, data.material?.maxHotendC)
        val basic = variant("PLA", "PLA Basic")
        for ((v, id) in listOf(
            basic to "101001", variant("PLA", "PLA+") to "109001",
            variant("PLA", "PLA", FinishType.MATTE) to "114001",
            variant("PLA", "PLA", FinishType.SILK) to "105001",
            variant("PLA", "PLA", FinishType.CF) to "102001",
            variant("PETG", "PETG Basic") to "106001", variant("PETG", "PETG HF") to "106002",
            variant("ABS", "ABS") to "107001", variant("ASA", "ASA") to "119001",
            variant("TPU", "TPU 95A") to "116001", variant("PA", "PA") to "111001",
            variant("PA", "PA-CF") to "100009", variant("PA", "PAHT-CF") to "112003",
            variant("Support Material", "Support for PLA", FinishType.SUPPORT) to "100024",
            variant("Support Material", "Support for PA-PET", FinishType.SUPPORT) to "100023",
        )) assertEquals(v.material, id, catalog.fromVariant(v).materialId)
        for ((weight, meters) in listOf(250 to 82, 500 to 165, 600 to 198, 750 to 247, 1000 to 330, 2000 to 660)) {
            val tag = catalog.fromVariant(basic, weightG = weight, spoolmanId = 42)
            assertEquals(meters, tag.lengthMeters)
            assertEquals("000042", tag.serial)
            assertEquals("0AB12EF", tag.colorCode)
        }
        assertThrows(IllegalArgumentException::class.java) { catalog.fromVariant(basic, weightG = Int.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { catalog.fromVariant(basic, spoolmanId = 1000000) }
        assertThrows(IllegalArgumentException::class.java) { catalog.fromVariant(basic, rgbaHex = "123456ZZ") }
    }

    @Test fun blankAndReusableWriteOnlyTouchesData() {
        val io = blank()
        val before = io.snapshotAllBytes()
        assertTrue(engine.probeAndRead(io) is CrealityReadResult.Blank)
        assertTrue(engine.writeTag(io, data) is CrealityWriteResult.Success)
        assertEquals(listOf(4, 5, 6), io.writeHistory)
        plain.copyInto(before, 64)
        assertArrayEquals(before, io.snapshotAllBytes())
        val read = engine.probeAndRead(io) as CrealityReadResult.Success
        assertFalse(read.encrypted)
        assertEquals(data, read.data)
        val updated = data.copy(serial = "000042")
        assertTrue(engine.writeTag(io, updated, allowOverwriteNonBlank = true) is CrealityWriteResult.Success)
        assertEquals(updated, (engine.probeAndRead(io) as CrealityReadResult.Success).data)
    }

    @Test fun explicitMigrationIsVerifiedAndRemainsReusable() {
        val io = blank()
        val before = io.snapshotAllBytes()
        val result = engine.writeEncryptedTag(io, data) as CrealityWriteResult.Success
        assertEquals(CrealityKey.UID_DERIVED, result.key)
        assertTrue(result.encrypted)
        assertEquals(listOf(4, 5, 6, 7), io.writeHistory)
        cipher.copyInto(before, 64)
        "65945677A7A4".hexToBytes().copyInto(before, 112)
        "65945677A7A4".hexToBytes().copyInto(before, 122)
        assertArrayEquals(before, io.snapshotAllBytes())
        io.clearHistoryAndFaults()
        val read = engine.probeAndRead(io) as CrealityReadResult.Success
        assertTrue(read.encrypted)
        assertEquals(data, read.data)
        assertEquals(1, io.reconnectCallCount)
        val updated = data.copy(colorCode = "0DEADBE")
        assertTrue(engine.writeTag(io, updated, allowOverwriteNonBlank = true) is CrealityWriteResult.Success)
        assertEquals(listOf(4, 5, 6), io.writeHistory)
        assertEquals(updated, (engine.probeAndRead(io) as CrealityReadResult.Success).data)
    }

    @Test fun migrationCanResumeAfterTearBeforeAnyOfTheLastThreeBlocks() {
        for (attempt in 2..4) {
            val io = blank()
            val trailer = io.rawBlock(7)
            assertTrue(engine.writeTag(io, data) is CrealityWriteResult.Success)
            io.clearHistoryAndFaults()
            io.failWriteOnAttemptNumber = attempt
            assertEquals(CrealityFailure.IO, (engine.writeEncryptedTag(io, data, allowOverwriteNonBlank = true) as CrealityError).reason)
            assertArrayEquals(trailer, io.rawBlock(7))
            assertTrue(engine.writeEncryptedTag(io, data, allowOverwriteNonBlank = true) is CrealityWriteResult.Success)
            val read = engine.probeAndRead(io) as CrealityReadResult.Success
            assertEquals(CrealityKey.UID_DERIVED, read.key)
            assertEquals(data, read.data)
        }
    }

    @Test fun detectsEncryptedDataEvenOnTransportKey() {
        val io = blank()
        io.connect()
        assertTrue(io.authenticateSectorWithKeyA(1, ByteArray(6) { -1 }))
        for (i in 0..2) io.writeBlock(4 + i, cipher.copyOfRange(16 * i, 16 * i + 16))
        val read = engine.probeAndRead(io) as CrealityReadResult.Success
        assertEquals(CrealityKey.DEFAULT, read.key)
        assertTrue(read.encrypted)
        assertEquals(data, read.data)
    }

    @Test fun guardAgainstForeignProtectedAndCorruptTags() {
        val io = blank()
        io.preloadForeignKeys()
        assertEquals(CrealityFailure.AUTH_FAILED, (engine.writeTag(io, data) as CrealityError).reason)
        io.failReconnectOnCallNumber = 2
        assertEquals(CrealityFailure.IO, (engine.probeAndRead(io) as CrealityError).reason)
        io.preloadSectorFactoryBlank(1)
        val unsafe = object : MifareTagIo by io {
            override fun readBlock(blockIndex: Int) = io.readBlock(blockIndex).also { if (blockIndex == 7) it[6] = 0 }
        }
        assertEquals(CrealityFailure.UNSAFE_TRAILER, (engine.writeEncryptedTag(unsafe, data) as CrealityError).reason)
        assertTrue(io.writeHistory.isEmpty())
        io.connect()
        io.authenticateSectorWithKeyA(1, ByteArray(6) { -1 })
        io.writeBlock(4, ByteArray(16) { 5 })
        io.clearHistoryAndFaults()
        assertTrue(engine.writeTag(io, data) is CrealityWriteResult.RequiresOverwriteConfirmation)
        assertTrue(io.writeHistory.isEmpty())
    }

    @Test fun tornFirstWriteIsRetryableAndVerificationPrecedesMigration() {
        val io = blank()
        io.failWriteOnAttemptNumber = 2
        assertEquals(CrealityFailure.IO, (engine.writeTag(io, data) as CrealityError).reason)
        assertTrue(engine.writeTag(io, data, allowOverwriteNonBlank = true) is CrealityWriteResult.Success)
        io.clearHistoryAndFaults()
        val corrupt = object : MifareTagIo by io {
            override fun readBlock(blockIndex: Int) = io.readBlock(blockIndex).also {
                if (blockIndex == 6 && io.writeAttemptCount == 3) it[15] = 0
            }
        }
        assertEquals(CrealityFailure.VERIFY_FAILED, (engine.writeEncryptedTag(corrupt, data, allowOverwriteNonBlank = true) as CrealityError).reason)
        assertEquals(listOf(4, 5, 6), io.writeHistory)
    }
}
