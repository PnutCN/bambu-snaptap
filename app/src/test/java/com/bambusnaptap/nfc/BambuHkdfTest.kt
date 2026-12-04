package com.bambusnaptap.nfc

import org.junit.Assert.assertEquals
import org.junit.Test

class BambuHkdfTest {

    @Test
    fun deriveKeys_matchesLiveUpstreamDump_0A8BD1F2() {
        // Verified directly against queengooborg/Bambu-Lab-RFID-Library/ABS/ABS-GF/Black/0A8BD1F2/hf-mf-0A8BD1F2-dump.bin
        val keys = BambuHkdf.deriveKeys("0A8BD1F2".hexToBytes())
        assertEquals("0A8BD1F2", keys.uidHex)

        assertEquals("77DF0DE13B1A", keys.keyA(0).toHexUpper())
        assertEquals("CA2564029043", keys.keyA(1).toHexUpper())
        assertEquals("5F9EBAFBB9CF", keys.keyA(2).toHexUpper())
        assertEquals("32E9320ED634", keys.keyA(3).toHexUpper())
        assertEquals("5A563A3676F7", keys.keyA(15).toHexUpper())

        assertEquals("C81092004E92", keys.keyB(0).toHexUpper())
        assertEquals("468E66FC5D05", keys.keyB(1).toHexUpper())
        assertEquals("319C6F5F2D39", keys.keyB(2).toHexUpper())
        assertEquals("A2F3BAF12BAE", keys.keyB(3).toHexUpper())
        assertEquals("D8490C26EAEE", keys.keyB(15).toHexUpper())
    }

    @Test
    fun deriveKeys_matchesLiveUpstreamDump_ACB5BB39() {
        // Verified directly against queengooborg/Bambu-Lab-RFID-Library/PETG/PETG Basic/Black/ACB5BB39/hf-mf-ACB5BB39-dump.bin
        val keys = BambuHkdf.deriveKeys("ACB5BB39".hexToBytes())
        assertEquals("82FB488290D1", keys.keyA(0).toHexUpper())
        assertEquals("45BC21EF818A", keys.keyA(1).toHexUpper())
        assertEquals("7C37FC50389D", keys.keyA(15).toHexUpper())

        assertEquals("C6BB2706171E", keys.keyB(0).toHexUpper())
        assertEquals("73DE1480DA31", keys.keyB(1).toHexUpper())
        assertEquals("E15AF30E37E9", keys.keyB(15).toHexUpper())
    }

    @Test(expected = IllegalArgumentException::class)
    fun deriveKeys_rejectsNon4ByteUid() {
        BambuHkdf.deriveKeys(byteArrayOf(0x01, 0x02, 0x03))
    }
}
