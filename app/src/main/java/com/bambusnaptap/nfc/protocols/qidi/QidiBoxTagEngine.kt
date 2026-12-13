// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.qidi

import com.bambusnaptap.nfc.MifareTagIo
import com.bambusnaptap.nfc.hexToBytes
import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException

enum class QidiFailure { UNSUPPORTED, AUTH_FAILED, INVALID_DATA, VERIFY_FAILED, IO }

sealed interface QidiReadResult {
    data class Success(val uidHex: String, val data: QidiTagData) : QidiReadResult
    data object Blank : QidiReadResult
}

sealed interface QidiWriteResult {
    data class RequiresOverwriteConfirmation(val uidHex: String) : QidiWriteResult
    data class Success(val uidHex: String, val data: QidiTagData) : QidiWriteResult
}

data class QidiError(val reason: QidiFailure, val cause: Exception? = null) : QidiReadResult, QidiWriteResult

/** Owns the RF connection. Only block 4 is written, never the trailer or UID. */
object QidiBoxTagEngine {
    fun probeAndRead(io: MifareTagIo): QidiReadResult = session(io, { it }) {
        val block = io.readBlock(4)
        if (block.isBlankTag()) QidiReadResult.Blank
        else QidiReadResult.Success(io.uid.toHexUpper(), QidiBoxCodec.decode(block))
    }

    fun writeTag(
        io: MifareTagIo,
        data: QidiTagData,
        allowOverwriteNonBlank: Boolean = false,
        beforeFirstWrite: () -> Unit = {},
    ): QidiWriteResult = session(io, { it }) {
        val expected = QidiBoxCodec.encode(data)
        val before = io.readBlock(4)
        if (before.size != 16) throw IOException("Short QIDI block")
        if (!allowOverwriteNonBlank && before.any { it != 0.toByte() }) {
            return@session QidiWriteResult.RequiresOverwriteConfirmation(io.uid.toHexUpper())
        }
        beforeFirstWrite()
        io.writeBlock(4, expected.copyOf())
        if (io.readBlock(4).contentEquals(expected)) QidiWriteResult.Success(io.uid.toHexUpper(), data)
        else QidiError(QidiFailure.VERIFY_FAILED)
    }

    private fun ByteArray.isBlankTag() = size == 16 && (all { it == 0.toByte() } || all { it == (-1).toByte() })

    private inline fun <T> session(io: MifareTagIo, fail: (QidiError) -> T, operation: () -> T): T = try {
        io.use {
            if (!io.isClassic1K) return fail(QidiError(QidiFailure.UNSUPPORTED))
            io.connect()
            if (!io.authenticateSectorWithKeyA(1, ByteArray(6) { -1 })) {
                val uid = io.uid
                io.reconnect()
                // Alternate formatted tags supported by n0cloud/qidi-box-rfid-manager.
                if (!uid.contentEquals(io.uid) || !io.authenticateSectorWithKeyA(1, "D3F7D3F7D3F7".hexToBytes())) {
                    return fail(QidiError(QidiFailure.AUTH_FAILED))
                }
            }
            operation()
        }
    } catch (e: IllegalArgumentException) {
        fail(QidiError(QidiFailure.INVALID_DATA, e))
    } catch (e: IOException) {
        fail(QidiError(QidiFailure.IO, e))
    } catch (e: IllegalStateException) {
        fail(QidiError(QidiFailure.IO, e))
    }
}
