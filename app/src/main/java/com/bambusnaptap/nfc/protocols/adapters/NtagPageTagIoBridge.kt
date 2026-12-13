// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import com.bambusnaptap.nfc.protocols.ntag.NtagTagIo
import com.bambusnaptap.nfc.protocols.opentag3d.PageTagIo
import java.io.IOException

/** The read window belongs to one connection. Never satisfy readback from a pre-write window. */
internal class NtagPageTagIoBridge private constructor(
    private val io: NtagTagIo,
    private val beforeFirstWrite: () -> Unit,
) : PageTagIo {
    private val chip = io.detectChipType()
    private var first = -4
    private var window = byteArrayOf()

    override fun maxUserBytes() = chip.userBytes

    override fun readPage(page: Int): ByteArray {
        require(page in chip.userPages)
        if (page !in first..first + 3) {
            val start = minOf(page, chip.userPages.last - 3)
            val bytes = io.readPages(start)
            if (bytes.size != 16) throw IOException("Short READ at page $start")
            window = bytes
            first = start
        }
        val offset = (page - first) * 4
        return window.copyOfRange(offset, offset + 4)
    }

    override fun checkWritable(pages: IntRange) {
        io.checkWritable(chip, pages)
        beforeFirstWrite()
    }

    override fun writePage(page: Int, data: ByteArray) {
        require(page in chip.userPages && data.size == 4)
        first = -4
        io.writePage(page, data)
    }

    companion object {
        fun <T> withConnection(
            io: NtagTagIo,
            beforeFirstWrite: () -> Unit = {},
            operation: (NtagPageTagIoBridge) -> T,
        ): T = try {
            io.connect()
            operation(NtagPageTagIoBridge(io, beforeFirstWrite))
        } finally {
            runCatching { io.close() }
        }
    }
}
