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
 * Uses `com.google.mlkit:text-recognition-chinese:16.0.1` directly without any
 * Google Play Services coroutine adapter dependency.
 * Also reports whether any recognized text block or line bounding box overlaps the
 * upright center crosshair zone (`[0.44..0.56] × [0.44..0.56]`) so [FilamentMatcher]
 * can automatically de-weight sticker-surface ROIs.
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
        onResult: (OcrFrameResult) -> Unit,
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
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val (uprightW, uprightH) = uprightDimensions(imageProxy.width, imageProxy.height, rotationDegrees)
        val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val result = buildFrameResult(visionText, uprightW, uprightH)
                onResult(result)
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
    suspend fun recognizeAndClose(imageProxy: ImageProxy): OcrFrameResult {
        val mediaImage = imageProxy.image
        if (mediaImage == null || closed.get()) {
            imageProxy.close()
            return OcrFrameResult("", false)
        }
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val (uprightW, uprightH) = uprightDimensions(imageProxy.width, imageProxy.height, rotationDegrees)
        val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                runCatching { imageProxy.close() }
            }
            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val result = buildFrameResult(visionText, uprightW, uprightH)
                    runCatching { imageProxy.close() }
                    if (cont.isActive) cont.resume(result)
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

        /**
         * ML Kit `InputImage.fromMediaImage(mediaImage, rotationDegrees)` returns bounding boxes
         * in **upright rotated** pixel coordinates. For 90° / 270° sensor rotations, upright
         * width and height are swapped relative to the raw CameraX buffer.
         */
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
