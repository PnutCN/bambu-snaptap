/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.data

import com.bambusnaptap.data.db.UserImportedDumpDao
import com.bambusnaptap.data.db.UserImportedDumpEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

class DumpStoreTest {

    private fun buildRecord768(uidBytes: ByteArray, fillSeed: Byte, corruptBcc: Boolean = false): ByteArray {
        val rec = ByteArray(DumpStore.RECORD_STRIDE)
        uidBytes.copyInto(rec, 0)
        val bcc = (uidBytes[0].toInt() xor uidBytes[1].toInt() xor uidBytes[2].toInt() xor uidBytes[3].toInt()).toByte()
        rec[4] = if (corruptBcc) (bcc.toInt() xor 0xFF).toByte() else bcc
        rec[5] = 0x08
        rec[6] = 0x04
        rec[7] = 0x00
        for (i in 16 until rec.size) {
            rec[i] = ((i + fillSeed.toInt()) and 0xFF).toByte()
        }
        return rec
    }

    private fun buildDumpsBin(records: List<ByteArray>, commitPrefix: String = "d2778110"): ByteArray {
        val payload = ByteArray(records.size * DumpStore.RECORD_STRIDE)
        records.forEachIndexed { idx, r -> r.copyInto(payload, idx * DumpStore.RECORD_STRIDE) }
        val crc = CRC32().apply { update(payload) }.value

        val header = ByteBuffer.allocate(DumpStore.HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("BSRF".toByteArray(Charsets.US_ASCII))
            putShort(DumpStore.SCHEMA_VERSION.toShort())
            putShort(DumpStore.RECORD_STRIDE.toShort())
            putInt(records.size)
            putInt(0)
            put(commitPrefix.toByteArray(Charsets.US_ASCII).copyOf(8))
            putInt(crc.toInt())
            putInt(0)
        }.array()
        return header + payload
    }

    /** Simulates Android compressed AssetInputStream where skip() and read() return small partial chunks. */
    private class TinyChunkInputStream(data: ByteArray, private val maxChunk: Int = 7) : InputStream() {
        private val inner = ByteArrayInputStream(data)
        override fun read(): Int = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            inner.read(b, off, minOf(len, maxChunk))
        override fun skip(n: Long): Long =
            inner.skip(minOf(n, maxChunk.toLong()))
    }

    @Test
    fun readHeaderAndDump_handlesPartialSkipsAndReconstructs1KImage() = runTest {
        val r0 = buildRecord768(byteArrayOf(0x0A, 0x8B.toByte(), 0xD1.toByte(), 0xF2.toByte()), 1)
        val r1 = buildRecord768(byteArrayOf(0x09, 0x38, 0x55, 0xFB.toByte()), 2)
        val r2 = buildRecord768(byteArrayOf(0x29, 0x22, 0xAA.toByte(), 0xFB.toByte()), 3)
        val bin = buildDumpsBin(listOf(r0, r1, r2))

        val store = DumpStore { TinyChunkInputStream(bin, maxChunk = 7) }
        val header = store.readHeader()
        assertEquals(1, header.schemaVersion)
        assertEquals(768, header.recordStride)
        assertEquals(3, header.recordCount)
        assertEquals("d2778110", header.upstreamCommitPrefix)
        assertTrue(store.verifyIntegrity())

        val d2 = store.readDump(2)
        assertEquals("2922AAFB", d2.uidHex)
        assertTrue(d2.isBccValid)
        assertArrayEquals(r2.copyOfRange(0, 16), d2.block0)
        assertArrayEquals(r2.copyOfRange(7 * 16, 8 * 16), d2.trayUidBytes)
        assertArrayEquals(d2.blockAt(2, 1), d2.blockByAbsoluteIndex(9))
        assertEquals(48, d2.toDataBlocks48().size)

        // Verify 1,024-byte MIFARE 1K reconstruction places trailers at blocks 3,7,...,63
        val full1k = d2.toMifare1KImage { sector, _ ->
            ByteArray(16) { (0xA0 + sector).toByte() }
        }
        assertEquals(1024, full1k.size)
        assertArrayEquals(d2.block0, full1k.copyOfRange(0, 16))
        assertArrayEquals(ByteArray(16) { 0xA0.toByte() }, full1k.copyOfRange(3 * 16, 4 * 16))
        assertArrayEquals(ByteArray(16) { 0xAF.toByte() }, full1k.copyOfRange(63 * 16, 64 * 16))
    }

