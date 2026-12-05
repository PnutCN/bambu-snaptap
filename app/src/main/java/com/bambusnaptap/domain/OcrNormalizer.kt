/*
 * Copyright 2026 Bambu SnapTap Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */
package com.bambusnaptap.domain

import com.bambusnaptap.data.FilamentVariant
import com.bambusnaptap.data.FinishType
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

enum class TokenKind {
    EXACT_CODE,
    BASE_POLYMER,
    FINISH,
    COLOR_NAME,
}

data class StickyToken(
    val id: String,
    val kind: TokenKind,
    val canonical: String,
    val displayLabel: String,
    val hits: Int = 1,
    val locked: Boolean = false,
)

data class OcrSignals(
    val exactCodes: Set<String> = emptySet(),
    val basePolymers: Set<String> = emptySet(),
    val finishes: Set<FinishType> = emptySet(),
    val rawFinishHints: Set<String> = emptySet(),
    val colorKeywords: Set<String> = emptySet(),
    val preferredWeightG: Int? = null,
    val hotendTempRangeC: IntRange? = null,
    val pills: List<StickyToken> = emptyList(),
) {
    val hasAnySignal: Boolean
        get() = exactCodes.isNotEmpty() || basePolymers.isNotEmpty() ||
            finishes.isNotEmpty() || rawFinishHints.isNotEmpty() || colorKeywords.isNotEmpty()

    val hasMaterialSignal: Boolean
        get() = exactCodes.isNotEmpty() || basePolymers.isNotEmpty() ||
            finishes.isNotEmpty() || rawFinishHints.isNotEmpty()

    val hasColorSignal: Boolean
        get() = exactCodes.isNotEmpty() || colorKeywords.isNotEmpty()

    val mentionsMultiColor: Boolean
        get() = rawFinishHints.any { it in setOf("dual", "multi", "gradient") }

    val mentionsTranslucentOrClear: Boolean
        get() = FinishType.TRANSLUCENT in finishes ||
            "translucent" in rawFinishHints ||
            colorKeywords.any { it in setOf("clear", "透明", "全透明", "半透", "半透明", "琉璃", "冰透") }
}

/**
 * Offline bilingual (CN/EN + 3rd-party spool alias) OCR normalizer & sticky token accumulator.
 */
object OcrNormalizer {

    private val TRAD_TO_SIMP: Map<Char, Char> = mapOf(
        '啞' to '哑', '亞' to '亚', '絲' to '丝', '綢' to '绸', '屬' to '属',
        '螢' to '荧', '藍' to '蓝', '綠' to '绿', '紅' to '红', '黃' to '黄',
        '銀' to '银', '漸' to '渐', '變' to '变', '雙' to '双', '纖' to '纤',
        '維' to '维', '膠' to '胶', '軟' to '软', '彈' to '弹', '龍' to '龙',
        '撐' to '撑', '輕' to '轻', '質' to '质', '強' to '强', '韌' to '韧',
        '櫻' to '樱', '蘭' to '兰', '鐵' to '铁', '銅' to '铜', '極' to '极',
        '閃' to '闪', '雲' to '云', '霧' to '雾', '淺' to '浅', '純' to '纯',
        '發' to '发', '紙' to '纸', '顏' to '颜', '熱' to '热', '溫' to '温',
        '樹' to '树', '脂' to '脂', '麗' to '丽', '鑽' to '钻', '寶' to '宝',
    )

    private val CODE_5_DIGIT_REGEX = Regex("(?<![0-9])[1-7][0-9]{4}(?![0-9])")
    private val MATERIAL_ID_REGEX = Regex("(?<![A-Z0-9])GF[A-Z][0-9O]{2}(?![A-Z0-9])")
    private val VARIANT_ID_REGEX = Regex("(?<![A-Z0-9])[A-Z][0-9O]{2}-[A-Z0-9]{2,3}(?![A-Z0-9])")
    private val WEIGHT_KG_REGEX = Regex("(?<![0-9])(1(?:\\.\\d)?)\\s*kg(?![a-z])")
    private val WEIGHT_G_REGEX = Regex("(?<![0-9])(250|500|1000)\\s*g(?![a-z])")
    private val TEMP_RANGE_REGEX = Regex("(?<![0-9])(1[789][0-9]|2[0-9]{2}|300)\\s*[-~–—to]+\\s*(1[89][0-9]|2[0-9]{2}|3[0-2][0-9])\\s*°?c?")

