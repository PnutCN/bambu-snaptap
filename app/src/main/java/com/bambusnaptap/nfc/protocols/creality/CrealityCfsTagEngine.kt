// SPDX-License-Identifier: GPL-3.0-or-later
package com.bambusnaptap.nfc.protocols.creality

import com.bambusnaptap.nfc.AccessBitMode
import com.bambusnaptap.nfc.MifareTagIo
import com.bambusnaptap.nfc.SectorTrailerBuilder
import com.bambusnaptap.nfc.toHexUpper
import java.io.IOException
import java.security.GeneralSecurityException

enum class CrealityKey { DEFAULT, UID_DERIVED }
enum class CrealityFailure { UNSUPPORTED, AUTH_FAILED, INVALID_DATA, UNSAFE_TRAILER, VERIFY_FAILED, IO, CRYPTO }

sealed interface CrealityReadResult {
    data class Success(
        val uidHex: String,
        val data: CrealityTagData,
        val key: CrealityKey,
        val encrypted: Boolean,
    ) : CrealityReadResult

    data class Blank(val key: CrealityKey) : CrealityReadResult
}

sealed interface CrealityWriteResult {
    data class RequiresOverwriteConfirmation(val uidHex: String) : CrealityWriteResult
    data class Success(
        val uidHex: String,
        val data: CrealityTagData,
        val key: CrealityKey,
        val encrypted: Boolean,
    ) : CrealityWriteResult
}

data class CrealityError(val reason: CrealityFailure, val cause: Exception? = null) :
    CrealityReadResult, CrealityWriteResult

/** Owns the RF connection. Run off the UI thread. */
object CrealityCfsTagEngine {
    private val defaultKey get() = ByteArray(6) { -1 }

    fun probeAndRead(io: MifareTagIo): CrealityReadResult = session(io, { it }) { key ->
        val raw = readPayload(io)
        if (raw.isBlankTag()) return@session CrealityReadResult.Blank(key)
        val (data, encrypted) = parse(raw)
        CrealityReadResult.Success(io.uid.toHexUpper(), data, key, encrypted)
    }

    /** Preserves the sector key and encryption format. Factory blanks get legacy plaintext. */
    fun writeTag(
        io: MifareTagIo,
        data: CrealityTagData,
        allowOverwriteNonBlank: Boolean = false,
        beforeFirstWrite: () -> Unit = {},
    ): CrealityWriteResult =
        write(io, data, provision = false, allowOverwriteNonBlank, beforeFirstWrite)

    /**
     * Explicit opt-in for newer CFS firmware that requires a UID-bound sector key.
     * Only migrates factory keys with transport ACL, after verifying all three blocks.
     * The ACL and GPB remain unchanged. Subsequent writes use writeTag.
     */
    fun writeEncryptedTag(
        io: MifareTagIo,
        data: CrealityTagData,
        allowOverwriteNonBlank: Boolean = false,
    ): CrealityWriteResult =
        write(io, data, provision = true, allowOverwriteNonBlank) {}

    private fun write(
        io: MifareTagIo,
        data: CrealityTagData,
        provision: Boolean,
        allowOverwriteNonBlank: Boolean,
        beforeFirstWrite: () -> Unit,
    ): CrealityWriteResult =
        session(io, { it }) { key ->
            val plain = CrealityCfsCodec.encode(data)
            val uid = io.uid
            val migrate = provision && key == CrealityKey.DEFAULT
            val trailer = if (migrate) {
                val current = io.readBlock(7)
                if (uid.size != 4 || current.size != 16 ||
                    !current.copyOfRange(6, 16).contentEquals(
                        SectorTrailerBuilder.buildFactoryBlankTrailer(current[9]).copyOfRange(6, 16)
                    )
                ) return@session CrealityError(CrealityFailure.UNSAFE_TRAILER)
                val derived = CrealityCfsCodec.deriveSectorKey(uid)
                SectorTrailerBuilder.build(derived, AccessBitMode.FACTORY_BLANK_FF0780, derived, current[9])
            } else null

            val raw = readPayload(io)
            if (!allowOverwriteNonBlank && raw.any { it != 0.toByte() }) {
                return@session CrealityWriteResult.RequiresOverwriteConfirmation(uid.toHexUpper())
            }
            // Preserve known encryption. A confirmed foreign or torn payload uses the sector default.
            val existing = if (raw.isBlankTag()) null else try {
                parse(raw)
            } catch (_: IllegalArgumentException) {
                null
            }
            val encrypted = provision || (existing?.second ?: (key == CrealityKey.UID_DERIVED))
            val bytes = if (encrypted) CrealityCfsCodec.encrypt(plain) else plain
            beforeFirstWrite()
            for (i in 0..2) io.writeBlock(4 + i, bytes.copyOfRange(i * 16, i * 16 + 16))
            if (!readPayload(io).contentEquals(bytes)) return@session CrealityError(CrealityFailure.VERIFY_FAILED)

            if (trailer != null) {
                io.writeBlock(7, trailer)
                io.reconnect()
                if (!io.uid.contentEquals(uid) ||
                    !io.authenticateSectorWithKeyA(1, trailer.copyOf(6)) ||
                    !io.readBlock(7).contentEquals(ByteArray(6) + trailer.copyOfRange(6, 16)) ||
                    !readPayload(io).contentEquals(bytes)
                ) return@session CrealityError(CrealityFailure.VERIFY_FAILED)
            }
            val finalKey = if (migrate) CrealityKey.UID_DERIVED else key
            CrealityWriteResult.Success(uid.toHexUpper(), data, finalKey, encrypted)
        }

    private fun parse(raw: ByteArray): Pair<CrealityTagData, Boolean> = try {
        CrealityCfsCodec.decode(raw) to false
    } catch (_: IllegalArgumentException) {
        CrealityCfsCodec.decode(CrealityCfsCodec.decrypt(raw)) to true
    }

    private fun ByteArray.isBlankTag() = all { it == 0.toByte() } || all { it == (-1).toByte() }

    private fun readPayload(io: MifareTagIo): ByteArray {
        val data = ByteArray(48)
        for (i in 0..2) {
            val block = io.readBlock(4 + i)
            if (block.size != 16) throw IOException("Short CFS block")
            block.copyInto(data, i * 16)
        }
        return data
    }

    private inline fun <T> session(
        io: MifareTagIo,
        fail: (CrealityError) -> T,
        operation: (CrealityKey) -> T,
    ): T = try {
        io.use {
            if (!io.isClassic1K) return fail(CrealityError(CrealityFailure.UNSUPPORTED))
            io.connect()
            if (io.authenticateSectorWithKeyA(1, defaultKey)) {
                operation(CrealityKey.DEFAULT)
            } else {
                val uid = io.uid
                if (uid.size != 4) return fail(CrealityError(CrealityFailure.AUTH_FAILED))
                io.reconnect()
                if (!uid.contentEquals(io.uid) ||
                    !io.authenticateSectorWithKeyA(1, CrealityCfsCodec.deriveSectorKey(uid))
                ) return fail(CrealityError(CrealityFailure.AUTH_FAILED))
                operation(CrealityKey.UID_DERIVED)
            }
        }
    } catch (e: IllegalArgumentException) {
        fail(CrealityError(CrealityFailure.INVALID_DATA, e))
    } catch (e: IOException) {
        fail(CrealityError(CrealityFailure.IO, e))
    } catch (e: IllegalStateException) {
        fail(CrealityError(CrealityFailure.IO, e))
    } catch (e: GeneralSecurityException) {
        fail(CrealityError(CrealityFailure.CRYPTO, e))
    }
}
