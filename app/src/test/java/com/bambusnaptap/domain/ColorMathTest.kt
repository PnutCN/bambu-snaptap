/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.LabColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMathTest {

    @Test
    fun srgbToLab_matchesVerifiedD65Vectors() {
        // #FF6A13 (Bambu PLA Basic Orange)
        val orange = ColorMath.srgbToLab(0xFF, 0x6A, 0x13)
        assertEquals(63.03, orange.l, 0.01)
        assertEquals(53.39, orange.a, 0.01)
        assertEquals(68.31, orange.b, 0.01)

        // Pure black and pure white
        val black = ColorMath.srgbToLab(0, 0, 0)
        assertEquals(0.0, black.l, 0.01)
        assertEquals(0.0, black.a, 0.01)
        assertEquals(0.0, black.b, 0.01)

        val white = ColorMath.srgbToLab(255, 255, 255)
        assertEquals(100.0, white.l, 0.01)
        assertEquals(0.0, white.a, 0.02)
        assertEquals(0.0, white.b, 0.02)
    }

    @Test
    fun deltaE2000_matchesSharmaWuDalal2005Table1() {
        // Pair 1
        assertEquals(
            2.0425,
            ColorMath.deltaE2000(
                LabColor(50.0, 2.6772, -79.7751),
                LabColor(50.0, 0.0, -82.7485),
            ),
            0.0005,
        )
        // Pair 2
        assertEquals(
            2.8615,
            ColorMath.deltaE2000(
                LabColor(50.0, 3.1571, -77.2803),
                LabColor(50.0, 0.0, -82.7485),
            ),
            0.0005,
        )
        // Pair 4
        assertEquals(
            1.0000,
            ColorMath.deltaE2000(
                LabColor(50.0, -1.3802, -84.2814),
                LabColor(50.0, 0.0, -82.7485),
            ),
            0.0005,
        )
        // Pair 17 (hue angle wrap-around)
        assertEquals(
            4.3065,
            ColorMath.deltaE2000(
                LabColor(50.0, 2.5, 0.0),
                LabColor(50.0, 0.0, -2.5),
            ),
            0.0005,
        )
        // Pair 20 (zero chroma)
        assertEquals(
            2.3669,
            ColorMath.deltaE2000(
                LabColor(50.0, 0.0, 0.0),
                LabColor(50.0, -1.0, 2.0),
            ),
            0.0005,
        )
    }

    @Test
    fun deltaE2000Adaptive_preservesAchromaticLightnessAndRelaxesChromaticLightness() {
        // Achromatic dark gray vs black (C=0): kL remains ~1.0, adaptive == standard
        val black = LabColor(0.0, 0.0, 0.0)
        val darkGray = LabColor(25.0, 0.0, 0.0)
        val stdNeutral = ColorMath.deltaE2000(black, darkGray, kL = 1.0)
        val adaptNeutral = ColorMath.deltaE2000Adaptive(black, darkGray)
        assertEquals(stdNeutral, adaptNeutral, 0.01)

        // Chromatic orange with exposure shift (+12 L*): adaptive < standard (kL = 1.5)
        val orange = LabColor(63.03, 53.39, 68.31)
        val brightOrange = LabColor(75.03, 53.39, 68.31)
        val stdChromatic = ColorMath.deltaE2000(orange, brightOrange, kL = 1.0)
        val adaptChromatic = ColorMath.deltaE2000Adaptive(orange, brightOrange)
        assertTrue("Adaptive ΔE ($adaptChromatic) should be smaller than std ($stdChromatic)", adaptChromatic < stdChromatic * 0.75)
    }

    @Test
    fun translucentAndClear_alphaHandlingPreventsBlackCollision() {
        // Clear (#00000000) maps to bright neutral clear target, NOT [0,0,0]
        val clear = ColorMath.rgbaHexToLab("00000000")
        assertEquals(ColorMath.CLEAR_FILAMENT_LAB, clear)
        assertTrue(clear.l > 80.0)

        // Semi-transparent blue (#0047BB80) composited over neutral gray is lighter than raw
        val raw = ColorMath.rgbaHexToLab("0047BB80")
        val comp = ColorMath.rgbaHexToCompositedLab("0047BB80")
        assertTrue(comp.l > raw.l + 15.0)
    }

    @Test
    fun isCardboardBrown_detectsKraftBoxWithoutFalsePositives() {
        assertTrue(ColorMath.isCardboardBrown(LabColor(58.0, 10.0, 22.0)))
        assertFalse(ColorMath.isCardboardBrown(LabColor(63.03, 53.39, 68.31))) // Vivid orange
        assertFalse(ColorMath.isCardboardBrown(LabColor(35.0, 20.0, -55.0))) // Cobalt blue
    }

    @Test
    fun isNeutralPaperWhite_detectsWhiteStickersWithoutChromaticFalsePositives() {
        assertTrue(ColorMath.isNeutralPaperWhite(LabColor(93.28, -1.74, 4.84))) // R3D white sticker
        assertTrue(ColorMath.isNeutralPaperWhite(LabColor(86.14, -1.23, 2.34))) // ALIZ white sticker
        assertTrue(ColorMath.isNeutralPaperWhite(LabColor(76.15, -2.08, -0.72))) // Shadowed white sticker
        assertFalse(ColorMath.isNeutralPaperWhite(LabColor(56.2, 7.8, 20.09))) // Brown cardboard
        assertFalse(ColorMath.isNeutralPaperWhite(LabColor(85.0, -5.0, 65.0))) // Bright yellow filament
    }
}