    @Test
    fun verifyIntegrity_detectsCorruptedPayloadAndBadBcc() = runTest {
        val badRec = buildRecord768(byteArrayOf(0x01, 0x02, 0x03, 0x04), 5, corruptBcc = true)
        val bin = buildDumpsBin(listOf(badRec))
        val store = DumpStore { ByteArrayInputStream(bin) }

        var threw = false
        try {
            store.readDump(0)
        } catch (e: IllegalStateException) {
            threw = true
        }
        assertTrue("Corrupt BCC must fail readDump", threw)

        // Flip a payload byte -> CRC32 fails
        val tampered = bin.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        assertFalse(DumpStore { ByteArrayInputStream(tampered) }.verifyIntegrity())
    }

    @Test
    fun readDumpByAllocation_loadsBundledAndUserImportedDumps() = runTest {
        val bundledBytes = buildRecord768(byteArrayOf(0x0A, 0x8B.toByte(), 0xD1.toByte(), 0xF2.toByte()), 1)
        val importedBytes = buildRecord768(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()), 9)
        val bin = buildDumpsBin(listOf(bundledBytes))

        val importedEntity = UserImportedDumpEntity(
            uidHex = "DEADBEEF",
            variantId = "PETG/PETG Matte/Yellow",
            trayUidHex = "11223344556677889900AABBCCDDEEFF",
            trayGroupId = -1,
            weightG = 1000,
            rawData48 = importedBytes,
            importedAt = 1234L,
        )
        val fakeImportDao = object : UserImportedDumpDao {
            override fun observeAll(): Flow<List<UserImportedDumpEntity>> = flowOf(listOf(importedEntity))
            override fun observeCount(): Flow<Int> = flowOf(1)
            override suspend fun getAll(): List<UserImportedDumpEntity> = listOf(importedEntity)
            override suspend fun getByVariant(variantId: String): List<UserImportedDumpEntity> =
                listOf(importedEntity).filter { it.variantId == variantId }
            override suspend fun getByUid(uidHex: String): UserImportedDumpEntity? =
                if (uidHex.equals(importedEntity.uidHex, ignoreCase = true)) importedEntity else null
            override suspend fun findTrayGroupIdByTrayUid(trayUidHex: String): Int? = null
            override suspend fun getMinTrayGroupId(): Int? = -1
            override suspend fun insert(entity: UserImportedDumpEntity) = Unit
            override suspend fun deleteByUid(uidHex: String): Int = 0
        }

        val store = DumpStore(
            streamOpener = { ByteArrayInputStream(bin) },
            importedDumpDao = fakeImportDao,
        )

        val dBundled = store.readDumpByAllocation(0, "0A8BD1F2")
        assertEquals("0A8BD1F2", dBundled.uidHex)
        assertEquals(0, dBundled.dumpIndex)

