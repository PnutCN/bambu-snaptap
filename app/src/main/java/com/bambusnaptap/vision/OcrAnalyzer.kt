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

data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isValid: Boolean get() = width > 0 && height > 0
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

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
 * - Bug #11 Fixes: Dedicated background [ExecutorService] for ML Kit callbacks & safe `try/catch`
 *   setup guarding `inFlight` against deadlock.
 * - APP-P0-2 Fixes: Rotates CameraX `imageProxy.cropRect` into upright ML Kit coordinates
 *   (`0°/90°/180°/270°`), strips off-screen lines outside the visible viewport (e.g. adjacent desk
 *   spools outside Xiaomi 14's 20:9 viewfinder), and checks crosshair overlap strictly against
 *   the rotated viewport center.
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
            // Capture cropRect synchronously BEFORE async ML Kit processing (never read after close!)
            val crop = imageProxy.cropRect
            val uprightCrop = rotateCropRectToUpright(
                cropLeft = crop.left,
                cropTop = crop.top,
                cropRight = crop.right,
                cropBottom = crop.bottom,
                bufferWidth = imageProxy.width,
                bufferHeight = imageProxy.height,
                rotationDegrees = rotationDegrees,
            )
            val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
            recognizer.process(inputImage)
                .addOnSuccessListener(callbackExecutor) { visionText ->
                    if (!closed.get()) {
                        val result = buildFrameResult(visionText, uprightCrop)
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
        val crop = imageProxy.cropRect
        val uprightCrop = rotateCropRectToUpright(
            cropLeft = crop.left,
            cropTop = crop.top,
            cropRight = crop.right,
            cropBottom = crop.bottom,
            bufferWidth = imageProxy.width,
            bufferHeight = imageProxy.height,
            rotationDegrees = rotationDegrees,
        )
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
                    val result = buildFrameResult(visionText, uprightCrop)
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
        uprightCrop: PixelRect,
    ): OcrFrameResult {
        val lines = ArrayList<Pair<String, PixelRect?>>()
        for (block in visionText.textBlocks) {
            if (block.lines.isNotEmpty()) {
                for (line in block.lines) {
                    val box = line.boundingBox?.let { r -> PixelRect(r.left, r.top, r.right, r.bottom) }
                    lines += line.text to box
                }
            } else {
                val box = block.boundingBox?.let { r -> PixelRect(r.left, r.top, r.right, r.bottom) }
                lines += block.text to box
            }
        }
        return filterLinesToCrop(lines, uprightCrop)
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

        /**
         * Transforms CameraX's sensor-space `imageProxy.cropRect` into upright ML Kit pixel coordinates
         * matching `InputImage.fromMediaImage(mediaImage, rotationDegrees)` (`0°/90°/180°/270°` CW).
         */
        fun rotateCropRectToUpright(
            cropLeft: Int,
            cropTop: Int,
            cropRight: Int,
            cropBottom: Int,
            bufferWidth: Int,
            bufferHeight: Int,
            rotationDegrees: Int,
        ): PixelRect {
            if (bufferWidth <= 0 || bufferHeight <= 0) {
                return PixelRect(0, 0, 0, 0)
            }
            val rawValid = cropRight > cropLeft && cropBottom > cropTop
            val l = if (rawValid) cropLeft.coerceIn(0, bufferWidth) else 0
            val t = if (rawValid) cropTop.coerceIn(0, bufferHeight) else 0
            val r = if (rawValid) cropRight.coerceIn(0, bufferWidth) else bufferWidth
            val b = if (rawValid) cropBottom.coerceIn(0, bufferHeight) else bufferHeight
            val cl = if (r > l) l else 0
            val cr = if (r > l) r else bufferWidth
            val ct = if (b > t) t else 0
            val cb = if (b > t) b else bufferHeight

            return when (((rotationDegrees % 360) + 360) % 360) {
                90 -> PixelRect(
                    left = bufferHeight - cb,
                    top = cl,
                    right = bufferHeight - ct,
                    bottom = cr,
                )
                180 -> PixelRect(
                    left = bufferWidth - cr,
                    top = bufferHeight - cb,
                    right = bufferWidth - cl,
                    bottom = bufferHeight - ct,
                )
                270 -> PixelRect(
                    left = ct,
                    top = bufferWidth - cr,
                    right = cb,
                    bottom = bufferWidth - cl,
                )
                else -> PixelRect(left = cl, top = ct, right = cr, bottom = cb)
            }
        }

        /**
         * Filters OCR lines strictly to those whose upright bounding-box center lies inside [uprightCrop],
         * preventing off-screen desk spools from poisoning HUD pills and aligning crosshair-overlap
         * coordinates directly to the visible viewport center.
         */
        fun filterLinesToCrop(
            lines: List<Pair<String, PixelRect?>>,
            uprightCrop: PixelRect,
            halfExtent: Float = DEFAULT_CROSSHAIR_HALF_EXTENT,
        ): OcrFrameResult {
            if (lines.isEmpty()) return OcrFrameResult(rawText = "", crosshairOverlapsText = false)

            val keptText = ArrayList<String>(lines.size)
            val keptBoxes = ArrayList<NormalizedRect>(lines.size)

            for ((text, box) in lines) {
                if (box == null) {
                    if (text.isNotBlank()) keptText += text
                    continue
                }
                if (!uprightCrop.isValid) {
                    if (text.isNotBlank()) keptText += text
                    continue
                }
                val cx = box.centerX
                val cy = box.centerY
                val centerInCrop = cx in uprightCrop.left..uprightCrop.right &&
                    cy in uprightCrop.top..uprightCrop.bottom
                if (!centerInCrop) continue

                if (text.isNotBlank()) keptText += text
                pixelBoxToCropNormalized(box, uprightCrop)?.let { keptBoxes += it }
            }

            return OcrFrameResult(
                rawText = keptText.joinToString("\n"),
                crosshairOverlapsText = anyBoxOverlapsCrosshair(keptBoxes, halfExtent),
            )
        }

        fun pixelBoxToCropNormalized(
            box: PixelRect,
            uprightCrop: PixelRect,
        ): NormalizedRect? {
            if (!uprightCrop.isValid || !box.isValid) return null
            val cropW = uprightCrop.width.toFloat()
            val cropH = uprightCrop.height.toFloat()
            val l = ((box.left - uprightCrop.left).toFloat() / cropW).coerceIn(0f, 1f)
            val t = ((box.top - uprightCrop.top).toFloat() / cropH).coerceIn(0f, 1f)
            val r = ((box.right - uprightCrop.left).toFloat() / cropW).coerceIn(0f, 1f)
            val b = ((box.bottom - uprightCrop.top).toFloat() / cropH).coerceIn(0f, 1f)
            if (r <= l || b <= t) return null
            return NormalizedRect(l, t, r, b)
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
