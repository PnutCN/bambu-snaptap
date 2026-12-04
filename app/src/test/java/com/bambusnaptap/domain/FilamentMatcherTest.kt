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
import com.bambusnaptap.data.LabColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilamentMatcherTest {

    private val matcher = FilamentMatcher()

    private fun variant(
        id: String,
        cat: String,
        mat: String,
        nameEn: String,
        nameZh: String,
        finish: FinishType,
        rgba: List<String>,
        colorType: ColorType = ColorType.SOLID,
        code: String? = null,
        prior: Double = 0.04,
        alpha: Int = 255,
    ): FilamentVariant {
        val labs = rgba.map {
            val c = ColorMath.rgbaHexToLab(it)
            listOf(c.l, c.a, c.b)
        }
        val comp = if (alpha in 1..254) {
            rgba.map {
                val c = ColorMath.rgbaHexToCompositedLab(it)
                listOf(c.l, c.a, c.b)
            }
        } else null
        return FilamentVariant(
            id = id,
            category = cat,
            material = mat,
            filamentCode = code,
            nameEn = nameEn,
            nameZh = nameZh,
            finish = finish,
            colorType = colorType,
            colorsRgba = rgba,
            colorsLab = labs,
            colorsLabComposited = comp,
            alpha = alpha,
            prior = prior,
            dumps = listOf(DumpEntry(0, "01020304", 1, 1000)),
        )
    }

    private val catalog = listOf(
        variant("PLA/PLA Basic/Orange", "PLA", "PLA Basic", "Orange", "橙色", FinishType.BASIC, listOf("FF6A13FF"), code = "10300", prior = 0.04),
        variant("PLA/PLA Basic/Black", "PLA", "PLA Basic", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "10101", prior = 0.04),
        variant("PLA/PLA Matte/Charcoal", "PLA", "PLA Matte", "Charcoal", "炭黑", FinishType.MATTE, listOf("000000FF"), code = "11101", prior = 0.04),
        variant("PLA/PLA Silk+/Black", "PLA", "PLA Silk+", "Black", "黑色", FinishType.SILK, listOf("000000FF"), code = "13105", prior = 0.03),
        variant("PLA/PLA-CF/Black", "PLA", "PLA-CF", "Black", "黑色", FinishType.CF, listOf("000000FF"), code = "14100", prior = 0.03),
        variant("PETG/PETG HF/Black", "PETG", "PETG HF", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "33101", prior = 0.04),
        variant("ABS/ABS/Black", "ABS", "ABS", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "40101", prior = 0.03),
        variant("ASA/ASA/Black", "ASA", "ASA", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "45101", prior = 0.03),
        variant("PLA/PLA Basic/Blue", "PLA", "PLA Basic", "Blue", "蓝色", FinishType.BASIC, listOf("0A2989FF"), code = "10601", prior = 0.04),
        variant(
            "PLA/PLA Silk Multi-Color/Dawn Radiance",
            "PLA",
            "PLA Silk Multi-Color",
            "Dawn Radiance",
            "晨曦彩虹",
            FinishType.SILK,
            listOf("EC984CFF", "6CD4BCFF", "A66EB9FF", "D87694FF"),
            colorType = ColorType.MULTI,
            prior = 0.03,
        ),
        variant(
            "PETG/PETG Translucent/Clear",
            "PETG",
            "PETG Translucent",
            "Clear",
            "透明",
            FinishType.TRANSLUCENT,
            listOf("00000000"),
            colorType = ColorType.CLEAR,
            prior = 0.03,
            alpha = 0,
        ),
    )

    @Test
    fun colorOnlyMode_enforcesPolymerDiversityOnBlackTieCluster() {
        val blackLab = ColorMath.srgbToLab(3, 3, 3)
        val res = matcher.match(catalog, SnapQuery(primaryLab = blackLab, topK = 5))
        assertEquals(MatchMode.COLOR_ONLY, res.mode)
        assertEquals(5, res.candidates.size)

        val categories = res.candidates.map { it.variant.category }
        assertTrue("PLA should be capped at <= 2 in black tie cluster, got $categories", categories.count { it == "PLA" } <= 2)
        assertTrue("PETG should surface in Top 5", "PETG" in categories)
        assertTrue("ABS should surface in Top 5", "ABS" in categories)
        assertTrue("ASA should surface in Top 5", "ASA" in categories)
        // Translucent Clear (#00000000) MUST NOT match black!
        assertFalse(res.candidates.any { it.variant.id == "PETG/PETG Translucent/Clear" })
        // Non-black Blue MUST NOT sneak into Top 5
        assertFalse(res.candidates.any { it.variant.id == "PLA/PLA Basic/Blue" })
    }

    @Test
    fun colorOnlyMode_drainsTieOverflowBeforeNonMatchingColors() {
        // Only 3 black polymers (4 PLA + 1 PETG + 1 ABS = 6 blacks) + 1 Blue:
        // Under <=2/polymer cap, first pass fills 4 slots (2 PLA + 1 PETG + 1 ABS);
        // 5th slot MUST drain black PLA overflow (ΔE < 3), NEVER non-black PLA Basic/Blue (ΔE > 30)!
        val subset = catalog.filterNot { it.id == "ASA/ASA/Black" }
        val blackLab = ColorMath.srgbToLab(3, 3, 3)
        val res = matcher.match(subset, SnapQuery(primaryLab = blackLab, topK = 5))
        assertEquals(5, res.candidates.size)
        assertTrue(
            "All 5 results must be black tie-cluster variants, got ${res.candidates.map { it.variant.id }}",
            res.candidates.all { it.variant.primaryRgbaHex == "000000FF" },
        )
        assertFalse(res.candidates.any { it.variant.id == "PLA/PLA Basic/Blue" })
    }

    @Test
    fun fullFusion_materialAndColorOverrideWorkAccurately() {
        val blackLab = ColorMath.srgbToLab(4, 4, 4)
        val ocr = OcrSignals(basePolymers = setOf("PETG"), rawFinishHints = setOf("hf"))
        val res = matcher.match(catalog, SnapQuery(primaryLab = blackLab, ocrSignals = ocr))
        assertEquals(MatchMode.FULL_FUSION, res.mode)
        assertEquals("PETG/PETG HF/Black", res.candidates.first().variant.id)

        // Material Override chip re-ranks to PLA Matte only
        val ov = matcher.match(catalog, SnapQuery(primaryLab = blackLab, materialOverride = "PLA Matte"))
        assertEquals(1, ov.candidates.size)
        assertEquals("PLA/PLA Matte/Charcoal", ov.candidates.first().variant.id)
    }

    @Test
    fun dualColorSample_promotesMultiColorSilkOverSolid() {
        val lab1 = ColorMath.rgbaHexToLab("EC984CFF")
        val lab2 = ColorMath.rgbaHexToLab("6CD4BCFF")
        val res = matcher.match(catalog, SnapQuery(primaryLab = lab1, secondaryLab = lab2))
        assertEquals("PLA/PLA Silk Multi-Color/Dawn Radiance", res.candidates.first().variant.id)
    }

    @Test
    fun translucentClear_matchesBrightNeutralSample() {
        val clearSample = LabColor(85.0, 0.5, 1.5)
        val res = matcher.match(catalog, SnapQuery(primaryLab = clearSample))
        assertEquals("PETG/PETG Translucent/Clear", res.candidates.first().variant.id)
    }

    @Test
    fun ocrOnlyAndCardboardBoxAutoSuggestion() {
        val cardboardLab = LabColor(58.0, 10.0, 22.0)
        val blueOcr = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("蓝色", "blue"))

        // Seeing cardboard while OCR reads PLA + Blue suggests OCR-Only mode
        val fused = matcher.match(catalog, SnapQuery(primaryLab = cardboardLab, ocrSignals = blueOcr))
        assertTrue(fused.suggestOcrOnlyForCardboard)

        // Switching ignoreColor = true ranks PLA Basic Blue #1 cleanly
        val ocrOnly = matcher.match(catalog, SnapQuery(primaryLab = cardboardLab, ocrSignals = blueOcr, ignoreColor = true))
        assertEquals(MatchMode.OCR_ONLY, ocrOnly.mode)
        assertEquals("PLA/PLA Basic/Blue", ocrOnly.candidates.first().variant.id)
        assertFalse(ocrOnly.suggestOcrOnlyForCardboard)
    }
}
