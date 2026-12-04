/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.ColorType
import com.bambusnaptap.data.DumpEntry
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrNormalizerTest {

    private val sampleCatalog = listOf(
        FilamentVariant(
            id = "PLA/PLA Basic/Orange",
            category = "PLA",
            material = "PLA Basic",
            materialIds = listOf("GFA00"),
            variantIds = listOf("A00-A0"),
            filamentCode = "10300",
            nameEn = "Orange",
            nameZh = "橙色",
            aliases = listOf("橘色", "橘红"),
            finish = FinishType.BASIC,
            colorType = ColorType.SOLID,
            colorsRgba = listOf("FF6A13FF"),
            colorsLab = listOf(listOf(63.03, 53.39, 68.31)),
            dumps = listOf(DumpEntry(0, "093855FB", 1, 1000)),
        ),
        FilamentVariant(
            id = "PLA/PLA Matte/Charcoal",
            category = "PLA",
            material = "PLA Matte",
            materialIds = listOf("GFA01"),
            variantIds = listOf("A01-K1"),
            filamentCode = "11101",
            nameEn = "Charcoal",
            nameZh = "炭黑",
            aliases = listOf("哑光黑", "黑色"),
            finish = FinishType.MATTE,
            colorType = ColorType.SOLID,
            colorsRgba = listOf("000000FF"),
            colorsLab = listOf(listOf(0.0, 0.0, 0.0)),
            dumps = listOf(DumpEntry(1, "11223344", 2, 1000)),
        ),
        FilamentVariant(
            id = "PETG/PETG HF/Black",
            category = "PETG",
            material = "PETG HF",
            materialIds = listOf("GFG02"),
            variantIds = listOf("G02-K0"),
            filamentCode = "33101",
            nameEn = "Black",
            nameZh = "黑色",
            finish = FinishType.BASIC,
            colorType = ColorType.SOLID,
            colorsRgba = listOf("000000FF"),
            colorsLab = listOf(listOf(0.0, 0.0, 0.0)),
            dumps = listOf(DumpEntry(2, "22334455", 3, 1000)),
        ),
    )

    @Test
    fun normalizeText_handlesFullwidthTradChineseAndOcrConfusions() {
        val norm = OcrNormalizer.normalizeText("Ｐ１Ａ 啞光 絲綢 漸變 PE7G A8S")
        assertTrue(norm.contains("PLA"))
        assertTrue(norm.contains("哑光"))
        assertTrue(norm.contains("丝绸"))
        assertTrue(norm.contains("渐变"))
        assertTrue(norm.contains("PETG"))
        assertTrue(norm.contains("ABS"))
    }

    @Test
    fun extractFrameTokens_wordBoundaryPreventsFalsePositives() {
        // "recommended" must not match "red", "package" must not match "PA", "10 pcs" must not match "PC"
        val sig = OcrNormalizer.extractFrameTokens(
            "Recommended print speed 10 pcs package standard 1.75mm",
            sampleCatalog,
        )
        assertFalse(sig.basePolymers.contains("PA"))
        assertFalse(sig.basePolymers.contains("PC"))
        assertFalse(sig.colorKeywords.contains("red"))
    }

    @Test
    fun extractFrameTokens_parsesThirdPartyLabelsWeightsAndTemps() {
        val esun = OcrNormalizer.extractFrameTokens(
            "eSUN PLA+ 1kg 190-230°C 橙色",
            sampleCatalog,
        )
        assertTrue("PLA" in esun.basePolymers)
        assertTrue("tough" in esun.rawFinishHints)
        assertEquals(1000, esun.preferredWeightG)
        assertEquals(190..230, esun.hotendTempRangeC)
        assertTrue(esun.colorKeywords.any { it == "橙色" || it == "orange" })

        val poly = OcrNormalizer.extractFrameTokens("Polymaker PolyTerra Charcoal 500g", sampleCatalog)
        assertTrue("PLA" in poly.basePolymers)
        assertTrue(FinishType.MATTE in poly.finishes)
        assertEquals(500, poly.preferredWeightG)
        assertTrue(poly.colorKeywords.contains("charcoal"))
    }

    @Test
    fun stickyOcrAccumulator_latchesAfterTwoHitsOrImmediatelyOnExactCodeAndSupportsDismiss() {
        val acc = StickyOcrAccumulator(latchThreshold = 2)

        // Frame 1: single hit on PLA Matte should NOT lock yet
        val s1 = acc.observeFrame("PLA Matte 炭黑", sampleCatalog)
        assertTrue(s1.pills.isEmpty())

        // Frame 2: second hit latches pills
        val s2 = acc.observeFrame("PLA Matte 炭黑", sampleCatalog)
        assertTrue("PLA" in s2.basePolymers)
        assertTrue(FinishType.MATTE in s2.finishes)
        assertTrue(s2.colorKeywords.contains("炭黑"))

        // Frame 3: user tilts camera to plain filament rim (empty OCR) -> pills stay latched!
        val s3 = acc.observeFrame("", sampleCatalog)
        assertTrue("PLA" in s3.basePolymers)
        assertTrue(FinishType.MATTE in s3.finishes)

        // Dismiss a pill -> removed and stays suppressed even if seen again
        val mattePillId = s3.pills.first { it.kind == TokenKind.FINISH }.id
        val s4 = acc.dismissPill(mattePillId)
        assertFalse(FinishType.MATTE in s4.finishes)
        val s5 = acc.observeFrame("PLA Matte", sampleCatalog)
        assertFalse(FinishType.MATTE in s5.finishes)

        // Exact Bambu code latches immediately on 1 frame!
        acc.reset()
        val sCode = acc.observeFrame("Bambu 10300 GFA0O", sampleCatalog)
        assertTrue("10300" in sCode.exactCodes)
        assertTrue("GFA00" in sCode.exactCodes)
    }
}
