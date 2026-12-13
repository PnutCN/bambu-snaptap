// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import android.nfc.Tag
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.ProtocolAdapter
import com.bambusnaptap.nfc.protocols.ProtocolAdapterRegistry
import com.bambusnaptap.nfc.protocols.UnifiedDecodedTag
import com.bambusnaptap.nfc.protocols.opentag3d.defaultWeightG
import java.io.IOException

object ProtocolAdapterBootstrap {
    private val adapters = listOf(
        CrealityCfsProtocolAdapter, QidiBoxProtocolAdapter, SnapmakerU1ProtocolAdapter,
        AnycubicAceProtocolAdapter, ElegooProtocolAdapter, OpenPrintTagProtocolAdapter,
        OpenTag3DProtocolAdapter, OpenSpoolProtocolAdapter, TigerTagProtocolAdapter,
    )

    @Synchronized
    fun registerAll(registry: ProtocolAdapterRegistry = ProtocolAdapterRegistry.default) {
        for (adapter in adapters) {
            if (!registry.isRegistered(adapter.ecosystem)) registry.register(adapter)
        }
    }
}

internal val MultiProtocolWriteConfig.weightG get() = customWeightG ?: variant.defaultWeightG

/** Keep the Android Tag boundary thin so fake transports exercise the same codecs and outcomes. */
internal abstract class RawProtocolAdapter<I>(
    final override val ecosystem: PrinterEcosystem,
    private val transport: (Tag) -> I?,
) : ProtocolAdapter {
    final override suspend fun inspect(tag: Tag): UnifiedDecodedTag? = transport(tag)?.let(::inspectIo)

    final override suspend fun write(tag: Tag, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome {
        if (ecosystem.isReadOnlyOnStockFirmware) return MultiProtocolWriteOutcome.ReadOnlyStockProtocol
        val io = transport(tag) ?: return MultiProtocolWriteOutcome.UnsupportedChipForProtocol
        return writeIo(io, config)
    }

    fun inspectIo(io: I): UnifiedDecodedTag? = try {
        read(io)
    } catch (_: IllegalArgumentException) {
        null // Malformed or unrelated record.
    } catch (_: IllegalStateException) {
        null
    } catch (_: IOException) {
        null
    }

    fun writeIo(io: I, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome = try {
        require(config.ecosystem == ecosystem)
        encodeAndWrite(io, config)
    } catch (e: IllegalArgumentException) {
        MultiProtocolWriteOutcome.Error(e.message)
    } catch (e: IllegalStateException) {
        MultiProtocolWriteOutcome.Error(e.message)
    } catch (e: IOException) {
        MultiProtocolWriteOutcome.Error(e.message)
    }

    protected abstract fun read(io: I): UnifiedDecodedTag?
    protected abstract fun encodeAndWrite(io: I, config: MultiProtocolWriteConfig): MultiProtocolWriteOutcome
}
