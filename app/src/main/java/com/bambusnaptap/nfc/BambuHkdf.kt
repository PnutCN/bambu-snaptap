package com.bambusnaptap.nfc

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM RFC 5869 HKDF-SHA256 key derivation for Bambu Lab MIFARE Classic 1K RFID tags.
 *
 * Verified against `queengooborg/Bambu-Lab-RFID-Tag-Guide/deriveKeys.py` and live upstream dumps:
 * - PyCryptodome `HKDF(master=uid, key_len=6, salt=SALT, hashmod=SHA256, num_keys=16, context=info)`
 * - RFC 5869 mapping:
 *   - IKM = 4-byte UID (`Block 0[0..3]`)
 *   - Salt = `9A 75 9C F2 C4 F7 CA FF 22 2C B9 76 9B 41 BC 96` (16 bytes)
 *   - PRK = HMAC-SHA256(key = Salt, msg = UID)
 *   - OKM = HKDF-Expand(PRK, info, L = 96) -> 16 × 6-byte sector keys
 *   - Key A info = `"RFID-A\0"` (7 bytes); Key B info = `"RFID-B\0"` (7 bytes)
 */
object BambuHkdf {

    private const val HMAC_SHA256 = "HmacSHA256"
    private const val SECTOR_COUNT = 16
    private const val KEY_LENGTH = 6
    private const val OKM_LENGTH = SECTOR_COUNT * KEY_LENGTH // 96 bytes (3 SHA-256 blocks)

    val BAMBU_SALT: ByteArray = byteArrayOf(
        0x9A.toByte(), 0x75.toByte(), 0x9C.toByte(), 0xF2.toByte(),
        0xC4.toByte(), 0xF7.toByte(), 0xCA.toByte(), 0xFF.toByte(),
        0x22.toByte(), 0x2C.toByte(), 0xB9.toByte(), 0x76.toByte(),
        0x9B.toByte(), 0x41.toByte(), 0xBC.toByte(), 0x96.toByte(),
    )

    val INFO_KEY_A: ByteArray = byteArrayOf(
        'R'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'D'.code.toByte(),
        '-'.code.toByte(), 'A'.code.toByte(), 0x00,
    )

    val INFO_KEY_B: ByteArray = byteArrayOf(
        'R'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'D'.code.toByte(),
        '-'.code.toByte(), 'B'.code.toByte(), 0x00,
    )

    data class DerivedKeySet(
        val uidHex: String,
        val keysA: List<ByteArray>,
        val keysB: List<ByteArray>,
    ) {
        init {
            require(keysA.size == SECTOR_COUNT && keysB.size == SECTOR_COUNT)
        }

        fun keyA(sector: Int): ByteArray = keysA[sector].copyOf()
        fun keyB(sector: Int): ByteArray = keysB[sector].copyOf()
    }

    fun deriveKeys(uid: ByteArray): DerivedKeySet {
        require(uid.size == 4) { "Bambu MIFARE Classic 1K UID must be 4 bytes, got ${uid.size}" }
        val prk = hmacSha256(key = BAMBU_SALT, data = uid)
        val okmA = hkdfExpand(prk = prk, info = INFO_KEY_A, length = OKM_LENGTH)
        val okmB = hkdfExpand(prk = prk, info = INFO_KEY_B, length = OKM_LENGTH)
        val keysA = List(SECTOR_COUNT) { s -> okmA.copyOfRange(s * KEY_LENGTH, (s + 1) * KEY_LENGTH) }
        val keysB = List(SECTOR_COUNT) { s -> okmB.copyOfRange(s * KEY_LENGTH, (s + 1) * KEY_LENGTH) }
        return DerivedKeySet(uidHex = uid.toHexUpper(), keysA = keysA, keysB = keysB)
    }

    fun deriveKeyA(uid: ByteArray): List<ByteArray> = deriveKeys(uid).keysA

    fun deriveKeyB(uid: ByteArray): List<ByteArray> = deriveKeys(uid).keysB

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(key, HMAC_SHA256))
        return mac.doFinal(data)
    }

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val okm = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = ByteArray(t.size + info.size + 1)
            System.arraycopy(t, 0, input, 0, t.size)
            System.arraycopy(info, 0, input, t.size, info.size)
            input[t.size + info.size] = counter.toByte()
            t = hmacSha256(prk, input)
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, okm, offset, copyLen)
            offset += copyLen
            counter++
        }
        return okm
    }
}
