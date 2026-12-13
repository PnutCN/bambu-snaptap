// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openspool

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.nfc.protocols.opentag3d.PageTagIo
import com.bambusnaptap.nfc.protocols.opentag3d.baseMaterial
import com.bambusnaptap.nfc.protocols.opentag3d.readUser
import com.bambusnaptap.nfc.protocols.opentag3d.writeVerified

object OpenSpoolTagEngine {
    fun probeAndRead(io: PageTagIo) = OpenSpoolCodec.decodeTlv(io.readUser())

    /** Prefer JSON MIME. A Text record saves 12 bytes on small NTAG213s. */
    fun writeTag(io: PageTagIo, data: OpenSpoolData, textRecord: Boolean? = null) {
        val bytes = OpenSpoolCodec.encodeTlv(data, textRecord == true)
        if (textRecord == null && bytes.size > io.maxUserBytes()) {
            io.writeVerified(OpenSpoolCodec.encodeTlv(data, textRecord = true))
        } else {
            io.writeVerified(bytes)
        }
    }

    fun fromFilamentVariant(variant: FilamentVariant, brand: String = "Bambu Lab") = with(variant) {
        OpenSpoolData(baseMaterial, primaryRgbaHex.removePrefix("#").take(6), brand, minHotendC, maxHotendC)
    }
}
