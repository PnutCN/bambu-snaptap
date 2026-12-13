// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.snapmaker

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** U1 fm175xx_reader.py uses a separate single-block HKDF expansion for each sector. */
object SnapmakerHkdf {
    private const val SALT_A = "Snapmaker_qwertyuiop[,.;]"
    private const val SALT_B = "Snapmaker_qwertyuiop[,.;]_1q2w3e"

    class DerivedKeySet internal constructor(
        private val keysA: List<ByteArray>,
        private val keysB: List<ByteArray>,
    ) {
        fun keyA(sector: Int): ByteArray = keysA[sector].copyOf()
        fun keyB(sector: Int): ByteArray = keysB[sector].copyOf()
    }

    fun deriveKeys(uid: ByteArray): DerivedKeySet {
        require(uid.size == 4) { "U1 requires a four-byte UID" }
        return DerivedKeySet(derive(uid, SALT_A, 'a'), derive(uid, SALT_B, 'b'))
    }

    private fun derive(uid: ByteArray, salt: String, kind: Char): List<ByteArray> {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt.toByteArray(Charsets.US_ASCII), mac.algorithm))
        val prk = mac.doFinal(uid)
        mac.init(SecretKeySpec(prk, mac.algorithm))
        return List(16) { sector ->
            val info = "key_${kind}_$sector".toByteArray(Charsets.US_ASCII)
            mac.doFinal(info + 1.toByte()).copyOf(6)
        }
    }
}
