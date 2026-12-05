/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.ColorType
import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import com.bambusnaptap.data.LabColor
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class MatchMode {
    FULL_FUSION,
    COLOR_ONLY,
    OCR_ONLY,
}

enum class MatchReasonKind {
    EXACT_CODE,
    OCR_ONLY_MAT_COLOR,
    OCR_ONLY_MAT,
    OCR_ONLY_GENERIC,
    STICKER_PRIORITY_MAT_COLOR,
    STICKER_PRIORITY_MAT,
    STICKER_PRIORITY_COLOR,
    COLOR_ONLY_DUAL,
    COLOR_ONLY,
    FUSION_DUAL_MAT,
    FUSION_DUAL,
    FUSION_MAT_COLOR,
    FUSION_MAT,
    FUSION_COLOR,
    FUSION_GENERIC,
    FALLBACK,
}

enum class StickerSurfaceReasonKind {
    WHITE_PAPER_CONFLICT,
    CARDBOARD_CONFLICT,
    CROSSHAIR_ON_TEXT,
}

data class SnapQuery(
    val primaryLab: LabColor? = null,
    val secondaryLab: LabColor? = null,
    val highGlareRatio: Boolean = false,
    val ocrSignals: OcrSignals = OcrSignals(),
    val ignoreColor: Boolean = false,
    val materialOverride: String? = null,
    val topK: Int = 5,
    val crosshairOverlapsText: Boolean = false,
    val importedVariantIds: Set<String> = emptySet(),
)

data class MatchCandidate(
    val variant: FilamentVariant,
    val score: Double,
    val scorePercent: Int,
    val deltaE: Double?,
    val mode: MatchMode,
    val reasonBadge: String,
    val reasonKind: MatchReasonKind = MatchReasonKind.FALLBACK,
)

data class MatchResult(
    val candidates: List<MatchCandidate>,
    val mode: MatchMode,
    val suggestOcrOnlyForCardboard: Boolean,
    val stickerSurfaceAutoDeprioritized: Boolean = false,
    val stickerSurfaceReason: String? = null,
    val stickerSurfaceReasonKind: StickerSurfaceReasonKind? = null,
)

/**
 * Multi-modal Bambu filament ranker fusing CIELAB ΔE2000 + offline OCR tokens,
 * with strict thermal polymer safety gating, diameter safety gating (1.75mm vs 2.85mm),
 * symmetric color-distance metrics, unrequested specialty/niche/translucent guards,
 * sticker-surface auto-de-weighting, and graceful degradation to Color-Only or OCR-Only.
 */
class FilamentMatcher {

    private data class CandidateFeatures(
        val variant: FilamentVariant,
        val exactCodeHit: Boolean,
        val polymerMatches: Boolean,
        val deltaE: Double?,
        val sColor: Double,
        val sMat: Double,
        val sCname: Double,
        val prior: Double,
    )

    private data class ScoredRow(
        val variant: FilamentVariant,
        val rawScore: Double,
        val score: Double,
        val polymerMatches: Boolean,
        val deltaE: Double?,
        val sColor: Double,
        val sMat: Double,
        val sCname: Double,
        val exactCodeHit: Boolean,
    )

