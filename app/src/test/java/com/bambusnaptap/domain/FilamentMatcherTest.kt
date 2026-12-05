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
import org.junit.Assert.assertNull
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
        variant("PLA/PLA Basic/Jade White", "PLA", "PLA Basic", "Jade White", "玉石白", FinishType.BASIC, listOf("FFFFFFFF"), code = "10100", prior = 0.04, aliases = listOf("白色", "白")),
        variant("PLA/PLA Matte/Ivory White", "PLA", "PLA Matte", "Ivory White", "象牙白", FinishType.MATTE, listOf("FFFFFFFF"), code = "11100", prior = 0.04, aliases = listOf("白色", "哑光白")),
        variant("PLA/PLA Silk+/White", "PLA", "PLA Silk+", "White", "丝绸白", FinishType.SILK, listOf("FFFFFFFF"), code = "13109", prior = 0.03, aliases = listOf("白色", "正白")),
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
        assertEquals(2, ov.candidates.size)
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

    @Test
    fun silkWhiteRegression_symmetricDeltaEAndUnrequestedSpecialtyGuard() {
        val indoorWhite = LabColor(82.0, 0.0, 0.0)
        val whitePaper = LabColor(92.0, -0.55, 4.73)
        val cardboard = LabColor(54.94, 7.34, 19.66)

        // 1) COLOR_ONLY on indoor shaded white (L*=82, a=0, b=0) against white pool:
        //    identical #FFFFFF colors MUST receive identical ΔE2000, and mainstream white leads (NEVER Silk+ White!)
        val whitePool = catalog.filter { it.primaryRgbaHex == "FFFFFFFF" }
        val colorOnly = matcher.match(whitePool, SnapQuery(primaryLab = indoorWhite, topK = whitePool.size))
        assertEquals(MatchMode.COLOR_ONLY, colorOnly.mode)
        assertTrue(
            "Expected mainstream white #1 in COLOR_ONLY, got ${colorOnly.candidates.first().variant.id}",
            colorOnly.candidates.first().variant.id in setOf("PLA/PLA Basic/Jade White", "PETG/PETG HF/White"),
        )
        assertFalse(colorOnly.candidates.first().variant.id == "PLA/PLA Silk+/White")
        val basicDe = colorOnly.candidates.first { it.variant.id == "PLA/PLA Basic/Jade White" }.deltaE!!
        val silkDe = colorOnly.candidates.first { it.variant.id == "PLA/PLA Silk+/White" }.deltaE!!
        assertEquals("Identical #FFFFFF variants must have identical ΔE2000", basicDe, silkDe, 1e-6)

        // 2) OCR "White" / "白色" ONLY (no polymer) + indoor white (L*=82) across full catalog:
        //    NEVER PLA Silk+/White!
        for (kw in listOf("white", "白色")) {
            val res = matcher.match(
                catalog,
                SnapQuery(primaryLab = indoorWhite, ocrSignals = OcrSignals(colorKeywords = setOf(kw))),
            )
            assertTrue(
                "White-only ($kw) #1 must be mainstream white, got ${res.candidates.first().variant.id}",
                res.candidates.first().variant.id in setOf(
                    "PLA/PLA Basic/Jade White",
                    "PLA/PLA Matte/Ivory White",
                    "PETG/PETG HF/White",
                ),
            )
            assertFalse("White-only ($kw) must NOT rank PLA Silk+/White #1", res.candidates.first().variant.id == "PLA/PLA Silk+/White")
        }

        // 3) OCR "PLA" + "White"/"白色" (no "+") on indoor white, white paper, AND cardboard -> Jade White #1!
        for (lab in listOf(indoorWhite, whitePaper, cardboard)) {
            for (kw in listOf("white", "白色")) {
                val plaWhiteOcr = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf(kw))
                val res = matcher.match(catalog, SnapQuery(primaryLab = lab, ocrSignals = plaWhiteOcr))
                assertEquals(
                    "PLA + $kw on Lab=$lab must rank PLA Basic/Jade White #1",
                    "PLA/PLA Basic/Jade White",
                    res.candidates.first().variant.id,
                )
            }
        }

        // 4) Explicit OCR "PLA Silk" + "White" MUST STILL rank PLA Silk+/White #1!
        val plaSilkWhiteOcr = OcrSignals(
            basePolymers = setOf("PLA"),
            finishes = setOf(FinishType.SILK),
            rawFinishHints = setOf("silk"),
            colorKeywords = setOf("white", "白色"),
        )
        val silkRes = matcher.match(catalog, SnapQuery(primaryLab = indoorWhite, ocrSignals = plaSilkWhiteOcr))
        assertEquals("PLA/PLA Silk+/White", silkRes.candidates.first().variant.id)
    }

    @Test
    fun auditC3_C7_C9_C10_C12_andInvariants_systematicColorAndSafetyGuards() {
        val extended = catalog + listOf(
            variant("PLA/PLA Basic/Bambu Green", "PLA", "PLA Basic", "Bambu Green", "拓竹绿", FinishType.BASIC, listOf("00AE42FF"), code = "10501", prior = 0.04),
            variant("PLA/PLA Basic/Green", "PLA", "PLA Basic", "Green", "绿色", FinishType.BASIC, listOf("005F61FF"), code = "10500", prior = 0.00).copy(isOfficial = false),
            variant("PLA/PLA Lite/White", "PLA", "PLA Lite", "White", "白色", FinishType.BASIC, listOf("FFFFFFFF"), prior = 0.01),
            variant("PLA/PLA Matte/Scarlet Red", "PLA", "PLA Matte", "Scarlet Red", "猩红", FinishType.MATTE, listOf("DE4343FF"), code = "11200", prior = 0.04),
            variant("PLA/PLA Matte/Terracotta", "PLA", "PLA Matte", "Terracotta", "砖红色", FinishType.MATTE, listOf("B15533FF"), code = "11201", prior = 0.04),
            variant("PLA/PLA Matte/Sakura Pink", "PLA", "PLA Matte", "Sakura Pink", "樱花粉", FinishType.MATTE, listOf("E8AFCFFF"), code = "11202", prior = 0.04),
            variant("PLA/PLA Basic/Pink", "PLA", "PLA Basic", "Pink", "粉色", FinishType.BASIC, listOf("F55A74FF"), code = "10203", prior = 0.04),
            variant("PLA/PLA Basic/Light Gray", "PLA", "PLA Basic", "Light Gray", "浅灰", FinishType.BASIC, listOf("D1D3D5FF"), code = "10104", prior = 0.04),
            variant("TPU/TPU for AMS/Black", "TPU", "TPU for AMS", "Black", "黑色", FinishType.FLEXIBLE, listOf("000000FF"), prior = 0.02),
            variant("TPU/TPU 75A (2.85mm)/Green", "TPU", "TPU 75A (2.85mm)", "Grass Green", "草绿色", FinishType.FLEXIBLE, listOf("7CCC6CFF"), prior = 0.00).copy(diameterMm = 2.85),
            variant("TPU/TPU for AMS/Neon Green", "TPU", "TPU for AMS", "Neon Green", "荧光绿", FinishType.FLEXIBLE, listOf("90FF1AFF"), prior = 0.02),
            variant("PLA/PLA Silk Multi-Color/Aurora Purple", "PLA", "PLA Silk Multi-Color", "Aurora Purple", "星云紫", FinishType.SILK, listOf("7F3696FF", "006EC9FF"), colorType = ColorType.DUAL, prior = 0.03),
            variant("PLA/PLA Wood/Classic Birch", "PLA", "PLA Wood", "Classic Birch", "经典白桦", FinishType.WOOD, listOf("D9C5A0FF"), prior = 0.02),
        )

        val whitePaper = LabColor(92.0, -0.55, 4.73)
        val cardboard = LabColor(54.94, 7.34, 19.66)

        // C3: No-polymer "Black" on white paper triggers deprio and ranks mainstream Black #1
        val noPolyBlack = matcher.match(extended, SnapQuery(primaryLab = whitePaper, ocrSignals = OcrSignals(colorKeywords = setOf("black"))))
        assertTrue(noPolyBlack.stickerSurfaceAutoDeprioritized)
        assertTrue(
            "Expected mainstream Black #1, got ${noPolyBlack.candidates.first().variant.id}",
            noPolyBlack.candidates.first().variant.id in setOf("PLA/PLA Basic/Black", "PETG/PETG HF/Black", "PLA/PLA Matte/Charcoal"),
        )

        // C3: No-polymer "White" on cardboard ranks mainstream White #1 (NEVER PLA Wood/Classic Birch!)
        val noPolyWhiteCardboard = matcher.match(extended, SnapQuery(primaryLab = cardboard, ocrSignals = OcrSignals(colorKeywords = setOf("white"))))
        assertTrue(noPolyWhiteCardboard.stickerSurfaceAutoDeprioritized)
        assertFalse(noPolyWhiteCardboard.candidates.first().variant.id.contains("Wood"))

        // C3: Shaded indoor white (L*=84) in COLOR_ONLY puts opaque Light Gray ahead of unrequested Translucent Clear!
        val shadedWhite = matcher.match(extended, SnapQuery(primaryLab = LabColor(84.0, 0.0, 0.0)))
        assertEquals("PLA/PLA Basic/Light Gray", shadedWhite.candidates.first().variant.id)

        // C7: 2.85mm TPU 75A penalized unless OCR mentions 2.85/75a
        val tpuGreenOcr = OcrSignals(basePolymers = setOf("TPU"), colorKeywords = setOf("green"))
        val tpu175Res = matcher.match(extended, SnapQuery(primaryLab = LabColor(70.0, -35.0, 35.0), ocrSignals = tpuGreenOcr))
        assertEquals("TPU/TPU for AMS/Neon Green", tpu175Res.candidates.first().variant.id)

        val tpu285Res = matcher.match(extended, SnapQuery(primaryLab = LabColor(70.0, -35.0, 35.0), ocrSignals = tpuGreenOcr.copy(mentions285mm = true)))
        assertEquals("TPU/TPU 75A (2.85mm)/Green", tpu285Res.candidates.first().variant.id)

        // C9: Active official Bambu Green beats legacy isOfficial=false PLA Basic/Green on "PLA Green"
        val plaGreen = matcher.match(extended, SnapQuery(primaryLab = whitePaper, ocrSignals = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("green"))))
        assertEquals("PLA/PLA Basic/Bambu Green", plaGreen.candidates.first().variant.id)

        // C10: "PLA High Speed White" (hf hint) ranks PLA Basic/Jade White above niche PLA Lite/White
        val plaHfWhite = matcher.match(
            extended,
            SnapQuery(primaryLab = LabColor(96.0, 0.0, 0.0), ocrSignals = OcrSignals(basePolymers = setOf("PLA"), rawFinishHints = setOf("hf"), colorKeywords = setOf("white"))),
        )
        assertEquals("PLA/PLA Basic/Jade White", plaHfWhite.candidates.first().variant.id)

        // C12: "哑光 PLA 粉色" ranks PLA Matte/Sakura Pink #1 (never PLA Basic/Pink!); "哑光 PLA 红色" ranks Scarlet Red > Terracotta!
        val mattePink = matcher.match(
            extended,
            SnapQuery(primaryLab = LabColor(65.0, 50.0, 10.0), ocrSignals = OcrSignals(basePolymers = setOf("PLA"), finishes = setOf(FinishType.MATTE), rawFinishHints = setOf("matte"), colorKeywords = setOf("pink"))),
        )
        assertEquals("PLA/PLA Matte/Sakura Pink", mattePink.candidates.first().variant.id)

        val matteRed = matcher.match(
            extended,
            SnapQuery(primaryLab = cardboard, ocrSignals = OcrSignals(basePolymers = setOf("PLA"), finishes = setOf(FinishType.MATTE), rawFinishHints = setOf("matte"), colorKeywords = setOf("red"))),
        )
        assertEquals("PLA/PLA Matte/Scarlet Red", matteRed.candidates.first().variant.id)

        // Invariant #2: Unique multi-word variant name "Aurora Purple" exempts PLA Silk Multi-Color from niche penalty!
        val aurora = matcher.match(
            extended,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("aurora purple"))),
        )
        assertEquals("PLA/PLA Silk Multi-Color/Aurora Purple", aurora.candidates.first().variant.id)
    }

    @Test
    fun thermalPolymerGate_blocksConflictingBare5DigitCode_whileHonoringMatchingBambuCodes() {
        val tpu95aBlack = variant("TPU/TPU 95A/Black", "TPU", "TPU 95A", "Black", "黑色", FinishType.FLEXIBLE, listOf("000000FF"), code = "50101", prior = 0.01)
        val tpu95aHfBlack = variant("TPU/TPU 95A HF/Black", "TPU", "TPU 95A HF", "Black", "黑色", FinishType.FLEXIBLE, listOf("101820FF"), code = "51100", prior = 0.02)
        val pool = catalog + listOf(tpu95aBlack, tpu95aHfBlack)
        val whitePaper = LabColor(92.0, -0.55, 4.73)

        // Layer 2: Even if a stray 5-digit code "50101" (TPU) ever entered OcrSignals alongside confirmed PETG,
        // the thermal polymer gate MUST keep PETG HF/Black #1 and NEVER let TPU override PETG!
        val conflictingOcr = OcrSignals(
            exactCodes = setOf("50101"),
            basePolymers = setOf("PETG"),
            colorKeywords = setOf("black"),
        )
        val petgRes = matcher.match(pool, SnapQuery(primaryLab = whitePaper, ocrSignals = conflictingOcr))
        assertEquals("PETG/PETG HF/Black", petgRes.candidates.first().variant.id)
        assertTrue("Top-5 must stay 100% PETG", petgRes.candidates.all { it.variant.category == "PETG" })

        // Genuine matching Bambu codes STILL hit #1!
        val bambuWhiteRes = matcher.match(
            pool,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrSignals(exactCodes = setOf("10100"), basePolymers = setOf("PLA"))),
        )
        assertEquals("PLA/PLA Basic/Jade White", bambuWhiteRes.candidates.first().variant.id)

        val bambuTpuRes = matcher.match(
            pool,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrSignals(exactCodes = setOf("51100"), basePolymers = setOf("TPU"), colorKeywords = setOf("black"))),
        )
        assertEquals("TPU/TPU 95A HF/Black", bambuTpuRes.candidates.first().variant.id)
    }

    @Test
    fun optionA_petgBasicDefaultForStandardPetg_petgHfForExplicitHfOrHfOnlyColor() {
        val petgPool = listOf(
            variant("PETG/PETG Basic/Black", "PETG", "PETG Basic", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "30105", prior = 0.04),
            variant("PETG/PETG Basic/Dark Beige", "PETG", "PETG Basic", "Dark Beige", "深米色", FinishType.BASIC, listOf("DBC8B6FF"), code = "30401", prior = 0.04),
            variant("PETG/PETG Basic/White", "PETG", "PETG Basic", "White", "白色", FinishType.BASIC, listOf("FFFFFFFF"), code = "30106", prior = 0.04),
            variant("PETG/PETG Basic/Yellow", "PETG", "PETG Basic", "Yellow", "黄色", FinishType.BASIC, listOf("FCE300FF"), code = "30402", prior = 0.04),
            variant("PETG/PETG HF/Black", "PETG", "PETG HF", "Black", "黑色", FinishType.BASIC, listOf("000000FF"), code = "33101", prior = 0.03),
            variant("PETG/PETG HF/White", "PETG", "PETG HF", "White", "白色", FinishType.BASIC, listOf("FFFFFFFF"), code = "33100", prior = 0.03),
            variant("PETG/PETG HF/Yellow", "PETG", "PETG HF", "Yellow", "黄色", FinishType.BASIC, listOf("FFD00BFF"), code = "33400", prior = 0.03),
            variant("PETG/PETG HF/Cream", "PETG", "PETG HF", "Cream", "奶油白", FinishType.BASIC, listOf("F9DFB9FF"), code = "33403", prior = 0.03),
            variant("PETG/PETG Matte/Black", "PETG", "PETG Matte", "Black", "黑色", FinishType.MATTE, listOf("000000FF"), prior = 0.02),
        )
        val whitePaper = LabColor(92.0, -0.55, 4.73)

        // 1) Bare "PETG Black" -> #1 PETG Basic/Black, #2 PETG HF/Black
        val bareBlack = matcher.match(
            petgPool,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrNormalizer.extractFrameTokens("PETG Black", petgPool)),
        )
        assertEquals("PETG/PETG Basic/Black", bareBlack.candidates[0].variant.id)
        assertEquals("PETG/PETG HF/Black", bareBlack.candidates[1].variant.id)

        // 2) "R3D PETG 经济型 黑色" -> #1 PETG Basic/Black, #2 PETG HF/Black
        val r3dBlack = matcher.match(
            petgPool,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrNormalizer.extractFrameTokens("R3D PETG 经济型 黑色", petgPool)),
        )
        assertEquals("PETG/PETG Basic/Black", r3dBlack.candidates[0].variant.id)
        assertEquals("PETG/PETG HF/Black", r3dBlack.candidates[1].variant.id)

        // 3) "SUNLU PETG White" -> #1 PETG Basic/White, #2 PETG HF/White
        val sunluWhite = matcher.match(
            petgPool,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrNormalizer.extractFrameTokens("SUNLU PETG White", petgPool)),
        )
        assertEquals("PETG/PETG Basic/White", sunluWhite.candidates[0].variant.id)
        assertEquals("PETG/PETG HF/White", sunluWhite.candidates[1].variant.id)

        // 4) Explicit HF / 高速 / 高流 / Rapid -> #1 PETG HF, #2 PETG Basic!
        for (label in listOf("PETG HF Black", "高速 PETG 黑色", "高流 PETG 黑色")) {
            val res = matcher.match(
                petgPool,
                SnapQuery(primaryLab = whitePaper, ocrSignals = OcrNormalizer.extractFrameTokens(label, petgPool)),
            )
            assertEquals("Expected PETG HF/Black #1 for '$label'", "PETG/PETG HF/Black", res.candidates[0].variant.id)
            assertEquals("Expected PETG Basic/Black #2 for '$label'", "PETG/PETG Basic/Black", res.candidates[1].variant.id)
        }
        val rapidWhite = matcher.match(
            petgPool,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrNormalizer.extractFrameTokens("Rapid PETG White", petgPool)),
        )
        assertEquals("PETG/PETG HF/White", rapidWhite.candidates[0].variant.id)
        assertEquals("PETG/PETG Basic/White", rapidWhite.candidates[1].variant.id)

        // 5) HF-only color ("PETG Cream" / "PETG 奶油白") even on neutral white sticker -> #1 PETG HF/Cream (NOT Dark Beige)!
        for (label in listOf("PETG Cream", "PETG 奶油白")) {
            val hfOnlyCream = matcher.match(
                petgPool,
                SnapQuery(primaryLab = whitePaper, ocrSignals = OcrNormalizer.extractFrameTokens(label, petgPool)),
            )
            assertEquals("Expected PETG HF/Cream #1 for '$label'", "PETG/PETG HF/Cream", hfOnlyCream.candidates[0].variant.id)
        }
    }

    @Test
    fun reasonKindAndStickerSurfaceReasonKind_coverAllModesAndConflicts() {
        val whiteLab = ColorMath.rgbaHexToLab("FFFFFFFF")
        val blackLab = ColorMath.rgbaHexToLab("000000FF")
        val whitePaper = LabColor(92.0, -0.5, 2.0)
        val cardboard = LabColor(60.0, 9.0, 22.0)

        // 1) EXACT_CODE
        val exactRes = matcher.match(
            catalog,
            SnapQuery(primaryLab = blackLab, ocrSignals = OcrSignals(exactCodes = setOf("10101"), basePolymers = setOf("PLA"))),
        )
        assertEquals(MatchReasonKind.EXACT_CODE, exactRes.candidates.first().reasonKind)
        assertNull(exactRes.stickerSurfaceReasonKind)

        // 2) OCR_ONLY modes (mat+color, mat-only, generic)
        val ocrMatColor = matcher.match(
            catalog,
            SnapQuery(ignoreColor = true, ocrSignals = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("black"))),
        )
        assertEquals(MatchReasonKind.OCR_ONLY_MAT_COLOR, ocrMatColor.candidates.first().reasonKind)

        val ocrMat = matcher.match(
            catalog,
            SnapQuery(ignoreColor = true, ocrSignals = OcrSignals(basePolymers = setOf("PLA"))),
        )
        assertEquals(MatchReasonKind.OCR_ONLY_MAT, ocrMat.candidates.first().reasonKind)

        val ocrGeneric = matcher.match(
            catalog,
            SnapQuery(ignoreColor = true, ocrSignals = OcrSignals(colorKeywords = setOf("black"))),
        )
        assertEquals(MatchReasonKind.OCR_ONLY_GENERIC, ocrGeneric.candidates.first().reasonKind)

        // 3) Sticker surface conflicts -> WHITE_PAPER_CONFLICT, CARDBOARD_CONFLICT, CROSSHAIR_ON_TEXT
        val whiteConflict = matcher.match(
            catalog,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("black"))),
        )
        assertEquals(StickerSurfaceReasonKind.WHITE_PAPER_CONFLICT, whiteConflict.stickerSurfaceReasonKind)
        assertEquals(MatchReasonKind.STICKER_PRIORITY_MAT_COLOR, whiteConflict.candidates.first().reasonKind)

        val whiteColorOnlyConflict = matcher.match(
            catalog,
            SnapQuery(primaryLab = whitePaper, ocrSignals = OcrSignals(colorKeywords = setOf("black"))),
        )
        assertEquals(StickerSurfaceReasonKind.WHITE_PAPER_CONFLICT, whiteColorOnlyConflict.stickerSurfaceReasonKind)
        assertEquals(MatchReasonKind.STICKER_PRIORITY_COLOR, whiteColorOnlyConflict.candidates.first().reasonKind)

        val cardboardConflict = matcher.match(
            catalog,
            SnapQuery(primaryLab = cardboard, ocrSignals = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("black"))),
        )
        assertEquals(StickerSurfaceReasonKind.CARDBOARD_CONFLICT, cardboardConflict.stickerSurfaceReasonKind)
        assertEquals(MatchReasonKind.STICKER_PRIORITY_MAT_COLOR, cardboardConflict.candidates.first().reasonKind)

        val textOverlap = matcher.match(
            catalog,
            SnapQuery(
                primaryLab = blackLab,
                crosshairOverlapsText = true,
                ocrSignals = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("black")),
            ),
        )
        assertEquals(StickerSurfaceReasonKind.CROSSHAIR_ON_TEXT, textOverlap.stickerSurfaceReasonKind)
        assertEquals(MatchReasonKind.STICKER_PRIORITY_MAT_COLOR, textOverlap.candidates.first().reasonKind)

        // 4) COLOR_ONLY & COLOR_ONLY_DUAL
        val colorOnly = matcher.match(catalog, SnapQuery(primaryLab = blackLab))
        assertEquals(MatchReasonKind.COLOR_ONLY, colorOnly.candidates.first().reasonKind)

        val colorOnlyDual = matcher.match(
            catalog,
            SnapQuery(primaryLab = ColorMath.rgbaHexToLab("2255AAFF"), secondaryLab = ColorMath.rgbaHexToLab("CC22AAFF")),
        )
        assertEquals(MatchReasonKind.COLOR_ONLY_DUAL, colorOnlyDual.candidates.first().reasonKind)

        // 5) FULL_FUSION modes (dual, dual+mat, mat+color, mat, color)
        val fusionDual = matcher.match(
            catalog,
            SnapQuery(
                primaryLab = ColorMath.rgbaHexToLab("2255AAFF"),
                secondaryLab = ColorMath.rgbaHexToLab("CC22AAFF"),
                ocrSignals = OcrSignals(basePolymers = setOf("PLA")),
            ),
        )
        assertEquals(MatchReasonKind.FUSION_DUAL, fusionDual.candidates.first().reasonKind)

        val fusionDualMat = matcher.match(
            catalog,
            SnapQuery(
                primaryLab = ColorMath.rgbaHexToLab("2255AAFF"),
                secondaryLab = ColorMath.rgbaHexToLab("CC22AAFF"),
                ocrSignals = OcrSignals(basePolymers = setOf("PLA"), rawFinishHints = setOf("dual")),
            ),
        )
        assertEquals(MatchReasonKind.FUSION_DUAL_MAT, fusionDualMat.candidates.first().reasonKind)

        val fusionMatColor = matcher.match(
            catalog,
            SnapQuery(primaryLab = whiteLab, ocrSignals = OcrSignals(basePolymers = setOf("PLA"), colorKeywords = setOf("white"))),
        )
        assertEquals(MatchReasonKind.FUSION_MAT_COLOR, fusionMatColor.candidates.first().reasonKind)

        val fusionMat = matcher.match(
            catalog,
            SnapQuery(primaryLab = blackLab, ocrSignals = OcrSignals(basePolymers = setOf("PLA"))),
        )
        assertEquals(MatchReasonKind.FUSION_MAT, fusionMat.candidates.first().reasonKind)

        val fusionColor = matcher.match(
            catalog,
            SnapQuery(primaryLab = blackLab, ocrSignals = OcrSignals(colorKeywords = setOf("black"))),
        )
        assertEquals(MatchReasonKind.FUSION_COLOR, fusionColor.candidates.first().reasonKind)
    }
}
