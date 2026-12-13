// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
import com.bambusnaptap.nfc.protocols.anycubic.AnycubicAceTagEngine
import com.bambusnaptap.nfc.protocols.anycubic.AnycubicSkuCatalog
import com.bambusnaptap.nfc.protocols.elegoo.ElegooMaterialCatalog
import com.bambusnaptap.nfc.protocols.elegoo.ElegooTagEngine
import com.bambusnaptap.nfc.protocols.ntag.AndroidNtagTagIo
import com.bambusnaptap.nfc.protocols.ntag.NtagTagIo

internal object AnycubicAceProtocolAdapter :
    RawProtocolAdapter<NtagTagIo>(PrinterEcosystem.ANYCUBIC_ACE, ::AndroidNtagTagIo) {
    override fun read(io: NtagTagIo) = AnycubicAceTagEngine.probeAndRead(io)?.run {
        UnifiedDecodedTag(
            ecosystem, io.uidHex, "NTAG21x",
            materialType = material, brandName = if (brand == "AC") "Anycubic" else brand,
            colorHexes = listOf(rgbaHex), minHotendC = nozzleMinC.takeIf { it > 0 },
            maxHotendC = nozzleMaxC.takeIf { it > 0 }, bedTempC = bedMinC.takeIf { it > 0 },
            spoolWeightG = weightG, diameterMm = diameterMm, filamentLengthM = lengthM.toDouble(),
            extraFields = buildMap {
                if (sku.isNotBlank()) put("sku", sku)
                if (bedMaxC > bedMinC) put("maxBedC", bedMaxC.toString())
            },
        )
    }

    override fun encodeAndWrite(io: NtagTagIo, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome {
        val data = AnycubicSkuCatalog.fromVariant(config.variant, config.weightG)
        AnycubicAceTagEngine.writeTag(io, data)
        return MultiProtocolWriteOutcome.Success(io.uidHex)
    }
}

internal object ElegooProtocolAdapter :
    RawProtocolAdapter<NtagTagIo>(PrinterEcosystem.ELEGOO, ::AndroidNtagTagIo) {
    override fun read(io: NtagTagIo) = ElegooTagEngine.probeAndRead(io)?.run {
        UnifiedDecodedTag(
            ecosystem, io.uidHex, "NTAG21x",
            materialType = material, detailedType = subtype.ifBlank { null }, brandName = "Elegoo",
            colorHexes = listOf(rgbaHex), minHotendC = nozzleMinC.takeIf { it > 0 },
            maxHotendC = nozzleMaxC.takeIf { it > 0 }, bedTempC = bedMinC.takeIf { it > 0 },
            spoolWeightG = weightG, diameterMm = diameterMm,
            extraFields = buildMap {
                put("format", format.name)
                productionDate?.let { put("productionDate", it.toString()) }
                if (bedMaxC > bedMinC) put("maxBedC", bedMaxC.toString())
            },
        )
    }

    override fun encodeAndWrite(io: NtagTagIo, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome {
        val data = ElegooMaterialCatalog.fromVariant(config.variant, config.weightG)
        ElegooTagEngine.writeTag(io, data)
        return MultiProtocolWriteOutcome.Success(io.uidHex)
    }
}