    fun match(
        variants: List<FilamentVariant>,
        query: SnapQuery,
    ): MatchResult {
        if (variants.isEmpty()) {
            return MatchResult(emptyList(), MatchMode.COLOR_ONLY, false)
        }

        val hasMaterialOverride = !query.materialOverride.isNullOrBlank()
        val pool = if (hasMaterialOverride) {
            val ov = query.materialOverride!!.trim()
            variants.filter {
                it.material.equals(ov, ignoreCase = true) ||
                    it.category.equals(ov, ignoreCase = true)
            }.ifEmpty { variants }
        } else {
            variants
        }

        val primaryLab = query.primaryLab
        val hasColor = !query.ignoreColor && primaryLab != null
        val ocr = query.ocrSignals
        val hasOcr = ocr.hasAnySignal

        val mode = when {
            hasColor && hasOcr -> MatchMode.FULL_FUSION
            hasColor -> MatchMode.COLOR_ONLY
            else -> MatchMode.OCR_ONLY
        }

        val hasConfirmedPolymer = ocr.basePolymers.isNotEmpty() && !hasMaterialOverride

        // Pass 1: Extract raw features & compute polymer-scoped maxCnameScore
        val features = ArrayList<CandidateFeatures>(pool.size)
        var maxCnameScore = 0.0
        for (v in pool) {
            val polymerMatches = ocr.basePolymers.isEmpty() ||
                ocr.basePolymers.any { it.equals(v.category, ignoreCase = true) }
            val exactCodeHit = isExactCodeHit(v, ocr, polymerMatches)
            val deltaE = if (hasColor) computeVariantDeltaE(v, query) else null
            val sColor = if (deltaE != null) exp(-(deltaE / COLOR_SIGMA).pow(2)) else 0.0
            val sMat = computeMaterialScore(v, ocr)
            val sCname = computeColorNameScore(v, ocr)
            if (polymerMatches && sCname > maxCnameScore) {
                maxCnameScore = sCname
            }
            features += CandidateFeatures(
                variant = v,
                exactCodeHit = exactCodeHit,
                polymerMatches = polymerMatches,
                deltaE = deltaE,
                sColor = sColor,
                sMat = sMat,
                sCname = sCname,
                prior = v.prior.coerceIn(0.0, 0.04),
            )
        }

        // C3: Detect sticker/paper surface ROI conflicting with OCR even when polymer wasn't read yet!
        val hasStrongOcrColor = ocr.hasColorSignal && maxCnameScore >= 0.65
        val hasTranslucentOcr = ocr.mentionsTranslucentOrClear
        var stickerAutoDeprioritized = false
        var stickerReason: String? = null
        var stickerReasonKind: StickerSurfaceReasonKind? = null

        if (mode == MatchMode.FULL_FUSION && primaryLab != null && query.secondaryLab == null) {
            val isWhitePaperConflict = hasStrongOcrColor &&
                ColorMath.isNeutralPaperWhite(primaryLab) &&
                !OcrNormalizer.mentionsWhiteOrLightNeutral(ocr)
            val isCardboardConflict = hasStrongOcrColor &&
                ColorMath.isCardboardBrown(primaryLab) &&
                !OcrNormalizer.mentionsBrownOrWood(ocr)
            val isTextOverlapOnLabel = query.crosshairOverlapsText && (hasStrongOcrColor || hasTranslucentOcr)

            when {
                isWhitePaperConflict -> {
                    stickerAutoDeprioritized = true
                    stickerReason = "白色标签纸与文字颜色冲突，已按标签文字优先匹配"
                    stickerReasonKind = StickerSurfaceReasonKind.WHITE_PAPER_CONFLICT
                }
                isCardboardConflict -> {
                    stickerAutoDeprioritized = true
                    stickerReason = "纸盒/牛皮纸标签干扰，已按标签文字优先匹配"
                    stickerReasonKind = StickerSurfaceReasonKind.CARDBOARD_CONFLICT
                }
                isTextOverlapOnLabel -> {
                    stickerAutoDeprioritized = true
                    stickerReason = "准星位于标签文字区，已按标签文字优先匹配"
                    stickerReasonKind = StickerSurfaceReasonKind.CROSSHAIR_ON_TEXT
                }
            }
        }

        val specialtyPenalty = if (hasConfirmedPolymer) {
            UNREQUESTED_SPECIALTY_PENALTY_POLYMER
        } else {
            UNREQUESTED_SPECIALTY_PENALTY_NO_POLYMER
        }

        // Pass 2: Fuse scores with strict thermal/diameter safety gates + translucent & specialty guards
        val rows = ArrayList<ScoredRow>(features.size)
        for (f in features) {
            var rawScore = when (mode) {
                MatchMode.FULL_FUSION -> when {
                    f.exactCodeHit -> 0.95 + 0.05 * f.sColor
                    stickerAutoDeprioritized && hasStrongOcrColor && ocr.hasMaterialSignal ->
                        0.08 * f.sColor + 0.48 * f.sMat + 0.40 * f.sCname + f.prior
                    stickerAutoDeprioritized && hasStrongOcrColor ->
                        0.10 * f.sColor + 0.85 * f.sCname + f.prior
                    stickerAutoDeprioritized && hasTranslucentOcr ->
                        0.15 * f.sColor + 0.80 * f.sMat + f.prior
                    ocr.hasMaterialSignal && ocr.hasColorSignal ->
                        0.42 * f.sColor + 0.35 * f.sMat + 0.20 * f.sCname + f.prior
                    ocr.hasMaterialSignal ->
                        0.55 * f.sColor + 0.42 * f.sMat + f.prior
                    else ->
                        0.62 * f.sColor + 0.33 * f.sCname + f.prior
                }
                MatchMode.COLOR_ONLY -> 0.95 * f.sColor + f.prior
                MatchMode.OCR_ONLY -> when {
                    f.exactCodeHit -> 0.98 + f.prior * 0.5
                    ocr.hasMaterialSignal && ocr.hasColorSignal ->
                        0.50 * f.sMat + 0.46 * f.sCname + f.prior
                    ocr.hasMaterialSignal ->
                        0.82 * f.sMat + 0.14 * (f.prior / 0.04) + f.prior
                    ocr.hasColorSignal ->
                        0.88 * f.sCname + f.prior
                    else -> f.prior
                }
            }

            // C3: Penalize BOTH TRANSLUCENT and CLEAR (incl. PC/Transparent) unless OCR asks for translucent/clear
            if (!f.exactCodeHit && !hasMaterialOverride &&
                (f.variant.finish == FinishType.TRANSLUCENT ||
                    f.variant.colorType == ColorType.CLEAR ||
                    f.variant.colorType == ColorType.TRANSLUCENT) &&
                !ocr.mentionsTranslucentOrClear
            ) {
                rawScore -= UNREQUESTED_TRANSLUCENT_PENALTY
            }

            // C3/C9/C12 + Invariant #2: Unrequested specialty / niche / discontinued line guard
            if (!f.exactCodeHit && !hasMaterialOverride && isSpecialtyOrNicheUnrequested(f.variant, ocr, query)) {
                rawScore -= specialtyPenalty
            }

            // C7: Diameter safety guard — 2.85mm filaments (TPU 75A 2.85mm) are incompatible with 1.75mm Bambu printers!
            if (f.variant.diameterMm > 2.0 && !ocr.mentions285mm && !f.exactCodeHit && !hasMaterialOverride) {
                rawScore -= INCOMPATIBLE_DIAMETER_PENALTY
            }

            // Mild tie-break (+0.02) favoring directly writable variants (bundled or user-imported)
            // when a writable and 0-dump official variant tie closely.
            if (f.variant.hasBundledDumps || f.variant.id in query.importedVariantIds) {
                rawScore += WRITABLE_VARIANT_TIE_BONUS
            }

            // P0 Thermal Safety Gate: confirmed polymer MUST NEVER be outranked by a mismatched polymer
            if (hasConfirmedPolymer && !f.polymerMatches && !f.exactCodeHit) {
                rawScore = min(rawScore * POLYMER_MISMATCH_MULTIPLIER, POLYMER_MISMATCH_CAP)
            }

            rows += ScoredRow(
                variant = f.variant,
                rawScore = rawScore,
                score = rawScore.coerceIn(0.0, 1.0),
                polymerMatches = f.polymerMatches,
                deltaE = f.deltaE,
                sColor = f.sColor,
                sMat = f.sMat,
                sCname = f.sCname,
                exactCodeHit = f.exactCodeHit,
            )
        }

        // Invariant #1: Sort by unclamped rawScore so high-scoring candidates (> 1.0) never collapse into ceiling ties!
        rows.sortWith(
            compareByDescending<ScoredRow> { if (hasConfirmedPolymer) (it.polymerMatches || it.exactCodeHit) else true }
                .thenByDescending { it.rawScore }
                .thenBy { it.deltaE ?: Double.MAX_VALUE }
                .thenByDescending { it.variant.prior }
                .thenByDescending { it.variant.dumps.size }
        )

        val selected = if (mode == MatchMode.COLOR_ONLY && !hasMaterialOverride) {
            applyColorOnlyPolymerDiversity(rows, query.topK)
        } else {
            rows.take(query.topK)
        }

        val dualSample = primaryLab != null && query.secondaryLab != null
        val candidates = selected.map { r ->
            val reasonKind = classifyReasonKind(
                mode = mode,
                exactCodeHit = r.exactCodeHit,
                sMat = r.sMat,
                sCname = r.sCname,
                hasDeltaE = r.deltaE != null,
                dualSample = dualSample,
                stickerAutoDeprioritized = stickerAutoDeprioritized,
            )
            MatchCandidate(
                variant = r.variant,
                score = r.score,
                scorePercent = (r.score * 100.0).roundToInt().coerceIn(1, 100),
                deltaE = r.deltaE,
                mode = mode,
                reasonBadge = formatReasonBadgeZh(reasonKind, r.deltaE),
                reasonKind = reasonKind,
            )
        }

        val suggestCardboard = !query.ignoreColor &&
            primaryLab != null &&
            ColorMath.isCardboardBrown(primaryLab) &&
            ocr.hasMaterialSignal &&
            maxCnameScore >= 0.65 &&
            !OcrNormalizer.mentionsBrownOrWood(ocr)

        return MatchResult(
            candidates = candidates,
            mode = mode,
            suggestOcrOnlyForCardboard = suggestCardboard,
            stickerSurfaceAutoDeprioritized = stickerAutoDeprioritized,
            stickerSurfaceReason = stickerReason,
            stickerSurfaceReasonKind = stickerReasonKind,
        )
    }

