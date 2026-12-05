package com.bambusnaptap.vision

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class OcrFrameResult(
    val rawText: String,
    val crosshairOverlapsText: Boolean,
)

/**
 * Throttled (~3-4 fps) offline bundled ML Kit Chinese + Latin Text Recognition wrapper.
 *
 * Bug #11 Fixes:
 * - Dispatches ML Kit `addOnSuccessListener` and `addOnCompleteListener` onto a dedicated
 *   background [ExecutorService] so OCR normalization & 348-variant matching NEVER block
 *   the Android UI main thread.
 * - Guards synchronous `InputImage.fromMediaImage` / `recognizer.process` setup in `try/catch`
 *   so any unexpected throw resets `inFlight = false` and returns `false` (allowing caller to
 *   close `imageProxy` with zero deadlock).
 */
class OcrAnalyzer(
    private val minIntervalMs: Long = 280L,
    recognizerProvider: () -> TextRecognizer = {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    },
    private val callbackExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "snaptap-ocr-cb").apply { isDaemon = true }
    },
    private val ownsExecutor: Boolean = true,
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
     *         `false` if throttled/busy/failed-before-dispatch (caller MUST close [imageProxy]).
     */
    @OptIn(ExperimentalGetImage::class)
    fun tryAnalyzeFrame(
        imageProxy: ImageProxy,
        nowMs: Long = System.currentTimeMillis(),
        onResult: (OcrFrameResult) -> Unit,
    ): Boolean {
        if (closed.get() || callbackExecutor.isShutdown) return false
        val prev = lastDispatchMs.get()
        if (nowMs - prev < minIntervalMs) return false
        if (!inFlight.compareAndSet(false, true)) return false

        return try {
            val mediaImage = imageProxy.image
            if (mediaImage == null) {
                inFlight.set(false)
                return false
            }

            lastDispatchMs.set(nowMs)
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val (uprightW, uprightH) = uprightDimensions(imageProxy.width, imageProxy.height, rotationDegrees)
            val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
            recognizer.process(inputImage)
                .addOnSuccessListener(callbackExecutor) { visionText ->
                    if (!closed.get()) {
                        val result = buildFrameResult(visionText, uprightW, uprightH)
                        onResult(result)
                    }
                }
                .addOnCompleteListener(callbackExecutor) {
                    runCatching { imageProxy.close() }
                    inFlight.set(false)
                }
            true
        } catch (_: Throwable) {
            inFlight.set(false)
            false
        }
    }

    /**
     * Coroutine-based single-frame OCR helper using [suspendCancellableCoroutine].
     * Always closes [imageProxy] upon completion or cancellation.
     */
    @OptIn(ExperimentalGetImage::class)
    suspend fun recognizeAndClose(imageProxy: ImageProxy): OcrFrameResult {
        val mediaImage = imageProxy.image
        if (mediaImage == null || closed.get() || callbackExecutor.isShutdown) {
            runCatching { imageProxy.close() }
            return OcrFrameResult("", false)
        }
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val (uprightW, uprightH) = uprightDimensions(imageProxy.width, imageProxy.height, rotationDegrees)
        val inputImage = try {
            InputImage.fromMediaImage(mediaImage, rotationDegrees)
        } catch (t: Throwable) {
            runCatching { imageProxy.close() }
            throw t
        }
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                runCatching { imageProxy.close() }
            }
            recognizer.process(inputImage)
                .addOnSuccessListener(callbackExecutor) { visionText ->
                    val result = buildFrameResult(visionText, uprightW, uprightH)
                    runCatching { imageProxy.close() }
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener(callbackExecutor) { err ->
                    runCatching { imageProxy.close() }
                    if (cont.isActive) cont.resumeWithException(err)
                }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { recognizer.close() }
            if (ownsExecutor) {
                runCatching { callbackExecutor.shutdown() }
            }
        }
    }

    private fun buildFrameResult(
        visionText: Text,
        uprightWidth: Int,
        uprightHeight: Int,
    ): OcrFrameResult {
        val boxes = ArrayList<NormalizedRect>()
        for (block in visionText.textBlocks) {
            block.boundingBox?.let { r ->
                pixelBoxToNormalized(r.left, r.top, r.right, r.bottom, uprightWidth, uprightHeight)
                    ?.let { boxes += it }
            }
            for (line in block.lines) {
                line.boundingBox?.let { r ->
                    pixelBoxToNormalized(r.left, r.top, r.right, r.bottom, uprightWidth, uprightHeight)
                        ?.let { boxes += it }
                }
            }
        }
        return OcrFrameResult(
            rawText = visionText.text,
            crosshairOverlapsText = anyBoxOverlapsCrosshair(boxes),
        )
    }

    companion object {
        /** Slightly padded around the `r = 4%` center ROI (`[0.44..0.56] × [0.44..0.56]`). */
        const val DEFAULT_CROSSHAIR_HALF_EXTENT = 0.06f

        fun uprightDimensions(
            bufferWidth: Int,
            bufferHeight: Int,
            rotationDegrees: Int,
        ): Pair<Int, Int> {
            val normRot = ((rotationDegrees % 360) + 360) % 360
            return if (normRot == 90 || normRot == 270) {
                bufferHeight to bufferWidth
            } else {
                bufferWidth to bufferHeight
            }
        }

        fun pixelBoxToNormalized(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            uprightWidth: Int,
            uprightHeight: Int,
        ): NormalizedRect? {
            if (uprightWidth <= 0 || uprightHeight <= 0) return null
            val l = (left.toFloat() / uprightWidth.toFloat()).coerceIn(0f, 1f)
            val t = (top.toFloat() / uprightHeight.toFloat()).coerceIn(0f, 1f)
            val r = (right.toFloat() / uprightWidth.toFloat()).coerceIn(0f, 1f)
            val b = (bottom.toFloat() / uprightHeight.toFloat()).coerceIn(0f, 1f)
            if (r <= l || b <= t) return null
            return NormalizedRect(l, t, r, b)
        }

        fun intersectsCenterCrosshair(
            box: NormalizedRect,
            halfExtent: Float = DEFAULT_CROSSHAIR_HALF_EXTENT,
        ): Boolean {
            val cMin = 0.5f - halfExtent
            val cMax = 0.5f + halfExtent
            return box.right >= cMin && box.left <= cMax && box.bottom >= cMin && box.top <= cMax
        }

        fun anyBoxOverlapsCrosshair(
            boxes: List<NormalizedRect>,
            halfExtent: Float = DEFAULT_CROSSHAIR_HALF_EXTENT,
        ): Boolean = boxes.any { intersectsCenterCrosshair(it, halfExtent) }
    }
}
