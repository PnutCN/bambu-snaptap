// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
import com.bambusnaptap.nfc.protocols.anycubic.AnycubicAceCodec
import com.bambusnaptap.nfc.protocols.anycubic.AnycubicAceTagEngine
import com.bambusnaptap.nfc.protocols.anycubic.AnycubicSkuCatalog
import com.bambusnaptap.nfc.protocols.elegoo.ElegooCodec
import com.bambusnaptap.nfc.protocols.elegoo.ElegooMaterialCatalog
import com.bambusnaptap.nfc.protocols.elegoo.ElegooTagEngine
import com.bambusnaptap.nfc.protocols.ntag.AndroidNtagTagIo
import com.bambusnaptap.nfc.protocols.ntag.NtagTagIo

internal abstract class NtagProtocolAdapter(ecosystem: PrinterEcosystem, private val minimumBytes: Int) :
    RawProtocolAdapter<NtagTagIo>(ecosystem, ::AndroidNtagTagIo) {
    final override fun encodeAndWrite(io: NtagTagIo, config: MultiProtocolWriteConfig) =
        NtagPageTagIoBridge.withConnection(io, config.beforeFirstWrite) { pages ->
            val size = pages.maxUserBytes()
            when {
                size < minimumBytes -> MultiProtocolWriteOutcome.UnsupportedChipForProtocol
                // Scan the whole user area. Shorter formats may otherwise miss a foreign record.
                io.readUserMemory(4, size).any { it != 0.toByte() } && !config.allowOverwriteNonBlank ->
                    MultiProtocolWriteOutcome.RequiresOverwriteConfirmation(io.uidHex, "NFC Type 2 · $size B")
                else -> {
                    writeConnected(io, pages, config)
                    MultiProtocolWriteOutcome.Success(io.uidHex)
                }
            }
        }

    protected abstract fun writeConnected(io: NtagTagIo, pages: NtagPageTagIoBridge, config: MultiProtocolWriteConfig)
}

internal object AnycubicAceProtocolAdapter :
    NtagProtocolAdapter(PrinterEcosystem.ANYCUBIC_ACE, AnycubicAceCodec.BYTE_COUNT) {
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

    override fun writeConnected(io: NtagTagIo, pages: NtagPageTagIoBridge, config: MultiProtocolWriteConfig) {
        val data = AnycubicSkuCatalog.fromVariant(config.variant, config.weightG)
        AnycubicAceTagEngine.writeConnected(io, data, config.beforeFirstWrite)
    }
}

internal object ElegooProtocolAdapter :
    NtagProtocolAdapter(PrinterEcosystem.ELEGOO, ElegooCodec.EPC_BYTES) {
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

    override fun writeConnected(io: NtagTagIo, pages: NtagPageTagIoBridge, config: MultiProtocolWriteConfig) {
        val data = ElegooMaterialCatalog.fromVariant(config.variant, config.weightG)
        ElegooTagEngine.writeConnected(io, data, config.beforeFirstWrite)
    }
}
