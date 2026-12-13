// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.nfcv

import android.nfc.Tag
import android.nfc.tech.NfcV
import java.io.IOException

class AndroidNfcVTagIo(private val tech: NfcV) : NfcVTagIo {
    constructor(tag: Tag) : this(requireNotNull(NfcV.get(tag)))
    override val uidBytes = tech.tag.id.copyOf()
    private val commands = Iso15693(uidBytes, tech::transceive)
    override fun connect() {
        tech.connect()
        commands.reset()
    }
    override fun close() = tech.close()
    override fun getSystemInfo() = commands.info()
    override fun readSingleBlock(blockIndex: Int) = commands.read(blockIndex)
    override fun writeSingleBlock(blockIndex: Int, data: ByteArray) = commands.write(blockIndex, data)
}

internal class Iso15693(private val uid: ByteArray, private val exchange: (ByteArray) -> ByteArray) {
    private var readFlags = 0x22
    private var writeFlags: Int? = null
    private var geometry: NfcVSystemInfo? = null

    init { require(uid.size == 8) }

    fun reset() {
        readFlags = 0x22
        writeFlags = null
        geometry = null
    }

    private fun request(command: Int, args: ByteArray = byteArrayOf(), flags: Int = readFlags): ByteArray {
        val address = if (flags and 0x20 != 0) uid else byteArrayOf()
        val response = exchange(byteArrayOf(flags.toByte(), command.toByte()) + address + args)
        if (response.isEmpty() || response[0].toInt() and 1 != 0) {
            throw IOException("ISO 15693 command $command failed: ${response.getOrNull(1)?.toInt()?.and(255)}")
        }
        return response.copyOfRange(1, response.size)
    }

    // Only negotiate mode with non-mutating commands. Never replay a timed-out write.
    private fun <T> negotiate(operation: () -> T): T {
        var last: IOException? = null
        for (mode in listOf(readFlags, 0x22, 0x20, 0x02, 0).distinct()) {
            readFlags = mode
            try {
                val result = operation()
                // Only a successful command sent to this UID authorizes addressed writes.
                if (mode and 0x20 != 0) writeFlags = mode
                return result
            } catch (e: IOException) {
                last = e
            }
        }
        throw checkNotNull(last)
    }

    fun info(): NfcVSystemInfo = geometry ?: discover().also { geometry = it }

    private fun discover(): NfcVSystemInfo {
        try {
            return negotiate {
                val bytes = request(0x2b)
                if (bytes.size < 9) throw IOException("Truncated system info")
                require(bytes.copyOfRange(1, 9).contentEquals(uid)) { "Unexpected tag UID" }
                val mask = bytes[0].toInt()
                val offset = 9 + (mask and 3).countOneBits() // optional DSFID and AFI
                if (mask and 4 == 0 || bytes.size < offset + 2) throw IOException("No geometry")
                NfcVSystemInfo((bytes[offset].toInt() and 255) + 1, (bytes[offset + 1].toInt() and 31) + 1)
            }
        } catch (_: IOException) {
            readFlags = 0x22
            val block = negotiate { request(0x20, byteArrayOf(0)) }
            // A formatted tag can advertise a safe lower bound even without GET_SYSTEM_INFO.
            if (block.size < 4 || block[0].toInt() and 255 != 0xe1 || block[2] == 0.toByte()) {
                throw IOException("Cannot determine tag capacity")
            }
            val dataBytes = (block[2].toInt() and 255) * 8
            val blocks = (4 + dataBytes + block.size - 1) / block.size
            // Legacy writers sometimes include the CC in MLEN. Confirm the last block.
            if (blocks <= 256) {
                try {
                    if (request(0x20, byteArrayOf((blocks - 1).toByte())).size == block.size) {
                        return NfcVSystemInfo(blocks, block.size)
                    }
                } catch (_: IOException) {
                    // Fall back to the smaller allocation. Full reads still validate every block.
                }
            }
            return NfcVSystemInfo(dataBytes / block.size, block.size)
        }
    }

    fun read(index: Int): ByteArray {
        val info = info()
        require(index in 0 until info.blockCount)
        return negotiate {
            request(0x20, byteArrayOf(index.toByte())).also {
                if (it.size != info.blockSize) throw IOException("Invalid ISO 15693 block size")
            }
        }
    }

    fun write(index: Int, data: ByteArray) {
        val addressed = writeFlags ?: throw IOException("Tag requires addressed ISO 15693 mode for safe writing")
        val info = info()
        require(index in 0 until info.blockCount && data.size == info.blockSize)
        request(0x21, byteArrayOf(index.toByte()) + data, addressed)
    }
}
