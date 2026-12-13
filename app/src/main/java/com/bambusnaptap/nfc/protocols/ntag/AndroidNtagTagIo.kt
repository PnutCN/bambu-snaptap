// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

import android.nfc.Tag
import android.nfc.tech.MifareUltralight
import android.nfc.tech.NfcA
import android.nfc.tech.TagTechnology
import java.io.IOException

/** Call on a worker thread. Never retry a failed WRITE on a different RF session. */
class AndroidNtagTagIo(private val tag: Tag) : NtagTagIo {
    private var tech: TagTechnology? = null
    private var chip: NtagChipType? = null
    override val uidBytes: ByteArray get() = tag.id.copyOf()

    override fun connect() {
        if (tech?.isConnected == true) return
        close()
        val ultralight = MifareUltralight.get(tag)
        if (ultralight != null) {
            try {
                ultralight.connect()
                tech = ultralight
                return
            } catch (e: IOException) {
                ultralight.close()
                if (NfcA.get(tag) == null) throw e
            }
        }
        val raw = NfcA.get(tag) ?: throw IOException("Tag does not support NFC-A")
        if (raw.sak.toInt() != 0) throw IOException("Not an NFC-A Type 2 tag")
        raw.connect()
        tech = raw
    }

    override fun close() {
        val active = tech
        tech = null
        chip = null
        active?.close()
    }

    override fun detectChipType(): NtagChipType =
        chip ?: super.detectChipType().also { chip = it }

    override fun readPages(startPage: Int): ByteArray {
        require(startPage in 0..255)
        val bytes = (tech as? MifareUltralight)?.readPages(startPage)
            ?: transceive(byteArrayOf(0x30, startPage.toByte()))
        if (bytes.size != 16) throw IOException("Invalid READ response on page $startPage")
        return bytes
    }

    override fun writePage(page: Int, data4: ByteArray) {
        require(data4.size == 4 && page in detectChipType().userPages)
        val ul = tech as? MifareUltralight
        if (ul != null) {
            ul.writePage(page, data4)
        } else {
            val ack = transceive(byteArrayOf(0xA2.toByte(), page.toByte()) + data4)
            if (ack.singleOrNull() != 0x0A.toByte()) throw IOException("WRITE rejected on page $page")
        }
    }

    override fun transceive(cmd: ByteArray): ByteArray = when (val active = tech) {
        is MifareUltralight -> active.transceive(cmd)
        is NfcA -> active.transceive(cmd)
        else -> throw IOException("Tag not connected")
    }
}