        val dImported = store.readDumpByAllocation(DumpStore.IMPORTED_DUMP_INDEX, "deadbeef")
        assertEquals("DEADBEEF", dImported.uidHex)
        assertEquals(DumpStore.IMPORTED_DUMP_INDEX, dImported.dumpIndex)
        assertArrayEquals(importedBytes, dImported.rawBytes768)
    }

    @Test
    fun validateRawData48Integrity_enforcesBlock0CoreBlocksAndRsaSignature() {
        val valid = buildRecord768(byteArrayOf(0x0A, 0x8B.toByte(), 0xD1.toByte(), 0xF2.toByte()), 1)
        assertNull(DumpStore.validateRawData48Integrity(valid))

        // Optional blocks 8, 10, 13, 14 (slots 6, 8, 10, 11) MAY be all-zero on authentic older tags
        val withZeroOptionals = valid.copyOf()
        for (slot in intArrayOf(6, 8, 10, 11)) {
            withZeroOptionals.fill(0, slot * 16, (slot + 1) * 16)
        }
        assertNull(DumpStore.validateRawData48Integrity(withZeroOptionals))

        // Reject invalid SAK & ATQA
        val badSak = valid.copyOf().apply { this[5] = 0x20 }
        assertNotNull(DumpStore.validateRawData48Integrity(badSak))
        val badAtqa = valid.copyOf().apply { this[6] = 0x02 }
        assertNotNull(DumpStore.validateRawData48Integrity(badAtqa))

        // Reject blank required core blocks (e.g. Block 1 = slot 1, Block 9 = slot 7, Block 12 = slot 9)
        for (slot in intArrayOf(1, 7, 9)) {
            val blankCore = valid.copyOf().apply { fill(0, slot * 16, (slot + 1) * 16) }
            assertNotNull("Blank core slot $slot must be rejected", DumpStore.validateRawData48Integrity(blankCore))
        }

        // Reject blank RSA signature region (Sectors 10..15 -> bytes 480..767)
        val blankSig = valid.copyOf().apply { fill(0, 30 * 16, 768) }
        assertNotNull(DumpStore.validateRawData48Integrity(blankSig))
    }

    @Test
    fun realGeneratedAssets_passFullIntegrityAndCatalogConsistencyIfPresent() = runTest {
        // Locate assets/rfid from either module root (app/) or repo root
        val candidates = listOf(
            File("src/main/assets/rfid"),
            File("app/src/main/assets/rfid"),
        )
        val rfidDir = candidates.firstOrNull { File(it, "dumps.bin").exists() } ?: return@runTest

        val store = DumpStore { File(rfidDir, "dumps.bin").inputStream() }
        val header = store.readHeader()
        assertTrue("Expected > 9,000 real dumps, got ${header.recordCount}", header.recordCount > 9000)
        assertTrue("Real dumps.bin CRC32 integrity must pass", store.verifyIntegrity())

        val repo = CatalogRepository { path ->
            File(rfidDir, path.removePrefix("rfid/")).inputStream()
        }
        val catalog = repo.loadCatalog()
        assertEquals(header.recordCount, catalog.dumpCount)
        assertTrue("Expected >= 340 variants in official merged catalog, got ${catalog.variants.size}", catalog.variants.size >= 340)
        assertTrue("Expected non-blank officialCatalogCommit", catalog.officialCatalogCommit.isNotBlank())

        // Bug #18: Blue Gray / Blue Grey merged into one canonical variant with >= 80 dumps
        assertNull("Blue Grey duplicate must be merged into Blue Gray", repo.getVariantById("PLA/PLA Basic/Blue Grey"))
        val blueGray = repo.getVariantById("PLA/PLA Basic/Blue Gray")
        assertNotNull(blueGray)
        assertTrue("Merged Blue Gray must have >= 80 dumps, got ${blueGray!!.dumps.size}", blueGray.dumps.size >= 80)

        // Official-only 0-dump catalog lookup & closestWritableVariantId verification
        val petgMatteYellow = repo.findByTagMetadata("GFG03", "G03-Y00", "FFD100FF")
        assertNotNull("Tag Inspector metadata lookup must resolve 0-dump official PETG Matte/Yellow", petgMatteYellow)
        assertEquals("PETG/PETG Matte/Yellow", petgMatteYellow!!.id)
        assertFalse(petgMatteYellow.hasBundledDumps)
        assertFalse("0-dump official variant must NOT report isSingleDumpOnly", petgMatteYellow.isSingleDumpOnly)
        assertTrue(petgMatteYellow.isOfficial)
        assertNotNull("0-dump PETG variant must have same-polymer closestWritableVariantId", petgMatteYellow.closestWritableVariantId)
        val fallback = repo.getVariantById(petgMatteYellow.closestWritableVariantId!!)
        assertNotNull(fallback)
        assertTrue(fallback!!.hasBundledDumps)
        assertEquals("PETG", fallback.category)

        // Search writableOnly toggle + importedVariantIds unlock
        val writableOnly = repo.search("PETG Matte Yellow", writableOnly = true)
        assertFalse(writableOnly.any { it.id == petgMatteYellow.id })
        val unlocked = repo.search("PETG Matte Yellow", writableOnly = true, importedVariantIds = setOf(petgMatteYellow.id))
        assertTrue(unlocked.any { it.id == petgMatteYellow.id })

        val stats = repo.getStats()
        assertEquals(catalog.variants.size, stats.variantCount)
        assertTrue(stats.writableVariantCount >= 280)
        assertTrue(stats.officialOnlyVariantCount >= 60)

        // Spot-check first and last dumps against catalog UID index
        val firstDump = store.readDump(0)
        val lastDump = store.readDump(header.recordCount - 1)
        assertTrue(repo.findByUid(firstDump.uidHex) != null)
        assertTrue(repo.findByUid(lastDump.uidHex) != null)

        // Wave 4 C2/C3/C9/C12 catalog hygiene checks
        assertTrue("PETG-CF search must work after alias cleanup", repo.search("PETG-CF").any { it.material == "PETG CF" })
        assertTrue("Support for PLA/PETG search must work", repo.search("Support for PLA/PETG").any { it.material == "Support for PLA-PETG" })
        val clearBlack = repo.getVariantById("PC/PC/Clear Black")!!
        assertTrue("PC/Clear Black must have dark Lab L* < 50, got ${clearBlack.colorsLab[0][0]}", clearBlack.colorsLab[0][0] < 50.0)
        val supportBlack = repo.getVariantById("Support Material/Support for PLA-PETG/Black")!!
        assertEquals(0.0, supportBlack.colorsLab[0][0], 0.01)
        val petgMatteCyan = repo.getVariantById("PETG/PETG Matte/Cyan")!!
        assertEquals("青色", petgMatteCyan.nameZh)
        val legacyGreen = repo.getVariantById("PLA/PLA Basic/Green")!!
        assertFalse(legacyGreen.isOfficial)
        assertEquals(0.0, legacyGreen.prior, 1e-6)
    }
}
