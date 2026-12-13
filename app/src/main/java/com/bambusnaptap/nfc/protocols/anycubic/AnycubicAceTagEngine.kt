// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.anycubic

import com.bambusnaptap.nfc.protocols.ntag.NtagTagIo

/** Owns the connection. A negative probe returns null, transport errors propagate. */
object AnycubicAceTagEngine {
    fun probeAndRead(io: NtagTagIo): AnycubicTagData? = io.use {
        it.connect()
        if (it.detectChipType().userBytes < AnycubicAceCodec.BYTE_COUNT) return null
        AnycubicAceCodec.decode(it.readUserMemory(4, AnycubicAceCodec.BYTE_COUNT))
    }

    fun writeTag(io: NtagTagIo, data: AnycubicTagData) = io.use {
        it.connect()
        writeConnected(it, data) {}
    }

    internal fun writeConnected(io: NtagTagIo, data: AnycubicTagData, beforeFirstWrite: () -> Unit) {
        // writeUserMemory bounds-checks all 36 pages before the first WRITE.
        io.writeUserMemory(4, AnycubicAceCodec.encode(data), beforeFirstWrite)
    }
}
