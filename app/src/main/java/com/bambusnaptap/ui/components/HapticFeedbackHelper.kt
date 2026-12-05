package com.bambusnaptap.ui.components

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Crisp tactile & audio cues for hands-busy NFC tagging on Xiaomi / Android phones.
 *
 * Bug #23 Fix:
 * - Reuses a single lazily-allocated [ToneGenerator] instead of spawning a new ToneGenerator
 *   and daemon thread per beep.
 * - Honors Android ringer mode (`AudioManager.RINGER_MODE_NORMAL`) so Silent / Vibrate / DND
 *   preferences are respected cleanly.
 */
class FeedbackController(context: Context) {

    private val appContext = context.applicationContext
    private val toneLock = Any()
    private var toneGenerator: ToneGenerator? = null

    private val audioManager: AudioManager? by lazy {
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val mgr = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            mgr?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun onOcrPillLatch(hapticsEnabled: Boolean) {
        if (!hapticsEnabled) return
        vibratePattern(longArrayOf(0, 18), intArrayOf(0, 90))
    }

    fun onTagContact(hapticsEnabled: Boolean) {
        if (!hapticsEnabled) return
        vibratePattern(longArrayOf(0, 28), intArrayOf(0, 140))
    }

    fun onTag1Success(hapticsEnabled: Boolean, soundEnabled: Boolean) {
        if (hapticsEnabled) {
            vibratePattern(longArrayOf(0, 45, 65, 55), intArrayOf(0, 180, 0, 210))
        }
        if (soundEnabled) {
            playTone(ToneGenerator.TONE_PROP_ACK, 150)
        }
    }

    fun onSpoolComplete(hapticsEnabled: Boolean, soundEnabled: Boolean) {
        if (hapticsEnabled) {
            vibratePattern(longArrayOf(0, 40, 55, 45, 55, 90), intArrayOf(0, 170, 0, 200, 0, 255))
        }
        if (soundEnabled) {
            playTone(ToneGenerator.TONE_PROP_BEEP2, 200)
        }
    }

    fun onWarningOrError(hapticsEnabled: Boolean, soundEnabled: Boolean) {
        if (hapticsEnabled) {
            vibratePattern(longArrayOf(0, 120, 70, 120), intArrayOf(0, 220, 0, 220))
        }
        if (soundEnabled) {
            playTone(ToneGenerator.TONE_PROP_NACK, 190)
        }
    }

    fun release() {
        synchronized(toneLock) {
            runCatching { toneGenerator?.release() }
            toneGenerator = null
        }
    }

    private fun vibratePattern(timings: LongArray, amplitudes: IntArray) {
        runCatching {
            val v = vibrator ?: return
            if (!v.hasVibrator()) return
            v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        }
    }

    private fun playTone(toneType: Int, durationMs: Int) {
        val am = audioManager
        if (am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            return
        }
        synchronized(toneLock) {
            runCatching {
                val tg = toneGenerator ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 72).also {
                    toneGenerator = it
                }
                tg.startTone(toneType, durationMs)
            }.onFailure {
                runCatching { toneGenerator?.release() }
                toneGenerator = null
            }
        }
    }
}
