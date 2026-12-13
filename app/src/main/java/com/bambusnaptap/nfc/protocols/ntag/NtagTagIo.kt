// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

import java.io.IOException

/** A single Type 2 RF session. Page numbers are absolute, including for user memory. */
interface NtagTagIo : AutoCloseable {
    val uidBytes: ByteArray
    val uidHex: String get() = uidBytes.joinToString("") { "%02X".format(it) }

    @Throws(IOException::class)
    fun connect()
    override fun close()

    /** READ always returns four consecutive pages (16 bytes). */
    @Throws(IOException::class)
    fun readPages(startPage: Int): ByteArray

    @Throws(IOException::class)
    fun writePage(page: Int, data4: ByteArray)

    @Throws(IOException::class)
    fun transceive(cmd: ByteArray): ByteArray

    /** Prefer CC so a tag without GET_VERSION need not handle an unsupported command. */
    fun detectChipType(): NtagChipType {
        val cc = NtagChipType.fromCapabilityContainer(readPages(3))
        if (cc != NtagChipType.UNKNOWN) return cc
        return NtagChipType.fromVersion(transceive(byteArrayOf(0x60)))
    }

    fun readUserMemory(startPage: Int, byteCount: Int): ByteArray {
        val chip = detectChipType()
        chip.checkRange(startPage, byteCount)
        return readRange(chip, startPage, byteCount)
    }

    /** Preserve unused bytes of a partial final page. Verify every byte, including that suffix. */
    fun writeUserMemory(startPage: Int, bytes: ByteArray, beforeFirstWrite: () -> Unit = {}) {
        val chip = detectChipType()
        chip.checkRange(startPage, bytes.size)
        if (bytes.isEmpty()) return
        checkWritable(chip, startPage..(startPage + (bytes.size - 1) / 4))
        val expected = bytes.copyOf((bytes.size + 3) / 4 * 4)
        if (expected.size != bytes.size) {
            val last = startPage + bytes.size / 4
            readRange(chip, last, 4).copyInto(expected, bytes.size, bytes.size % 4)
        }
        beforeFirstWrite()
        for (offset in expected.indices step 4) {
            writePage(startPage + offset / 4, expected.copyOfRange(offset, offset + 4))
        }
        val actual = readRange(chip, startPage, expected.size)
        for (i in expected.indices) {
            if (expected[i] != actual[i]) throw IOException("Verification failed on page ${startPage + i / 4}")
        }
    }

    /** Check irreversible lock bits before the first write, including locks near the end
     * of the target. NXP NTAG213/215/216 data sheet, figures 9–12. */
    fun checkWritable(chip: NtagChipType, pages: IntRange) {
        require(pages.first in chip.userPages && pages.last in chip.userPages)
        val system = readPages(2)
        if (system.size != 16) throw IOException("Short READ at page 2")
        if (system[4] == 0xE1.toByte() && system[7].toInt() and 0x0F != 0) {
            throw IOException("CC prohibits writing user memory")
        }
        val groupSize = when (chip) {
            NtagChipType.NTAG213 -> 2
            NtagChipType.NTAG215, NtagChipType.NTAG216 -> 16
            else -> 0
        }
        // End the READ at the dynamic lock page, without reading authentication/config pages.
        val dynamic = if (groupSize > 0 && pages.last >= 16) {
            readPages(chip.userPages.last - 2).also {
                if (it.size != 16) throw IOException("Cannot read dynamic lock bits")
            }
        } else null
        fun ByteArray.locked(offset: Int, bit: Int) =
            this[offset + bit / 8].toInt() and (1 shl (bit % 8)) != 0
        for (page in pages) {
            val locked = if (page < 16) {
                system.locked(2, page)
            } else {
                dynamic != null && dynamic.locked(12, (page - 16) / groupSize)
            }
            if (locked) throw IOException("Locked page $page")
        }
    }

    private fun NtagChipType.checkRange(start: Int, count: Int) {
        require(start in userPages && count in 0..(userPages.last - start + 1) * 4) {
            "$this cannot access $count bytes at page $start"
        }
    }

    private fun readRange(chip: NtagChipType, startPage: Int, size: Int): ByteArray {
        val result = ByteArray(size)
        for (offset in 0 until size step 16) {
            // Shift the last READ backwards to avoid lock/config pages and rollover.
            val page = startPage + offset / 4
            val first = minOf(page, chip.userPages.last - 3)
            val block = readPages(first)
            if (block.size != 16) throw IOException("Short READ at page $first")
            val skip = (page - first) * 4
            block.copyInto(result, offset, skip, skip + minOf(16, size - offset))
        }
        return result
    }
}
