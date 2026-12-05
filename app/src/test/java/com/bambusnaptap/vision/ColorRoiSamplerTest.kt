package com.bambusnaptap.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorRoiSamplerTest {

    @Test
    fun srgbToLabD65_matchesBambuOrangeVector() {
        val lab = ColorRoiSampler.srgbToLabD65(0xFF, 0x6A, 0x13)
        assertEquals(63.03, lab[0], 0.05)
        assertEquals(53.39, lab[1], 0.05)
        assertEquals(68.31, lab[2], 0.05)
    }

    @Test
    fun rejectsSpecularGlareAndDarkGrooves_preservingTrueOrange() {
        val sampler = ColorRoiSampler()
        val n = 100
        val rs = IntArray(n)
        val gs = IntArray(n)
        val bs = IntArray(n)

        // 15% specular white glare, 20% dark grooves, 65% true Bambu Orange (#FF6A13 -> 240,102,19)
        for (i in 0 until 15) {
            rs[i] = 255; gs[i] = 255; bs[i] = 255
        }
        for (i in 15 until 35) {
            rs[i] = 25; gs[i] = 10; bs[i] = 3
        }
        for (i in 35 until 100) {
            rs[i] = 240; gs[i] = 102; bs[i] = 19
        }

        val first = sampler.sampleRgbPixels(rs, gs, bs, n, torchOn = false)
        assertNotNull(first)
        val second = sampler.sampleRgbPixels(rs, gs, bs, n, torchOn = false)!!

        assertEquals(ColorStability.LOCKED, second.stability)
        assertEquals("#F06613", second.hexRgb)
        assertEquals(0.85, second.retainedRatio, 0.01)
        assertFalse(second.isHighGlare)
    }

    @Test
    fun preservesGenuineWhiteFilament_withoutFalseGlareRejection() {
        val sampler = ColorRoiSampler()
        val n = 100
        val rs = IntArray(n) { 252 }
        val gs = IntArray(n) { 252 }
        val bs = IntArray(n) { 250 }

        sampler.sampleRgbPixels(rs, gs, bs, n, torchOn = false)
        val res = sampler.sampleRgbPixels(rs, gs, bs, n, torchOn = false)!!

        assertEquals(1.0, res.retainedRatio, 0.001)
        assertEquals(0.0, res.glareRatio, 0.001)
        assertEquals(ColorStability.LOCKED, res.stability)
        assertTrue(res.l > 95.0)
    }

    @Test
    fun flagsGlareWarningWhenMajorityClippedAndChromatic() {
        val sampler = ColorRoiSampler()
        val n = 100
        val rs = IntArray(n)
        val gs = IntArray(n)
        val bs = IntArray(n)

        // 70% chromatic glare (red channel clipped at 255, green low -> not white!)
        for (i in 0 until 70) {
            rs[i] = 255; gs[i] = 90; bs[i] = 90
        }
        for (i in 70 until 100) {
            rs[i] = 180; gs[i] = 40; bs[i] = 40
        }

        val res = sampler.sampleRgbPixels(rs, gs, bs, n, torchOn = false)!!
        assertEquals(ColorStability.GLARE_WARNING, res.stability)
        assertTrue(res.isHighGlare)
        assertTrue(res.retainedRatio < 0.35)
    }

    @Test
    fun flagsOverexposedWhenTorchOnAndMedianYAbove245() {
        val sampler = ColorRoiSampler()
        val n = 64
        val rs = IntArray(n) { 250 }
        val gs = IntArray(n) { 250 }
        val bs = IntArray(n) { 250 }

        val res = sampler.sampleRgbPixels(rs, gs, bs, n, torchOn = true)!!
        assertEquals(ColorStability.OVEREXPOSED, res.stability)
    }

    @Test
    fun computeCropRoiBounds_honorsViewportCropRectAndFallsBackOnEmpty() {
        val cropped = ColorRoiSampler.computeCropRoiBounds(
            frameWidth = 1280,
            frameHeight = 720,
            cropLeft = 200,
            cropTop = 100,
            cropRight = 1000,
            cropBottom = 600,
        )
        assertEquals(600, cropped.centerX)
        assertEquals(350, cropped.centerY)
        assertEquals(20, cropped.radius) // 500 * 0.04 = 20

        val fallback = ColorRoiSampler.computeCropRoiBounds(
            frameWidth = 1280,
            frameHeight = 720,
            cropLeft = 0,
            cropTop = 0,
            cropRight = 0,
            cropBottom = 0,
        )
        assertEquals(640, fallback.centerX)
        assertEquals(360, fallback.centerY)
        assertEquals(29, fallback.radius)
    }
}
