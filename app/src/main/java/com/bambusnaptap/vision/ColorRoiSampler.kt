package com.bambusnaptap.vision

import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ColorStability {
    LOCKED,
    SETTLING,
    GLARE_WARNING,
    OVEREXPOSED,
}

data class RoiSampleResult(
    val l: Double,
    val a: Double,
    val b: Double,
    val rgbInt: Int,
    val hexRgb: String,
    val retainedRatio: Double,
    val glareRatio: Double,
    val spatialMad: Double,
    val temporalDrift: Double,
    val medianY: Double,
    val stability: ColorStability,
    val isHighGlare: Boolean,
)

data class RoiCircleBounds(
    val centerX: Int,
    val centerY: Int,
    val radius: Int,
)

/**
 * Zero-copy YUV_420_888 central circular ROI (`r = 4%` of min visible viewport dim) CIELAB sampler.
 *
 * Bug #9 Fix:
 * - Honors `imageProxy.cropRect` (populated by CameraX `UseCaseGroup` + `previewView.viewPort`)
 *   so the sampled circle matches the exact visual center of the on-screen crosshair reticle.
 */
class ColorRoiSampler(
    private val emaAlpha: Double = 0.40,
) {
    private var emaL = 0.0
    private var emaA = 0.0
    private var emaB = 0.0
    private var emaR = 0.0
    private var emaG = 0.0
    private var emaBl = 0.0
    private var frameCount = 0

    fun reset() {
        frameCount = 0
        emaL = 0.0
        emaA = 0.0
        emaB = 0.0
        emaR = 0.0
        emaG = 0.0
        emaBl = 0.0
    }

    /**
     * Samples the central circular ROI from a CameraX [ImageProxy] in YUV_420_888 format.
     * Caller owns [ImageProxy.close]; this method does NOT close [imageProxy].
     */
    fun sample(imageProxy: ImageProxy, torchOn: Boolean = false): RoiSampleResult? {
        if (imageProxy.planes.size < 3) return null
        val width = imageProxy.width
        val height = imageProxy.height
        if (width <= 0 || height <= 0) return null

        val crop = imageProxy.cropRect
        val bounds = computeCropRoiBounds(
            frameWidth = width,
            frameHeight = height,
            cropLeft = crop.left,
            cropTop = crop.top,
            cropRight = crop.right,
            cropBottom = crop.bottom,
        )

        val yPlane = imageProxy.planes[0]
        val uPlane = imageProxy.planes[1]
        val vPlane = imageProxy.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        val yLimit = yBuf.limit()
        val uLimit = uBuf.limit()
        val vLimit = vBuf.limit()

        val cx = bounds.centerX
        val cy = bounds.centerY
        val radius = bounds.radius
        val radiusSq = radius * radius
        // Cap sampled pixel count to ~800-1200 even on 1080p frames (<0.3 ms)
        val step = max(1, radius / 16)

        val maxEst = ((2 * radius / step + 2) * (2 * radius / step + 2)).coerceAtLeast(16)
        val rs = IntArray(maxEst)
        val gs = IntArray(maxEst)
        val bs = IntArray(maxEst)
        var n = 0

        var py = max(0, cy - radius)
        val yEnd = min(height - 1, cy + radius)
        val xStart = max(0, cx - radius)
        val xEnd = min(width - 1, cx + radius)

        while (py <= yEnd) {
            val dy = py - cy
            val dySq = dy * dy
            val uvRow = py ushr 1
            var px = xStart
            while (px <= xEnd) {
                val dx = px - cx
                if (dx * dx + dySq <= radiusSq) {
                    val yIdx = py * yRowStride + px * yPixelStride
                    val uvCol = px ushr 1
                    val uIdx = uvRow * uRowStride + uvCol * uPixelStride
                    val vIdx = uvRow * vRowStride + uvCol * vPixelStride
                    if (yIdx in 0 until yLimit && uIdx in 0 until uLimit && vIdx in 0 until vLimit) {
                        val yv = (yBuf.get(yIdx).toInt() and 0xFF).toDouble()
                        val uv = (uBuf.get(uIdx).toInt() and 0xFF).toDouble() - 128.0
                        val vv = (vBuf.get(vIdx).toInt() and 0xFF).toDouble() - 128.0
                        val r = (yv + 1.402 * vv).roundToInt().coerceIn(0, 255)
                        val g = (yv - 0.344136 * uv - 0.714136 * vv).roundToInt().coerceIn(0, 255)
                        val b = (yv + 1.772 * uv).roundToInt().coerceIn(0, 255)
                        if (n < maxEst) {
                            rs[n] = r
                            gs[n] = g
                            bs[n] = b
                            n++
                        }
                    }
                }
                px += step
            }
            py += step
        }

        if (n == 0) return null
        return sampleRgbPixels(rs, gs, bs, n, torchOn)
    }

    /**
     * Pure JVM-testable core taking parallel RGB channels for ROI pixels.
     */
    fun sampleRgbPixels(
        rs: IntArray,
        gs: IntArray,
        bs: IntArray,
        count: Int,
        torchOn: Boolean = false,
    ): RoiSampleResult? {
        if (count <= 0) return null

        val lumas = DoubleArray(count)
        var whiteLikeCount = 0
        var glareCount = 0

        for (i in 0 until count) {
            val r = rs[i]
            val g = gs[i]
            val b = bs[i]
            val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
            lumas[i] = y
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = if (maxC == 0) 0.0 else (maxC - minC).toDouble() / maxC.toDouble()
            if (y > 215.0 && sat < 0.12) whiteLikeCount++
            if (maxC >= 250) glareCount++
        }

        val isGenuineWhite = (whiteLikeCount.toDouble() / count) > 0.80
        val effectiveGlareRatio = if (isGenuineWhite) 0.0 else glareCount.toDouble() / count

        val surviving = IntArray(count)
        var survCount = 0
        for (i in 0 until count) {
            val maxC = max(rs[i], max(gs[i], bs[i]))
            if (isGenuineWhite || maxC < 250) {
                surviving[survCount++] = i
            }
        }

        val retainedRatio = survCount.toDouble() / count
        val workingIndices: List<Int> = if (survCount >= 4) {
            (0 until survCount).map { surviving[it] }.sortedBy { lumas[it] }
        } else {
            (0 until count).sortedBy { lumas[it] }
        }

        // Reject bottom 20% grooves and take the middle 25th–75th luminance band
        val m = workingIndices.size
        val lowIdx = ((m * 0.25).toInt()).coerceIn(0, m - 1)
        val highIdx = ((m * 0.75).toInt()).coerceIn(lowIdx + 1, m)
        val bandSize = highIdx - lowIdx

        val bandL = DoubleArray(bandSize)
        val bandA = DoubleArray(bandSize)
        val bandB = DoubleArray(bandSize)
        val bandR = IntArray(bandSize)
        val bandG = IntArray(bandSize)
        val bandBl = IntArray(bandSize)
        val bandY = DoubleArray(bandSize)

        for (k in 0 until bandSize) {
            val idx = workingIndices[lowIdx + k]
            val r = rs[idx]
            val g = gs[idx]
            val b = bs[idx]
            val lab = srgbToLabD65(r, g, b)
            bandL[k] = lab[0]
            bandA[k] = lab[1]
            bandB[k] = lab[2]
            bandR[k] = r
            bandG[k] = g
            bandBl[k] = b
            bandY[k] = lumas[idx]
        }

        val medL = medianDouble(bandL)
        val medA = medianDouble(bandA)
        val medB = medianDouble(bandB)
        val medR = medianInt(bandR)
        val medG = medianInt(bandG)
        val medBl = medianInt(bandBl)
        val medY = medianDouble(bandY)

        val deltas = DoubleArray(bandSize) { k ->
            val dL = bandL[k] - medL
            val dA = bandA[k] - medA
            val dB = bandB[k] - medB
            sqrt(dL * dL + dA * dA + dB * dB)
        }
        val spatialMad = medianDouble(deltas)

        val temporalDrift: Double
        if (frameCount == 0) {
            emaL = medL
            emaA = medA
            emaB = medB
            emaR = medR.toDouble()
            emaG = medG.toDouble()
            emaBl = medBl.toDouble()
            temporalDrift = 0.0
        } else {
            val dL = medL - emaL
            val dA = medA - emaA
            val dB = medB - emaB
            temporalDrift = sqrt(dL * dL + dA * dA + dB * dB)
            emaL = emaAlpha * medL + (1.0 - emaAlpha) * emaL
            emaA = emaAlpha * medA + (1.0 - emaAlpha) * emaA
            emaB = emaAlpha * medB + (1.0 - emaAlpha) * emaB
            emaR = emaAlpha * medR + (1.0 - emaAlpha) * emaR
            emaG = emaAlpha * medG + (1.0 - emaAlpha) * emaG
            emaBl = emaAlpha * medBl + (1.0 - emaAlpha) * emaBl
        }
        frameCount++

        val outR = emaR.roundToInt().coerceIn(0, 255)
        val outG = emaG.roundToInt().coerceIn(0, 255)
        val outB = emaBl.roundToInt().coerceIn(0, 255)
        val rgbInt = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
        val hexRgb = "#%02X%02X%02X".format(outR, outG, outB)

        val stability = when {
            torchOn && medY > 245.0 -> ColorStability.OVEREXPOSED
            retainedRatio < 0.35 || spatialMad > 12.0 -> ColorStability.GLARE_WARNING
            spatialMad <= 6.0 && temporalDrift < 2.5 && frameCount >= 2 -> ColorStability.LOCKED
            else -> ColorStability.SETTLING
        }

        return RoiSampleResult(
            l = emaL,
            a = emaA,
            b = emaB,
            rgbInt = rgbInt,
            hexRgb = hexRgb,
            retainedRatio = retainedRatio,
            glareRatio = effectiveGlareRatio,
            spatialMad = spatialMad,
            temporalDrift = temporalDrift,
            medianY = medY,
            stability = stability,
            isHighGlare = effectiveGlareRatio > 0.15,
        )
    }

    companion object {
        private const val XN = 0.95047
        private const val YN = 1.00000
        private const val ZN = 1.08883
        private const val EPSILON = 216.0 / 24389.0
        private const val KAPPA = 24389.0 / 27.0

        /**
         * Pure JVM helper computing circular ROI bounds inside [cropLeft..cropRight, cropTop..cropBottom]
         * clamped to `[0..frameWidth, 0..frameHeight]`. Falls back to full frame if crop is invalid/empty.
         */
        fun computeCropRoiBounds(
            frameWidth: Int,
            frameHeight: Int,
            cropLeft: Int,
            cropTop: Int,
            cropRight: Int,
            cropBottom: Int,
        ): RoiCircleBounds {
            val cl = cropLeft.coerceIn(0, frameWidth)
            val ct = cropTop.coerceIn(0, frameHeight)
            val cr = cropRight.coerceIn(0, frameWidth)
            val cb = cropBottom.coerceIn(0, frameHeight)
            val validCrop = (cr - cl) >= 8 && (cb - ct) >= 8
            val activeW = if (validCrop) cr - cl else frameWidth
            val activeH = if (validCrop) cb - ct else frameHeight
            val cx = if (validCrop) (cl + cr) / 2 else frameWidth / 2
            val cy = if (validCrop) (ct + cb) / 2 else frameHeight / 2
            val radius = max(4, (min(activeW, activeH) * 0.04).roundToInt())
            return RoiCircleBounds(centerX = cx, centerY = cy, radius = radius)
        }

        /**
         * IEC 61966-2-1 sRGB [0..255] -> CIE D65/2° Lab.
         * Verified test vector: #FF6A13 -> [63.03, 53.39, 68.31].
         */
        fun srgbToLabD65(r: Int, g: Int, b: Int): DoubleArray {
            val rl = srgbChannelToLinear(r / 255.0)
            val gl = srgbChannelToLinear(g / 255.0)
            val bl = srgbChannelToLinear(b / 255.0)

            val x = 0.4124564 * rl + 0.3575761 * gl + 0.1804375 * bl
            val y = 0.2126729 * rl + 0.7151522 * gl + 0.0721750 * bl
            val z = 0.0193339 * rl + 0.1191920 * gl + 0.9503041 * bl

            val fx = labF(x / XN)
            val fy = labF(y / YN)
            val fz = labF(z / ZN)

            return doubleArrayOf(
                116.0 * fy - 16.0,
                500.0 * (fx - fy),
                200.0 * (fy - fz),
            )
        }

        private fun srgbChannelToLinear(c: Double): Double =
            if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

        private fun labF(t: Double): Double =
            if (t > EPSILON) cbrt(t) else (KAPPA * t + 16.0) / 116.0

        private fun medianDouble(values: DoubleArray): Double {
            if (values.isEmpty()) return 0.0
            val sorted = values.copyOf().apply { sort() }
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5
        }

        private fun medianInt(values: IntArray): Int {
            if (values.isEmpty()) return 0
            val sorted = values.copyOf().apply { sort() }
            return sorted[sorted.size / 2]
        }

        fun deltaE76(l1: Double, a1: Double, b1: Double, l2: Double, a2: Double, b2: Double): Double {
            val dL = l1 - l2
            val dA = a1 - a2
            val dB = b1 - b2
            return sqrt(dL * dL + dA * dA + dB * dB)
        }

        fun isCardboardLab(l: Double, a: Double, b: Double): Boolean =
            l in 40.0..72.0 && a in 4.0..18.0 && b in 12.0..32.0 && abs(a) > 3.5
    }
}
