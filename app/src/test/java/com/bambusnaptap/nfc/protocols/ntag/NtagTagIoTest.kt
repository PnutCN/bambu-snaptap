// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.ntag

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class NtagTagIoTest {
    @Test fun nxpCapacityIsPhysicalNotNdefSize() {
        val sizes = listOf(
            Triple(NtagChipType.NTAG213, 0x12, 0x0F),
            Triple(NtagChipType.NTAG215, 0x3E, 0x11),
            Triple(NtagChipType.NTAG216, 0x6D, 0x13),
        )
        for ((chip, cc, version) in sizes) {
            val page = byteArrayOf(0xE1.toByte(), 0x10, cc.toByte(), 0)
            assertEquals(chip, NtagChipType.fromCapabilityContainer(page))
            assertEquals(chip, NtagChipType.fromVersion(byteArrayOf(0, 4, 4, 2, 1, 0, version.toByte(), 3)))
            val io = FakeNtagTagIo(chip)
            io.connect()
            assertEquals("040102030405FE", io.uidHex)
            assertEquals(chip, io.detectChipType())
            io.memory[12] = 0
            assertEquals(chip, io.detectChipType())
        }
        assertEquals(listOf(144, 504, 888), sizes.map { it.first.userBytes })
        assertEquals(listOf(144, 496, 872), sizes.map { it.first.ndefBytes })
    }

    @Test fun rejectsWrongProductsMalformedCcAndUnsupportedChips() {
        for (version in listOf(
            byteArrayOf(0, 4, 3, 2, 1, 0, 0x0F, 3),
            byteArrayOf(0, 4, 4, 2, 1, 0, 0x0F),
            byteArrayOf(0, 4, 4, 2, 1, 0, 0x55, 3),
        )) assertEquals(NtagChipType.UNKNOWN, NtagChipType.fromVersion(version))
        assertEquals(NtagChipType.UNKNOWN, NtagChipType.fromCapabilityContainer(byteArrayOf(0, 0, 18, 0)))
        assertEquals(NtagChipType.ULTRALIGHT, NtagChipType.fromVersion(byteArrayOf(0, 4, 3, 1, 1, 0, 11, 3)))
        val io = FakeNtagTagIo(NtagChipType.UNKNOWN)
        io.connect()
        assertThrows(IllegalArgumentException::class.java) { io.writeUserMemory(4, byteArrayOf(1)) }
        assertEquals(0, io.writeCount)
    }

    @Test fun everyPageIncludingLastIsWritableButNothingOutsideUserAreaChanges() {
        for (chip in listOf(NtagChipType.NTAG213, NtagChipType.NTAG215, NtagChipType.NTAG216)) {
            val io = FakeNtagTagIo(chip)
            io.connect()
            val before = io.memory.copyOf()
            val bytes = ByteArray(chip.userBytes) { (it * 29).toByte() }
            io.writeUserMemory(4, bytes)
            assertEquals(chip.userPages.toList(), io.writtenPages)
            assertArrayEquals(bytes, io.readUserMemory(4, bytes.size))
            assertArrayEquals(before.copyOf(16), io.memory.copyOf(16))
            val end = 16 + chip.userBytes
            assertArrayEquals(before.copyOfRange(end, before.size), io.memory.copyOfRange(end, io.memory.size))
            assertThrows(IllegalArgumentException::class.java) { io.writeUserMemory(4, bytes + 1) }
            assertThrows(IllegalArgumentException::class.java) { io.writeUserMemory(3, byteArrayOf(1)) }
            assertThrows(IllegalArgumentException::class.java) { io.readUserMemory(4, Int.MAX_VALUE) }
            assertEquals(chip.userPages.count(), io.writeCount)
        }
    }

    @Test fun partialLastPagePreservesSuffixAndVerifiesIt() {
        val io = FakeNtagTagIo()
        io.connect()
        io.writePage(39, byteArrayOf(1, 2, 3, 4))
        io.writeUserMemory(38, byteArrayOf(9, 8, 7, 6, 5))
        assertArrayEquals(byteArrayOf(9, 8, 7, 6, 5, 2, 3, 4), io.readUserMemory(38, 8))
        io.corruptPage = 39
        assertThrows(IOException::class.java) { io.writeUserMemory(39, byteArrayOf(9, 8)) }
    }

    @Test fun lockedAndReadOnlyTagsAreNotReportedAsWritten() {
        val io = FakeNtagTagIo()
        io.connect()
        io.readOnly = true
        assertThrows(IOException::class.java) { io.writeUserMemory(4, ByteArray(4)) }
        io.readOnly = false
        io.lockPage(4)
        assertEquals(16, io.readPages(2)[2].toInt())
        assertThrows(IOException::class.java) { io.writeUserMemory(4, ByteArray(4)) }
        assertEquals(0, io.writeCount)
    }

    @Test fun preflightRejectsLaterLocksBeforeOverwritingAnyPage() {
        for (chip in listOf(NtagChipType.NTAG213, NtagChipType.NTAG215, NtagChipType.NTAG216)) {
            for (locked in listOf(15, chip.userPages.last)) {
                val io = FakeNtagTagIo(chip)
                io.connect()
                io.lockPage(locked)
                assertThrows(IOException::class.java) { io.writeUserMemory(4, ByteArray(chip.userBytes)) }
                assertEquals(0, io.writeCount)
                io.writeUserMemory(4, byteArrayOf(1, 2, 3, 4))
                assertEquals(1, io.writeCount)
            }
        }
    }
}
