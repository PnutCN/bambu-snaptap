// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.adapters

import android.nfc.NfcAdapter
import com.bambusnaptap.nfc.FakeMifareTagIo
import com.bambusnaptap.nfc.NfcController
import com.bambusnaptap.nfc.NfcTagEvent
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteConfig
import com.bambusnaptap.nfc.protocols.MultiProtocolWriteOutcome
import com.bambusnaptap.nfc.protocols.PrinterEcosystem
import com.bambusnaptap.nfc.protocols.ProtocolAdapter
import com.bambusnaptap.nfc.protocols.ProtocolAdapterRegistry
import com.bambusnaptap.nfc.protocols.ProtocolHandler
import com.bambusnaptap.nfc.protocols.nfcv.FakeNfcVTagIo
import com.bambusnaptap.nfc.protocols.ntag.FakeNtagTagIo
import com.bambusnaptap.nfc.protocols.ntag.NtagChipType
import com.bambusnaptap.nfc.protocols.ntag.NtagTagIo
import com.bambusnaptap.nfc.protocols.openprinttag.OpenPrintTagEngine
import com.bambusnaptap.nfc.protocols.opentag3d.sampleVariant
import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ProtocolAdaptersIntegrationTest {
    private fun classic() = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.STANDARD_BLANK_READONLY_BLOCK0)
    private fun config(adapter: ProtocolAdapter) = MultiProtocolWriteConfig(adapter.ecosystem, sampleVariant, 500)

    private fun assertConfirmation(uid: String, result: MultiProtocolWriteOutcome) {
        val pending = result as MultiProtocolWriteOutcome.RequiresOverwriteConfirmation
        assertEquals(uid, pending.uidHex)
        assertTrue(pending.existingSummary.isNotBlank())
    }

    @Test fun everyType2WriterProtectsForeignRecordsAndRequiresExplicitOverwrite() {
        for (adapter in listOf(AnycubicAceProtocolAdapter, ElegooProtocolAdapter, OpenTag3DProtocolAdapter,
            OpenSpoolProtocolAdapter, TigerTagProtocolAdapter)) {
            val io = FakeNtagTagIo(NtagChipType.NTAG215)
            val original = if (adapter == OpenTag3DProtocolAdapter) AnycubicAceProtocolAdapter else OpenTag3DProtocolAdapter
            assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex), original.writeIo(io, config(original)))
            val snapshot = io.memory.copyOf()
            io.writtenPages.clear()
            assertConfirmation(io.uidHex, adapter.writeIo(io, config(adapter)))
            assertEquals(0, io.writeCount)
            assertArrayEquals(snapshot, io.memory)
            val confirmed = config(adapter).copy(allowOverwriteNonBlank = true)
            assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex), adapter.writeIo(io, confirmed))
            assertTrue(io.writeCount > 0)
            assertEquals(adapter.ecosystem, adapter.inspectIo(io)?.ecosystem)
        }
    }

    @Test fun nonzeroLastUserByteAndFailedPreflightPreventWrites() {
        val io = FakeNtagTagIo(NtagChipType.NTAG216)
        io.memory[16 + io.chip.userBytes - 1] = 1
        val adapter = AnycubicAceProtocolAdapter
        assertConfirmation(io.uidHex, adapter.writeIo(io, config(adapter)))
        val broken = object : NtagTagIo by io {
            override fun readUserMemory(startPage: Int, byteCount: Int): ByteArray = throw IOException("lost")
        }
        assertTrue(adapter.writeIo(broken, config(adapter)) is MultiProtocolWriteOutcome.Error)
        assertEquals(0, io.writeCount)
    }

    @Test fun type5RefusesForeignNdefUntilConfirmed() {
        val adapter = OpenPrintTagProtocolAdapter
        val io = FakeNfcVTagIo()
        io.use {
            it.connect()
            it.writeNdef(byteArrayOf(0xD1.toByte(), 1, 4, 0x54, 2, 0x65, 0x6E, 0x41))
        }
        io.writes.clear()
        val snapshot = io.memory.copyOf()
        assertConfirmation(io.uidHex, adapter.writeIo(io, config(adapter)))
        assertTrue(io.writes.isEmpty())
        assertArrayEquals(snapshot, io.memory)
        assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex),
            adapter.writeIo(io, config(adapter).copy(allowOverwriteNonBlank = true)))
        assertTrue(io.writes.isNotEmpty())
        assertEquals("PLA", adapter.inspectIo(io)?.materialType)
    }

    @Test fun classicWritersCheckEveryTargetBlockBeforeChangingData() {
        for (adapter in listOf(CrealityCfsProtocolAdapter, QidiBoxProtocolAdapter)) {
            for (block in 4..(if (adapter == CrealityCfsProtocolAdapter) 6 else 4)) {
                val io = classic()
                io.connect()
                assertTrue(io.authenticateSectorWithKeyA(1, ByteArray(6) { -1 }))
                io.writeBlock(block, ByteArray(16) { -1 })
                io.close()
                io.clearHistoryAndFaults()
                val uid = io.uid.toHexUpper()
                assertConfirmation(uid, adapter.writeIo(io, config(adapter)))
                assertEquals(0, io.writeAttemptCount)
                assertEquals(MultiProtocolWriteOutcome.Success(uid),
                    adapter.writeIo(io, config(adapter).copy(allowOverwriteNonBlank = true)))
                assertTrue(io.writeAttemptCount > 0)
                io.clearHistoryAndFaults()
                assertConfirmation(uid, adapter.writeIo(io, config(adapter)))
                assertEquals(0, io.writeAttemptCount)
            }
        }
    }

    @Test fun allEightWritersCheckSessionAgainAfterReadingAndBeforeWriting() {
        fun cancelled(adapter: ProtocolAdapter) = config(adapter).copy(beforeFirstWrite = { error("closed") })
        for (adapter in listOf(AnycubicAceProtocolAdapter, ElegooProtocolAdapter, OpenTag3DProtocolAdapter,
            OpenSpoolProtocolAdapter, TigerTagProtocolAdapter)) {
            val io = FakeNtagTagIo(NtagChipType.NTAG215)
            assertEquals(MultiProtocolWriteOutcome.Error("closed"), adapter.writeIo(io, cancelled(adapter)))
            assertEquals(0, io.writeCount)
        }
        for (adapter in listOf(CrealityCfsProtocolAdapter, QidiBoxProtocolAdapter)) {
            val io = classic()
            assertEquals(MultiProtocolWriteOutcome.Error("closed"), adapter.writeIo(io, cancelled(adapter)))
            assertEquals(0, io.writeAttemptCount)
        }
        val io = FakeNfcVTagIo()
        assertEquals(MultiProtocolWriteOutcome.Error("closed"),
            OpenPrintTagProtocolAdapter.writeIo(io, cancelled(OpenPrintTagProtocolAdapter)))
        assertTrue(io.writes.isEmpty())
    }

    @Test fun unavailableSessionReportsInspectionMissAndWriteError() {
        val adapter = object : RawProtocolAdapter<Unit>(PrinterEcosystem.OPEN_PRINT_TAG, { Unit }) {
            override fun read(io: Unit): Nothing = error("disconnected")
            override fun encodeAndWrite(io: Unit, config: MultiProtocolWriteConfig): Nothing = error("disconnected")
        }
        assertNull(adapter.inspectIo(Unit))
        assertEquals(MultiProtocolWriteOutcome.Error("disconnected"), adapter.writeIo(Unit, config(adapter)))
    }

    @Test fun bootstrapPreservesAmsAndRegistersEveryProtocolOnce() {
        val registry = ProtocolAdapterRegistry()
        ProtocolAdapterBootstrap.registerAll(registry)
        val first = PrinterEcosystem.entries.associateWith { registry[it] }
        ProtocolAdapterBootstrap.registerAll(registry)
        assertEquals(10, first.size)
        assertSame(ProtocolHandler.Ams, registry[PrinterEcosystem.fromId(null)])
        for ((ecosystem, handler) in first) {
            assertTrue(registry.isRegistered(ecosystem))
            assertSame(handler, registry[ecosystem])
            assertEquals(ecosystem, handler?.ecosystem)
            if (handler != ProtocolHandler.Ams) assertTrue(handler is ProtocolAdapter)
        }
    }

    @Test fun rawReadersSkipNdefAndUseOnlyTheSelectedRadio() {
        for (ecosystem in PrinterEcosystem.entries) {
            val radio = if (ecosystem == PrinterEcosystem.OPEN_PRINT_TAG) NfcAdapter.FLAG_READER_NFC_V
                else NfcAdapter.FLAG_READER_NFC_A
            assertEquals(
                radio or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
                NfcController.readerFlags(ecosystem.chipFamily),
            )
        }
    }

    @Test fun classicHardwareDetectionRejectsType2AndOtherAtqaValues() {
        assertTrue(NfcController.looksLikeClassic1K(byteArrayOf(4, 0), 8))
        assertTrue(NfcController.looksLikeClassic1K(byteArrayOf(4, 0), 0x88))
        assertFalse(NfcController.looksLikeClassic1K(byteArrayOf(4, 0), 0))
        assertFalse(NfcController.looksLikeClassic1K(byteArrayOf(0, 4), 8))
        assertFalse(NfcController.looksLikeClassic1K(null, 8))
    }

    @Test fun rawAndAmsDispatchShareBusyGuardDuringSuspension() = runTest {
        val controller = NfcController(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        assertTrue(controller.dispatchTag({ "raw" }) { gate.await() })
        testScheduler.runCurrent()
        val ams = { NfcTagEvent.UnsupportedTagDetected("00", emptyList()) }
        assertFalse(controller.dispatchTag(ams) {})
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertTrue(controller.dispatchTag(ams) {})
        testScheduler.advanceUntilIdle()
    }

    @Test fun bridgeReportsPhysicalCapacityAndReadsFinalPagesWithoutRollover() {
        for ((chip, size) in mapOf(
            NtagChipType.ULTRALIGHT to 48, NtagChipType.NTAG213 to 144,
            NtagChipType.NTAG215 to 504, NtagChipType.NTAG216 to 888,
        )) {
            val io = FakeNtagTagIo(chip)
            NtagPageTagIoBridge.withConnection(io) { pages ->
                assertEquals(size, pages.maxUserBytes())
                val last = chip.userPages.last
                assertArrayEquals(ByteArray(4), pages.readPage(last))
                val data = byteArrayOf(0x11, 2, 3, 4)
                pages.writePage(last, data)
                assertArrayEquals(data, pages.readPage(last))
                assertArrayEquals(ByteArray(4), pages.readPage(last - 1))
                assertThrows(IllegalArgumentException::class.java) { pages.writePage(last + 1, data) }
                assertThrows(IllegalArgumentException::class.java) { pages.writePage(4, ByteArray(3)) }
                assertThrows(IllegalArgumentException::class.java) { pages.readPage(3) }
                assertEquals(listOf(last), io.writtenPages)
            }
            assertThrows(IllegalStateException::class.java) { io.readPages(4) }
        }
    }

    @Test fun bridgeCachesFourPagesSlicesDefensivelyAndInvalidatesOnWrite() {
        val io = FakeNtagTagIo()
        val reads = mutableListOf<Int>()
        val counted = object : NtagTagIo by io {
            override fun readPages(startPage: Int): ByteArray {
                reads += startPage
                return io.readPages(startPage)
            }
        }
        for (i in 16..31) io.memory[i] = i.toByte()
        NtagPageTagIoBridge.withConnection(counted) { pages ->
            pages.readPage(4).fill(0)
            for (page in 4..7) assertArrayEquals(ByteArray(4) { (page * 4 + it).toByte() }, pages.readPage(page))
            assertEquals(listOf(4), reads)
            pages.writePage(6, ByteArray(4))
            assertArrayEquals(ByteArray(4), pages.readPage(6))
            assertEquals(listOf(4, 6), reads)
        }
    }

    @Test fun bridgeClosesOnConnectionFailureAndPreservesOriginalError() {
        var closed = false
        val broken = object : NtagTagIo by FakeNtagTagIo() {
            override fun connect() = throw IOException("connect")
            override fun close() {
                closed = true
                throw IOException("close")
            }
        }
        val error = assertThrows(IOException::class.java) { NtagPageTagIoBridge.withConnection(broken) {} }
        assertTrue(closed)
        assertEquals("connect", error.message)
    }

    @Test fun openTag3DRejects213BeforeWritingAndRoundTripsLargerTags() {
        val adapter = OpenTag3DProtocolAdapter
        val small = FakeNtagTagIo()
        assertEquals(MultiProtocolWriteOutcome.UnsupportedChipForProtocol, adapter.writeIo(small, config(adapter)))
        assertTrue(small.writtenPages.isEmpty())
        assertNull(adapter.inspectIo(small))
        for (chip in listOf(NtagChipType.NTAG215, NtagChipType.NTAG216)) {
            val io = FakeNtagTagIo(chip)
            assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex), adapter.writeIo(io, config(adapter)))
            val decoded = checkNotNull(adapter.inspectIo(io))
            assertEquals(PrinterEcosystem.OPEN_TAG_3D, decoded.ecosystem)
            assertEquals("PLA Silk", decoded.detailedType)
            assertEquals(sampleVariant.colorsRgba, decoded.colorHexes)
            assertEquals(500, decoded.spoolWeightG)
            assertEquals(1.75, decoded.diameterMm)
            assertEquals(55, decoded.bedTempC)
        }
    }

    @Test fun openSpoolRoundTripsCompactTextAndLargerMimeWithoutInventingWeight() {
        val adapter = OpenSpoolProtocolAdapter
        for (chip in listOf(NtagChipType.NTAG213, NtagChipType.NTAG215)) {
            val io = FakeNtagTagIo(chip)
            assertNull(adapter.inspectIo(io))
            assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex), adapter.writeIo(io, config(adapter)))
            val decoded = checkNotNull(adapter.inspectIo(io))
            assertEquals("PLA", decoded.materialType)
            assertEquals(listOf("0078BF"), decoded.colorHexes)
            assertEquals(190, decoded.minHotendC)
            assertEquals(230, decoded.maxHotendC)
            assertNull(decoded.spoolWeightG)
            assertNull(TigerTagProtocolAdapter.inspectIo(io))
        }
    }

    @Test fun tigerTagRoundTripsTwoColorsAndCatalogWeight() {
        val adapter = TigerTagProtocolAdapter
        val io = FakeNtagTagIo()
        val write = config(adapter).copy(customWeightG = null)
        assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex), adapter.writeIo(io, write))
        val decoded = checkNotNull(adapter.inspectIo(io))
        assertEquals(listOf("0078BFAA", "AA5544"), decoded.colorHexes)
        assertEquals(750, decoded.spoolWeightG)
        assertEquals("Bambu Lab", decoded.brandName)
        assertEquals(1.75, decoded.diameterMm)
        assertNull(decoded.filamentLengthM)
    }

    @Test fun lockedPagesAbortBeforeFirstWriteAndCorruptReadbackFails() {
        val adapter = TigerTagProtocolAdapter
        for (page in listOf(4, 20)) {
            val locked = FakeNtagTagIo().apply { lockPage(page) }
            assertTrue(adapter.writeIo(locked, config(adapter)) is MultiProtocolWriteOutcome.Error)
            assertEquals(0, locked.writeCount)
        }
        val broken = FakeNtagTagIo().apply { corruptPage = 12 }
        assertTrue(adapter.writeIo(broken, config(adapter)) is MultiProtocolWriteOutcome.Error)
        assertThrows(IllegalStateException::class.java) { broken.readPages(4) }
    }

    @Test fun crealityPreservesFactoryTrailerAndSharesDualSerial() {
        val adapter = CrealityCfsProtocolAdapter
        val write = config(adapter).copy(serialNumber = "spool-abc", dualTagCount = 2, customWeightG = 750)
        val serials = List(2) {
            val io = classic()
            val trailer = io.rawBlock(7)
            assertNull(adapter.inspectIo(io))
            assertEquals(MultiProtocolWriteOutcome.Success(io.uid.toHexUpper()), adapter.writeIo(io, write))
            assertArrayEquals(trailer, io.rawBlock(7))
            val decoded = checkNotNull(adapter.inspectIo(io))
            assertEquals("Creality", decoded.brandName)
            assertEquals("CR-Silk", decoded.detailedType)
            assertEquals(750, decoded.spoolWeightG)
            assertEquals(247.0, decoded.filamentLengthM)
            assertEquals(listOf("0078BF"), decoded.colorHexes)
            assertEquals(240, decoded.maxHotendC)
            assertEquals("105001", decoded.extraFields["materialId"])
            assertEquals("false", decoded.extraFields["encrypted"])
            checkNotNull(decoded.serialOrTrayId)
        }
        assertEquals(1, serials.distinct().size)
        assertTrue(serials.first().matches(Regex("[0-9]{6}")))
    }

    @Test fun qidiMatchesPaletteWithoutInventingTemperatures() {
        val adapter = QidiBoxProtocolAdapter
        val io = classic()
        assertNull(adapter.inspectIo(io))
        assertEquals(MultiProtocolWriteOutcome.Success(io.uid.toHexUpper()), adapter.writeIo(io, config(adapter)))
        val decoded = checkNotNull(adapter.inspectIo(io))
        assertEquals("PLA Silk", decoded.materialType)
        assertEquals("4", decoded.extraFields["materialCode"])
        assertEquals(6, decoded.colorHexes.single().length)
        assertNull(decoded.minHotendC)
        assertNull(decoded.spoolWeightG)
        assertNull(CrealityCfsProtocolAdapter.inspectIo(io))
    }

    @Test fun qidiMissingMaterialReturnsAnErrorWithoutWriting() {
        val adapter = QidiBoxProtocolAdapter
        val io = classic()
        val unsupported = sampleVariant.copy(category = "PEEK", material = "PEEK")
        val outcome = adapter.writeIo(io, config(adapter).copy(variant = unsupported))
        assertEquals(MultiProtocolWriteOutcome.Error("No matching QIDI material"), outcome)
        assertTrue(io.writeHistory.isEmpty())
    }

    @Test fun snapmakerAlwaysReadOnlyAndReportsUnsignedTag() {
        val io = classic()
        io.connect()
        for (sector in 0..1) {
            assertTrue(io.authenticateSectorWithKeyA(sector, ByteArray(6) { -1 }))
            if (sector == 0) io.writeBlock(1, "Snapmaker".encodeToByteArray().copyOf(16))
            else io.writeBlock(4, byteArrayOf(1, 0, 1, 0, 4, 0, 7, 0, 1).copyOf(16))
        }
        io.close()
        io.clearHistoryAndFaults()
        val adapter = SnapmakerU1ProtocolAdapter
        val decoded = checkNotNull(adapter.inspectIo(io))
        assertTrue(decoded.ecosystem.isReadOnlyOnStockFirmware)
        assertEquals("PLA Silk", decoded.detailedType)
        assertEquals("7", decoded.serialOrTrayId)
        assertEquals("UNSIGNED", decoded.extraFields["rsaSignature"])
        assertSame(MultiProtocolWriteOutcome.ReadOnlyStockProtocol, adapter.writeIo(io, config(adapter)))
        assertTrue(io.writeHistory.isEmpty())
    }

    @Test fun anycubicAndElegooRoundTripProfileAndCustomWeight() {
        for (adapter in listOf(AnycubicAceProtocolAdapter, ElegooProtocolAdapter)) {
            val io = FakeNtagTagIo()
            assertNull(adapter.inspectIo(io))
            assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex), adapter.writeIo(io, config(adapter)))
            val decoded = checkNotNull(adapter.inspectIo(io))
            assertEquals(adapter.ecosystem, decoded.ecosystem)
            assertEquals(io.uidHex, decoded.uidHex)
            assertEquals("PLA Silk", decoded.detailedType ?: decoded.materialType)
            assertEquals(listOf(sampleVariant.primaryRgbaHex), decoded.colorHexes)
            assertEquals(500, decoded.spoolWeightG)
            assertEquals(190, decoded.minHotendC)
            assertEquals(55, decoded.bedTempC)
            assertTrue(decoded.extraFields.isNotEmpty())
        }
    }

    @Test fun openPrintTagTracksConsumptionAndActualRemainingAcrossSessions() {
        val adapter = OpenPrintTagProtocolAdapter
        val io = FakeNfcVTagIo()
        assertNull(adapter.inspectIo(io))
        for (remaining in listOf(375, 0, null)) {
            val write = config(adapter).copy(remainingWeightG = remaining, allowOverwriteNonBlank = io.writes.isNotEmpty())
            assertEquals(MultiProtocolWriteOutcome.Success(io.uidHex), adapter.writeIo(io, write))
            assertThrows(IllegalStateException::class.java) { io.getSystemInfo() }
            io.use {
                it.connect()
                assertEquals((500 - (remaining ?: 500)).toFloat(), OpenPrintTagEngine.probeAndRead(it).consumedGrams)
            }
            val decoded = checkNotNull(adapter.inspectIo(io))
            assertEquals(remaining ?: 500, decoded.remainingWeightG)
            assertEquals(500, decoded.spoolWeightG)
            assertEquals(sampleVariant.colorsRgba, decoded.colorHexes)
            assertEquals("PLA", decoded.materialType)
            assertEquals(1.75, decoded.diameterMm)
            assertEquals(230, decoded.maxHotendC)
            assertThrows(IllegalStateException::class.java) { io.getSystemInfo() }
        }
    }

    @Test fun openPrintTagRejectsExcessRemainingAndClosesOnVerificationFailure() {
        val adapter = OpenPrintTagProtocolAdapter
        val io = FakeNfcVTagIo()
        val invalid = config(adapter).copy(customWeightG = null, remainingWeightG = 751)
        assertTrue(adapter.writeIo(io, invalid) is MultiProtocolWriteOutcome.Error)
        assertTrue(io.writes.isEmpty())
        io.dropWrites = true
        assertTrue(adapter.writeIo(io, config(adapter)) is MultiProtocolWriteOutcome.Error)
        assertThrows(IllegalStateException::class.java) { io.getSystemInfo() }
    }
}