    // Fiber-percentage suffix patterns (e.g. PETG-CF15, PLA-CF10, PA6-GF30, -CF, -GF) without matching GFA00
    private val CF_SUFFIX_REGEX = Regex("(?<![a-z0-9])(?:(?:pla|petg|abs|asa|pa\\d*|paht|ppa|pps|pet)[-\\s]?)?cf(?:\\d{1,2})?(?![a-z])")
    private val GF_SUFFIX_REGEX = Regex("(?<![a-z0-9])(?:(?:pla|petg|abs|asa|pa\\d*|paht)[-\\s]?)?gf(?:\\d{1,2})?(?![a-z])")

    // Pre-compiled OCR confusion & whitespace regexes (Bug #11: zero per-frame Regex compilation!)
    private val CONFUSE_PLA_REGEX = Regex("(?i)(?<![a-z0-9])p[1li]a(?![a-z0-9])")
    private val CONFUSE_PETG1_REGEX = Regex("(?i)(?<![a-z0-9])pe[7il1]g(?![a-z0-9])")
    private val CONFUSE_PETG2_REGEX = Regex("(?i)(?<![a-z0-9])pet6(?![a-z0-9])")
    private val CONFUSE_ABS_REGEX = Regex("(?i)(?<![a-z0-9])a8s(?![a-z0-9])")
    private val CONFUSE_TPU_REGEX = Regex("(?i)(?<![a-z0-9])7pu(?![a-z0-9])")
    private val NEWLINE_REGEX = Regex("[\\r\\n\\t]+")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")
    private val STANDALONE_PC_REGEX = Regex("(?<![A-Z0-9])PC(?![A-Z0-9])")
    private val PCS_EXCLUSION_REGEX = Regex("(?i)\\b\\d+\\s*pcs?\\b")
    private val TOKEN_REGEX_CACHE = ConcurrentHashMap<String, Regex>()
    private val SINGLE_CJK_COLOR_REGEX_CACHE = ConcurrentHashMap<String, Regex>()

    private data class KeywordRule(
        val canonical: String,
        val displayLabel: String,
        val patterns: List<String>,
        val finishType: FinishType? = null,
    )

    private val POLYMER_RULES = listOf(
        KeywordRule("Support Material", "支撑材料", listOf("support", "pva", "支撑", "水溶")),
        KeywordRule("PETG", "PETG", listOf("petg", "pet-g", "pet g")),
        KeywordRule("PLA", "PLA", listOf("pla", "聚乳酸")),
        KeywordRule("ABS", "ABS", listOf("abs")),
        KeywordRule("ASA", "ASA", listOf("asa")),
        KeywordRule("TPU", "TPU", listOf("tpu", "软胶", "弹性体", "95a", "85a", "75a", "90a")),
        KeywordRule("PA", "PA/尼龙", listOf("paht", "pa6", "pa12", "ppa", "nylon", "尼龙")),
        KeywordRule("PC", "PC", listOf("polycarbonate", "聚碳酸酯", "pc fr", "pc-fr")),
        KeywordRule("PET", "PET", listOf("pet-cf", "pet cf")),
        KeywordRule("PPS", "PPS", listOf("pps", "pps-cf", "pps cf")),
    )