    private fun applyColorOnlyPolymerDiversity(
        sortedRows: List<ScoredRow>,
        topK: Int,
    ): List<ScoredRow> {
        if (sortedRows.size <= topK) return sortedRows
        val bestDe = sortedRows.first().deltaE ?: return sortedRows.take(topK)
        val tieWindow = bestDe + 3.0
        val inTieCluster = sortedRows.count { (it.deltaE ?: Double.MAX_VALUE) <= tieWindow }
        if (inTieCluster <= topK) return sortedRows.take(topK)

        val picked = ArrayList<ScoredRow>(topK)
        val overflow = ArrayList<ScoredRow>()
        val afterTie = ArrayList<ScoredRow>()
        val categoryCounts = HashMap<String, Int>()

        for (row in sortedRows) {
            val de = row.deltaE ?: Double.MAX_VALUE
            if (de <= tieWindow) {
                val cat = row.variant.category
                val count = categoryCounts[cat] ?: 0
                if (picked.size < topK && count < 2) {
                    picked += row
                    categoryCounts[cat] = count + 1
                } else {
                    overflow += row
                }
            } else {
                afterTie += row
            }
        }
        for (row in overflow) {
            if (picked.size >= topK) break
            picked += row
        }
        for (row in afterTie) {
            if (picked.size >= topK) break
            picked += row
        }
        return picked
    }

