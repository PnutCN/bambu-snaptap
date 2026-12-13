// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.nfcv

import com.bambusnaptap.nfc.hexToBytes
import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class NfcVTagIoTest {
    @Test fun addressedFramesRespectOptionalSystemInfoFields() {
        val uid = "01020304050604E0".hexToBytes()
        val frames = mutableListOf<String>()
        val iso = Iso15693(uid) {
            frames += it.toHexUpper()
            when (it[1].toInt()) {
                0x2b -> byteArrayOf(0, 15) + uid + "AABB4F0301".hexToBytes()
                0x20 -> "0011223344".hexToBytes()
                else -> byteArrayOf(0)
            }
        }
        assertEquals(NfcVSystemInfo(80, 4), iso.info())
        assertArrayEquals("11223344".hexToBytes(), iso.read(79))
        iso.write(1, byteArrayOf(1, 2, 3, 4))
        assertEquals(listOf("222B01020304050604E0", "222001020304050604E04F",
            "222101020304050604E00101020304"), frames)
        assertThrows(IllegalArgumentException::class.java) { iso.read(80) }
        assertThrows(IllegalArgumentException::class.java) { iso.write(0, byteArrayOf(0)) }
    }

    @Test fun unaddressedFallbackAllowsInspectionButNeverEmitsWrite() {
        val uid = "01020304050604E0".hexToBytes()
        val commands = mutableListOf<String>()
        val iso = Iso15693(uid) {
            commands += it.toHexUpper()
            when (it.toHexUpper()) {
                "022B" -> byteArrayOf(0, 4) + uid + byteArrayOf(1, 3)
                "022000", "022001" -> ByteArray(5)
                else -> byteArrayOf(1, 1)
            }
        }
        val io = object : NfcVTagIo {
            override val uidBytes = uid
            override fun connect() = iso.reset()
            override fun close() = Unit
            override fun getSystemInfo() = iso.info()
            override fun readSingleBlock(blockIndex: Int) = iso.read(blockIndex)
            override fun writeSingleBlock(blockIndex: Int, data: ByteArray) = iso.write(blockIndex, data)
        }
        io.connect()
        assertThrows(IOException::class.java) { io.writeSingleBlock(0, ByteArray(4)) }
        assertTrue(commands.isEmpty())
        assertArrayEquals(ByteArray(8), io.readAllMemory())
        val failure = assertThrows(IOException::class.java) { io.writeSingleBlock(0, ByteArray(4)) }
        assertEquals("Tag requires addressed ISO 15693 mode for safe writing", failure.message)
        assertEquals(listOf("222B${uid.toHexUpper()}", "202B${uid.toHexUpper()}", "022B", "022000", "022001"), commands)
    }

    @Test fun addressedModeSurvivesReadFallbackButNeverReconnectOrWriteTimeout() {
        val uid = "01020304050604E0".hexToBytes()
        val writes = mutableListOf<String>()
        var addressed = true
        val iso = Iso15693(uid) {
            when {
                it[1].toInt() == 0x21 -> {
                    writes += it.toHexUpper()
                    throw IOException("timeout")
                }
                it[1].toInt() == 0x2b && it[0].toInt() == (if (addressed) 0x20 else 2) ->
                    byteArrayOf(0, 4) + uid + byteArrayOf(1, 3)
                it.toHexUpper() == "022000" -> ByteArray(5)
                else -> byteArrayOf(1, 1)
            }
        }
        assertEquals(4, iso.read(0).size)
        assertThrows(IOException::class.java) { iso.write(0, ByteArray(4)) }
        addressed = false
        iso.reset()
        assertEquals(4, iso.read(0).size)
        assertThrows(IOException::class.java) { iso.write(0, ByteArray(4)) }
        assertEquals(listOf("202101020304050604E00000000000"), writes)
    }

    @Test fun unsupportedInfoUsesCc() {
        val iso = Iso15693(ByteArray(8)) {
            if (it[1] == 0x20.toByte() && it.last().toInt() < 80) "00E1402801".hexToBytes()
            else byteArrayOf(1, 1)
        }
        assertEquals(NfcVSystemInfo(80), iso.info())
    }

    @Test fun shortAndExtendedTlvWithDifferentBlockSizes() {
        for (blockSize in listOf(4, 8)) {
            val io = FakeNfcVTagIo(NfcVSystemInfo(320 / blockSize, blockSize))
            io.connect()
            assertEquals("01020304050604E0", io.uidHex)
            for (size in listOf(1, 254, 255, 307)) {
                val bytes = ByteArray(size) { it.toByte() }
                io.writeNdef(bytes)
                assertArrayEquals(bytes, io.readNdef())
                assertEquals(3, io.memory[4].toInt())
                assertEquals(minOf(255, size), io.memory[5].toInt() and 255)
                assertEquals(254, io.memory[size + if (size < 255) 6 else 8].toInt() and 255)
            }
            assertThrows(IllegalArgumentException::class.java) { io.writeNdef(ByteArray(308)) }
            io.close()
            assertThrows(IllegalStateException::class.java) { io.readAllMemory() }
        }
    }

    @Test fun extendedCapabilityContainerAndBoundary() {
        val io = FakeNfcVTagIo(NfcVSystemInfo(256, 16)).apply { connect() }
        val message = ByteArray(4083) { it.toByte() }
        io.writeNdef(message)
        assertEquals("E1400000000001FF", io.memory.copyOf(8).toHexUpper())
        assertArrayEquals(message, io.readNdef())
        assertThrows(IllegalArgumentException::class.java) { io.writeNdef(ByteArray(4084)) }
    }

    @Test fun skipsOtherTlvAndRefusesReadOnlyCc() {
        val io = FakeNfcVTagIo().apply { connect() }
        "E143280100FD02123403024142FE".hexToBytes().copyInto(io.memory)
        assertArrayEquals("AB".encodeToByteArray(), io.readNdef())
        assertThrows(IllegalArgumentException::class.java) { io.writeNdef(ByteArray(3)) }
        assertTrue(io.writes.isEmpty())
    }

    @Test fun rejectsTruncationAndSilentWriteLoss() {
        val io = FakeNfcVTagIo().apply { connect(); dropWrites = true }
        assertThrows(IOException::class.java) { io.writeNdef(ByteArray(42)) }
        listOf("03FF00", "030301", "FE03020102", "0104").forEach {
            assertThrows(IllegalArgumentException::class.java) { Ndef.messageRange(it.hexToBytes()) }
        }
        listOf("C201FFFFFFFF54", "D2010454", "F2010054", "92010054").forEach {
            assertThrows(IllegalArgumentException::class.java) { Ndef.find(it.hexToBytes(), "T") }
        }
    }
}
