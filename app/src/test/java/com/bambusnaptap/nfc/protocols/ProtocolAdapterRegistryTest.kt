// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols

import android.nfc.Tag
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.ui.write.ProtocolWrite
import com.bambusnaptap.ui.write.TapWriteStage
import com.bambusnaptap.ui.write.TapWriteUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolAdapterRegistryTest {
    private val variant = FilamentVariant(
        id = "v", category = "PLA", material = "PLA", nameEn = "White", nameZh = "白",
        colorsRgba = listOf("FFFFFFFF"), colorsLab = emptyList(),
    )

    @Test
    fun protocolIdsAndCapabilities() {
        assertEquals(10, PrinterEcosystem.entries.map { it.id }.distinct().size)
        assertSame(PrinterEcosystem.AMS_COMPATIBLE, PrinterEcosystem.fromId(null))
        PrinterEcosystem.entries.forEach { assertSame(it, PrinterEcosystem.fromId(it.id)) }
        assertEquals(
            listOf(PrinterEcosystem.AMS_COMPATIBLE, PrinterEcosystem.CREALITY_CFS),
            PrinterEcosystem.entries.filter { it.supportsDualTag },
        )
        assertSame(PrinterEcosystem.AMS_COMPATIBLE, PrinterEcosystem.entries.single { it.requiresUidChange })
        assertSame(PrinterEcosystem.OPEN_PRINT_TAG, PrinterEcosystem.entries.single { it.supportsRemainingWeight })
        assertSame(PrinterEcosystem.SNAPMAKER_U1, PrinterEcosystem.entries.single { it.isReadOnlyOnStockFirmware })
        assertEquals(6, PrinterEcosystem.entries.count { !it.requiresMifareClassic })
        assertFalse(PrinterEcosystem.ANYCUBIC_ACE.requiresMifareClassic)
        assertFalse(PrinterEcosystem.OPEN_PRINT_TAG.requiresMifareClassic)
    }

    private class Stub(override val ecosystem: PrinterEcosystem) : ProtocolAdapter {
        override suspend fun inspect(tag: Tag): UnifiedDecodedTag? = null
        override suspend fun write(tag: Tag, config: MultiProtocolWriteConfig) = MultiProtocolWriteOutcome.Success("ABCD")
    }

    @Test
    fun builtInAmsCannotBeReplacedAndPluginsAreIndependent() {
        val registry = ProtocolAdapterRegistry()
        assertSame(ProtocolHandler.Ams, registry[PrinterEcosystem.AMS_COMPATIBLE])
        assertNull(registry[PrinterEcosystem.OPEN_SPOOL])
        val adapter = Stub(PrinterEcosystem.OPEN_SPOOL)
        registry.register(adapter)
        assertTrue(registry.isRegistered(adapter.ecosystem))
        assertSame(adapter, registry[adapter.ecosystem])
        assertNull(registry[PrinterEcosystem.OPEN_PRINT_TAG])
        assertThrows(IllegalArgumentException::class.java) { registry.register(adapter) }
        assertThrows(IllegalArgumentException::class.java) { registry.register(Stub(PrinterEcosystem.AMS_COMPATIBLE)) }
    }

    @Test
    fun weightsAndDualTagSwitching() {
        val config = MultiProtocolWriteConfig(PrinterEcosystem.OPEN_PRINT_TAG, variant, 750, 0)
        assertThrows(IllegalArgumentException::class.java) { config.copy(remainingWeightG = 751) }
        assertThrows(IllegalArgumentException::class.java) { config.copy(dualTagCount = 2) }
        assertThrows(IllegalArgumentException::class.java) { config.copy(ecosystem = PrinterEcosystem.OPEN_SPOOL) }
        val session = ProtocolWrite(count = 2)
        assertTrue(session.copy(remaining = "0").validWeight)
        assertFalse(session.copy(weight = "").validWeight)
        assertFalse(session.copy(remaining = "1001").validWeight)
        val before = TapWriteUiState(stage = TapWriteStage.READY_TO_TAP, protocolWrite = session)
        assertTrue(before.canSwitchConfigBeforeFirstWrite)
        assertFalse(before.copy(protocolWrite = session.copy(uids = listOf("ABCD"))).canSwitchConfigBeforeFirstWrite)
        assertFalse(before.copy(stage = TapWriteStage.TEAR_RECOVERY).canSwitchConfigBeforeFirstWrite)
        assertFalse(before.copy(stage = TapWriteStage.WRITING).canSwitchConfigBeforeFirstWrite)
    }
}