    private fun computeVariantDeltaE(variant: FilamentVariant, query: SnapQuery): Double {
        val sample1 = requireNotNull(query.primaryLab)
        val sample2 = query.secondaryLab
        // Metric fairness: extraKl MUST depend ONLY on camera glare, NEVER on variant.finish.
        val extraKl = if (query.highGlareRatio) 0.3 else 0.0

        val primaryLabs = variant.labColors
        val compLabs = variant.compositedLabColors

        fun singleColorDist(sample: LabColor, idx: Int): Double {
            val rawD = ColorMath.deltaE2000Adaptive(sample, primaryLabs[idx], extraKl)
            if (compLabs != null && idx < compLabs.size) {
                val compD = ColorMath.deltaE2000Adaptive(sample, compLabs[idx], extraKl)
                return min(rawD, compD)
            }
            return rawD
        }

        if (sample2 != null) {
            val distinctSamples = ColorMath.deltaE2000(sample1, sample2) > 12.0
            if (primaryLabs.size >= 2) {
                var bestPair = Double.MAX_VALUE
                for (i in primaryLabs.indices) {
                    for (j in primaryLabs.indices) {
                        if (i == j) continue
                        val d = 0.5 * (singleColorDist(sample1, i) + singleColorDist(sample2, j))
                        if (d < bestPair) bestPair = d
                    }
                }
                return bestPair
            } else {
                val base = singleColorDist(sample1, 0)
                return if (distinctSamples) base + DUAL_SAMPLE_SOLID_PENALTY else base
            }
        }

        if (primaryLabs.size >= 2) {
            var best = Double.MAX_VALUE
            for (i in primaryLabs.indices) {
                val d = singleColorDist(sample1, i)
                if (d < best) best = d
            }
            val penalty = if (query.ocrSignals.mentionsMultiColor) 0.0 else SINGLE_SAMPLE_MULTI_PENALTY
            return best + penalty
        }

        return singleColorDist(sample1, 0)
    }

    /**
     * Layer 2 (Hard Thermal Polymer Gate Over Bare 5-Digit Codes):
     * - Globally unique Bambu RFID `variantIds` (e.g. `A00-A0`) always count as exact hits.
     * - Bare 5-digit `filamentCode` (e.g. `50101`) is ONLY accepted when it agrees with any
     *   confirmed OCR base polymer (or when `ocr.basePolymers` is empty), so a misread batch
     *   number can NEVER override a confirmed polymer like `PETG` with `TPU`!
     */
    private fun isExactCodeHit(
        variant: FilamentVariant,
        ocr: OcrSignals,
        polymerMatches: Boolean,
    ): Boolean {
        if (ocr.exactCodes.isEmpty()) return false
        if (variant.variantIds.any { it.uppercase() in ocr.exactCodes }) return true
        if (variant.filamentCode != null && variant.filamentCode in ocr.exactCodes) {
            return polymerMatches || ocr.basePolymers.isEmpty()
        }
        return false
    }

