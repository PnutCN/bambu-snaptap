/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.data

import android.content.Context
import com.bambusnaptap.data.db.UserImportedDumpDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

data class DumpHeader(
    val schemaVersion: Int,
    val recordStride: Int,
    val recordCount: Int,
    val flags: Int,
    val upstreamCommitPrefix: String,
    val payloadCrc32: Long,
)

/**
 * Lossless 48-data-block (768-byte) MIFARE Classic 1K payload from Data48 dumps.bin
 * or local user_imported_dumps table.
 * Contains all data blocks (sectors 0..15, blocks 0..2) in exact sector order; the 16
 * sector trailers are omitted from storage and synthesized via HKDF-SHA256 at write time.
 */
data class Data48Dump(
    val dumpIndex: Int,
    val rawBytes768: ByteArray,
) {
    init {
        require(rawBytes768.size == DumpStore.RECORD_STRIDE) {
            "Expected ${DumpStore.RECORD_STRIDE} bytes, got ${rawBytes768.size}"
        }
    }

    val uidBytes: ByteArray
        get() = rawBytes768.copyOfRange(0, 4)

    val uidHex: String
        get() = uidBytes.toUpperHex()

    val bccByte: Byte
        get() = rawBytes768[4]

    val isBccValid: Boolean
        get() {
            val expected = (rawBytes768[0].toInt() xor
                rawBytes768[1].toInt() xor
                rawBytes768[2].toInt() xor
                rawBytes768[3].toInt()).toByte()
            return expected == bccByte
        }

    val block0: ByteArray
        get() = rawBytes768.copyOfRange(0, DumpStore.BLOCK_SIZE)

    /** 16-byte Block 9 tray_uid (Sector 2, Block 1 -> Data48 slot 7). */
    val trayUidBytes: ByteArray
        get() = blockAt(sector = 2, blockInSector = 1)

    val trayUidHex: String
        get() = trayUidBytes.toUpperHex()

    fun blockAt(sector: Int, blockInSector: Int): ByteArray {
        require(sector in 0 until DumpStore.SECTOR_COUNT) { "Invalid sector=$sector" }
        require(blockInSector in 0..2) { "Invalid data blockInSector=$blockInSector (must be 0..2)" }
        val offset = (sector * 3 + blockInSector) * DumpStore.BLOCK_SIZE
        return rawBytes768.copyOfRange(offset, offset + DumpStore.BLOCK_SIZE)
    }

    fun blockByAbsoluteIndex(mifareBlock: Int): ByteArray {
        require(mifareBlock in 0 until 64) { "Invalid mifareBlock=$mifareBlock" }
        require(mifareBlock % 4 != 3) { "Block $mifareBlock is a sector trailer, not a data block" }
        return blockAt(sector = mifareBlock / 4, blockInSector = mifareBlock % 4)
    }

    /** Returns all 48 data blocks (16 bytes each) ordered by (sector 0..15, blockInSector 0..2). */
    fun toDataBlocks48(): List<ByteArray> =
        List(DumpStore.DATA_BLOCK_COUNT) { slot ->
            val offset = slot * DumpStore.BLOCK_SIZE
            rawBytes768.copyOfRange(offset, offset + DumpStore.BLOCK_SIZE)
        }

    /**
     * Reconstructs a full 1,024-byte MIFARE Classic 1K image (64 blocks) using [trailerProvider]
     * to supply each 16-byte sector trailer (Key A || Access Bits + GPB || Key B).
     */
    fun toMifare1KImage(trailerProvider: (sector: Int, uid: ByteArray) -> ByteArray): ByteArray {
        val uid = uidBytes
        val out = ByteArray(1024)
        for (sector in 0 until DumpStore.SECTOR_COUNT) {
            val srcOffset = sector * 3 * DumpStore.BLOCK_SIZE
            val dstOffset = sector * 4 * DumpStore.BLOCK_SIZE
            System.arraycopy(rawBytes768, srcOffset, out, dstOffset, 3 * DumpStore.BLOCK_SIZE)
            val trailer = trailerProvider(sector, uid)
            require(trailer.size == DumpStore.BLOCK_SIZE) {
                "Trailer for sector $sector must be 16 bytes, got ${trailer.size}"
            }
            System.arraycopy(trailer, 0, out, dstOffset + 3 * DumpStore.BLOCK_SIZE, DumpStore.BLOCK_SIZE)
        }
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Data48Dump) return false
        return dumpIndex == other.dumpIndex && rawBytes768.contentEquals(other.rawBytes768)
    }

    override fun hashCode(): Int = 31 * dumpIndex + rawBytes768.contentHashCode()
}

