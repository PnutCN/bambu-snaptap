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
    fun rotatedPortraitFrame_detectsTextOverlappingCenterCrosshair() {
        // CameraX raw sensor buffer is 1280x720 with rotationDegrees=90 -> ML Kit upright frame is 720x1280.
        val (upW, upH) = OcrAnalyzer.uprightDimensions(1280, 720, 90)
        // Text line centered around (360, 640) in upright portrait pixels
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
        // Landscape upright 1000x1000 frame: sticker text sits in upper-left [0.10..0.40, 0.10..0.30],
        // while crosshair sits at [0.44..0.56, 0.44..0.56] over the filament rim.
        val upperLeftBox = OcrAnalyzer.pixelBoxToNormalized(100, 100, 400, 300, 1000, 1000)!!
        val lowerRightBox = OcrAnalyzer.pixelBoxToNormalized(600, 620, 920, 820, 1000, 1000)!!
        assertFalse(OcrAnalyzer.anyBoxOverlapsCrosshair(listOf(upperLeftBox, lowerRightBox)))
    }

    @Test
    fun paddedEdgeOfCrosshair_catchesAdjacentStickerLine() {
        // Line bottom ends at y = 0.45 (inside [0.44..0.56] padded center zone)
        val adjacentLine = OcrAnalyzer.pixelBoxToNormalized(300, 380, 700, 450, 1000, 1000)!!
        assertTrue(OcrAnalyzer.intersectsCenterCrosshair(adjacentLine))
    }

    @Test
    fun invalidOrZeroAreaBox_returnsNullSafely() {
        assertNull(OcrAnalyzer.pixelBoxToNormalized(100, 100, 100, 200, 1000, 1000))
        assertNull(OcrAnalyzer.pixelBoxToNormalized(100, 100, 200, 200, 0, 1000))
    }
}
