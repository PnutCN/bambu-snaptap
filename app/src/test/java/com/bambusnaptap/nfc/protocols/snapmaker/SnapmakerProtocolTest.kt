// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.snapmaker

import com.bambusnaptap.nfc.FakeMifareTagIo
import com.bambusnaptap.nfc.MifareTagIo
import com.bambusnaptap.nfc.hexToBytes
import com.bambusnaptap.nfc.protocols.adapters.SnapmakerU1ProtocolAdapter
import com.bambusnaptap.nfc.toHexUpper
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SnapmakerProtocolTest {
    private val decoder = SnapmakerTagDecoder
    private fun blank() = FakeMifareTagIo(FakeMifareTagIo.SiliconProfile.STANDARD_BLANK_READONLY_BLOCK0)

    @Test fun independentPythonHmacVectorsForAllSectors() {
        val keys = SnapmakerHkdf.deriveKeys("AABBCCDD".hexToBytes())
        assertEquals(
            "2604A895D30811BBEA002E3931680B1C0619CB80DC2028BBBB3F3378C7E7D5E5" +
                "E41ED12E3EDF996F2DA60CE64A5B66C68ECEF4C0C797FA3064AAEDB3D0BA4970" +
                "E27B3C287CD171284DE4CE24ACD6E4113337891DD05946DB19B7E3585F0AB8A5",
            (0..15).joinToString("") { keys.keyA(it).toHexUpper() },
        )
        assertEquals(
            "4975902B33C890965622D86B772D05E3DA3BC07BAF66CF13C32CD1506093CE97" +
                "501FECEC7A8FCA5A2EC03800550FC39A3515378F4C349FCD02276470D033AA27" +
                "38906BDADE283287DDC1A1536ABF9C1AEB631B1DA71A441165C5CFBA3FB87CAD",
            (0..15).joinToString("") { keys.keyB(it).toHexUpper() },
        )
        keys.keyA(0).fill(0)
        assertEquals("2604A895D308", keys.keyA(0).toHexUpper())
        assertFalse(keys.keyB(0).contentEquals(SnapmakerHkdf.deriveKeys(ByteArray(4)).keyB(0)))
        assertThrows(IllegalArgumentException::class.java) { SnapmakerHkdf.deriveKeys(ByteArray(7)) }
    }

    private fun fixture(): ByteArray {
        // Use absolute offsets from the firmware map, independent of Data48 calculations.
        val dump = ByteArray(1024)
        blank().rawBlock(0).copyInto(dump)
        "Snapmaker".toByteArray().copyInto(dump, 16)
        "Factory".toByteArray().copyInto(dump, 32)
        val buf = ByteBuffer.wrap(dump).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(64)
        for (field in listOf(0x1234, 1, 4, 257)) buf.putShort(field.toShort())
        dump[72] = 5
        dump[73] = 0x40
        "FF6A13000102FF00FF123456CCBBAA".hexToBytes().copyInto(dump, 80)
        buf.putInt(96, 0xFEDCBA98.toInt())
        buf.position(128)
        for (field in listOf(175, 1000, 330)) buf.putShort(field.toShort())
        buf.position(144)
        for (field in listOf(55, 8, 260, 190, 2, 60, 225, 215)) buf.putShort(field.toShort())
        "20250102".toByteArray().copyInto(dump, 160)
        buf.putShort(168, 3)
        for (i in 192..1023) dump[i] = (i * 13).toByte()
        return dump
    }

    private fun preload(dump: ByteArray, derived: Boolean = true): FakeMifareTagIo {
        val io = blank()
        val keys = SnapmakerHkdf.deriveKeys(io.uid)
        io.connect()
        for (s in 0..15) {
            assertTrue(io.authenticateSectorWithKeyA(s, ByteArray(6) { -1 }))
            for (b in 0..2) {
                val block = s * 4 + b
                if (block != 0) io.writeBlock(block, dump.copyOfRange(block * 16, block * 16 + 16))
            }
            if (derived) io.writeBlock(4 * s + 3, keys.keyA(s) + "87878769".hexToBytes() + keys.keyB(s))
        }
        io.close()
        io.clearHistoryAndFaults()
        return io
    }

    @Test fun readsAllMetadataAndPreservesDataAndSignatureWithoutWrites() {
        val io = preload(fixture())
        val before = io.snapshotAllBytes()
        val result = decoder.probeAndRead(io) as SnapmakerReadResult.Success
        assertTrue(result.usesDerivedKeys)
        assertEquals(48, io.readAttemptCount)
        assertTrue(io.writeHistory.isEmpty())
        assertArrayEquals(before, io.snapshotAllBytes())
        assertArrayEquals(before, result.backup.firmwareDump())
        val bytes = result.backup.data48()
        assertEquals(768, bytes.size)
        assertEquals(256, result.backup.signatureBytes().size)
        assertEquals(result.data, decoder.decode(bytes))
        for (sector in 0..15) {
            assertArrayEquals(
                before.copyOfRange(sector * 64, sector * 64 + 48),
                bytes.copyOfRange(sector * 48, sector * 48 + 48),
            )
        }
        bytes.fill(0)
        assertArrayEquals(before, result.backup.firmwareDump())
        with(result.data) {
            assertEquals("AABBCCDD", uidHex)
            assertEquals("Snapmaker", vendor)
            assertEquals("Factory", manufacturer)
            assertEquals(0x1234, version)
            assertEquals("PLA", mainType)
            assertEquals("Silk", subType)
            assertEquals(257, tray)
            assertEquals(listOf("FF6A13", "000102", "FF00FF", "123456", "CCBBAA"), colorsRgb)
            assertEquals(191, alpha)
            assertEquals(0xFEDCBA98L, sku)
            assertEquals(1.75, diameterMm, 0.0)
            assertEquals(1000, weightG)
            assertEquals(330, lengthMeters)
            assertEquals(listOf(55, 8, 260, 190, 2, 60, 225, 215), listOf(
                dryingTempC, dryingTimeHours, maxHotendC, minHotendC, bedType,
                bedTempC, firstLayerTempC, otherLayerTempC,
            ))
            assertEquals("20250102", manufactureDate)
            assertEquals(3, rsaKeyVersion)
            assertEquals(SnapmakerSignature.INVALID, signature)
            assertTrue(stockFirmwareReadOnly)
        }
    }

    @Test fun unsignedDefaultKeyAndUnknownSignatureVersionsStayReadOnly() {
        val dump = fixture()
        dump.fill(0, 640)
        dump[72] = 1
        val io = preload(dump, derived = false)
        val result = decoder.probeAndRead(io) as SnapmakerReadResult.Success
        assertFalse(result.usesDerivedKeys)
        assertEquals(1, io.reconnectCallCount)
        assertEquals(SnapmakerSignature.ABSENT, result.data.signature)
        assertTrue(result.data.stockFirmwareReadOnly)
        assertEquals(listOf("FF6A13"), result.data.colorsRgb)
        assertTrue(io.writeHistory.isEmpty())
        dump[640] = 1
        for (version in 0..10) {
            dump[168] = version.toByte()
            val data = decoder.decode(SnapmakerBackup.fromSectorDump(dump).data48())
            assertEquals(if (version == 10) SnapmakerSignature.UNKNOWN_KEY else SnapmakerSignature.INVALID, data.signature)
            val tag = checkNotNull(SnapmakerU1ProtocolAdapter.inspectIo(preload(dump)))
            assertTrue(tag.ecosystem.isReadOnlyOnStockFirmware)
            assertEquals(if (version == 10) "UNKNOWN" else "INVALID", tag.extraFields["rsaSignature"])
        }
    }

    @Test fun malformedMetadataStillAllowsBackupOnDerivedTags() {
        val dump = fixture()
        dump[72] = 6
        val io = preload(dump)
        val result = decoder.probeAndRead(io) as SnapmakerReadResult.Error
        assertEquals(SnapmakerFailure.INVALID_DATA, result.reason)
        assertArrayEquals(SnapmakerBackup.fromSectorDump(dump).data48(), result.backup!!.data48())
        assertThrows(IllegalArgumentException::class.java) { decoder.decode(ByteArray(767)) }
        assertThrows(IllegalArgumentException::class.java) { SnapmakerBackup.fromSectorDump(ByteArray(768)) }
        for (offset in listOf(16, 32, 72, 160)) {
            val corrupt = fixture().also { it[offset] = -1 }
            assertThrows(IllegalArgumentException::class.java) {
                decoder.decode(SnapmakerBackup.fromSectorDump(corrupt).data48())
            }
        }
    }

    @Test fun noPartialBackupOnRfLossOrAuthFailure() {
        val io = preload(fixture())
        io.failReadOnAttemptNumber = 48
        val error = decoder.probeAndRead(io) as SnapmakerReadResult.Error
        assertEquals(SnapmakerFailure.IO, error.reason)
        assertNull(error.backup)
        io.preloadSectorFactoryBlank(12)
        val failed = decoder.probeAndRead(io) as SnapmakerReadResult.Error
        assertEquals(SnapmakerFailure.AUTH_FAILED, failed.reason)
        assertEquals(12, failed.sector)
        assertNull(failed.backup)
        val unsupported = object : MifareTagIo by io { override val isClassic1K = false }
        assertEquals(SnapmakerFailure.UNSUPPORTED, (decoder.probeAndRead(unsupported) as SnapmakerReadResult.Error).reason)
        assertTrue(io.writeHistory.isEmpty())
    }
}
