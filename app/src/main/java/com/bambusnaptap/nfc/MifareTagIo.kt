package com.bambusnaptap.nfc

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.NfcA
import java.io.IOException

/**
 * Hardware abstraction over Android [MifareClassic] + [NfcA] enabling 100% deterministic JVM unit tests
 * for write ordering, tear recovery, NAK-HALT rollback, and CUID Block-0 self-testing.
 */
interface MifareTagIo : AutoCloseable {
    val uid: ByteArray
    val atqa: ByteArray
    val sak: Short
    val sectorCount: Int
    val blockCount: Int
    val isClassic1K: Boolean

    @Throws(IOException::class)
    fun connect()

    /**
     * Closes and re-establishes the RF session (essential after a MIFARE Classic NAK puts the card
     * into HALT state, e.g., during Sector-0 Block-0 mutability probing or post-write self-testing).
     */
    @Throws(IOException::class)
    fun reconnect()

    fun setTimeout(ms: Int)

    @Throws(IOException::class)
    fun authenticateSectorWithKeyA(sector: Int, key: ByteArray): Boolean

    @Throws(IOException::class)
    fun authenticateSectorWithKeyB(sector: Int, key: ByteArray): Boolean

    @Throws(IOException::class)
    fun readBlock(blockIndex: Int): ByteArray

    @Throws(IOException::class)
    fun writeBlock(blockIndex: Int, data: ByteArray)

    override fun close()
}

/**
 * Production Android adapter wrapping [MifareClassic].
 * Reads ATQA/SAK from cached [NfcA] tag metadata without opening a competing tech session.
 */
class AndroidMifareTagIo(
    private val mfc: MifareClassic,
    tag: Tag = mfc.tag,
) : MifareTagIo {

    private val cachedAtqa: ByteArray
    private val cachedSak: Short
    private var timeoutMs: Int = DEFAULT_TIMEOUT_MS

    init {
        val nfcA = NfcA.get(tag)
        cachedAtqa = nfcA?.atqa?.copyOf() ?: byteArrayOf(0x04, 0x00)
        cachedSak = nfcA?.sak ?: 0x08
    }

    override val uid: ByteArray get() = mfc.tag.id.copyOf()
    override val atqa: ByteArray get() = cachedAtqa.copyOf()
    override val sak: Short get() = cachedSak
    override val sectorCount: Int get() = mfc.sectorCount
    override val blockCount: Int get() = mfc.blockCount
    override val isClassic1K: Boolean
        get() = mfc.type == MifareClassic.TYPE_CLASSIC &&
            mfc.size == MifareClassic.SIZE_1K &&
            mfc.sectorCount == 16 &&
            mfc.blockCount == 64

    override fun connect() {
        if (!mfc.isConnected) {
            mfc.connect()
        }
        mfc.timeout = timeoutMs
    }

    override fun reconnect() {
        runCatching { mfc.close() }
        mfc.connect()
        mfc.timeout = timeoutMs
    }

    override fun setTimeout(ms: Int) {
        timeoutMs = ms
        if (mfc.isConnected) {
            mfc.timeout = ms
        }
    }

    override fun authenticateSectorWithKeyA(sector: Int, key: ByteArray): Boolean =
        mfc.authenticateSectorWithKeyA(sector, key)

    override fun authenticateSectorWithKeyB(sector: Int, key: ByteArray): Boolean =
        mfc.authenticateSectorWithKeyB(sector, key)

    override fun readBlock(blockIndex: Int): ByteArray = mfc.readBlock(blockIndex)

    override fun writeBlock(blockIndex: Int, data: ByteArray) {
        require(data.size == 16) { "MIFARE Classic block must be 16 bytes, got ${data.size}" }
        mfc.writeBlock(blockIndex, data)
    }

    override fun close() {
        runCatching { mfc.close() }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 1000
    }
}
