/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(catalog.variants.size >= 270)

        // Spot-check first and last dumps against catalog UID index
        val firstDump = store.readDump(0)
        val lastDump = store.readDump(header.recordCount - 1)
        assertTrue(repo.findByUid(firstDump.uidHex) != null)
        assertTrue(repo.findByUid(lastDump.uidHex) != null)
    }
}