    private fun isUniqueMultiWordVariantHit(variant: FilamentVariant, ocr: OcrSignals): Boolean {
        if (ocr.colorKeywords.isEmpty()) return false
        val enLow = variant.nameEn.lowercase()
        val zhLow = variant.nameZh.lowercase()
        val isGenericEn = enLow in GENERIC_SINGLE_COLOR_EN
        val isGenericZh = zhLow in GENERIC_SINGLE_COLOR_ZH
        for (kw in ocr.colorKeywords) {
            if (!isGenericEn && kw == enLow) return true
            if (!isGenericZh && kw.length >= 2 && kw == zhLow) return true
        }
        return false
    }

    private fun isSpecialtyOrNicheUnrequested(
        variant: FilamentVariant,
        ocr: OcrSignals,
        query: SnapQuery,
    ): Boolean {
        // Invariant #2: If OCR explicitly named this unique/multi-word variant (e.g. Aurora Purple,
        // Arctic Whisper, Gilded Rose, Phantom Blue), never penalize its specialty/niche line!
        if (isUniqueMultiWordVariantHit(variant, ocr)) return false

        val fin = variant.finish
        if (fin in SPECIALTY_FINISHES && fin !in ocr.finishes) {
            val unrequested = when (fin) {
                FinishType.SILK -> {
                    val explicitSilk = "silk" in ocr.rawFinishHints || "silk+" in ocr.rawFinishHints
                    val explicitMulti = variant.isMultiColor && (ocr.mentionsMultiColor || query.secondaryLab != null)
                    !explicitSilk && !explicitMulti
                }
                FinishType.TOUGH -> "tough" !in ocr.rawFinishHints && "tough+" !in ocr.rawFinishHints
                FinishType.SUPPORT -> "Support Material" !in ocr.basePolymers
                FinishType.CF -> {
                    if ("cf" in ocr.rawFinishHints) false
                    else !(variant.category in ENGINEERING_CF_ONLY_CATEGORIES && variant.category in ocr.basePolymers)
                }
                FinishType.GF -> {
                    if ("gf" in ocr.rawFinishHints) false
                    else !(variant.category == "PA" && "PA" in ocr.basePolymers)
                }
                else -> true
            }
            if (unrequested) return true
        }

        // Niche & discontinued lines (C3, C9, C12)
        val matLow = variant.material.lowercase()
        if (matLow in NICHE_MATERIALS) {
            return when (matLow) {
                "pla basic gradient", "pla silk multi-color" ->
                    !ocr.mentionsMultiColor && query.secondaryLab == null
                else -> true
            }
        }
        return false
    }

