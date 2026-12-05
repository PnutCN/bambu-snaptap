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
        aliases: List<String> = emptyList(),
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
            aliases = aliases,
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
        variant("PLA/PLA Basic/Yellow", "PLA", "PLA Basic", "Yellow", "黄色", FinishType.BASIC, listOf("F4EE2AFF"), code = "10400", prior = 0.04),
        variant("PLA/PLA Basic/Jade White", "PLA", "PLA Basic", "Jade White", "玉石白", FinishType.BASIC, listOf("FFFFFFFF"), code = "10100", prior = 0.04, aliases = listOf("白色")),
        variant("PLA/PLA Basic/Cocoa Brown", "PLA", "PLA Basic", "Cocoa Brown", "可可棕", FinishType.BASIC, listOf("6F5034FF"), code = "10802", prior = 0.04),
        variant("PLA/PLA Basic/Black", "PLA", "PLA Basic", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "10101", prior = 0.04),
        variant("PLA/PLA Matte/Charcoal", "PLA", "PLA Matte", "Charcoal", "炭黑", FinishType.MATTE, listOf("000000FF"), code = "11101", prior = 0.04),
        variant("PLA/PLA Silk+/Black", "PLA", "PLA Silk+", "Black", "黑色", FinishType.SILK, listOf("000000FF"), code = "13105", prior = 0.03),
        variant("PLA/PLA-CF/Black", "PLA", "PLA-CF", "Black", "黑色", FinishType.CF, listOf("000000FF"), code = "14100", prior = 0.03),
        variant("PETG/PETG HF/Black", "PETG", "PETG HF", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "33101", prior = 0.04),
        variant("PETG/PETG HF/White", "PETG", "PETG HF", "White", "白色", FinishType.BASIC, listOf("FFFFFFFF"), code = "33100", prior = 0.04),
        variant("PETG/PETG HF/Yellow", "PETG", "PETG HF", "Yellow", "黄色", FinishType.BASIC, listOf("FFD00BFF"), code = "33400", prior = 0.04),
        variant("PETG/PETG HF/Cream", "PETG", "PETG HF", "Cream", "奶油白", FinishType.BASIC, listOf("F9DFB9FF"), code = "33403", prior = 0.04),
        variant("PETG/PETG Basic/Red", "PETG", "PETG Basic", "Red", "红色", FinishType.BASIC, listOf("BC0900FF"), prior = 0.00),
        variant("PETG/PETG CF/Black", "PETG", "PETG CF", "Black", "黑色", FinishType.CF, listOf("000000FF"), code = "32100", prior = 0.03),
        variant("PETG/PETG Matte/Baby Blue", "PETG", "PETG Matte", "Baby Blue", "浅蓝", FinishType.MATTE, listOf("97C5D0FF"), prior = 0.02),
        variant("PETG/PETG Translucent/Translucent Teal", "PETG", "PETG Translucent", "Translucent Teal", "半透青绿", FinishType.TRANSLUCENT, listOf("77EDD780"), colorType = ColorType.TRANSLUCENT, prior = 0.03, alpha = 128),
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
            aliases = listOf("彩虹", "四色彩虹"),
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
        assertTrue("Each polymer should be capped at <= 2 in black tie cluster, got $categories", categories.groupingBy { it }.eachCount().values.all { it <= 2 })
        assertTrue("At least 3 distinct polymers should surface in Top 5, got $categories", categories.distinct().size >= 3)
        assertTrue("PETG should surface in Top 5", "PETG" in categories)
        assertTrue("ABS should surface in Top 5", "ABS" in categories)
        assertFalse(res.candidates.any { it.variant.id == "PETG/PETG Translucent/Clear" })
        assertFalse(res.candidates.any { it.variant.id == "PLA/PLA Basic/Blue" })
    }

    @Test
    fun colorOnlyMode_drainsTieOverflowBeforeNonMatchingColors() {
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
    fun thermalSafetyGate_confirmedPetgNeverDriftsToPlaMultiColor() {
        // Reproduces IMG_4234: PETG Basic 彩虹糖果色 aimed directly at pink/multi-color strands
        val pinkLab = LabColor(59.26, 40.28, 5.47)
        val mintLab = LabColor(75.0, -30.0, 5.0)
        val ocr = OcrSignals(
            basePolymers = setOf("PETG"),
            finishes = setOf(FinishType.BASIC),
            rawFinishHints = setOf("multi", "basic"),
            colorKeywords = setOf("彩虹"),
        )
        val singleRes = matcher.match(catalog, SnapQuery(primaryLab = pinkLab, ocrSignals = ocr))
        assertTrue(
            "Top-5 must stay 100% PETG, got ${singleRes.candidates.map { it.variant.id }}",
            singleRes.candidates.all { it.variant.category == "PETG" },
        )

        val dualRes = matcher.match(catalog, SnapQuery(primaryLab = pinkLab, secondaryLab = mintLab, ocrSignals = ocr))
        assertTrue(
            "Dual-sample Top-5 must stay 100% PETG (zero PLA thermal risk), got ${dualRes.candidates.map { it.variant.id }}",
            dualRes.candidates.all { it.variant.category == "PETG" },
        )
        // Honest reason badge: never claim "材质+双色" if sMat < 0.8
        val plaCandidate = matcher.match(
            catalog,
            SnapQuery(primaryLab = pinkLab, secondaryLab = mintLab, ocrSignals = ocr, topK = catalog.size),
        ).candidates.first { it.variant.id == "PLA/PLA Silk Multi-Color/Dawn Radiance" }
        assertFalse("Mismatched polymer must never show 材质+双色 badge", plaCandidate.reasonBadge.startsWith("材质"))
    }

    @Test
    fun stickerSurfaceAutoDeweighting_rescuesWhitePaperAndCardboardSpools() {
        // Reproduces IMG_4243: R3D PETG 黑色 photographed on WHITE paper sticker (#EBE8DF, Lab=[92.0,-0.6,4.7])
        val whiteStickerLab = LabColor(92.0, -0.55, 4.73)
        val petgBlackOcr = OcrSignals(basePolymers = setOf("PETG"), colorKeywords = setOf("黑色", "black"))
        val resBlack = matcher.match(catalog, SnapQuery(primaryLab = whiteStickerLab, ocrSignals = petgBlackOcr))
        assertTrue(resBlack.stickerSurfaceAutoDeprioritized)
        assertEquals("PETG/PETG HF/Black", resBlack.candidates.first().variant.id)

        // Reproduces IMG_4241: R3D PETG 黄色 on WHITE paper sticker -> PETG HF/Yellow #1!
        val petgYellowOcr = OcrSignals(basePolymers = setOf("PETG"), colorKeywords = setOf("黄色", "yellow"))
        val resYellow = matcher.match(catalog, SnapQuery(primaryLab = whiteStickerLab, ocrSignals = petgYellowOcr))
        assertTrue(resYellow.stickerSurfaceAutoDeprioritized)
        assertEquals("PETG/PETG HF/Yellow", resYellow.candidates.first().variant.id)

        // Reproduces IMG_4244: ALIZ PETG-CF15 黑色 on WHITE paper sticker -> PETG CF/Black #1!
        val petgCfOcr = OcrSignals(
            basePolymers = setOf("PETG"),
            finishes = setOf(FinishType.CF),
            rawFinishHints = setOf("cf"),
            colorKeywords = setOf("黑色", "black"),
        )
        val resCf = matcher.match(catalog, SnapQuery(primaryLab = whiteStickerLab, ocrSignals = petgCfOcr))
        assertTrue(resCf.stickerSurfaceAutoDeprioritized)
        assertEquals("PETG/PETG CF/Black", resCf.candidates.first().variant.id)

        // Reproduces IMG_4233 / IMG_4237: ELEGOO PLA+ White on BROWN cardboard sticker -> PLA Basic/Jade White #1!
        val cardboardLab = LabColor(54.94, 7.34, 19.66)
        val plaWhiteOcr = OcrSignals(
            basePolymers = setOf("PLA"),
            finishes = setOf(FinishType.TOUGH),
            rawFinishHints = setOf("tough"),
            colorKeywords = setOf("white"),
        )
        val resWhite = matcher.match(catalog, SnapQuery(primaryLab = cardboardLab, ocrSignals = plaWhiteOcr))
        assertTrue(resWhite.stickerSurfaceAutoDeprioritized)
        assertTrue(resWhite.suggestOcrOnlyForCardboard)
        assertEquals("PLA/PLA Basic/Jade White", resWhite.candidates.first().variant.id)

        // Reproduces IMG_4239: PETG Translucent 梦幻琉璃 with crosshairOverlapsText=true -> Clear #1 over White!
        val transOcr = OcrSignals(
            basePolymers = setOf("PETG"),
            finishes = setOf(FinishType.TRANSLUCENT),
            rawFinishHints = setOf("translucent"),
            colorKeywords = setOf("clear"),
        )
        val resTrans = matcher.match(
            catalog,
            SnapQuery(primaryLab = whiteStickerLab, ocrSignals = transOcr, crosshairOverlapsText = true),
        )
        assertTrue(resTrans.stickerSurfaceAutoDeprioritized)
        assertEquals("PETG/PETG Translucent/Clear", resTrans.candidates.first().variant.id)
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

        val fused = matcher.match(catalog, SnapQuery(primaryLab = cardboardLab, ocrSignals = blueOcr))
        assertTrue(fused.suggestOcrOnlyForCardboard)
        assertTrue(fused.stickerSurfaceAutoDeprioritized)
        assertEquals("PLA/PLA Basic/Blue", fused.candidates.first().variant.id)

        val ocrOnly = matcher.match(catalog, SnapQuery(primaryLab = cardboardLab, ocrSignals = blueOcr, ignoreColor = true))
        assertEquals(MatchMode.OCR_ONLY, ocrOnly.mode)
        assertEquals("PLA/PLA Basic/Blue", ocrOnly.candidates.first().variant.id)
        assertFalse(ocrOnly.suggestOcrOnlyForCardboard)
    }

    @Test
    fun writableTieBreak_favorsWritableSlightlyAndUnlocksWhenUserImported() {
        val officialZeroDump = variant(
            id = "PETG/PETG Matte/Yellow",
            cat = "PETG",
            mat = "PETG Matte",
            nameEn = "Yellow",
            nameZh = "黄色",
            finish = FinishType.BASIC,
            rgba = listOf("FFD00BFF"),
            prior = 0.04,
        ).copy(dumps = emptyList(), isOfficial = true, closestWritableVariantId = "PETG/PETG HF/Yellow")

        val bundled = variant(
            id = "PETG/PETG HF/Yellow",
            cat = "PETG",
            mat = "PETG HF",
            nameEn = "Yellow",
            nameZh = "黄色",
            finish = FinishType.BASIC,
            rgba = listOf("FFD00BFF"),
            prior = 0.04,
        )

        val yellowLab = ColorMath.rgbaHexToLab("FFD00BFF")
        // Identical color & prior: bundled writable variant wins via +0.015 tie-break
        val baseRes = matcher.match(listOf(officialZeroDump, bundled), SnapQuery(primaryLab = yellowLab))
        assertEquals("PETG/PETG HF/Yellow", baseRes.candidates.first().variant.id)
        assertEquals(2, baseRes.candidates.size)

        // When official 0-dump variant has a stronger finish match (Matte), it still ranks #1 cleanly
        val matteOfficial = officialZeroDump.copy(finish = FinishType.MATTE)
        val matteOcr = OcrSignals(basePolymers = setOf("PETG"), finishes = setOf(FinishType.MATTE), rawFinishHints = setOf("matte"))
        val matteRes = matcher.match(listOf(matteOfficial, bundled), SnapQuery(primaryLab = yellowLab, ocrSignals = matteOcr))
        assertEquals("PETG/PETG Matte/Yellow", matteRes.candidates.first().variant.id)

        // Once user imports a genuine dump for officialZeroDump, score gap disappears
        val importedRes = matcher.match(
            listOf(officialZeroDump, bundled),
            SnapQuery(primaryLab = yellowLab, importedVariantIds = setOf(officialZeroDump.id)),
        )
        assertEquals(
            importedRes.candidates[0].score,
            importedRes.candidates[1].score,
            1e-6,
        )
    }
}
