// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.nfcv

class FakeNfcVTagIo(private val info: NfcVSystemInfo = NfcVSystemInfo(80, 4)) : NfcVTagIo {
    override val uidBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 4, 0xe0.toByte())
    val memory = ByteArray(info.capacity)
    val writes = mutableListOf<Int>()
    var dropWrites = false
    private var connected = false
    override fun connect() { connected = true }
    override fun close() { connected = false }
    override fun getSystemInfo() = info.also { check(connected) }

    override fun readSingleBlock(blockIndex: Int): ByteArray {
        val offset = blockIndex * getSystemInfo().blockSize
        return memory.copyOfRange(offset, offset + info.blockSize)
    }

    override fun writeSingleBlock(blockIndex: Int, data: ByteArray) {
        require(data.size == getSystemInfo().blockSize && blockIndex in 0 until info.blockCount)
        writes.add(blockIndex)
        if (!dropWrites) data.copyInto(memory, blockIndex * info.blockSize)
    }
}
