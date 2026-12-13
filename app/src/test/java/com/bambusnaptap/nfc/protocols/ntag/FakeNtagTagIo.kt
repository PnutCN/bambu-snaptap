// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

import java.io.IOException

class FakeNtagTagIo(
    val chip: NtagChipType = NtagChipType.NTAG213,
    val memory: ByteArray = ByteArray(16 + chip.userBytes + 20),
) : NtagTagIo {
    private var connected = false
    private val locked = mutableSetOf<Int>()
    val writtenPages = mutableListOf<Int>()
    val writeCount get() = writtenPages.size
    var corruptPage: Int? = null
    var readOnly: Boolean
        get() = memory[15].toInt() == 15
        set(value) { memory[15] = if (value) 15 else 0 }

    init {
        byteArrayOf(0xE1.toByte(), 0x10, chip.ccSize.toByte(), 0).copyInto(memory, 12)
    }

    fun lockPage(page: Int) {
        require(page in chip.userPages)
        locked += page
        val width = if (chip == NtagChipType.NTAG213) 2 else 16
        val bit = if (page <= 15) page else (page - 16) / width
        val base = if (page <= 15) 10 else 16 + chip.userBytes
        val offset = base + bit / 8
        memory[offset] = (memory[offset].toInt() or (1 shl (bit % 8))).toByte()
        if (page >= 16) {
            val start = 16 + bit * width
            locked.addAll(start until start + width)
        }
    }

    override val uidBytes get() = byteArrayOf(4, 1, 2, 3, 4, 5, 0xFE.toByte())
    override fun connect() { connected = true }
    override fun close() { connected = false }

    override fun readPages(startPage: Int): ByteArray {
        check(connected)
        require(startPage >= 0 && startPage * 4 + 16 <= memory.size)
        return memory.copyOfRange(startPage * 4, startPage * 4 + 16)
    }

    override fun writePage(page: Int, data4: ByteArray) {
        check(connected)
        require(page in chip.userPages && data4.size == 4)
        if (readOnly || page in locked) throw IOException("Locked page $page")
        data4.copyInto(memory, page * 4)
        if (page == corruptPage) memory[page * 4 + 3]++
        writtenPages += page
    }

    override fun transceive(cmd: ByteArray): ByteArray {
        check(connected)
        return when (cmd[0].toInt() and 255) {
            0x60 -> {
                val product: Byte = if (chip.name.startsWith("ULTRALIGHT")) 3 else 4
                byteArrayOf(0, 4, product, 2, 1, 0, chip.versionSize.toByte(), 3)
            }
            0x30 -> readPages(cmd[1].toInt() and 255)
            0xA2 -> {
                writePage(cmd[1].toInt() and 255, cmd.copyOfRange(2, cmd.size))
                byteArrayOf(0x0A)
            }
            else -> throw IOException("Unsupported command")
        }
    }
}