    private fun computeMaterialScore(variant: FilamentVariant, ocr: OcrSignals): Double {
        if (!ocr.hasMaterialSignal) return 0.5

        // Exact materialId match (e.g. GFA00)
        if (ocr.exactCodes.any { code -> variant.materialIds.any { it.equals(code, ignoreCase = true) } }) {
            return 1.0
        }

        val matLower = variant.material.lowercase()
        val polymerMatches = ocr.basePolymers.isEmpty() ||
            ocr.basePolymers.any { it.equals(variant.category, ignoreCase = true) }

        if (!polymerMatches) {
            return 0.0
        }

        val hints = ocr.rawFinishHints
        val finishes = ocr.finishes

        if (hints.isEmpty() && finishes.isEmpty()) {
            var base = when {
                matLower == "pla basic" || matLower == "petg basic" || matLower == "abs" || matLower == "asa" -> 0.92
                matLower == "petg hf" -> 0.85
                matLower == "pla matte" -> 0.82
                matLower == "petg matte" -> 0.80
                else -> 0.72
            }
            val temp = ocr.hotendTempRangeC
            if (ocr.basePolymers.isEmpty() && temp != null) {
                val overlaps = temp.first <= variant.maxHotendC + 10 && temp.last >= variant.minHotendC - 10
                base = if (overlaps) 0.80 else 0.25
            }
            return base
        }

        // Specific compound sub-line rules (Option A: PETG Basic default for standard/basic PETG; PETG HF when "hf" requested)
        if ("hf" in hints && finishes.isEmpty()) {
            return when {
                matLower.contains("hf") -> 1.0
                matLower == "pla basic" -> 0.95
                matLower == "petg basic" -> 0.80
                matLower in NICHE_MATERIALS -> 0.75
                matLower == "pla matte" || matLower == "petg matte" -> 0.80
                else -> 0.72
            }
        }
        if ("hf" in hints && matLower.contains("hf")) return 1.0
        if ("hf" in hints && matLower == "pla basic") return 0.95
        if ("hf" in hints && matLower == "petg basic") return 0.80
        if ("basic" in hints && "hf" !in hints && matLower == "petg basic") return 1.0
        if ("basic" in hints && "hf" !in hints && matLower == "petg hf") return 0.84
        if ("silk+" in hints && matLower == "pla silk+") return 1.0
        if ("silk+" in hints && matLower.startsWith("pla silk")) return 0.85
        if (("dual" in hints || "multi" in hints) && matLower == "pla silk multi-color") return 1.0
        if ("gradient" in hints && matLower == "pla basic gradient") return 1.0
        if ("gradient" in hints && variant.colorType == ColorType.GRADIENT) return 1.0
        if (("dual" in hints || "multi" in hints) && variant.isMultiColor) return 0.96
        if ("tough+" in hints && matLower == "pla tough+") return 1.0
        if ("tough" in hints && matLower == "pla basic") return 0.95
        if ("tough" in hints && matLower == "pla tough+") return 0.88
        if ("tough" in hints && matLower == "pla tough") return 0.72

        if (variant.finish in finishes) return 1.0
        if (variant.finish == FinishType.TRANSLUCENT && "translucent" in hints) return 1.0

        // Multi/dual/gradient hint with no explicit finish on a polymer without multi-color lines (e.g. PETG)
        if (finishes.isEmpty() && ocr.mentionsMultiColor) {
            return when {
                matLower == "petg basic" || matLower == "pla basic" -> 0.88
                matLower == "petg hf" -> 0.84
                matLower == "petg matte" || matLower == "pla matte" -> 0.80
                else -> 0.65
            }
        }

        // C12: Same polymer, conflicting explicit finish (tightened 0.20 -> 0.08 so Matte never loses to Basic!)
        return 0.08
    }

    private fun computeColorNameScore(variant: FilamentVariant, ocr: OcrSignals): Double {
        if (ocr.colorKeywords.isEmpty()) return 0.5

        val nameZh = variant.nameZh.lowercase()
        val nameEn = variant.nameEn.lowercase()
        val aliases = variant.aliases.map { it.lowercase() }

        var best = 0.0
        for (kw in ocr.colorKeywords) {
            val s = when {
                kw == nameZh || kw == nameEn -> 1.0
                // Canonical flagship primary color equivalence (C1, C9): Jade White/Ivory White, Charcoal, Bambu Green
                kw in GENERIC_WHITE_KEYWORDS && nameEn in CANONICAL_PRIMARY_WHITE_EN -> 1.0
                kw in GENERIC_BLACK_KEYWORDS && nameEn in CANONICAL_PRIMARY_BLACK_EN -> 1.0
                kw in GENERIC_GREEN_KEYWORDS && nameEn in CANONICAL_PRIMARY_GREEN_EN -> 1.0
                // C12: Flagship poetic Matte primary colors beat secondary hues (e.g. Scarlet Red > Terracotta)
                isPoeticFlagshipPrimaryMatch(kw, nameEn) -> 0.98
                kw.length >= 2 && (nameZh.contains(kw) || nameEn.contains(kw)) -> 0.92
                aliases.any { it == kw || (kw.length >= 2 && it.contains(kw)) } -> 0.85
                else -> 0.0
            }
            if (s > best) best = s
        }
        if (best > 0.0) return best

        // Broad family matching (guarded against 1-char CJK substring collisions like 白桦/黑胡桃/红木/粉红!)
        val variantText = "$nameZh $nameEn ${aliases.joinToString(" ")}"
        var familyMatched = false
        for (kw in ocr.colorKeywords) {
            val famSyns = OcrNormalizer.COLOR_FAMILIES[kw]
            if (famSyns != null) {
                if (matchesFamilySafely(famSyns, variantText, nameZh)) {
                    familyMatched = true
                    break
                }
            } else {
                // Specific keyword (e.g. "hot pink"): also allow family fallback via its parent family
                for (parent in OcrNormalizer.findParentFamiliesForSpecificColor(kw)) {
                    val parentSyns = OcrNormalizer.COLOR_FAMILIES[parent] ?: continue
                    if (matchesFamilySafely(parentSyns, variantText, nameZh)) {
                        familyMatched = true
                        break
                    }
                }
                if (familyMatched) break
            }
        }
        if (familyMatched) return 0.65

        // Explicit conflicting color word
        return 0.05
    }

