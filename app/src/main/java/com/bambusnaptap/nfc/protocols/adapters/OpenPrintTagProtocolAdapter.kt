// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
import com.bambusnaptap.nfc.protocols.nfcv.AndroidNfcVTagIo
import com.bambusnaptap.nfc.protocols.nfcv.NfcVTagIo
import com.bambusnaptap.nfc.protocols.nfcv.Type5
import com.bambusnaptap.nfc.protocols.openprinttag.OpenPrintTagCodec
import com.bambusnaptap.nfc.protocols.openprinttag.OpenPrintTagEngine
import kotlin.math.roundToInt

internal object OpenPrintTagProtocolAdapter :
    RawProtocolAdapter<NfcVTagIo>(
        PrinterEcosystem.OPEN_PRINT_TAG,
        { tag -> android.nfc.tech.NfcV.get(tag)?.let(::AndroidNfcVTagIo) },
    ) {
    private inline fun <T> session(io: NfcVTagIo, operation: () -> T): T = try {
        io.connect()
        operation()
    } finally {
        runCatching { io.close() }
    }

    override fun read(io: NfcVTagIo) = session(io) {
        with(OpenPrintTagEngine.probeAndRead(io)) {
            UnifiedDecodedTag(
                ecosystem, io.uidHex, "ISO 15693 / NFC-V",
                materialType = materialAbbreviation, detailedType = materialName, brandName = brandName,
                colorHexes = listOfNotNull(primaryRgbaHex) + secondaryRgbaHex,
                minHotendC = minHotendC, maxHotendC = maxHotendC, bedTempC = minBedC ?: maxBedC,
                spoolWeightG = (actualWeightG ?: nominalWeightG)?.roundToInt(),
                remainingWeightG = remainingWeightG?.roundToInt(), diameterMm = diameterMm?.toDouble(),
                extraFields = buildMap {
                    put("consumedWeightG", consumedGrams.toString())
                    gtin?.let { put("gtin", it.toString()) }
                    density?.let { put("density", it.toString()) }
                    if (tags.isNotEmpty()) put("tags", tags.joinToString())
                    if (maxBedC != null && maxBedC != minBedC) put("maxBedC", maxBedC.toString())
                },
            )
        }
    }

    override fun encodeAndWrite(io: NfcVTagIo, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome {
        val full = config.weightG
        val remaining = config.remainingWeightG ?: full
        require(remaining <= full) { "Remaining weight exceeds spool weight" }
        val data = OpenPrintTagEngine.fromFilamentVariant(config.variant, full)
            .copy(consumedGrams = (full - remaining).toFloat())
        return session(io) {
            val before = io.readAllMemory()
            if (!config.allowOverwriteNonBlank && before.any { it != 0.toByte() }) {
                return@session MultiProtocolWriteOutcome.RequiresOverwriteConfirmation(
                    io.uidHex, "NFC Type 5 · ${before.size} B",
                )
            }
            Type5.writeNdef(io, OpenPrintTagCodec.encodeNdef(data), before, config.beforeFirstWrite)
            MultiProtocolWriteOutcome.Success(io.uidHex)
        }
    }
}
