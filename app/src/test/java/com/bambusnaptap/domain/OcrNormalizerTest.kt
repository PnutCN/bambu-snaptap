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
        val norm = OcrNormalizer.normalizeText("Ｐ１Ａ 啞光 絲綢 漸變 PE7G PEIG A8S")
        assertTrue(norm.contains("PLA"))
        assertTrue(norm.contains("哑光"))
        assertTrue(norm.contains("丝绸"))
        assertTrue(norm.contains("渐变"))
        assertTrue(norm.contains("PETG"))
        assertTrue(norm.contains("ABS"))
        assertFalse(norm.contains("PEIG"))
    }

    @Test
    fun extractFrameTokens_wordBoundaryPreventsFalsePositives() {
        val sig = OcrNormalizer.extractFrameTokens(
            "Recommended print speed 10 pcs package standard 1.75mm GFA00",
            sampleCatalog,
        )
        assertFalse(sig.basePolymers.contains("PA"))
        assertFalse(sig.basePolymers.contains("PC"))
        assertFalse(sig.colorKeywords.contains("red"))
        // Bambu material ID GFA00 must NOT false-trigger GF (glass fiber)!
        assertFalse(FinishType.GF in sig.finishes)
    }

    @Test
    fun extractFrameTokens_parsesThirdPartyLabelsFiberSuffixesSplitWordsAndWeights() {
        // ELEGOO PLA+ with colour:Yellow (no space after colon)
        val esun = OcrNormalizer.extractFrameTokens(
            "eSUN PLA+ 1.1kg 190-230°C colour:Orange",
            sampleCatalog,
        )
        assertTrue("PLA" in esun.basePolymers)
        assertTrue("tough" in esun.rawFinishHints)
        assertEquals(1000, esun.preferredWeightG)
        assertEquals(190..230, esun.hotendTempRangeC)
        assertTrue(esun.colorKeywords.any { it == "orange" || it == "橙色" })

        // Polymaker PolyTerra
        val poly = OcrNormalizer.extractFrameTokens("Polymaker PolyTerra Charcoal 500g", sampleCatalog)
        assertTrue("PLA" in poly.basePolymers)
        assertTrue(FinishType.MATTE in poly.finishes)
        assertEquals(500, poly.preferredWeightG)
        assertTrue(poly.colorKeywords.contains("charcoal"))

        // P1: ALIZ PETG-CF15 & PA6-GF30 fiber-percentage suffixes
        val cf15 = OcrNormalizer.extractFrameTokens("PETG-CF15 黑色 重量：500G", sampleCatalog)
        assertTrue("PETG" in cf15.basePolymers)
        assertTrue(FinishType.CF in cf15.finishes)
        assertEquals(500, cf15.preferredWeightG)
        assertTrue("black" in cf15.colorKeywords)

        val gf30 = OcrNormalizer.extractFrameTokens("PA6-GF30 Black", sampleCatalog)
        assertTrue("PA" in gf30.basePolymers)
        assertTrue(FinishType.GF in gf30.finishes)

        // P1: B.BAMBOO space-split "Trans lucent" + "梦幻琉璃" + "PEIG"
        val trans = OcrNormalizer.extractFrameTokens("PEIG\nTrans lucent\n梦幻琉璃", sampleCatalog)
        assertTrue("PETG" in trans.basePolymers)
        assertTrue(FinishType.TRANSLUCENT in trans.finishes)
        assertTrue("clear" in trans.colorKeywords)

        // P2: "彩虹" does NOT force FinishType.SILK; "PETG Basi" & "经济型" map to basic
        val rainbowPetg = OcrNormalizer.extractFrameTokens("PETG Basic 彩虹糖果色", sampleCatalog)
        assertTrue("PETG" in rainbowPetg.basePolymers)
        assertTrue(rainbowPetg.mentionsMultiColor)
        assertFalse("Multi-color rainbow must NOT force FinishType.SILK", FinishType.SILK in rainbowPetg.finishes)

        val truncBasi = OcrNormalizer.extractFrameTokens("B.BA MBOO PETG Basi", sampleCatalog)
        assertTrue("basic" in truncBasi.rawFinishHints)

        val r3dEco = OcrNormalizer.extractFrameTokens("R3D PETG 经济型 黄色", sampleCatalog)
        assertTrue("basic" in r3dEco.rawFinishHints)
        assertTrue("yellow" in r3dEco.colorKeywords)
    }

    @Test
    fun stickyOcrAccumulator_latchesHighPrecisionOnFrame1AndMergesPendingOnShutter() {
        val acc = StickyOcrAccumulator(latchThreshold = 2)

        // Frame 1: High-precision tokens (PLA, Matte, 炭黑) latch immediately for instant Shutter;
        // soft hint ("basic" via "经济型" or "tough" via "PLA+") stays pending until frame 2 or includePending=true!
        val s1 = acc.observeFrame("PLA+ Matte 炭黑", sampleCatalog)
        assertTrue("PLA" in s1.basePolymers)
        assertTrue(FinishType.MATTE in s1.finishes)
        assertTrue(s1.colorKeywords.contains("炭黑"))
        assertFalse("Soft 'tough' hint waits for 2nd frame in live HUD", "tough" in s1.rawFinishHints)

        // Instant Shutter tap calls currentSignals(includePending = true) -> includes pending soft hint!
        val shutterSignals = acc.currentSignals(includePending = true)
        assertTrue("tough" in shutterSignals.rawFinishHints)

        // Frame 2: soft hint latches permanently
        val s2 = acc.observeFrame("PLA+ Matte 炭黑", sampleCatalog)
        assertTrue("tough" in s2.rawFinishHints)

        // Frame 3: user tilts camera to plain filament rim (empty OCR) -> latched pills persist!
        val s3 = acc.observeFrame("", sampleCatalog)
        assertTrue("PLA" in s3.basePolymers)
        assertTrue(FinishType.MATTE in s3.finishes)

        // Dismiss a pill -> removed and stays suppressed even if seen again
        val mattePillId = s3.pills.first { it.kind == TokenKind.FINISH && it.canonical == "matte" }.id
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

    @Test
    fun engineeringPolymersAndCachedRegexes_workAcrossRepeatedCalls() {
        val petCf = OcrNormalizer.extractFrameTokens("Bambu PET-CF Black 1kg", sampleCatalog)
        assertTrue("PET" in petCf.basePolymers)
        assertFalse("PETG" in petCf.basePolymers)
        assertTrue(FinishType.CF in petCf.finishes)

        val ppsCf = OcrNormalizer.extractFrameTokens("PPS-CF 黑色", sampleCatalog)
        assertTrue("PPS" in ppsCf.basePolymers)
        assertTrue(FinishType.CF in ppsCf.finishes)

        val ppaCf = OcrNormalizer.extractFrameTokens("PPA-CF Black", sampleCatalog)
        assertTrue("PA" in ppaCf.basePolymers)
        assertTrue(FinishType.CF in ppaCf.finishes)

        // Exercise cached regex paths repeatedly (Bug #11)
        repeat(10) {
            val sig = OcrNormalizer.extractFrameTokens("PETG-CF15 黑色 PLA Matte 橙色", sampleCatalog)
            assertTrue("PETG" in sig.basePolymers)
            assertTrue("PLA" in sig.basePolymers)
            assertTrue("black" in sig.colorKeywords)
        }
    }
}
