package com.bambusnaptap.vision

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Throttled (~3-4 fps) offline bundled ML Kit Chinese + Latin Text Recognition wrapper.
 *
 * Uses `com.google.mlkit:text-recognition-chinese:16.0.1` directly without any
 * Google Play Services coroutine adapter dependency.
 */
class OcrAnalyzer(
    private val minIntervalMs: Long = 280L,
    recognizerProvider: () -> TextRecognizer = {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    },
) : Closeable {

    private val recognizer: TextRecognizer by lazy(recognizerProvider)
    private val inFlight = AtomicBoolean(false)
    private val lastDispatchMs = AtomicLong(0L)
    private val closed = AtomicBoolean(false)

    /**
     * Attempts to claim [imageProxy] for asynchronous OCR if the throttle interval has elapsed
     * and no OCR task is currently running.
     *
     * @return `true` if this analyzer took ownership of [imageProxy] (and will close it on completion);
     *         `false` if throttled/busy (caller MUST close [imageProxy]).
     */
    @OptIn(ExperimentalGetImage::class)
    fun tryAnalyzeFrame(
        imageProxy: ImageProxy,
        nowMs: Long = System.currentTimeMillis(),
        onTextRecognized: (String) -> Unit,
    ): Boolean {
        if (closed.get()) return false
        val prev = lastDispatchMs.get()
        if (nowMs - prev < minIntervalMs) return false
        if (!inFlight.compareAndSet(false, true)) return false

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            inFlight.set(false)
            return false
        }

        lastDispatchMs.set(nowMs)
        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val raw = visionText.text
                if (raw.isNotBlank()) {
                    onTextRecognized(raw)
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
                inFlight.set(false)
            }
        return true
    }

    /**
     * Coroutine-based single-frame OCR helper using [suspendCancellableCoroutine].
     * Always closes [imageProxy] upon completion or cancellation.
     */
    @OptIn(ExperimentalGetImage::class)
    suspend fun recognizeAndClose(imageProxy: ImageProxy): String {
        val mediaImage = imageProxy.image
        if (mediaImage == null || closed.get()) {
            imageProxy.close()
            return ""
        }
        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                runCatching { imageProxy.close() }
            }
            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    runCatching { imageProxy.close() }
                    if (cont.isActive) cont.resume(visionText.text)
                }
                .addOnFailureListener { err ->
                    runCatching { imageProxy.close() }
                    if (cont.isActive) cont.resumeWithException(err)
                }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { recognizer.close() }
        }
    }
}