    private fun isPoeticFlagshipPrimaryMatch(kw: String, nameEnLower: String): Boolean {
        val canonicalFamily = when (kw) {
            "red", "红色", "正红" -> "red"
            "pink", "粉色", "粉红色" -> "pink"
            "purple", "紫色" -> "purple"
            "blue", "蓝色", "正蓝" -> "blue"
            "green", "绿色", "正绿" -> "green"
            "yellow", "黄色" -> "yellow"
            "orange", "橙色", "橘色" -> "orange"
            "gray", "grey", "灰色" -> "gray"
            "brown", "棕色" -> "brown"
            else -> return false
        }
        return nameEnLower in (POETIC_FLAGSHIP_BY_FAMILY[canonicalFamily] ?: emptySet())
    }

    private fun matchesFamilySafely(
        famSyns: List<String>,
        variantText: String,
        nameZh: String,
    ): Boolean = famSyns.any { syn ->
        if (syn.length == 1 && syn[0].code > 0x7F) {
            if (nameZh.contains("白桦") || nameZh.contains("白橡") || nameZh.contains("黑胡桃") || nameZh.contains("红木")) {
                false
            } else if (syn == "红" && (nameZh.contains("粉红") || nameZh.contains("玫红") || nameZh.contains("桃红"))) {
                false
            } else {
                nameZh.endsWith(syn) || nameZh.endsWith("${syn}色")
            }
        } else {
            OcrNormalizer.matchesToken(variantText, syn)
        }
    }

    private fun classifyReasonKind(
        mode: MatchMode,
        exactCodeHit: Boolean,
        sMat: Double,
        sCname: Double,
        hasDeltaE: Boolean,
        dualSample: Boolean,
        stickerAutoDeprioritized: Boolean,
    ): MatchReasonKind = when {
        exactCodeHit -> MatchReasonKind.EXACT_CODE
        mode == MatchMode.OCR_ONLY && sMat >= 0.8 && sCname >= 0.6 -> MatchReasonKind.OCR_ONLY_MAT_COLOR
        mode == MatchMode.OCR_ONLY && sMat >= 0.8 -> MatchReasonKind.OCR_ONLY_MAT
        mode == MatchMode.OCR_ONLY -> MatchReasonKind.OCR_ONLY_GENERIC
        stickerAutoDeprioritized && sMat >= 0.8 && sCname >= 0.8 -> MatchReasonKind.STICKER_PRIORITY_MAT_COLOR
        stickerAutoDeprioritized && sMat >= 0.8 -> MatchReasonKind.STICKER_PRIORITY_MAT
        stickerAutoDeprioritized && sCname >= 0.8 -> MatchReasonKind.STICKER_PRIORITY_COLOR
        mode == MatchMode.COLOR_ONLY && dualSample && hasDeltaE -> MatchReasonKind.COLOR_ONLY_DUAL
        mode == MatchMode.COLOR_ONLY && hasDeltaE -> MatchReasonKind.COLOR_ONLY
        dualSample && sMat >= 0.8 && hasDeltaE -> MatchReasonKind.FUSION_DUAL_MAT
        dualSample && hasDeltaE -> MatchReasonKind.FUSION_DUAL
        sMat >= 0.8 && sCname >= 0.8 && hasDeltaE -> MatchReasonKind.FUSION_MAT_COLOR
        sMat >= 0.8 && hasDeltaE -> MatchReasonKind.FUSION_MAT
        sCname >= 0.6 && hasDeltaE -> MatchReasonKind.FUSION_COLOR
        hasDeltaE -> MatchReasonKind.FUSION_GENERIC
        else -> MatchReasonKind.FALLBACK
    }

