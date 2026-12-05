package com.bambusnaptap.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrAnalyzerTest {

    @Test
    fun uprightDimensions_swapsFor90And270PortraitCameraRotation() {
        assertEquals(720 to 1280, OcrAnalyzer.uprightDimensions(1280, 720, 90))
        assertEquals(720 to 1280, OcrAnalyzer.uprightDimensions(1280, 720, 270))
        assertEquals(1280 to 720, OcrAnalyzer.uprightDimensions(1280, 720, 0))
        assertEquals(1280 to 720, OcrAnalyzer.uprightDimensions(1280, 720, 180))
    }

    @Test
    fun rotateCropRectToUpright_exactMathAcross0_90_180_270Degrees() {
        // Sensor buffer 1280x720, asymmetric sensor crop [100, 200, 1100, 600]
        assertEquals(
            PixelRect(100, 200, 1100, 600),
            OcrAnalyzer.rotateCropRectToUpright(100, 200, 1100, 600, 1280, 720, 0),
        )
        // 90° CW: (x, y) -> (H - y, x) => [720 - 600, 100, 720 - 200, 1100] = [120, 100, 520, 1100]
        assertEquals(
            PixelRect(120, 100, 520, 1100),
            OcrAnalyzer.rotateCropRectToUpright(100, 200, 1100, 600, 1280, 720, 90),
        )
        // 180° CW: (x, y) -> (W - x, H - y) => [1280 - 1100, 720 - 600, 1280 - 100, 720 - 200]
        assertEquals(
            PixelRect(180, 120, 1180, 520),
            OcrAnalyzer.rotateCropRectToUpright(100, 200, 1100, 600, 1280, 720, 180),
        )
        // 270° CW: (x, y) -> (y, W - x) => [200, 1280 - 1100, 600, 1280 - 100] = [200, 180, 600, 1180]
        assertEquals(
            PixelRect(200, 180, 600, 1180),
            OcrAnalyzer.rotateCropRectToUpright(100, 200, 1100, 600, 1280, 720, 270),
        )
    }

    @Test
    fun rotateCropRectToUpright_fallsBackToFullFrameWhenCropIsEmpty() {
        assertEquals(
            PixelRect(0, 0, 720, 1280),
            OcrAnalyzer.rotateCropRectToUpright(0, 0, 0, 0, 1280, 720, 90),
        )
        assertEquals(
            PixelRect(0, 0, 1280, 720),
            OcrAnalyzer.rotateCropRectToUpright(500, 300, 500, 300, 1280, 720, 0),
        )
    }

    @Test
    fun filterLinesToCrop_rejectsOffScreenAdjacentSpoolsOn20to9Viewport() {
        // Xiaomi 14 20:9 portrait viewport inside 4:3 sensor 1280x960 rotated 90° CW:
        // Sensor crop [0, 192, 1280, 768] -> Upright crop [192, 0, 768, 1280] (width 576, height 1280)
        val uprightCrop = OcrAnalyzer.rotateCropRectToUpright(
            cropLeft = 0,
            cropTop = 192,
            cropRight = 1280,
            cropBottom = 768,
            bufferWidth = 1280,
            bufferHeight = 960,
            rotationDegrees = 90,
        )
        assertEquals(PixelRect(192, 0, 768, 1280), uprightCrop)

        val result = OcrAnalyzer.filterLinesToCrop(
            lines = listOf(
                // Left off-screen neighboring spool (centerX = 80 < 192)
                "PLA Silk Gold" to PixelRect(10, 500, 150, 560),
                // On-screen target spool centered in viewport (centerX = 480, centerY = 640)
                "PETG HF White" to PixelRect(360, 610, 600, 670),
                // Right off-screen neighboring spool (centerX = 860 > 768)
                "ABS Black" to PixelRect(790, 620, 930, 680),
            ),
            uprightCrop = uprightCrop,
        )

        assertEquals("PETG HF White", result.rawText)
        assertTrue(result.crosshairOverlapsText)
    }

    @Test
    fun filterLinesToCrop_alignsCrosshairToAsymmetricCropCenterNotFullSensorCenter() {
        // Asymmetric upright crop [200, 100, 600, 900] -> center is (400, 500)
        val crop = PixelRect(200, 100, 600, 900)
        // Text sitting at crop center (400, 500) MUST trigger crosshair overlap
        val hit = OcrAnalyzer.filterLinesToCrop(
            lines = listOf("PLA Matte" to PixelRect(360, 480, 440, 520)),
            uprightCrop = crop,
        )
        assertTrue(hit.crosshairOverlapsText)

        // Text sitting at bottom-right inside crop (550, 820) must be kept in rawText but NOT overlap crosshair
        val noHit = OcrAnalyzer.filterLinesToCrop(
            lines = listOf("PLA Matte" to PixelRect(500, 800, 590, 840)),
            uprightCrop = crop,
        )
        assertEquals("PLA Matte", noHit.rawText)
        assertFalse(noHit.crosshairOverlapsText)
    }

    @Test
    fun rotatedPortraitFrame_detectsTextOverlappingCenterCrosshair() {
        val (upW, upH) = OcrAnalyzer.uprightDimensions(1280, 720, 90)
        val centerBox = OcrAnalyzer.pixelBoxToNormalized(
            left = 200,
            top = 600,
            right = 520,
            bottom = 680,
            uprightWidth = upW,
            uprightHeight = upH,
        )
        assertNotNull(centerBox)
        assertTrue(OcrAnalyzer.intersectsCenterCrosshair(centerBox!!))
    }

    @Test
    fun offCenterStickerLabel_doesNotTriggerCrosshairOverlapWhenAimedAtFilament() {
        val upperLeftBox = OcrAnalyzer.pixelBoxToNormalized(100, 100, 400, 300, 1000, 1000)!!
        val lowerRightBox = OcrAnalyzer.pixelBoxToNormalized(600, 620, 920, 820, 1000, 1000)!!
        assertFalse(OcrAnalyzer.anyBoxOverlapsCrosshair(listOf(upperLeftBox, lowerRightBox)))
    }

    @Test
    fun paddedEdgeOfCrosshair_catchesAdjacentStickerLine() {
        val adjacentLine = OcrAnalyzer.pixelBoxToNormalized(300, 380, 700, 450, 1000, 1000)!!
        assertTrue(OcrAnalyzer.intersectsCenterCrosshair(adjacentLine))
    }

    @Test
    fun invalidOrZeroAreaBox_returnsNullSafely() {
        assertNull(OcrAnalyzer.pixelBoxToNormalized(100, 100, 100, 200, 1000, 1000))
        assertNull(OcrAnalyzer.pixelBoxToNormalized(100, 100, 200, 200, 0, 1000))
        assertNull(OcrAnalyzer.pixelBoxToCropNormalized(PixelRect(10, 10, 10, 20), PixelRect(0, 0, 100, 100)))
    }
}
