// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import com.bambusnaptap.nfc.AndroidMifareTagIo
import com.bambusnaptap.nfc.MifareTagIo
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
import com.bambusnaptap.nfc.protocols.creality.CrealityCfsTagEngine
import com.bambusnaptap.nfc.protocols.creality.CrealityError
import com.bambusnaptap.nfc.protocols.creality.CrealityMaterialCatalog
import com.bambusnaptap.nfc.protocols.creality.CrealityReadResult
import com.bambusnaptap.nfc.protocols.creality.CrealityWriteResult
import com.bambusnaptap.nfc.protocols.qidi.QidiBoxTagEngine
import com.bambusnaptap.nfc.protocols.qidi.QidiError
import com.bambusnaptap.nfc.protocols.qidi.QidiMaterialCatalog
import com.bambusnaptap.nfc.protocols.qidi.QidiReadResult
import com.bambusnaptap.nfc.protocols.qidi.QidiWriteResult
import com.bambusnaptap.nfc.protocols.snapmaker.SnapmakerReadResult
import com.bambusnaptap.nfc.protocols.snapmaker.SnapmakerSignature
import com.bambusnaptap.nfc.protocols.snapmaker.SnapmakerTagDecoder

private const val CLASSIC = "MIFARE Classic 1K"
private fun classic(tag: Tag) = MifareClassic.get(tag)?.let { AndroidMifareTagIo(it, tag) }

internal object CrealityCfsProtocolAdapter :
    RawProtocolAdapter<MifareTagIo>(PrinterEcosystem.CREALITY_CFS, ::classic) {
    override fun read(io: MifareTagIo): UnifiedDecodedTag? {
        val result = CrealityCfsTagEngine.probeAndRead(io) as? CrealityReadResult.Success ?: return null
        return with(result.data) {
            // CFS stores truncated meters, so recover standard spool sizes before estimating grams.
            val grams = listOf(250, 500, 600, 750, 1000, 2000).find { it * 330 / 1000 == lengthMeters }
                ?: (lengthMeters * 1000 + 165) / 330
            UnifiedDecodedTag(
                ecosystem, result.uidHex, CLASSIC,
                materialType = material?.nameEn ?: materialId, detailedType = material?.nameEn,
                brandName = "Creality", colorHexes = listOf(rgbHex),
                minHotendC = material?.minHotendC, maxHotendC = material?.maxHotendC,
                spoolWeightG = grams, filamentLengthM = lengthMeters.toDouble(), serialOrTrayId = serial,
                extraFields = mapOf(
                    "materialId" to materialId, "batch" to batch, "encrypted" to result.encrypted.toString(),
                    "weightSource" to "Estimated from length",
                ),
            )
        }
    }

    override fun encodeAndWrite(io: MifareTagIo, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome {
        // Both sides of a spool share a serial. The wire format only accepts six decimal digits.
        val serial = config.serialNumber?.let { value ->
            value.toIntOrNull()?.takeIf { it in 1..999999 } ?: (Math.floorMod(value.hashCode(), 999999) + 1)
        }
        val data = CrealityMaterialCatalog.fromVariant(config.variant, weightG = config.weightG, spoolmanId = serial)
        return when (val result = CrealityCfsTagEngine.writeTag(io, data, config.allowOverwriteNonBlank, config.beforeFirstWrite)) {
            is CrealityWriteResult.RequiresOverwriteConfirmation ->
                MultiProtocolWriteOutcome.RequiresOverwriteConfirmation(result.uidHex, "MIFARE Classic · #4–6")
            is CrealityWriteResult.Success -> MultiProtocolWriteOutcome.Success(result.uidHex)
            is CrealityError -> MultiProtocolWriteOutcome.Error(result.cause?.message ?: result.reason.name)
        }
    }
}

internal object QidiBoxProtocolAdapter : RawProtocolAdapter<MifareTagIo>(PrinterEcosystem.QIDI_BOX, ::classic) {
    override fun read(io: MifareTagIo): UnifiedDecodedTag? {
        val result = QidiBoxTagEngine.probeAndRead(io) as? QidiReadResult.Success ?: return null
        return with(result.data) {
            UnifiedDecodedTag(
                ecosystem, result.uidHex, CLASSIC,
                materialType = material?.nameEn, detailedType = material?.nameEn,
                brandName = manufacturer.nameEn, colorHexes = listOfNotNull(color?.rgbHex),
                extraFields = mapOf(
                    "materialCode" to materialCode.toString(), "colorCode" to colorCode.toString(),
                    "manufacturerCode" to manufacturerCode.toString(),
                ),
            )
        }
    }

    override fun encodeAndWrite(io: MifareTagIo, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome {
        // fromVariant requires a closestMaterial match. writeIo converts a missing match to Error.
        val data = QidiMaterialCatalog.fromVariant(config.variant)
        return when (val result = QidiBoxTagEngine.writeTag(io, data, config.allowOverwriteNonBlank, config.beforeFirstWrite)) {
            is QidiWriteResult.RequiresOverwriteConfirmation ->
                MultiProtocolWriteOutcome.RequiresOverwriteConfirmation(result.uidHex, "MIFARE Classic · #4")
            is QidiWriteResult.Success -> MultiProtocolWriteOutcome.Success(result.uidHex)
            is QidiError -> MultiProtocolWriteOutcome.Error(result.cause?.message ?: result.reason.name)
        }
    }
}

internal object SnapmakerU1ProtocolAdapter :
    RawProtocolAdapter<MifareTagIo>(PrinterEcosystem.SNAPMAKER_U1, ::classic) {
    override fun read(io: MifareTagIo): UnifiedDecodedTag? {
        val result = SnapmakerTagDecoder.probeAndRead(io) as? SnapmakerReadResult.Success ?: return null
        return with(result.data) {
            UnifiedDecodedTag(
                ecosystem, uidHex, CLASSIC,
                materialType = mainType, detailedType = "$mainType $subType",
                brandName = vendor.ifBlank { manufacturer }, colorHexes = colorsRgb,
                minHotendC = minHotendC.takeIf { it > 0 }, maxHotendC = maxHotendC.takeIf { it > 0 },
                bedTempC = bedTempC.takeIf { it > 0 }, spoolWeightG = weightG.takeIf { it > 0 },
                diameterMm = diameterMm.takeIf { it > 0 }, filamentLengthM = lengthMeters.takeIf { it > 0 }?.toDouble(),
                serialOrTrayId = tray.toString(),
                extraFields = mapOf(
                    "rsaSignature" to when (signature) {
                        SnapmakerSignature.VALID, SnapmakerSignature.INVALID -> signature.name
                        SnapmakerSignature.ABSENT -> "UNSIGNED"
                        SnapmakerSignature.UNKNOWN_KEY, SnapmakerSignature.UNVERIFIED -> "UNKNOWN"
                    },
                    "sku" to sku.toString(), "manufacturer" to manufacturer, "alpha" to alpha.toString(),
                ),
            )
        }
    }

    override fun encodeAndWrite(io: MifareTagIo, config: MultiProtocolWriteConfig) =
        MultiProtocolWriteOutcome.ReadOnlyStockProtocol
}
