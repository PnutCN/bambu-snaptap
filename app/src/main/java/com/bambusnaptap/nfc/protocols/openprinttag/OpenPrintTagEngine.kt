// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.openprinttag

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.nfc.protocols.nfcv.Ndef
import com.bambusnaptap.nfc.protocols.nfcv.NfcVTagIo
import com.bambusnaptap.nfc.protocols.nfcv.Type5
import com.bambusnaptap.nfc.protocols.opentag3d.baseMaterial
import com.bambusnaptap.nfc.protocols.opentag3d.defaultWeightG
import com.bambusnaptap.nfc.protocols.opentag3d.fitUtf8

object OpenPrintTagEngine {
    fun probeAndRead(io: NfcVTagIo) = OpenPrintTagCodec.decodeNdef(io.readNdef())

    fun writeTag(io: NfcVTagIo, data: OpenPrintTagData) = io.writeNdef(OpenPrintTagCodec.encodeNdef(data))

    /** Set cumulative consumption (not a delta). Preserve other records and locked static data. */
    fun updateRemainingWeight(io: NfcVTagIo, consumedGrams: Float): OpenPrintTagData {
        val memory = io.readAllMemory()
        val messageRange = Type5.messageRange(memory)
        val message = memory.sliceArray(messageRange)
        val range = Ndef.find(message, OpenPrintTagCodec.MIME).range
        val payload = message.sliceArray(range)
        OpenPrintTagCodec.decodePayload(payload)
        val updated = OpenPrintTagCodec.withConsumed(payload, consumedGrams)
        val result = OpenPrintTagCodec.decodePayload(updated)
        val after = memory.copyOf()
        updated.copyInto(after, messageRange.first + range.first)
        Type5.writeChanges(io, memory, after)
        return result
    }

    fun fromFilamentVariant(
        variant: FilamentVariant,
        weightG: Int = variant.defaultWeightG,
        brand: String = "Bambu Lab",
    ) = with(variant) {
        val finishId = when (finish) {
            FinishType.MATTE -> 16
            FinishType.SILK -> 17
            FinishType.TRANSLUCENT -> 19
            FinishType.SPARKLE -> 23
            FinishType.GLOW -> 24
            FinishType.CF -> 31
            FinishType.GF -> 34
            FinishType.WOOD -> 41
            FinishType.METAL -> 56
            FinishType.MARBLE -> 57
            FinishType.AERO -> 5
            else -> null
        }
        OpenPrintTagData(
            materialAbbreviation = baseMaterial.fitUtf8(7), brandName = brand,
            materialName = "$material $nameEn".fitUtf8(63), primaryRgbaHex = primaryRgbaHex,
            secondaryRgbaHex = colorsRgba.drop(1).take(5), diameterMm = diameterMm.toFloat(),
            nominalWeightG = weightG.toFloat(), minHotendC = minHotendC, maxHotendC = maxHotendC,
            minBedC = bedTempC, maxBedC = bedTempC, tags = listOfNotNull(finishId),
        )
    }
}
