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

        // Generic glossy packaging copy must NOT false-trigger FinishType.SILK
        val glossyPackaging = OcrNormalizer.extractFrameTokens("PLA 白色 表面光泽度高 高亮质感", sampleCatalog)
        assertTrue("PLA" in glossyPackaging.basePolymers)
        assertFalse("Generic 光泽/高亮 copy must not latch SILK", FinishType.SILK in glossyPackaging.finishes)

        // Explicit Silk / 丝绸 / 丝光 MUST trigger FinishType.SILK
        val realSilk = OcrNormalizer.extractFrameTokens("PLA 丝绸 白色", sampleCatalog)
        assertTrue(FinishType.SILK in realSilk.finishes)

        // Exercise cached regex paths repeatedly (Bug #11)
        repeat(10) {
            val sig = OcrNormalizer.extractFrameTokens("PETG-CF15 黑色 PLA Matte 橙色", sampleCatalog)
            assertTrue("PETG" in sig.basePolymers)
            assertTrue("PLA" in sig.basePolymers)
            assertTrue("black" in sig.colorKeywords)
        }
    }

    @Test
    fun auditC1_C2_C4_C5_C6_C7_C8_C11_C13_ocrHygieneAndGuards() {
        val auditCatalog = sampleCatalog + listOf(
            FilamentVariant(
                id = "PLA/PLA Silk+/White",
                category = "PLA",
                material = "PLA Silk+",
                nameEn = "White",
                nameZh = "丝绸白",
                finish = FinishType.SILK,
                colorsRgba = listOf("FFFFFFFF"),
                colorsLab = listOf(listOf(100.0, 0.0, 0.0)),
                dumps = listOf(DumpEntry(10, "11111111", 10, 1000)),
            ),
            FilamentVariant(
                id = "PLA/PLA Basic Gradient/Arctic Whisper",
                category = "PLA",
                material = "PLA Basic Gradient",
                nameEn = "Arctic Whisper",
                nameZh = "极光蓝白",
                aliases = listOf("PLA Basic", "蓝白渐变"), // Simulated stale material alias -> must be skipped by C2 guard!
                finish = FinishType.BASIC,
                colorType = ColorType.GRADIENT,
                colorsRgba = listOf("FFFFFFFF", "0086D6FF"),
                colorsLab = listOf(listOf(100.0, 0.0, 0.0), listOf(54.0, -10.0, -45.0)),
                dumps = listOf(DumpEntry(11, "22222222", 11, 1000)),
            ),
            FilamentVariant(
                id = "PLA/PLA Basic/Hot Pink",
                category = "PLA",
                material = "PLA Basic",
                nameEn = "Hot Pink",
                nameZh = "桃红色",
                finish = FinishType.BASIC,
                colorsRgba = listOf("F5547CFF"),
                colorsLab = listOf(listOf(60.0, 62.0, 14.0)),
                dumps = listOf(DumpEntry(12, "33333333", 12, 1000)),
            ),
            FilamentVariant(
                id = "PLA/PLA Silk/Bronze",
                category = "PLA",
                material = "PLA Silk",
                nameEn = "Bronze",
                nameZh = "青铜色",
                finish = FinishType.SILK,
                colorsRgba = listOf("8E6339FF"),
                colorsLab = listOf(listOf(46.0, 14.0, 29.0)),
                dumps = listOf(DumpEntry(13, "44444444", 13, 1000)),
            ),
        )

        // C1: "SUNLU PLA+ White" MUST show neutral "颜色: 白色" (NEVER "颜色: 丝绸白"!) and emit only 1 color pill
        val whiteEn = OcrNormalizer.extractFrameTokens("SUNLU PLA+ White", auditCatalog)
        val whiteColorPills = whiteEn.pills.filter { it.kind == TokenKind.COLOR_NAME }
        assertEquals(1, whiteColorPills.size)
        assertEquals("COLOR_NAME:white", whiteColorPills.first().id)
        assertEquals("颜色: 白色", whiteColorPills.first().displayLabel)

        val whiteZh = OcrNormalizer.extractFrameTokens("PLA 白色", auditCatalog)
        assertEquals(1, whiteZh.pills.count { it.kind == TokenKind.COLOR_NAME })
        assertEquals("颜色: 白色", whiteZh.pills.first { it.kind == TokenKind.COLOR_NAME }.displayLabel)

        // C2: "Bambu Lab PLA Basic 1.75mm 1kg Refill" MUST NOT emit fake COLOR_NAME:pla basic!
        val plaBasicLabel = OcrNormalizer.extractFrameTokens("Bambu Lab PLA Basic 1.75mm 1kg Refill", auditCatalog)
        assertTrue("Expected zero COLOR_NAME pills on PLA Basic label, got ${plaBasicLabel.colorKeywords}", plaBasicLabel.colorKeywords.isEmpty())

        // C4 + Invariant #4: Single-char CJK false positives eliminated; valid forms preserved
        val uvAsa = OcrNormalizer.extractFrameTokens("抗紫外线 ASA 白色", auditCatalog)
        assertFalse("抗紫外线 must not lock purple", "purple" in uvAsa.colorKeywords)
        assertTrue("white" in uvAsa.colorKeywords)

        val sparkleBlack = OcrNormalizer.extractFrameTokens("PLA 闪粉 黑色", auditCatalog)
        assertTrue(FinishType.SPARKLE in sparkleBlack.finishes)
        assertFalse("闪粉 must not lock pink", "pink" in sparkleBlack.colorKeywords)
        assertTrue("black" in sparkleBlack.colorKeywords)

        val cjkTraps = OcrNormalizer.extractFrameTokens("防灰尘 五金 青岛 蓝牙 空白", auditCatalog)
        assertTrue("Non-color CJK traps must produce zero colors, got ${cjkTraps.colorKeywords}", cjkTraps.colorKeywords.isEmpty())

        val pinkRed = OcrNormalizer.extractFrameTokens("PLA 粉红色", auditCatalog)
        assertTrue("pink" in pinkRed.colorKeywords)
        assertFalse("粉红色 must not also lock red", "red" in pinkRed.colorKeywords)

        val brightPink = OcrNormalizer.extractFrameTokens("PLA 亮粉色", auditCatalog)
        assertTrue("亮粉色 must still detect pink", "pink" in brightPink.colorKeywords)

        for (validRed in listOf("PLA红", "颜色:红", "PLA 深红", "PLA 大红", "PLA 红色")) {
            val sig = OcrNormalizer.extractFrameTokens(validRed, auditCatalog)
            assertTrue("Expected red on '$validRed', got ${sig.colorKeywords}", "red" in sig.colorKeywords)
        }
        val redWood = OcrNormalizer.extractFrameTokens("PLA 红木 红外", auditCatalog)
        assertFalse("红木/红外 must not trigger red", "red" in redWood.colorKeywords)

        // C5: PA-CF / PA-GF detected as PA
        val paCf = OcrNormalizer.extractFrameTokens("eSUN PA-CF Black 1.75mm 1kg", auditCatalog)
        assertTrue("PA" in paCf.basePolymers)
        assertTrue(FinishType.CF in paCf.finishes)
        assertTrue("black" in paCf.colorKeywords)

        // C6 + Invariant #3: Boilerplate traps neutralized + 1.00kg weight parsed
        val boilerplate = OcrNormalizer.extractFrameTokens(
            "Customer Support: support@sunlu.com 技术支撑 Print Speed: 50-100mm/s 执行标准 GB/T 通用 Qty: 1/pc Apple iOS App Nature Friendly Biodegradable 净重1.00kg",
            auditCatalog,
        )
        assertTrue("Boilerplate must detect 0 polymers, got ${boilerplate.basePolymers}", boilerplate.basePolymers.isEmpty())
        assertTrue("Boilerplate must detect 0 finishes, got ${boilerplate.rawFinishHints}", boilerplate.rawFinishHints.isEmpty())
        assertTrue("Boilerplate must detect 0 colors, got ${boilerplate.colorKeywords}", boilerplate.colorKeywords.isEmpty())
        assertEquals(1000, boilerplate.preferredWeightG)

        val neonPink = OcrNormalizer.extractFrameTokens("天瑞 PLA 荧光粉", auditCatalog)
        assertFalse("荧光粉 must NOT lock Night Glow", FinishType.GLOW in neonPink.finishes)

        // C7: 2.85mm / 75A flag
        assertTrue(OcrNormalizer.extractFrameTokens("TPU 75A 2.85mm Black", auditCatalog).mentions285mm)
        assertFalse(OcrNormalizer.extractFrameTokens("TPU 95A 1.75mm Black", auditCatalog).mentions285mm)

        // C8: Gray, Translucent Orange, and warm chromatic Cream (#F9DFB9, C*=22.2) are NOT white-neutral; Translucent Clear IS
        assertFalse(OcrNormalizer.mentionsWhiteOrLightNeutral(OcrNormalizer.extractFrameTokens("PLA Gray", auditCatalog)))
        assertFalse(OcrNormalizer.mentionsWhiteOrLightNeutral(OcrNormalizer.extractFrameTokens("PLA Translucent Orange", auditCatalog)))
        assertFalse(OcrNormalizer.mentionsWhiteOrLightNeutral(OcrNormalizer.extractFrameTokens("PETG Cream", auditCatalog)))
        assertTrue(OcrNormalizer.mentionsWhiteOrLightNeutral(OcrNormalizer.extractFrameTokens("PETG Translucent Clear", auditCatalog)))

        // C11: Multi-word specific colors suppress subsumed generic parent pills
        val hotPink = OcrNormalizer.extractFrameTokens("PLA Basic Hot Pink", auditCatalog)
        assertTrue("hot pink" in hotPink.colorKeywords)
        assertFalse("Generic pink must be suppressed by Hot Pink", "pink" in hotPink.colorKeywords)

        val bronze = OcrNormalizer.extractFrameTokens("PLA Silk Bronze", auditCatalog)
        assertTrue("bronze" in bronze.colorKeywords)
        assertFalse("Generic gold must be suppressed by Bronze", "gold" in bronze.colorKeywords)

        // C13: extractFrameTokens().colorKeywords matches pills 1:1
        assertEquals(
            hotPink.pills.filter { it.kind == TokenKind.COLOR_NAME }.map { it.canonical }.toSet(),
            hotPink.colorKeywords,
        )
    }

    @Test
    fun stickyOcrAccumulator_preservesFilamentTilt_evictsConflictingSpool_andDecaysStaleFinish() {
        val acc = StickyOcrAccumulator(latchThreshold = 2)
        var t = 1_000L

        // Workflow A: Scan Spool A ("PLA Silk 白色") then tilt 90° to bare filament (20 empty frames) -> pills MUST persist!
        acc.observeFrame("PLA Silk 白色", sampleCatalog, nowMs = t)
        t += 300L
        var sig = acc.observeFrame("PLA Silk 白色", sampleCatalog, nowMs = t)
        assertTrue("PLA" in sig.basePolymers)
        assertTrue(FinishType.SILK in sig.finishes)
        assertTrue("white" in sig.colorKeywords)

        repeat(20) {
            t += 300L
            sig = acc.observeFrame("", sampleCatalog, nowMs = t)
        }
        assertTrue("Empty frames must preserve PLA", "PLA" in sig.basePolymers)
        assertTrue("Empty frames must preserve Silk", FinishType.SILK in sig.finishes)
        assertTrue("Empty frames must preserve white", "white" in sig.colorKeywords)

        // Workflow C: Switch to Spool B ("SUNLU PLA 白色" — same polymer & color, NO finish word!)
        // After >= 10 text-bearing frames AND >= 3000 ms, stale Silk finish decays automatically!
        repeat(12) {
            t += 300L
            sig = acc.observeFrame("SUNLU PLA 白色", sampleCatalog, nowMs = t)
        }
        assertTrue("PLA must remain", "PLA" in sig.basePolymers)
        assertTrue("white must remain", "white" in sig.colorKeywords)
        assertFalse("Stale Silk finish must decay on plain PLA White spool", FinishType.SILK in sig.finishes)

        // Workflow B: Switch to Spool C ("PETG 黑色") -> 2 consecutive frames evict PLA + white cleanly!
        t += 300L
        acc.observeFrame("PETG 黑色", sampleCatalog, nowMs = t)
        t += 300L
        sig = acc.observeFrame("PETG 黑色", sampleCatalog, nowMs = t)
        assertEquals(setOf("PETG"), sig.basePolymers)
        assertEquals(setOf("black"), sig.colorKeywords)

        // Workflow D: Scene-scoped dismissal clears after >= 8000 ms absence
        val petgId = sig.pills.first { it.kind == TokenKind.BASE_POLYMER }.id
        acc.dismissPill(petgId, nowMs = t)
        t += 500L
        assertFalse("PETG" in acc.observeFrame("PETG 黑色", sampleCatalog, nowMs = t).basePolymers)
        t += 9_000L
        acc.observeFrame("", sampleCatalog, nowMs = t) // expires absence
        t += 300L
        assertTrue("Dismissal must expire after 8s absence", "PETG" in acc.observeFrame("PETG 黑色", sampleCatalog, nowMs = t).basePolymers)
    }

    @Test
    fun androidIcuRegexGuard_noUnboundedQuantifiersInAnyLookbehind() {
        val patterns = ArrayList<Pair<String, String>>()

        // 1. Inspect every static Regex field declared on OcrNormalizer via reflection
        for (field in OcrNormalizer::class.java.declaredFields) {
            if (field.type == Regex::class.java) {
                field.isAccessible = true
                val rx = field.get(OcrNormalizer) as? Regex ?: continue
                patterns += ("OcrNormalizer.${field.name}" to rx.pattern)
            }
        }
        assertTrue("Reflection must discover OcrNormalizer static regexes", patterns.size >= 15)

        // 2. Compile & inspect every singleCjkColorRegex for every 1-char CJK synonym in COLOR_FAMILIES
        for ((family, synonyms) in OcrNormalizer.COLOR_FAMILIES) {
            for (syn in synonyms) {
                if (syn.length == 1 && syn[0].code > 0x7F) {
                    val rx = OcrNormalizer.singleCjkColorRegex(syn)
                    patterns += ("singleCjkColorRegex($family/$syn)" to rx.pattern)
                }
            }
        }

        // 3. Exercise matchesToken cache across ASCII, hyphenated, and CJK catalog tokens
        for (tok in listOf("pla", "petg-cf", "jade white", "hot pink", "pa-cf", "红色", "丝绸白", "support for pla/petg")) {
            OcrNormalizer.matchesToken("test $tok label", tok)
        }
        val cacheField = OcrNormalizer::class.java.getDeclaredField("TOKEN_REGEX_CACHE")
        cacheField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val tokenCache = cacheField.get(OcrNormalizer) as Map<String, Regex>
        for ((k, rx) in tokenCache) {
            patterns += ("TOKEN_REGEX_CACHE[$k]" to rx.pattern)
        }

        // Android ART ICU rejects *, +, or unbounded {n,} inside any lookbehind (?<=...) / (?<!...)
        val unboundedBrace = Regex("\\{\\d+,\\s*\\}")
        for ((name, pat) in patterns) {
            for (lb in extractLookbehindBodies(pat)) {
                assertFalse("Android ICU forbids '*' in lookbehind ($name): $lb", containsUnescapedChar(lb, '*'))
                assertFalse("Android ICU forbids '+' in lookbehind ($name): $lb", containsUnescapedChar(lb, '+'))
                assertFalse("Android ICU forbids unbounded '{n,}' in lookbehind ($name): $lb", unboundedBrace.containsMatchIn(lb))
            }
        }
    }

    @Test
    fun img4243Regression_batchCode50101AndTemp90ANeverHijackToTpu_whileGenuineBambuCodesWork() {
        val codeCatalog = sampleCatalog + listOf(
            FilamentVariant(
                id = "PLA/PLA Basic/Jade White",
                category = "PLA",
                material = "PLA Basic",
                materialIds = listOf("GFA00"),
                variantIds = listOf("A00-W1"),
                filamentCode = "10100",
                nameEn = "Jade White",
                nameZh = "玉石白",
                finish = FinishType.BASIC,
                colorsRgba = listOf("FFFFFFFF"),
                colorsLab = listOf(listOf(100.0, 0.0, 0.0)),
                dumps = listOf(DumpEntry(20, "AABB0001", 20, 1000)),
            ),
            FilamentVariant(
                id = "TPU/TPU 95A/Black",
                category = "TPU",
                material = "TPU 95A",
                materialIds = listOf("GFU01"),
                variantIds = listOf("U01-K0"),
                filamentCode = "50101",
                nameEn = "Black",
                nameZh = "黑色",
                finish = FinishType.FLEXIBLE,
                colorsRgba = listOf("000000FF"),
                colorsLab = listOf(listOf(0.0, 0.0, 0.0)),
                dumps = emptyList(),
            ),
            FilamentVariant(
                id = "TPU/TPU 95A HF/Black",
                category = "TPU",
                material = "TPU 95A HF",
                materialIds = listOf("GFU00"),
                variantIds = listOf("U00-K0"),
                filamentCode = "51100",
                nameEn = "Black",
                nameZh = "黑色",
                finish = FinishType.FLEXIBLE,
                colorsRgba = listOf("101820FF"),
                colorsLab = listOf(listOf(8.0, -1.0, -4.0)),
                dumps = emptyList(),
            ),
        )

        // 1) IMG_4243 R3D batch codes (exact, I-misread, space-split) MUST NEVER extract 50101 or TPU!
        for (batch in listOf(
            "CBK96P335B2504150101D",
            "CBK96P335B2504I50101D",
            "CBK96P335B25041 50101D",
            "ABC-50101",
            "50101-01",
        )) {
            val sig = OcrNormalizer.extractFrameTokens(
                "R3D PETG 经济型 黑色 70-90°C 230-260°C $batch",
                codeCatalog,
            )
            assertFalse("Batch '$batch' must NOT extract 50101, got ${sig.exactCodes}", "50101" in sig.exactCodes)
            assertFalse("Batch '$batch' must NOT infer TPU, got ${sig.basePolymers}", "TPU" in sig.basePolymers)
            assertEquals(setOf("PETG"), sig.basePolymers)
            assertTrue("black" in sig.colorKeywords)
        }

        // Even bare "50101" on an R3D label (3rd-party brand) or without Bambu context MUST NOT latch!
        assertTrue(OcrNormalizer.extractFrameTokens("R3D PETG 50101 黑色", codeCatalog).exactCodes.isEmpty())
        assertTrue(OcrNormalizer.extractFrameTokens("Batch 50101 黑色", codeCatalog).exactCodes.isEmpty())

        // 2) Misread temperature ranges "70-90A" / "70 - 90A" / "PETG 70-90A 黑色" MUST NEVER infer TPU!
        for (tempMisread in listOf("70-90A", "70 - 90A", "PETG 70-90A 黑色", "PETG 90A 黑色")) {
            val sig = OcrNormalizer.extractFrameTokens(tempMisread, codeCatalog)
            assertFalse("'$tempMisread' must NOT infer TPU", "TPU" in sig.basePolymers)
            assertFalse("'$tempMisread' must NOT emit locked TPU pill", sig.pills.any { it.canonical == "TPU" && it.locked })
        }

        // Bare "95A" without TPU/Shore stays pending (locked=false) on 1 frame, latches on 2 frames
        val acc = StickyOcrAccumulator(latchThreshold = 2)
        val f1 = acc.observeFrame("95A Black", codeCatalog, nowMs = 1000L)
        assertFalse("Bare 95A must not lock TPU on frame 1", "TPU" in f1.basePolymers)
        val f2 = acc.observeFrame("95A Black", codeCatalog, nowMs = 1300L)
        assertTrue("2 consistent frames of 95A may latch TPU", "TPU" in f2.basePolymers)

        // 3) Genuine Bambu labels STILL latch 5-digit codes cleanly!
        val bambuWhite = OcrNormalizer.extractFrameTokens("Bambu Lab PLA Basic Jade White 10100", codeCatalog)
        assertTrue("10100" in bambuWhite.exactCodes)
        assertTrue("PLA" in bambuWhite.basePolymers)

        val bambuTpu = OcrNormalizer.extractFrameTokens("Bambu Lab TPU 95A HF Black 51100", codeCatalog)
        assertTrue("51100" in bambuTpu.exactCodes)
        assertTrue("TPU" in bambuTpu.basePolymers)
    }

    @Test
    fun stickyOcrAccumulator_smartUnDismissOnSceneChangeAndFastAbsence_withoutSameStickerBounceBack() {
        val acc = StickyOcrAccumulator(latchThreshold = 2)
        var t = 1_000L

        // 1) Staying on the EXACT SAME sticker after dismissing PETG keeps it suppressed across 5 repeated frames
        //    (including zooming/cropping to a subset of the same sticker AND a 1-frame brief camera blur!)
        val fullR3dBlack = "R3D PETG 黑色 1kg 1.75mm 230-250C 70-90C Net Weight Filament Printer"
        acc.observeFrame(fullR3dBlack, sampleCatalog, nowMs = t)
        t += 280L
        var sig = acc.observeFrame(fullR3dBlack, sampleCatalog, nowMs = t)
        assertTrue("PETG" in sig.basePolymers)
        assertTrue("black" in sig.colorKeywords)

        val petgId = sig.pills.first { it.kind == TokenKind.BASE_POLYMER && it.canonical == "PETG" }.id
        acc.dismissPill(petgId, nowMs = t)
        repeat(5) {
            t += 280L
            sig = acc.observeFrame(fullR3dBlack, sampleCatalog, nowMs = t)
            assertFalse("Same sticker must keep PETG suppressed (iter $it)", "PETG" in sig.basePolymers)
            assertTrue("Non-dismissed black pill stays active", "black" in sig.colorKeywords)
        }
        // Cropped/zoomed view of the SAME sticker (subset of lines) must ALSO keep PETG suppressed
        repeat(3) {
            t += 280L
            sig = acc.observeFrame("R3D PETG 黑色", sampleCatalog, nowMs = t)
            assertFalse("Subset crop of same sticker must keep PETG suppressed", "PETG" in sig.basePolymers)
        }
        // Single-frame brief blur (~280ms) must NOT un-dismiss on same sticker
        t += 280L
        acc.observeFrame("", sampleCatalog, nowMs = t)
        t += 280L
        sig = acc.observeFrame(fullR3dBlack, sampleCatalog, nowMs = t)
        assertFalse("1-frame brief blur must keep PETG suppressed", "PETG" in sig.basePolymers)

        // 2) Brief 2-frame transition / blank frames between photos un-dismisses PETG so next PETG photo latches!
        t += 280L
        acc.observeFrame("", sampleCatalog, nowMs = t)
        t += 280L
        acc.observeFrame("", sampleCatalog, nowMs = t)
        t += 280L
        sig = acc.observeFrame("R3D PETG 黑色 1kg", sampleCatalog, nowMs = t)
        assertTrue("2 blank frames must un-dismiss PETG immediately", "PETG" in sig.basePolymers)

        // 3) Dismiss BOTH PETG and 黑色 on R3D PETG 黑色 -> switch DIRECTLY (0 blank frames!) to R3D PETG 黄色:
        //    BOTH PETG and 黄色 MUST latch IMMEDIATELY on Frame 1!
        acc.reset()
        t = 10_000L
        sig = acc.observeFrame("R3D PETG 黑色 1kg", sampleCatalog, nowMs = t)
        val pId3 = sig.pills.first { it.kind == TokenKind.BASE_POLYMER }.id
        val cId3 = sig.pills.first { it.kind == TokenKind.COLOR_NAME }.id
        acc.dismissPill(pId3, nowMs = t)
        acc.dismissPill(cId3, nowMs = t)
        assertTrue(acc.currentSignals().pills.isEmpty())

        t += 280L
        sig = acc.observeFrame("R3D PETG 黄色 1kg", sampleCatalog, nowMs = t)
        assertTrue("Switching black->yellow must restore PETG on Frame 1", "PETG" in sig.basePolymers)
        assertTrue("Switching black->yellow must latch yellow on Frame 1", "yellow" in sig.colorKeywords)

        // 4) Dismiss BOTH PETG and 白色 on R3D PETG 白色 -> switch DIRECTLY (0 blank frames, IDENTICAL tokens!)
        //    to SUNLU Refill PETG White 1.1kg -> BOTH PETG and 白色 MUST restore within 2 frames via word Jaccard!
        acc.reset()
        t = 20_000L
        sig = acc.observeFrame("R3D PETG 经济型 白色 1kg", sampleCatalog, nowMs = t)
        acc.dismissPill(sig.pills.first { it.kind == TokenKind.BASE_POLYMER }.id, nowMs = t)
        acc.dismissPill(sig.pills.first { it.kind == TokenKind.COLOR_NAME }.id, nowMs = t)

        t += 280L
        acc.observeFrame("SUNLU Refill PETG White 1.1kg", sampleCatalog, nowMs = t)
        t += 280L
        sig = acc.observeFrame("SUNLU Refill PETG White 1.1kg", sampleCatalog, nowMs = t)
        assertTrue("Different brand with same tokens must restore PETG by Frame 2", "PETG" in sig.basePolymers)
        assertTrue("Different brand with same tokens must restore white by Frame 2", "white" in sig.colorKeywords)

        // 5) Dismiss BOTH PETG and 白色 on R3D PETG 白色 -> switch DIRECTLY to ELEGOO PLA+ White 1kg:
        //    BOTH PLA and 白色 MUST latch IMMEDIATELY on Frame 1!
        acc.reset()
        t = 30_000L
        sig = acc.observeFrame("R3D PETG 白色", sampleCatalog, nowMs = t)
        acc.dismissPill(sig.pills.first { it.kind == TokenKind.BASE_POLYMER }.id, nowMs = t)
        acc.dismissPill(sig.pills.first { it.kind == TokenKind.COLOR_NAME }.id, nowMs = t)

        t += 280L
        sig = acc.observeFrame("ELEGOO PLA+ White 1kg", sampleCatalog, nowMs = t)
        assertTrue("Switching PETG->PLA must latch PLA on Frame 1", "PLA" in sig.basePolymers)
        assertTrue("Switching PETG->PLA must restore white on Frame 1", "white" in sig.colorKeywords)
    }

    @Test
    fun stickyTokens_englishLabelsHaveZeroCjkAcrossAllTokenKinds() {
        val cjkRegex = Regex("[\\u4E00-\\u9FFF]")
        val i18nCatalog = sampleCatalog + listOf(
            FilamentVariant(
                id = "PETG/PETG HF/Cream",
                category = "PETG",
                material = "PETG HF",
                materialIds = listOf("GFG02"),
                variantIds = listOf("G02-Y0"),
                filamentCode = "33403",
                nameEn = "Cream",
                nameZh = "奶油白",
                aliases = listOf("米白", "乳白"),
                finish = FinishType.BASIC,
                colorType = ColorType.SOLID,
                colorsRgba = listOf("F9DFB9FF"),
                colorsLab = listOf(listOf(90.05, 3.28, 21.92)),
            ),
            FilamentVariant(
                id = "PETG/PETG Basic/Dark Beige",
                category = "PETG",
                material = "PETG Basic",
                materialIds = listOf("GFG00"),
                variantIds = listOf("G00-D1"),
                filamentCode = "30401",
                nameEn = "Dark Beige",
                nameZh = "深米色",
                aliases = listOf("深卡其", "沙色"),
                finish = FinishType.BASIC,
                colorType = ColorType.SOLID,
                colorsRgba = listOf("DBC8B6FF"),
                colorsLab = listOf(listOf(81.7, 3.73, 11.41)),
            ),
            FilamentVariant(
                id = "PLA/PLA Basic/Hot Pink",
                category = "PLA",
                material = "PLA Basic",
                materialIds = listOf("GFA00"),
                variantIds = listOf("A00-P1"),
                filamentCode = "10204",
                nameEn = "Hot Pink",
                nameZh = "亮粉色",
                aliases = listOf("玫粉"),
                finish = FinishType.BASIC,
                colorType = ColorType.SOLID,
                colorsRgba = listOf("F5547CFF"),
                colorsLab = listOf(listOf(62.0, 65.0, 12.0)),
            ),
        )

        val probes = listOf(
            "Bambu 10300 GFA00 A00-A0",
            "Support Material PVA 支撑材料",
            "PA-CF 碳纤尼龙 黑色",
            "PETG-GF30 高流 奶油白",
            "PETG 深卡其 经济型",
            "PLA Silk+ Silk Dual Multi-Color Gradient Matte Metal Sparkle Galaxy Marble Wood Glow Aero Tough+ Tough Basic",
            "PETG Translucent 半透明",
            "PLA+ 玉石白 炭黑 Hot Pink",
            "PC 透明 ABS ASA TPU 软胶 PET-CF PPS-CF",
        )

        val allEnLabels = HashMap<String, String>()
        val acc = StickyOcrAccumulator(latchThreshold = 1)
        for (probe in probes) {
            val frame = OcrNormalizer.extractFrameTokens(probe, i18nCatalog)
            assertTrue("Expected non-empty pills for '$probe'", frame.pills.isNotEmpty())
            for (pill in frame.pills) {
                assertFalse(
                    "displayLabelEn must NEVER contain CJK for pill ${pill.id}: '${pill.displayLabelEn}'",
                    cjkRegex.containsMatchIn(pill.displayLabelEn),
                )
                assertTrue("displayLabelEn must be non-blank for ${pill.id}", pill.displayLabelEn.isNotBlank())
                allEnLabels[pill.id] = pill.displayLabelEn
            }
            // Verify StickyOcrAccumulator preserves displayLabelEn through copy()
            acc.reset()
            val sticky = acc.observeFrame(probe, i18nCatalog)
            for (pill in sticky.pills) {
                assertFalse(
                    "Sticky pill displayLabelEn must NEVER contain CJK for ${pill.id}: '${pill.displayLabelEn}'",
                    cjkRegex.containsMatchIn(pill.displayLabelEn),
                )
            }
        }

        // Verify exact expected English labels across every token kind
        assertEquals("Code 10300", allEnLabels["EXACT_CODE:10300"])
        assertEquals("GFA00", allEnLabels["EXACT_CODE:GFA00"])
        assertEquals("A00-A0", allEnLabels["EXACT_CODE:A00-A0"])
        assertEquals("Mat: Support", allEnLabels["BASE_POLYMER:Support Material"])
        assertEquals("Mat: PA/Nylon", allEnLabels["BASE_POLYMER:PA"])
        assertEquals("Mat: PETG", allEnLabels["BASE_POLYMER:PETG"])
        assertEquals("Mat: PLA", allEnLabels["BASE_POLYMER:PLA"])
        assertEquals("Mat: PC", allEnLabels["BASE_POLYMER:PC"])
        assertEquals("Mat: TPU", allEnLabels["BASE_POLYMER:TPU"])
        assertEquals("Matte", allEnLabels["FINISH:matte"])
        assertEquals("Silk+", allEnLabels["FINISH:silk+"])
        assertEquals("Silk", allEnLabels["FINISH:silk"])
        assertEquals("Dual", allEnLabels["FINISH:dual"])
        assertEquals("Multi", allEnLabels["FINISH:multi"])
        assertEquals("Gradient", allEnLabels["FINISH:gradient"])
        assertEquals("CF", allEnLabels["FINISH:cf"])
        assertEquals("GF", allEnLabels["FINISH:gf"])
        assertEquals("HF", allEnLabels["FINISH:hf"])
        assertEquals("Translucent", allEnLabels["FINISH:translucent"])
        assertEquals("Metal", allEnLabels["FINISH:metal"])
        assertEquals("Sparkle", allEnLabels["FINISH:sparkle"])
        assertEquals("Galaxy", allEnLabels["FINISH:galaxy"])
        assertEquals("Marble", allEnLabels["FINISH:marble"])
        assertEquals("Wood", allEnLabels["FINISH:wood"])
        assertEquals("Glow", allEnLabels["FINISH:glow"])
        assertEquals("Aero", allEnLabels["FINISH:aero"])
        assertEquals("Tough+", allEnLabels["FINISH:tough+"])
        assertEquals("Tough", allEnLabels["FINISH:tough"])
        assertEquals("Basic", allEnLabels["FINISH:basic"])
        assertEquals("Color: Cream", allEnLabels["COLOR_NAME:奶油白"])
        assertEquals("Color: Dark Beige", allEnLabels["COLOR_NAME:深卡其"])
        assertEquals("Color: Hot Pink", allEnLabels["COLOR_NAME:hot pink"])
        assertEquals("Color: Black", allEnLabels["COLOR_NAME:black"])
        assertEquals("Color: Clear", allEnLabels["COLOR_NAME:clear"])
    }

    private fun extractLookbehindBodies(pattern: String): List<String> {
        val result = ArrayList<String>()
        var i = 0
        while (i < pattern.length - 3) {
            if (pattern[i] == '\\') {
                i += 2
                continue
            }
            if (pattern[i] == '(' && pattern[i + 1] == '?' && pattern[i + 2] == '<' &&
                (pattern[i + 3] == '=' || pattern[i + 3] == '!')
            ) {
                var depth = 1
                val start = i + 4
                var j = start
                while (j < pattern.length && depth > 0) {
                    if (pattern[j] == '\\') {
                        j += 2
                        continue
                    }
                    if (pattern[j] == '(') depth++
                    else if (pattern[j] == ')') depth--
                    j++
                }
                if (depth == 0) {
                    result += pattern.substring(start, j - 1)
                }
                i = start
            } else {
                i++
            }
        }
        return result
    }

    private fun containsUnescapedChar(s: String, target: Char): Boolean {
        var inCharClass = false
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '[') inCharClass = true
            else if (ch == ']') inCharClass = false
            else if (!inCharClass && ch == target) return true
            i++
        }
        return false
    }
}