    private val FINISH_RULES = listOf(
        KeywordRule("matte", "哑光 Matte", listOf("matte", "哑光", "亚光", "磨砂", "polyterra", "panchroma matte"), FinishType.MATTE),
        KeywordRule("silk+", "丝绸+ Silk+", listOf("silk+", "silk plus", "丝绸+", "加强丝绸"), FinishType.SILK),
        KeywordRule("silk", "丝绸 Silk", listOf("silk", "丝绸", "蚕丝", "光泽", "高亮", "shiny"), FinishType.SILK),
        // Decoupled from FinishType.SILK so multi-color PETG (e.g. PETG Basic 彩虹糖果色) is never pushed toward PLA Silk
        KeywordRule("dual", "双色 Dual", listOf("dual", "dual-color", "dual color", "双色", "二色", "magic"), null),
        KeywordRule("multi", "多色 Multi", listOf("multi-color", "multicolor", "multi color", "tri-color", "tricolor", "三色", "多色", "幻彩", "彩虹", "rainbow"), null),
        KeywordRule("gradient", "渐变 Gradient", listOf("gradient", "渐变", "变色"), null),
        KeywordRule("cf", "碳纤 CF", listOf("carbon", "碳纤", "碳纤维"), FinishType.CF),
        KeywordRule("gf", "玻纤 GF", listOf("glass fiber", "玻纤", "玻璃纤维"), FinishType.GF),
        KeywordRule("hf", "高速 HF", listOf("hf", "high flow", "high speed", "rapid", "hyper", "speed", "高速", "高流动", "快打"), FinishType.BASIC),
        KeywordRule("translucent", "半透/透明", listOf("translucent", "trans lucent", "transparent", "clear", "半透", "半透明", "透明", "冰透", "水晶", "琉璃"), FinishType.TRANSLUCENT),
        KeywordRule("metal", "金属 Metal", listOf("metal", "metallic", "金属"), FinishType.METAL),
        KeywordRule("sparkle", "闪粉 Sparkle", listOf("sparkle", "闪粉", "星闪", "亮片"), FinishType.SPARKLE),
        KeywordRule("galaxy", "银河 Galaxy", listOf("galaxy", "银河", "星云", "星空"), FinishType.GALAXY),
        KeywordRule("marble", "大理石 Marble", listOf("marble", "大理石", "花岗岩", "石纹"), FinishType.MARBLE),
        KeywordRule("wood", "木质 Wood", listOf("wood", "木质", "木纹", "胡桃", "红木"), FinishType.WOOD),
        KeywordRule("glow", "夜光 Glow", listOf("glow", "夜光", "荧光", "发光", "luminous"), FinishType.GLOW),
        KeywordRule("aero", "轻质 Aero", listOf("aero", "lw-pla", "lightweight", "发泡", "轻质"), FinishType.AERO),
        KeywordRule("tough+", "增强 Tough+", listOf("tough+", "tough plus", "pla pro", "pro", "韧性增强"), FinishType.TOUGH),
        KeywordRule("tough", "韧性 Tough", listOf("tough", "pla+", "pla plus", "pla 2.0", "meta", "韧性", "增强"), FinishType.TOUGH),
        KeywordRule("basic", "基础 Basic", listOf("basic", "basi", "基础", "标准", "标准版", "经济型", "通用", "lite"), FinishType.BASIC),
    )

    /** Bilingual broad color families for robust matching across 3rd-party labels. */
    val COLOR_FAMILIES: Map<String, List<String>> = mapOf(
        "black" to listOf("black", "charcoal", "obsidian", "jet black", "炭黑", "黑色", "纯黑", "曜石黑", "墨黑", "黑"),
        "white" to listOf("white", "jade white", "ivory", "cold white", "warm white", "bone white", "玉石白", "象牙白", "冷白", "暖白", "白色", "乳白", "纯白", "白"),
        "gray" to listOf("gray", "grey", "ash", "slate", "nardo", "dark gray", "light gray", "蓝灰", "深灰", "浅灰", "水泥灰", "太空灰", "灰色", "灰"),
        "silver" to listOf("silver", "titan", "titanium", "银色", "银灰", "钛灰", "亮银", "银"),
        "red" to listOf("red", "crimson", "scarlet", "maroon", "wine", "burgundy", "brick red", "深红", "酒红", "暗红", "正红", "大红", "绯红", "中国红", "红色", "红"),
        "orange" to listOf("orange", "pumpkin", "tangerine", "mandarin", "apricot", "南瓜橙", "橘红", "橘色", "橙色", "橙", "橘"),
        "yellow" to listOf("yellow", "lemon", "sunflower", "amber", "canary", "柠檬黄", "向日葵黄", "明黄", "亮黄", "黄色", "黄"),
        "gold" to listOf("gold", "golden", "brass", "bronze", "champagne", "金色", "香槟金", "流光金", "古铜", "黄铜", "金"),
        "green" to listOf("green", "bambu green", "mistletoe", "mint", "lime", "olive", "pine", "forest", "emerald", "apple", "拓竹绿", "薄荷绿", "草绿", "翠绿", "深绿", "军绿", "橄榄绿", "荧光绿", "绿色", "绿"),
        "cyan" to listOf("cyan", "turquoise", "teal", "aqua", "ice blue", "青色", "蓝绿", "青绿", "蒂芙尼", "冰蓝", "孔雀蓝", "青"),
        "blue" to listOf("blue", "cobalt", "navy", "marine", "sky blue", "baby blue", "indigo", "jeans", "royal", "钴蓝", "宝蓝", "深蓝", "天蓝", "海蓝", "藏青", "牛仔蓝", "蓝色", "蓝"),
        "purple" to listOf("purple", "violet", "lavender", "lilac", "plum", "magenta", "aurora", "薰衣草", "紫色", "深紫", "浅紫", "紫罗兰", "靛蓝", "紫"),
        "pink" to listOf("pink", "sakura", "rose", "peach", "coral", "hot pink", "magenta", "樱花粉", "粉色", "粉红", "桃红", "玫红", "珊瑚粉", "粉"),
        "brown" to listOf("brown", "cocoa", "coffee", "chocolate", "walnut", "terracotta", "latte", "caramel", "可可棕", "咖啡色", "棕色", "胡桃木", "红木", "焦糖", "棕"),
        "beige" to listOf("beige", "desert", "tan", "sand", "khaki", "cream", "米色", "米白", "沙漠色", "卡其", "肤色", "奶油"),
        "clear" to listOf("clear", "transparent", "natural", "nature", "透明", "全透明", "本色", "原色", "无色", "琉璃", "冰透", "水晶"),
    )

