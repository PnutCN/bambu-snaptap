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
)

data class MatchResult(
    val candidates: List<MatchCandidate>,
    val mode: MatchMode,
    val suggestOcrOnlyForCardboard: Boolean,
    val stickerSurfaceAutoDeprioritized: Boolean = false,
    val stickerSurfaceReason: String? = null,
)

/**
 * Multi-modal Bambu filament ranker fusing CIELAB ΔE2000 + offline OCR tokens,
 * with strict thermal polymer safety gating, sticker-surface auto-de-weighting,
 * and graceful degradation to Color-Only (with polymer diversity) or OCR-Only.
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
            val exactCodeHit = isExactCodeHit(v, ocr)
            val polymerMatches = ocr.basePolymers.isEmpty() ||
                ocr.basePolymers.any { it.equals(v.category, ignoreCase = true) }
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

        // Detect sticker/paper surface ROI conflicting with confirmed OCR (disabled if user locked 2nd filament color)
        val hasStrongOcrColor = ocr.hasColorSignal && maxCnameScore >= 0.85
        val hasTranslucentOcr = ocr.mentionsTranslucentOrClear
        var stickerAutoDeprioritized = false
        var stickerReason: String? = null

        if (mode == MatchMode.FULL_FUSION && primaryLab != null && query.secondaryLab == null && hasConfirmedPolymer) {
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
                }
                isCardboardConflict -> {
                    stickerAutoDeprioritized = true
                    stickerReason = "纸盒/牛皮纸标签干扰，已按标签文字优先匹配"
                }
                isTextOverlapOnLabel -> {
                    stickerAutoDeprioritized = true
                    stickerReason = "准星位于标签文字区，已按标签文字优先匹配"
                }
            }
        }

        // Pass 2: Fuse scores with strict thermal polymer safety gate + translucent guard
        val rows = ArrayList<ScoredRow>(features.size)
        for (f in features) {
            var score = when (mode) {
                MatchMode.FULL_FUSION -> when {
                    f.exactCodeHit -> 0.95 + 0.05 * f.sColor
                    stickerAutoDeprioritized && hasStrongOcrColor ->
                        0.08 * f.sColor + 0.48 * f.sMat + 0.40 * f.sCname + f.prior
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

            // P2 guard: mildly penalize tinted translucent variants when OCR does not mention translucent/clear
            // so gray-composited translucent previews don't hijack opaque pastel filaments (e.g. IMG_4236).
            if (f.variant.finish == FinishType.TRANSLUCENT &&
                f.variant.colorType != ColorType.CLEAR &&
                !ocr.mentionsTranslucentOrClear
            ) {
                score -= UNREQUESTED_TRANSLUCENT_PENALTY
            }

            // Mild tie-break (+0.015) favoring directly writable variants (bundled or user-imported)
            // when a writable and 0-dump official variant tie closely, while still surfacing exact
            // 0-dump official matches transparently with closestWritableVariantId fallback.
            if (f.variant.hasBundledDumps || f.variant.id in query.importedVariantIds) {
                score += WRITABLE_VARIANT_TIE_BONUS
            }

            // P0 Thermal Safety Gate: confirmed polymer MUST NEVER be outranked by a mismatched polymer
            // (prevents e.g. PETG multi-color spool drifting into PLA Silk Multi-Color 210°C profile!).
            if (hasConfirmedPolymer && !f.polymerMatches && !f.exactCodeHit) {
                score = min(score * POLYMER_MISMATCH_MULTIPLIER, POLYMER_MISMATCH_CAP)
            }

            rows += ScoredRow(
                variant = f.variant,
                score = score.coerceIn(0.0, 1.0),
                polymerMatches = f.polymerMatches,
                deltaE = f.deltaE,
                sColor = f.sColor,
                sMat = f.sMat,
                sCname = f.sCname,
                exactCodeHit = f.exactCodeHit,
            )
        }

        rows.sortWith(
            compareByDescending<ScoredRow> { if (hasConfirmedPolymer) (it.polymerMatches || it.exactCodeHit) else true }
                .thenByDescending { it.score }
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
            MatchCandidate(
                variant = r.variant,
                score = r.score,
                scorePercent = (r.score * 100.0).roundToInt().coerceIn(1, 100),
                deltaE = r.deltaE,
                mode = mode,
                reasonBadge = buildReasonBadge(
                    mode = mode,
                    exactCodeHit = r.exactCodeHit,
                    sMat = r.sMat,
                    sCname = r.sCname,
                    deltaE = r.deltaE,
                    dualSample = dualSample,
                    stickerAutoDeprioritized = stickerAutoDeprioritized,
                ),
            )
        }

        val suggestCardboard = !query.ignoreColor &&
            primaryLab != null &&
            ColorMath.isCardboardBrown(primaryLab) &&
            ocr.hasMaterialSignal &&
            maxCnameScore >= 0.85 &&
            !OcrNormalizer.mentionsBrownOrWood(ocr)

        return MatchResult(
            candidates = candidates,
            mode = mode,
            suggestOcrOnlyForCardboard = suggestCardboard,
            stickerSurfaceAutoDeprioritized = stickerAutoDeprioritized,
            stickerSurfaceReason = stickerReason,
        )
    }

    /**
     * When OCR is absent and a tight color tie cluster exists (e.g. #000000 Black across PLA/PETG/ABS),
     * cap each base polymer category to at most 2 slots inside the ΔE-tie window (within 3.0 ΔE of #1)
     * so Top 5 surfaces diverse polymers (PLA Basic, PLA Matte, PETG HF, ABS, ...) instead of 5 PLAs.
     * Any skipped tie-window rows (overflow) are drained BEFORE ever pulling non-matching rows outside tieWindow.
     */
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
        // Drain remaining true tie-cluster matches before ever admitting out-of-window colors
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
        val extraKl = if (
            query.highGlareRatio ||
            variant.finish == FinishType.SILK ||
            variant.finish == FinishType.METAL ||
            variant.finish == FinishType.SPARKLE
        ) {
            0.3
        } else {
            0.0
        }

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

    private fun isExactCodeHit(variant: FilamentVariant, ocr: OcrSignals): Boolean {
        if (ocr.exactCodes.isEmpty()) return false
        if (variant.filamentCode != null && variant.filamentCode in ocr.exactCodes) return true
        if (variant.variantIds.any { it.uppercase() in ocr.exactCodes }) return true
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
            // Polymer matched (or hotend temp hint), finish unspecified
            var base = when {
                matLower == "pla basic" || matLower == "petg hf" || matLower == "abs" || matLower == "asa" -> 0.90
                matLower == "pla matte" -> 0.82
                else -> 0.72
            }
            // Soft hotend temperature tie-breaker when no base polymer was seen
            val temp = ocr.hotendTempRangeC
            if (ocr.basePolymers.isEmpty() && temp != null) {
                val overlaps = temp.first <= variant.maxHotendC + 10 && temp.last >= variant.minHotendC - 10
                base = if (overlaps) 0.80 else 0.25
            }
            return base
        }

        // Specific compound sub-line rules
        if ("hf" in hints && matLower == "petg hf") return 1.0
        if ("hf" in hints && matLower == "pla basic") return 0.95
        if ("silk+" in hints && matLower == "pla silk+") return 1.0
        if ("silk+" in hints && matLower.startsWith("pla silk")) return 0.85
        if (("dual" in hints || "multi" in hints) && matLower == "pla silk multi-color") return 1.0
        if ("gradient" in hints && matLower == "pla basic gradient") return 1.0
        if ("gradient" in hints && variant.colorType == ColorType.GRADIENT) return 1.0
        if (("dual" in hints || "multi" in hints) && variant.isMultiColor) return 0.96
        if ("tough+" in hints && matLower == "pla tough+") return 1.0
        if ("tough" in hints && matLower == "pla basic") return 0.95 // eSUN/ELEGOO PLA+ -> PLA Basic (0.95) & Tough+ (0.85)
        if ("tough" in hints && matLower == "pla tough+") return 0.85
        if ("tough" in hints && matLower == "pla tough") return 0.80

        if (variant.finish in finishes) return 1.0
        if (variant.finish == FinishType.TRANSLUCENT && "translucent" in hints) return 1.0

        // When only multi/dual/gradient hint is present (no conflicting explicit finish) on a polymer without multi-color lines (e.g. PETG),
        // keep mainstream finishes neutral-high rather than crushing them to 0.20.
        if (finishes.isEmpty() && ocr.mentionsMultiColor) {
            return when {
                matLower == "petg hf" || matLower == "petg basic" || matLower == "pla basic" -> 0.85
                matLower == "petg matte" || matLower == "pla matte" -> 0.80
                else -> 0.65
            }
        }

        // Same polymer, conflicting explicit finish
        return 0.20
    }

    private fun computeColorNameScore(variant: FilamentVariant, ocr: OcrSignals): Double {
        if (ocr.colorKeywords.isEmpty()) return 0.5

        val nameZh = variant.nameZh.lowercase()
        val nameEn = variant.nameEn.lowercase()
        val aliases = variant.aliases.map { it.lowercase() }

        for (kw in ocr.colorKeywords) {
            if (kw == nameZh || kw == nameEn) return 1.0
            if (kw.length >= 2 && (nameZh.contains(kw) || nameEn.contains(kw))) return 0.92
            if (aliases.any { it == kw || (kw.length >= 2 && it.contains(kw)) }) return 0.85
        }

        // Broad family matching
        val variantText = "$nameZh $nameEn ${aliases.joinToString(" ")}"
        var familyMatched = false
        for (kw in ocr.colorKeywords) {
            val famSyns = OcrNormalizer.COLOR_FAMILIES[kw] ?: continue
            if (famSyns.any { syn -> variantText.contains(syn) }) {
                familyMatched = true
                break
            }
        }
        if (familyMatched) return 0.65

        // Explicit conflicting color word
        return 0.05
    }

    private fun buildReasonBadge(
        mode: MatchMode,
        exactCodeHit: Boolean,
        sMat: Double,
        sCname: Double,
        deltaE: Double?,
        dualSample: Boolean,
        stickerAutoDeprioritized: Boolean,
    ): String {
        val deStr = deltaE?.let { String.format(java.util.Locale.US, "ΔE %.1f", it) }
        return when {
            exactCodeHit && deStr != null -> "编码命中 · $deStr"
            exactCodeHit -> "官方编码命中"
            mode == MatchMode.OCR_ONLY && sMat >= 0.8 && sCname >= 0.6 -> "仅文字 · 材质+色名"
            mode == MatchMode.OCR_ONLY && sMat >= 0.8 -> "仅文字 · 材质命中"
            mode == MatchMode.OCR_ONLY -> "仅文字匹配"
            stickerAutoDeprioritized && sMat >= 0.8 && sCname >= 0.8 -> "标签优先 · 材质+色名"
            stickerAutoDeprioritized && sMat >= 0.8 -> "标签优先 · 材质命中"
            mode == MatchMode.COLOR_ONLY && dualSample && deStr != null -> "双色匹配 · $deStr"
            mode == MatchMode.COLOR_ONLY && deStr != null -> "纯色差 · $deStr"
            dualSample && sMat >= 0.8 && deStr != null -> "材质+双色 · $deStr"
            dualSample && deStr != null -> "双色匹配 · $deStr"
            sMat >= 0.8 && sCname >= 0.8 && deStr != null -> "材质+色名 · $deStr"
            sMat >= 0.8 && deStr != null -> "材质命中 · $deStr"
            sCname >= 0.6 && deStr != null -> "色名命中 · $deStr"
            deStr != null -> "融合匹配 · $deStr"
            else -> "匹配推荐"
        }
    }

    companion object {
        private const val COLOR_SIGMA = 18.0
        private const val SINGLE_SAMPLE_MULTI_PENALTY = 4.0
        private const val DUAL_SAMPLE_SOLID_PENALTY = 18.0
        private const val UNREQUESTED_TRANSLUCENT_PENALTY = 0.06
        private const val WRITABLE_VARIANT_TIE_BONUS = 0.015
        private const val POLYMER_MISMATCH_MULTIPLIER = 0.15
        private const val POLYMER_MISMATCH_CAP = 0.18
    }
}
