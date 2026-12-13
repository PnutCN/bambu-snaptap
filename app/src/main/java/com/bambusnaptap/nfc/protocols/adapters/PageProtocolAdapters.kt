// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
import com.bambusnaptap.nfc.protocols.ntag.AndroidNtagTagIo
import com.bambusnaptap.nfc.protocols.ntag.NtagTagIo
import com.bambusnaptap.nfc.protocols.openspool.OpenSpoolTagEngine
import com.bambusnaptap.nfc.protocols.opentag3d.OpenTag3DTagEngine
import com.bambusnaptap.nfc.protocols.opentag3d.PageTagIo
import com.bambusnaptap.nfc.protocols.tigertag.TigerTagCodec
import com.bambusnaptap.nfc.protocols.tigertag.TigerTagEngine
import kotlin.math.roundToInt

internal abstract class PageProtocolAdapter(ecosystem: PrinterEcosystem, private val minimumBytes: Int) :
    RawProtocolAdapter<NtagTagIo>(ecosystem, ::AndroidNtagTagIo) {
    final override fun read(io: NtagTagIo) = NtagPageTagIoBridge.withConnection(io) { pages ->
        if (pages.maxUserBytes() < minimumBytes) null else decode(pages, io.uidHex)
    }

    final override fun encodeAndWrite(io: NtagTagIo, config: MultiProtocolWriteConfig) =
        NtagPageTagIoBridge.withConnection(io) { pages ->
            if (pages.maxUserBytes() < minimumBytes) {
                MultiProtocolWriteOutcome.UnsupportedChipForProtocol
            } else {
                writePages(pages, config)
                MultiProtocolWriteOutcome.Success(io.uidHex)
            }
        }

    protected abstract fun decode(io: PageTagIo, uid: String): UnifiedDecodedTag
    protected abstract fun writePages(io: PageTagIo, config: MultiProtocolWriteConfig)
}

internal object OpenTag3DProtocolAdapter : PageProtocolAdapter(PrinterEcosystem.OPEN_TAG_3D, 504) {
    override fun decode(io: PageTagIo, uid: String) = with(OpenTag3DTagEngine.probeAndRead(io)) {
        UnifiedDecodedTag(
            ecosystem, uid, "NTAG21x", materialType = material,
            detailedType = modifiers.takeIf { it.isNotBlank() }?.let { "$material $it" },
            brandName = manufacturer, colorHexes = listOf(primaryRgbaHex) + secondaryRgbaHex,
            minHotendC = minHotendC.takeIf { it > 0 }, maxHotendC = maxHotendC.takeIf { it > 0 },
            bedTempC = bedTempC.takeIf { it > 0 }, spoolWeightG = weightG, diameterMm = diameterMm.toDouble(),
            extraFields = mapOf(
                "version" to version.toString(), "density" to density.toString(),
                "printTempC" to printTempC.toString(), "colorName" to colorName,
            ),
        )
    }

    override fun writePages(io: PageTagIo, config: MultiProtocolWriteConfig) {
        val data = OpenTag3DTagEngine.fromFilamentVariant(config.variant, config.weightG)
        OpenTag3DTagEngine.writeTag(io, data)
    }
}

internal object OpenSpoolProtocolAdapter : PageProtocolAdapter(PrinterEcosystem.OPEN_SPOOL, 144) {
    override fun decode(io: PageTagIo, uid: String) = with(OpenSpoolTagEngine.probeAndRead(io)) {
        UnifiedDecodedTag(
            ecosystem, uid, "NTAG21x", materialType = type, brandName = brand,
            colorHexes = listOf(colorHex), minHotendC = minTemp, maxHotendC = maxTemp,
        )
    }

    override fun writePages(io: PageTagIo, config: MultiProtocolWriteConfig) {
        OpenSpoolTagEngine.writeTag(io, OpenSpoolTagEngine.fromFilamentVariant(config.variant))
    }
}

internal object TigerTagProtocolAdapter : PageProtocolAdapter(PrinterEcosystem.TIGER_TAG, TigerTagCodec.SIZE) {
    override fun decode(io: PageTagIo, uid: String) = with(TigerTagEngine.probeAndRead(io)) {
        UnifiedDecodedTag(
            ecosystem, uid, "NTAG21x", materialType = material, detailedType = message.ifBlank { null },
            brandName = if (brandId == 35123) "Bambu Lab" else null,
            colorHexes = buildList {
                add(primaryRgbaHex)
                if (aspect2 in listOf(252, 24, 145) || secondRgbHex != "000000") add(secondRgbHex)
                if (aspect2 == 24 || thirdRgbHex != "000000") add(thirdRgbHex)
            },
            minHotendC = minHotendC.takeIf { it > 0 }, maxHotendC = maxHotendC.takeIf { it > 0 },
            bedTempC = minBedC.takeIf { it > 0 }, diameterMm = diameterMm.toDouble(),
            spoolWeightG = weightG?.roundToInt(), filamentLengthM = lengthM,
            extraFields = mapOf(
                "materialId" to materialId.toString(), "brandId" to brandId.toString(),
                "unitId" to unitId.toString(), "available" to available.toString(),
            ),
        )
    }

    override fun writePages(io: PageTagIo, config: MultiProtocolWriteConfig) {
        TigerTagEngine.writeTag(io, TigerTagEngine.fromFilamentVariant(config.variant, config.weightG))
    }
}