    private val BROWN_FAMILY_TOKENS = setOf(
        "brown", "beige", "cocoa", "coffee", "walnut", "wood", "gold", "bronze", "champagne",
        "棕", "咖", "胡桃", "米", "木", "金", "铜", "沙", "卡其", "杏",
    )

    private val WHITE_OR_LIGHT_NEUTRAL_TOKENS = setOf(
        "white", "silver", "clear", "ivory", "cream", "nature", "natural", "gray", "grey", "ash",
        "白", "银", "透明", "本色", "原色", "无色", "琉璃", "冰透", "水晶", "奶油", "浅灰", "灰白",
    )

    /** Explicit high-precision finish canonicals that safely latch on frame 1. */
    private val HIGH_PRECISION_FINISH_CANONICALS = setOf(
        "cf", "gf", "matte", "silk", "silk+", "translucent",
        "glow", "wood", "metal", "marble", "galaxy", "sparkle", "aero",
    )

    fun normalizeText(raw: String): String {
        if (raw.isBlank()) return ""
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        val sb = StringBuilder(nfkc.length)
        for (ch in nfkc) {
            sb.append(TRAD_TO_SIMP[ch] ?: ch)
        }
        var s = sb.toString()
        // Common OCR confusions on spool stickers (incl. PEIG / PE7G / PET6 -> PETG)
        s = CONFUSE_PLA_REGEX.replace(s, "PLA")
        s = CONFUSE_PETG1_REGEX.replace(s, "PETG")
        s = CONFUSE_PETG2_REGEX.replace(s, "PETG")
        s = CONFUSE_ABS_REGEX.replace(s, "ABS")
        s = CONFUSE_TPU_REGEX.replace(s, "TPU")
        s = NEWLINE_REGEX.replace(s, " ")
        s = MULTI_SPACE_REGEX.replace(s, " ").trim()
        return s
    }