    private fun formatReasonBadgeZh(reasonKind: MatchReasonKind, deltaE: Double?): String {
        val deStr = deltaE?.let { String.format(java.util.Locale.US, "ΔE %.1f", it) }
        return when (reasonKind) {
            MatchReasonKind.EXACT_CODE -> if (deStr != null) "编码命中 · $deStr" else "官方编码命中"
            MatchReasonKind.OCR_ONLY_MAT_COLOR -> "仅文字 · 材质+色名"
            MatchReasonKind.OCR_ONLY_MAT -> "仅文字 · 材质命中"
            MatchReasonKind.OCR_ONLY_GENERIC -> "仅文字匹配"
            MatchReasonKind.STICKER_PRIORITY_MAT_COLOR -> "标签优先 · 材质+色名"
            MatchReasonKind.STICKER_PRIORITY_MAT -> "标签优先 · 材质命中"
            MatchReasonKind.STICKER_PRIORITY_COLOR -> "标签优先 · 色名命中"
            MatchReasonKind.COLOR_ONLY_DUAL -> if (deStr != null) "双色匹配 · $deStr" else "双色匹配"
            MatchReasonKind.COLOR_ONLY -> if (deStr != null) "纯色差 · $deStr" else "纯色差"
            MatchReasonKind.FUSION_DUAL_MAT -> if (deStr != null) "材质+双色 · $deStr" else "材质+双色"
            MatchReasonKind.FUSION_DUAL -> if (deStr != null) "双色匹配 · $deStr" else "双色匹配"
            MatchReasonKind.FUSION_MAT_COLOR -> if (deStr != null) "材质+色名 · $deStr" else "材质+色名"
            MatchReasonKind.FUSION_MAT -> if (deStr != null) "材质命中 · $deStr" else "材质命中"
            MatchReasonKind.FUSION_COLOR -> if (deStr != null) "色名命中 · $deStr" else "色名命中"
            MatchReasonKind.FUSION_GENERIC -> if (deStr != null) "融合匹配 · $deStr" else "融合匹配"
            MatchReasonKind.FALLBACK -> "匹配推荐"
        }
    }

    companion object {
        private const val COLOR_SIGMA = 18.0
        private const val SINGLE_SAMPLE_MULTI_PENALTY = 4.0
        private const val DUAL_SAMPLE_SOLID_PENALTY = 18.0
        private const val UNREQUESTED_TRANSLUCENT_PENALTY = 0.10
        private const val UNREQUESTED_SPECIALTY_PENALTY_POLYMER = 0.06
        private const val UNREQUESTED_SPECIALTY_PENALTY_NO_POLYMER = 0.09
        private const val INCOMPATIBLE_DIAMETER_PENALTY = 0.25
        private const val WRITABLE_VARIANT_TIE_BONUS = 0.02
        private const val POLYMER_MISMATCH_MULTIPLIER = 0.15
        private const val POLYMER_MISMATCH_CAP = 0.18

        private val SPECIALTY_FINISHES = setOf(
            FinishType.SILK,
            FinishType.METAL,
            FinishType.SPARKLE,
            FinishType.GALAXY,
            FinishType.MARBLE,
            FinishType.WOOD,
            FinishType.GLOW,
            FinishType.AERO,
            FinishType.SUPPORT,
            FinishType.CF,
            FinishType.GF,
            FinishType.TOUGH,
        )
        private val NICHE_MATERIALS = setOf(
            "pla dynamic",
            "pla basic gradient",
            "pla silk multi-color",
            "pla lite",
            "pla palette",
            "pla pure",
        )
        private val ENGINEERING_CF_ONLY_CATEGORIES = setOf("PA", "PET", "PPS")
        private val GENERIC_WHITE_KEYWORDS = setOf("white", "白色", "纯白", "正白")
        private val GENERIC_BLACK_KEYWORDS = setOf("black", "黑色", "纯黑")
        private val GENERIC_GREEN_KEYWORDS = setOf("green", "绿色", "正绿")
        private val CANONICAL_PRIMARY_WHITE_EN = setOf("white", "jade white", "ivory white")
        private val CANONICAL_PRIMARY_BLACK_EN = setOf("black", "charcoal")
        private val CANONICAL_PRIMARY_GREEN_EN = setOf("green", "bambu green")

        private val POETIC_FLAGSHIP_BY_FAMILY: Map<String, Set<String>> = mapOf(
            "red" to setOf("scarlet red"),
            "pink" to setOf("sakura pink"),
            "purple" to setOf("lilac purple"),
            "blue" to setOf("marine blue"),
            "green" to setOf("grass green"),
            "yellow" to setOf("lemon yellow"),
            "orange" to setOf("mandarin orange"),
            "gray" to setOf("ash gray"),
            "brown" to setOf("latte brown"),
        )

        private val GENERIC_SINGLE_COLOR_EN = setOf(
            "white", "black", "red", "blue", "green", "yellow", "orange", "gray", "grey",
            "silver", "gold", "pink", "purple", "cyan", "brown", "beige", "clear", "transparent", "nature",
        )
        private val GENERIC_SINGLE_COLOR_ZH = setOf(
            "白色", "黑色", "红色", "蓝色", "绿色", "黄色", "橙色", "灰色",
            "银色", "金色", "粉色", "紫色", "青色", "棕色", "米色", "透明", "本色",
            "丝绸白", "丝绸黑", "丝绸蓝", "丝绸紫", "丝绸粉", "丝绸金", "丝绸银",
        )
    }
}