class DumpStore(
    private val streamOpener: () -> InputStream,
    private val importedDumpDao: UserImportedDumpDao?,
) {
    constructor(streamOpener: () -> InputStream) : this(
        streamOpener = streamOpener,
        importedDumpDao = null,
    )

    constructor(context: Context, importedDumpDao: UserImportedDumpDao? = null) : this(
        streamOpener = { context.assets.open(CatalogRepository.DUMPS_ASSET_PATH) },
        importedDumpDao = importedDumpDao,
    )

    private val headerMutex = Mutex()

    @Volatile
    private var cachedHeader: DumpHeader? = null

    suspend fun readHeader(): DumpHeader {
        cachedHeader?.let { return it }
        return headerMutex.withLock {
            cachedHeader?.let { return it }
            val header = withContext(Dispatchers.IO) {
                streamOpener().use { input ->
                    parseHeader(readFully(input, HEADER_SIZE))
                }
            }
            cachedHeader = header
            header
        }
    }

    suspend fun readDump(dumpIndex: Int): Data48Dump = withContext(Dispatchers.IO) {
        require(dumpIndex >= 0) { "dumpIndex must be >= 0, got $dumpIndex" }
        streamOpener().use { input ->
            val header = parseHeader(readFully(input, HEADER_SIZE))
            require(dumpIndex < header.recordCount) {
                "dumpIndex=$dumpIndex out of bounds (recordCount=${header.recordCount})"
            }
            val bytesToSkip = dumpIndex.toLong() * header.recordStride.toLong()
            skipFully(input, bytesToSkip)
            val payload = readFully(input, header.recordStride)
            val dump = Data48Dump(dumpIndex = dumpIndex, rawBytes768 = payload)
            check(dump.isBccValid) {
                "Corrupt dump record #$dumpIndex (UID=${dump.uidHex}): BCC mismatch"
            }
            dump
        }
    }

    /**
     * Unified dump loader supporting both bundled asset records ([dumpIndex] >= 0)
     * and locally imported genuine spool dumps ([dumpIndex] == [IMPORTED_DUMP_INDEX]).
     */
    suspend fun readDumpByAllocation(dumpIndex: Int, uidHex: String): Data48Dump {
        if (dumpIndex >= 0) {
            return readDump(dumpIndex)
        }
        val dao = requireNotNull(importedDumpDao) {
            "UserImportedDumpDao is required to load user-imported dump UID=$uidHex"
        }
        val normUid = uidHex.trim().uppercase()
        val entity = withContext(Dispatchers.IO) { dao.getByUid(normUid) }
            ?: error("User-imported dump not found for UID=$normUid")
        val dump = Data48Dump(dumpIndex = IMPORTED_DUMP_INDEX, rawBytes768 = entity.rawData48)
        check(dump.isBccValid) {
            "Corrupt user-imported dump (UID=${dump.uidHex}): BCC mismatch"
        }
        return dump
    }

    /** Verifies header fields and full payload CRC32 across all records. */
    suspend fun verifyIntegrity(): Boolean = withContext(Dispatchers.IO) {
        streamOpener().use { input ->
            val header = parseHeader(readFully(input, HEADER_SIZE))
            val crc = CRC32()
            val buf = ByteArray(16 * 1024)
            var remaining = header.recordCount.toLong() * header.recordStride.toLong()
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, toRead)
                if (n <= 0) return@use false
                crc.update(buf, 0, n)
                remaining -= n
            }
            crc.value == header.payloadCrc32
        }
    }

    companion object {
        const val MAGIC = "BSRF"
        const val SCHEMA_VERSION = 1
        const val HEADER_SIZE = 32
        const val SECTOR_COUNT = 16
        const val DATA_BLOCK_COUNT = 48
        const val BLOCK_SIZE = 16
        const val RECORD_STRIDE = DATA_BLOCK_COUNT * BLOCK_SIZE // 768 bytes
        const val IMPORTED_DUMP_INDEX = -1

        internal fun parseHeader(headerBytes: ByteArray): DumpHeader {
            require(headerBytes.size == HEADER_SIZE) { "Header must be $HEADER_SIZE bytes" }
            val magic = String(headerBytes, 0, 4, Charsets.US_ASCII)
            require(magic == MAGIC) { "Invalid dumps.bin magic='$magic', expected '$MAGIC'" }
            val bb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
            val version = bb.getShort(4).toInt() and 0xFFFF
            val stride = bb.getShort(6).toInt() and 0xFFFF
            val count = bb.getInt(8)
            val flags = bb.getInt(12)
            val commitPrefix = String(headerBytes, 16, 8, Charsets.US_ASCII).trim('\u0000', ' ')
            val crc32 = bb.getInt(24).toLong() and 0xFFFF_FFFFL
            require(version == SCHEMA_VERSION) { "Unsupported dumps.bin version=$version" }
            require(stride == RECORD_STRIDE) { "Unsupported dumps.bin stride=$stride" }
            require(count >= 0) { "Negative recordCount=$count" }
            return DumpHeader(
                schemaVersion = version,
                recordStride = stride,
                recordCount = count,
                flags = flags,
                upstreamCommitPrefix = commitPrefix,
                payloadCrc32 = crc32,
            )
        }

        private fun readFully(input: InputStream, size: Int): ByteArray {
            val out = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val n = input.read(out, offset, size - offset)
                if (n < 0) throw EOFException("Unexpected EOF after $offset / $size bytes")
                offset += n
            }
            return out
        }

        private fun skipFully(input: InputStream, bytesToSkip: Long) {
            var remaining = bytesToSkip
            val scratch = ByteArray(8192)
            while (remaining > 0L) {
                val skipped = input.skip(remaining)
                if (skipped > 0L) {
                    remaining -= skipped
                } else {
                    val toRead = minOf(scratch.size.toLong(), remaining).toInt()
                    val n = input.read(scratch, 0, toRead)
                    if (n < 0) throw EOFException("Unexpected EOF while skipping $bytesToSkip bytes")
                    remaining -= n
                }
            }
        }
    }
}

internal fun ByteArray.toUpperHex(): String {
    val hexChars = "0123456789ABCDEF"
    val sb = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        sb.append(hexChars[v ushr 4])
        sb.append(hexChars[v and 0x0F])
    }
    return sb.toString()
}
