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
 * Uses Android's built-in [Vibrator] and [ToneGenerator] (zero audio asset overhead).
 */
class FeedbackController(context: Context) {

    private val appContext = context.applicationContext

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
            playTone(ToneGenerator.TONE_PROP_ACK, 160)
        }
    }

    fun onSpoolComplete(hapticsEnabled: Boolean, soundEnabled: Boolean) {
        if (hapticsEnabled) {
            vibratePattern(longArrayOf(0, 40, 55, 45, 55, 90), intArrayOf(0, 170, 0, 200, 0, 255))
        }
        if (soundEnabled) {
            playTone(ToneGenerator.TONE_PROP_BEEP2, 220)
        }
    }

    fun onWarningOrError(hapticsEnabled: Boolean, soundEnabled: Boolean) {
        if (hapticsEnabled) {
            vibratePattern(longArrayOf(0, 120, 70, 120), intArrayOf(0, 220, 0, 220))
        }
        if (soundEnabled) {
            playTone(ToneGenerator.TONE_PROP_NACK, 200)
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
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(toneType, durationMs)
            // ToneGenerator is lightweight; release shortly after via weak daemon thread
            Thread {
                runCatching {
                    Thread.sleep(durationMs + 80L)
                    tg.release()
                }
            }.apply { isDaemon = true }.start()
        }
    }
}
