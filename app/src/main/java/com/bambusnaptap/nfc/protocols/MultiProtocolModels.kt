// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.NfcA
import android.nfc.tech.NfcV
import com.bambusnaptap.data.FilamentVariant
import java.util.concurrent.ConcurrentHashMap

/** Unknown measurements stay null. Colors are RGB or RGBA hex, optionally prefixed with #. */
data class UnifiedDecodedTag(
    val ecosystem: PrinterEcosystem,
    val uidHex: String,
    val techLabel: String,
    val materialType: String? = null,
    val detailedType: String? = null,
    val brandName: String? = null,
    val colorHexes: List<String> = emptyList(),
    val minHotendC: Int? = null,
    val maxHotendC: Int? = null,
    val bedTempC: Int? = null,
    val spoolWeightG: Int? = null,
    val remainingWeightG: Int? = null,
    val diameterMm: Double? = null,
    val filamentLengthM: Double? = null,
    val serialOrTrayId: String? = null,
    val extraFields: Map<String, String> = emptyMap(),
)

/** A dual-side operation passes the same config (including serial) to both physical tags. */
data class MultiProtocolWriteConfig(
    val ecosystem: PrinterEcosystem,
    val variant: FilamentVariant,
    val customWeightG: Int? = null,
    val remainingWeightG: Int? = null,
    val serialNumber: String? = null,
    val dualTagCount: Int = 1,
    val allowOverwriteNonBlank: Boolean = false,
    // Recheck the sheet generation after RF preflight, before starting a destructive operation.
    val beforeFirstWrite: () -> Unit = {},
) {
    init {
        require(dualTagCount == 1 || (dualTagCount == 2 && ecosystem.supportsDualTag))
        require(customWeightG == null || customWeightG > 0)
        require(remainingWeightG == null || (ecosystem.supportsRemainingWeight &&
            remainingWeightG >= 0 && (customWeightG == null || remainingWeightG <= customWeightG)))
    }
}

sealed interface MultiProtocolWriteOutcome {
    data class RequiresOverwriteConfirmation(val uidHex: String, val existingSummary: String) : MultiProtocolWriteOutcome
    data class Success(val uidHex: String) : MultiProtocolWriteOutcome
    data class Error(val detail: String? = null) : MultiProtocolWriteOutcome
    data object UnsupportedChipForProtocol : MultiProtocolWriteOutcome
    data object ReadOnlyStockProtocol : MultiProtocolWriteOutcome
}

sealed interface ProtocolHandler {
    val ecosystem: PrinterEcosystem

    /** Retains the dedicated MIFARE controller, UID reservations, tear recovery and wipe guards. */
    data object Ams : ProtocolHandler {
        override val ecosystem = PrinterEcosystem.AMS_COMPATIBLE
    }
}

/**
 * One call per physical tap on the serialized NFC dispatcher. Adapters own connect/close,
 * validate chip capacity and verify writes. Return null for an unrecognized payload.
 */
interface ProtocolAdapter : ProtocolHandler {
    suspend fun inspect(tag: Tag): UnifiedDecodedTag?
    suspend fun write(tag: Tag, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome
}

class ProtocolAdapterRegistry {
    private val handlers = ConcurrentHashMap<PrinterEcosystem, ProtocolHandler>().apply {
        put(PrinterEcosystem.AMS_COMPATIBLE, ProtocolHandler.Ams)
    }

    fun register(adapter: ProtocolAdapter) {
        require(handlers.putIfAbsent(adapter.ecosystem, adapter) == null) {
            "Duplicate protocol registration: ${adapter.ecosystem.id}"
        }
    }

    operator fun get(ecosystem: PrinterEcosystem): ProtocolHandler? = handlers[ecosystem]

    fun isRegistered(ecosystem: PrinterEcosystem): Boolean = handlers.containsKey(ecosystem)

    // Reject mismatched transport before calling a codec. Adapters still verify the exact chip.
    private fun matchesFamily(technology: TagChipFamily, tag: Tag): Boolean = when (technology) {
        TagChipFamily.MIFARE_CLASSIC_1K -> MifareClassic.get(tag)?.size == MifareClassic.SIZE_1K
        TagChipFamily.NTAG_21X -> NfcA.get(tag)?.sak?.toInt() == 0
        TagChipFamily.ISO_15693_NFCV -> NfcV.get(tag) != null
    }

    suspend fun inspect(ecosystem: PrinterEcosystem, tag: Tag): UnifiedDecodedTag? {
        val adapter = get(ecosystem) as? ProtocolAdapter ?: return null
        if (!matchesFamily(ecosystem.chipFamily, tag)) return null
        return adapter.inspect(tag)?.takeIf { it.ecosystem == ecosystem }
    }

    suspend fun write(tag: Tag, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome {
        if (config.ecosystem.isReadOnlyOnStockFirmware) return MultiProtocolWriteOutcome.ReadOnlyStockProtocol
        val adapter = get(config.ecosystem) as? ProtocolAdapter ?: return MultiProtocolWriteOutcome.Error()
        if (!matchesFamily(config.ecosystem.chipFamily, tag)) return MultiProtocolWriteOutcome.UnsupportedChipForProtocol
        return adapter.write(tag, config)
    }

    companion object {
        /** Register concrete adapters here, or during application startup before composition. */
        val default = ProtocolAdapterRegistry()
    }
}
