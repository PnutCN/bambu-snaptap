// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.nfcv

import com.bambusnaptap.nfc.toHexUpper
import java.io.Closeable
import java.io.IOException

data class NfcVSystemInfo(val blockCount: Int, val blockSize: Int = 4) {
    init {
        require(blockCount in 1..256 && blockSize in 1..32)
    }
    val capacity get() = blockCount * blockSize
}

/** Caller owns the connection. UID is in ISO 15693 transmission order. */
interface NfcVTagIo : Closeable {
    val uidBytes: ByteArray
    val uidHex get() = uidBytes.toHexUpper()
    fun connect()
    fun getSystemInfo(): NfcVSystemInfo
    fun readSingleBlock(blockIndex: Int): ByteArray
    fun writeSingleBlock(blockIndex: Int, data: ByteArray)

    fun readAllMemory(): ByteArray {
        val info = getSystemInfo()
        val bytes = ByteArray(info.capacity)
        repeat(info.blockCount) {
            val block = readSingleBlock(it)
            if (block.size != info.blockSize) throw IOException("Short block $it")
            block.copyInto(bytes, it * info.blockSize)
        }
        return bytes
    }

    fun readNdef(): ByteArray = readAllMemory().let { it.sliceArray(Type5.messageRange(it)) }

    fun writeNdef(message: ByteArray) = Type5.writeNdef(this, message, readAllMemory()) {}
}

internal object Type5 {
    fun writeNdef(io: NfcVTagIo, message: ByteArray, before: ByteArray, beforeFirstWrite: () -> Unit) {
        checkWritable(before)
        // MLEN counts complete eight-byte units *after* the CC (ST AN5091 §4).
        val shortSize = (before.size - 4) / 8
        val size = if (shortSize <= 255) shortSize else (before.size - 8) / 8
        val cc = if (shortSize <= 255) {
            byteArrayOf(0xe1.toByte(), 0x40, size.toByte(), 0)
        } else {
            byteArrayOf(0xe1.toByte(), 0x40, 0, 0, 0, 0, (size shr 8).toByte(), size.toByte())
        }
        val tlv = Ndef.tlv(message)
        require(tlv.size <= size * 8) { "NDEF too large" }
        val after = before.copyOf()
        (cc + tlv).copyInto(after)
        writeChanges(io, before, after, beforeFirstWrite)
    }

    private fun formatted(memory: ByteArray) =
        memory.isNotEmpty() && (memory[0].toInt() and 255) in setOf(0xe1, 0xe2)

    fun checkWritable(memory: ByteArray) {
        require(memory.size >= 4 && (!formatted(memory) || memory[1].toInt() and 3 == 0)) {
            "Read-only Type 5 tag"
        }
    }

    fun messageRange(memory: ByteArray): IntRange {
        require(memory.size >= 4 && formatted(memory))
        require(memory[1].toInt() and 0xcc == 0x40) { "Unsupported CC version or access" }
        val short = memory[2].toInt() and 255
        // Some OpenPrintTag writers count the CC in MLEN. Never read past physical memory.
        if (short != 0) return Ndef.messageRange(memory, 4, minOf(4 + short * 8, memory.size))
        require(memory.size >= 8)
        val size = ((memory[6].toInt() and 255) shl 8) or (memory[7].toInt() and 255)
        return Ndef.messageRange(memory, 8, minOf(8 + size * 8, memory.size))
    }

    // Leave unchanged (possibly locked) blocks alone. Publish the header last.
    fun writeChanges(io: NfcVTagIo, before: ByteArray, after: ByteArray, beforeFirstWrite: () -> Unit = {}) {
        checkWritable(before)
        val info = io.getSystemInfo()
        require(before.size == info.capacity && after.size == before.size)
        beforeFirstWrite()
        for (block in info.blockCount - 1 downTo 0) {
            val start = block * info.blockSize
            val end = start + info.blockSize
            if ((start until end).any { before[it] != after[it] }) {
                io.writeSingleBlock(block, after.copyOfRange(start, end))
            }
        }
        if (!after.contentEquals(io.readAllMemory())) throw IOException("Type 5 verification failed")
    }
}