    fun extractFrameTokens(
        rawText: String,
        catalog: List<FilamentVariant>,
    ): OcrSignals {
        val norm = normalizeText(rawText)
        if (norm.isEmpty()) return OcrSignals()
        val lower = norm.lowercase()
        val upper = norm.uppercase()

        val pills = LinkedHashMap<String, StickyToken>()
        val exactCodes = LinkedHashSet<String>()
        val basePolymers = LinkedHashSet<String>()
        val finishes = LinkedHashSet<FinishType>()
        val rawFinishHints = LinkedHashSet<String>()
        val colorKeywords = LinkedHashSet<String>()

        // 1. Exact Bambu codes (5-digit filament code, materialId GFxxx, variantId A00-A0)
        val validCodes = catalog.mapNotNull { it.filamentCode }.toHashSet()
        val validMatIds = catalog.flatMap { it.materialIds }.map { it.uppercase() }.toHashSet()
        val validVarIds = catalog.flatMap { it.variantIds }.map { it.uppercase() }.toHashSet()

        for (m in CODE_5_DIGIT_REGEX.findAll(upper)) {
            val code = m.value
            if (code in validCodes) {
                exactCodes += code
                addPill(pills, TokenKind.EXACT_CODE, code, "编码 $code", locked = true)
            }
        }
        for (m in MATERIAL_ID_REGEX.findAll(upper)) {
            val code = m.value.replace('O', '0')
            if (code in validMatIds) {
                exactCodes += code
                addPill(pills, TokenKind.EXACT_CODE, code, code, locked = true)
            }
        }
        for (m in VARIANT_ID_REGEX.findAll(upper)) {
            val code = m.value.substring(0, 3).replace('O', '0') + m.value.substring(3)
            if (code in validVarIds) {
                exactCodes += code
                addPill(pills, TokenKind.EXACT_CODE, code, code, locked = true)
            }
        }

        // 2. Base polymer tokens (word-boundary safe for Latin!)
        for (rule in POLYMER_RULES) {
            if (rule.patterns.any { matchesToken(lower, it) }) {
                basePolymers += rule.canonical
                addPill(pills, TokenKind.BASE_POLYMER, rule.canonical, "材质: ${rule.displayLabel}", locked = true)
            }
        }
        // Standalone "PC" only when uppercase & standalone (avoid matching "pcs" / "pc.")
        if (STANDALONE_PC_REGEX.containsMatchIn(upper) &&
            !PCS_EXCLUSION_REGEX.containsMatchIn(lower)
        ) {
            basePolymers += "PC"
            addPill(pills, TokenKind.BASE_POLYMER, "PC", "材质: PC", locked = true)
        }

        // 3. Finish & 3rd-party sub-line aliases (incl. fiber-percentage suffixes PETG-CF15 / PA6-GF30)
        if (CF_SUFFIX_REGEX.containsMatchIn(lower)) {
            rawFinishHints += "cf"
            finishes += FinishType.CF
            addPill(pills, TokenKind.FINISH, "cf", "碳纤 CF", locked = true)
        }
        if (GF_SUFFIX_REGEX.containsMatchIn(lower)) {
            rawFinishHints += "gf"
            finishes += FinishType.GF
            addPill(pills, TokenKind.FINISH, "gf", "玻纤 GF", locked = true)
        }
        for (rule in FINISH_RULES) {
            if (rule.patterns.any { matchesToken(lower, it) }) {
                rawFinishHints += rule.canonical
                rule.finishType?.let { finishes += it }
                val immediate = rule.canonical in HIGH_PRECISION_FINISH_CANONICALS
                addPill(pills, TokenKind.FINISH, rule.canonical, rule.displayLabel, locked = immediate)
            }
        }
        // Special 3rd-party compound inference: "PolyTerra" implies PLA Matte even if "PLA" wasn't read
        if (matchesToken(lower, "polyterra") || matchesToken(lower, "panchroma")) {
            basePolymers += "PLA"
            addPill(pills, TokenKind.BASE_POLYMER, "PLA", "材质: PLA", locked = true)
        }

        // 4. Color name tokens: direct catalog CN/EN/alias match + broad color-family match
        for (v in catalog) {
            if (v.nameZh.length >= 2 && lower.contains(v.nameZh.lowercase())) {
                colorKeywords += v.nameZh.lowercase()
                addPill(pills, TokenKind.COLOR_NAME, v.nameZh.lowercase(), "颜色: ${v.nameZh}", locked = true)
            }
            val enLower = v.nameEn.lowercase()
            if (enLower.length >= 3 && matchesToken(lower, enLower)) {
                colorKeywords += enLower
                addPill(pills, TokenKind.COLOR_NAME, enLower, "颜色: ${v.nameZh}", locked = true)
            }
            for (alias in v.aliases) {
                val al = alias.lowercase()
                if (al.length >= 2 && matchesToken(lower, al)) {
                    colorKeywords += al
                    addPill(pills, TokenKind.COLOR_NAME, al, "颜色: $alias", locked = true)
                }
            }
        }

        for ((family, synonyms) in COLOR_FAMILIES) {
            for (syn in synonyms) {
                // Single-char CJK colors only match if >=2 chars or flanked by material/color context
                val isSingleCjk = syn.length == 1 && !syn[0].isLetterOrDigit()
                val matched = if (isSingleCjk) {
                    singleCjkColorRegex(syn).containsMatchIn(lower)
                } else {
                    matchesToken(lower, syn)
                }
                if (matched) {
                    colorKeywords += family
                    if (syn.length >= 2) colorKeywords += syn
                    addPill(
                        pills,
                        TokenKind.COLOR_NAME,
                        family,
                        "色系: ${displayFamilyZh(family)}",
                        locked = !isSingleCjk,
                    )
                    break
                }
            }
        }

        // Soft clear cue when translucent finish is present with no explicit chromatic color word
        if (FinishType.TRANSLUCENT in finishes && colorKeywords.isEmpty()) {
            colorKeywords += "clear"
            addPill(pills, TokenKind.COLOR_NAME, "clear", "色系: 透明", locked = true)
        }

        // 5. Optional weight & hotend temperature hints
        val preferredWeightG = when {
            WEIGHT_KG_REGEX.containsMatchIn(lower) -> 1000
            else -> WEIGHT_G_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
        val tempRange = TEMP_RANGE_REGEX.find(lower)?.let { m ->
            val lo = m.groupValues[1].toIntOrNull()
            val hi = m.groupValues[2].toIntOrNull()
            if (lo != null && hi != null && hi >= lo) lo..hi else null
        }

        return OcrSignals(
            exactCodes = exactCodes,
            basePolymers = basePolymers,
            finishes = finishes,
            rawFinishHints = rawFinishHints,
            colorKeywords = colorKeywords,
            preferredWeightG = preferredWeightG,
            hotendTempRangeC = tempRange,
            pills = pills.values.toList(),
        )
    }

    internal fun matchesToken(haystackLower: String, patternLower: String): Boolean {
        if (patternLower.isEmpty()) return false
        val hasAsciiWordChar = patternLower.any { it in 'a'..'z' || it in '0'..'9' }
        if (!hasAsciiWordChar) {
            return haystackLower.contains(patternLower)
        }
        val regex = TOKEN_REGEX_CACHE.computeIfAbsent(patternLower) { pat ->
            val escaped = Regex.escape(pat)
            val prefix = if (pat.first() in 'a'..'z' || pat.first() in '0'..'9') "(?<![a-z0-9])" else ""
            val suffix = if (pat.last() in 'a'..'z' || pat.last() in '0'..'9') "(?![a-z0-9])" else ""
            Regex("$prefix$escaped$suffix")
        }
        return regex.containsMatchIn(haystackLower)
    }

    private fun singleCjkColorRegex(syn: String): Regex =
        SINGLE_CJK_COLOR_REGEX_CACHE.computeIfAbsent(syn) { s ->
            val esc = Regex.escape(s)
            Regex("(${esc}色|哑光${esc}|丝绸${esc}|亮${esc}|深${esc}|浅${esc})")
        }

    internal fun mentionsBrownOrWood(signals: OcrSignals): Boolean {
        if (FinishType.WOOD in signals.finishes) return true
        return signals.colorKeywords.any { kw -> BROWN_FAMILY_TOKENS.any { kw.contains(it) } }
    }

    internal fun mentionsWhiteOrLightNeutral(signals: OcrSignals): Boolean {
        if (signals.mentionsTranslucentOrClear) return true
        return signals.colorKeywords.any { kw -> WHITE_OR_LIGHT_NEUTRAL_TOKENS.any { kw.contains(it) } }
    }

    private fun addPill(
        map: MutableMap<String, StickyToken>,
        kind: TokenKind,
        canonical: String,
        displayLabel: String,
        locked: Boolean = false,
    ) {
        val id = "${kind.name}:$canonical"
        val prev = map[id]
        if (prev == null) {
            map[id] = StickyToken(
                id = id,
                kind = kind,
                canonical = canonical,
                displayLabel = displayLabel,
                hits = 1,
                locked = locked,
            )
        } else if (locked && !prev.locked) {
            map[id] = prev.copy(locked = true)
        }
    }

    private fun displayFamilyZh(family: String): String = when (family) {
        "black" -> "黑"
        "white" -> "白"
        "gray" -> "灰"
        "silver" -> "银"
        "red" -> "红"
        "orange" -> "橙"
        "yellow" -> "黄"
        "gold" -> "金"
        "green" -> "绿"
        "cyan" -> "青"
        "blue" -> "蓝"
        "purple" -> "紫"
        "pink" -> "粉"
        "brown" -> "棕"
        "beige" -> "米"
        "clear" -> "透明"
        else -> family
    }
}

/**
 * Sticky cross-frame OCR token accumulator.
 * High-precision tokens (exact codes, base polymers, explicit CF/GF/Matte/Silk/Translucent/etc.,
 * and >=2-char CN/EN color names) latch immediately on frame 1 so instant Shutter taps succeed;
 * short/noisy finish hints still require [latchThreshold] hits unless [currentSignals] is called
 * with `includePending = true` on Shutter capture.
 */
class StickyOcrAccumulator(
    private val latchThreshold: Int = 2,
) {
    private val tracked = LinkedHashMap<String, StickyToken>()
    private val dismissed = HashSet<String>()
    private var preferredWeightG: Int? = null
    private var hotendTempRangeC: IntRange? = null
    private val finishTypeByCanonical = mapOf(
        "matte" to FinishType.MATTE,
        "silk+" to FinishType.SILK,
        "silk" to FinishType.SILK,
        // Note: "dual", "multi", "gradient" intentionally do NOT force FinishType.SILK / BASIC
        "cf" to FinishType.CF,
        "gf" to FinishType.GF,
        "hf" to FinishType.BASIC,
        "translucent" to FinishType.TRANSLUCENT,
        "metal" to FinishType.METAL,
        "sparkle" to FinishType.SPARKLE,
        "galaxy" to FinishType.GALAXY,
        "marble" to FinishType.MARBLE,
        "wood" to FinishType.WOOD,
        "glow" to FinishType.GLOW,
        "aero" to FinishType.AERO,
        "tough+" to FinishType.TOUGH,
        "tough" to FinishType.TOUGH,
        "basic" to FinishType.BASIC,
    )

    fun observeFrame(rawText: String, catalog: List<FilamentVariant>): OcrSignals {
        val frame = OcrNormalizer.extractFrameTokens(rawText, catalog)
        frame.preferredWeightG?.let { preferredWeightG = it }
        frame.hotendTempRangeC?.let { hotendTempRangeC = it }

        for (pill in frame.pills) {
            if (pill.id in dismissed) continue
            val prev = tracked[pill.id]
            val newHits = (prev?.hits ?: 0) + 1
            val isLocked = (prev?.locked == true) ||
                pill.locked ||
                pill.kind == TokenKind.EXACT_CODE ||
                newHits >= latchThreshold
            tracked[pill.id] = pill.copy(hits = newHits, locked = isLocked)
        }
        return currentSignals(includePending = false)
    }

    fun dismissPill(tokenId: String): OcrSignals {
        dismissed += tokenId
        tracked.remove(tokenId)
        return currentSignals(includePending = false)
    }

    fun reset(): OcrSignals {
        tracked.clear()
        dismissed.clear()
        preferredWeightG = null
        hotendTempRangeC = null
        return currentSignals(includePending = false)
    }

    fun currentSignals(includePending: Boolean = false): OcrSignals {
        val activePills = if (includePending) {
            tracked.values.toList()
        } else {
            tracked.values.filter { it.locked }
        }
        val exactCodes = LinkedHashSet<String>()
        val basePolymers = LinkedHashSet<String>()
        val finishes = LinkedHashSet<FinishType>()
        val rawFinishHints = LinkedHashSet<String>()
        val colorKeywords = LinkedHashSet<String>()

        for (p in activePills) {
            when (p.kind) {
                TokenKind.EXACT_CODE -> exactCodes += p.canonical
                TokenKind.BASE_POLYMER -> basePolymers += p.canonical
                TokenKind.FINISH -> {
                    rawFinishHints += p.canonical
                    finishTypeByCanonical[p.canonical]?.let { finishes += it }
                }
                TokenKind.COLOR_NAME -> colorKeywords += p.canonical
            }
        }
        return OcrSignals(
            exactCodes = exactCodes,
            basePolymers = basePolymers,
            finishes = finishes,
            rawFinishHints = rawFinishHints,
            colorKeywords = colorKeywords,
            preferredWeightG = preferredWeightG,
            hotendTempRangeC = hotendTempRangeC,
            pills = activePills,
        )
    }
}
