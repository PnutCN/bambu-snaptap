package com.bambusnaptap.nfc

import android.app.Activity
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.NfcA
import android.os.Bundle
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Foreground-only Android NFC ReaderMode controller tuned for Xiaomi 14 (HyperOS) & Chinese OEMs.
 *
 * Key tuning:
 * - Uses `FLAG_READER_NFC_A | FLAG_READER_SKIP_NDEF_CHECK | FLAG_READER_NO_PLATFORM_SOUNDS`
 * - Sets `EXTRA_READER_PRESENCE_CHECK_DELAY = 500` ms + `mfc.timeout = 1000` ms to prevent Android's
 *   background presence polling from breaking a ~400–600 ms 64-block MIFARE Classic write session.
 * - Serializes all NFC RF I/O on a dedicated single-thread coroutine dispatcher (`limitedParallelism(1)`).
 * - Implements two-layer OEM compatibility detection: NEVER hard-blocks when `com.nxp.mifare == false`
 *   (many NXP SN100/SN220 & ST21NFC Chinese phones omit that legacy feature flag); only flags
 *   [NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE] when a real MIFARE Classic 1K card (`ATQA=04 00`,
 *   `SAK=08`) yields `MifareClassic.get(tag) == null`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NfcController(
    val nfcDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "Unhandled NFC reader coroutine error", throwable)
    }

    private val scope = CoroutineScope(SupervisorJob() + nfcDispatcher + exceptionHandler)

    /**
     * Bug #13 fix: Drops RF micro-bounces immediately while an active NFC probe/write/wipe is in flight
     * instead of queuing stale [Tag] handles behind [nfcDispatcher].
     */
    private val isDispatching = AtomicBoolean(false)

    @Volatile
    private var attachedActivity: Activity? = null

    fun checkHardwareSupport(
        context: Context,
        cachedUnsupportedHardware: Boolean = false,
    ): NfcHardwareSupport {
        val adapter = NfcAdapter.getDefaultAdapter(context) ?: return NfcHardwareSupport.NO_NFC_HARDWARE
        if (cachedUnsupportedHardware) return NfcHardwareSupport.UNSUPPORTED_MIFARE_HARDWARE
        if (!adapter.isEnabled) return NfcHardwareSupport.NFC_DISABLED
        val hasNxpFeature = context.packageManager.hasSystemFeature(FEATURE_NXP_MIFARE)
        return if (hasNxpFeature) {
            NfcHardwareSupport.CONFIRMED_MIFARE
        } else {
            NfcHardwareSupport.UNCONFIRMED_UNTIL_TAP
        }
    }

    /**
     * Enables exclusive NFC ReaderMode while an NFC-active UI (Write Sheet or Tag Inspector) is visible.
     * Call from `ON_RESUME` and pair with [disableReaderMode] in `ON_PAUSE` to avoid interfering with
     * OEM NFC Wallet / transit HCE when the user is snapping or browsing.
     */
    fun enableReaderMode(
        activity: Activity,
        onTagEvent: suspend (NfcTagEvent) -> Unit,
    ): Boolean {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return false
        if (!adapter.isEnabled) return false

        val options = Bundle().apply {
            putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, PRESENCE_CHECK_DELAY_MS)
        }
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or
            NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS

        attachedActivity = activity
        adapter.enableReaderMode(
            activity,
            { tag: Tag ->
                dispatchTag(
                    classify = { classifyRawTag(tag) },
                    onTagEvent = onTagEvent,
                )
            },
            flags,
            options,
        )
        return true
    }

    /**
     * Serialized, busy-dropping dispatcher entry point (internal for deterministic JVM unit tests).
     * Returns `true` if accepted for execution, or `false` if dropped because another tag operation is active.
     */
    internal fun dispatchTag(
        classify: () -> NfcTagEvent,
        onTagEvent: suspend (NfcTagEvent) -> Unit,
    ): Boolean {
        if (!isDispatching.compareAndSet(false, true)) {
            runCatching { Log.d(TAG, "Dropping concurrent NFC tag bounce while previous tag is active") }
            return false
        }
        try {
            scope.launch {
                var discoveredIo: MifareTagIo? = null
                try {
                    val event = classify()
                    if (event is NfcTagEvent.MifareTagDiscovered) {
                        discoveredIo = event.io
                    }
                    onTagEvent(event)
                } catch (ce: CancellationException) {
                    discoveredIo?.let { runCatching { it.close() } }
                    throw ce
                } catch (t: Throwable) {
                    runCatching { Log.w(TAG, "NFC tag event handling failed", t) }
                    discoveredIo?.let { runCatching { it.close() } }
                } finally {
                    isDispatching.set(false)
                }
            }
        } catch (t: Throwable) {
            isDispatching.set(false)
            throw t
        }
        return true
    }

    fun disableReaderMode(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        runCatching { adapter.disableReaderMode(activity) }
        if (attachedActivity === activity) {
            attachedActivity = null
        }
    }

    private fun classifyRawTag(tag: Tag): NfcTagEvent {
        val uidHex = tag.id?.toHexUpper() ?: ""
        val nfcA = NfcA.get(tag)
        val atqa = nfcA?.atqa
        val sak = nfcA?.sak ?: 0
        val atqaHex = atqa?.toHexUpper(" ") ?: ""
        val sakHex = "%02X".format(sak.toInt() and 0xFF)

        val mfc = MifareClassic.get(tag)
        if (mfc != null) {
            val io = AndroidMifareTagIo(mfc, tag)
            io.setTimeout(AndroidMifareTagIo.DEFAULT_TIMEOUT_MS)
            return NfcTagEvent.MifareTagDiscovered(
                io = io,
                uidHex = uidHex,
                atqaHex = atqaHex,
                sakHex = sakHex,
            )
        }

        // Layer 2 definitive OEM check: NfcA sees MIFARE Classic 1K (ATQA=04 00, SAK=08/88),
        // yet Android's NFC HAL returned MifareClassic == null -> phone controller lacks Crypto-1!
        val looksLikeClassic1K = atqa != null &&
            atqa.size == 2 &&
            atqa[0] == 0x04.toByte() &&
            atqa[1] == 0x00.toByte() &&
            ((sak.toInt() and 0xFF) == 0x08 || (sak.toInt() and 0xFF) == 0x88)

        return if (looksLikeClassic1K) {
            NfcTagEvent.UnsupportedMifareHardwareDetected(
                uidHex = uidHex,
                atqaHex = atqaHex,
                sakHex = sakHex,
            )
        } else {
            NfcTagEvent.UnsupportedTagDetected(
                uidHex = uidHex,
                techList = tag.techList?.toList().orEmpty(),
            )
        }
    }

    companion object {
        private const val TAG = "NfcController"
        const val FEATURE_NXP_MIFARE = "com.nxp.mifare"
        const val PRESENCE_CHECK_DELAY_MS = 500
    }
}
