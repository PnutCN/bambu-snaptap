// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.elegoo

import com.bambusnaptap.nfc.protocols.ntag.NtagChipType
import com.bambusnaptap.nfc.protocols.ntag.NtagTagIo

/** Owns the connection. A negative probe returns null, transport errors propagate. */
object ElegooTagEngine {
    fun probeAndRead(io: NtagTagIo): ElegooTagData? = io.use {
        it.connect()
        val count = minOf(ElegooCodec.BYTE_COUNT, it.detectChipType().userBytes)
        if (count < ElegooCodec.EPC_BYTES) return null
        ElegooCodec.decode(it.readUserMemory(4, count))
    }

    fun writeTag(io: NtagTagIo, data: ElegooTagData) = io.use {
        it.connect()
        writeConnected(it, data) {}
    }

    internal fun writeConnected(io: NtagTagIo, data: ElegooTagData, beforeFirstWrite: () -> Unit) {
        val chip = io.detectChipType()
        val bytes = ElegooCodec.encode(data)
        if (data.format == ElegooFormat.CANVAS && chip != NtagChipType.NTAG213) {
            // The NTAG213 Lock Control TLV references page 40, not a lock page on 215/216.
            bytes.fill(0, 0, 5)
        }
        // Clear a previous CANVAS signature when switching a spool to EPC.
        val count = if (chip.userBytes >= ElegooCodec.BYTE_COUNT) ElegooCodec.BYTE_COUNT else bytes.size
        io.writeUserMemory(4, bytes.copyOf(count), beforeFirstWrite)
    }
}
