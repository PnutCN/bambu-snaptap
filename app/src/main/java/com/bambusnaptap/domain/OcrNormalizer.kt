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
    val displayLabelEn: String = displayLabel,
)

data class OcrSignals @JvmOverloads constructor(
    val exactCodes: Set<String> = emptySet(),
    val basePolymers: Set<String> = emptySet(),
    val finishes: Set<FinishType> = emptySet(),
    val rawFinishHints: Set<String> = emptySet(),
    val colorKeywords: Set<String> = emptySet(),
    val preferredWeightG: Int? = null,
    val hotendTempRangeC: IntRange? = null,
    val pills: List<StickyToken> = emptyList(),
    val mentions285mm: Boolean = false,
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
            colorKeywords.any { it in setOf("clear", "透明", "全透明", "半透", "半透明", "琉璃", "冰透", "nature") }
}

/**
 * Offline bilingual (CN/EN + 3rd-party spool alias) OCR normalizer & sticky token accumulator.
 */
object OcrNormalizer {

    private data class CatalogOcrIndex(
        val catalogRef: List<FilamentVariant>,
        val size: Int,
        val validCodes: Set<String>,
        val validMatIds: Set<String>,
        val validVarIds: Set<String>,
        val knownMaterialStrings: Set<String>,
        val preferredNameZhByEn: Map<String, String>,
        val preferredNameEnByEn: Map<String, String>,
        val preferredNameEnByZh: Map<String, String>,
        val preferredNameEnByAlias: Map<String, String>,
    )

    @Volatile
    private var cachedIndex: CatalogOcrIndex? = null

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

    // Layer 1 (IMG_4243 50101D -> TPU fix): strict alphanumeric/delimiter boundary + Bambu context gate
    private val CODE_5_DIGIT_REGEX = Regex("(?<![A-Z0-9_-])[1-7][0-9]{4}(?![A-Z0-9_-])")
    private val MATERIAL_ID_REGEX = Regex("(?<![A-Z0-9])GF[A-Z][0-9O]{2}(?![A-Z0-9])")
    private val VARIANT_ID_REGEX = Regex("(?<![A-Z0-9])[A-Z][0-9O]{2}-[A-Z0-9]{2,3}(?![A-Z0-9])")
    private val WEIGHT_KG_REGEX = Regex("(?<![0-9])(1(?:\\.\\d{1,2})?)\\s*kg(?![a-z])")
    private val WEIGHT_G_REGEX = Regex("(?<![0-9])(250|500|1000)\\s*g(?![a-z])")
    private val TEMP_RANGE_REGEX = Regex("(?<![0-9])(1[789][0-9]|2[0-9]{2}|300)\\s*[-~–—to]+\\s*(1[89][0-9]|2[0-9]{2}|3[0-2][0-9])\\s*°?c?")
    private val DIAMETER_285_REGEX = Regex("(?<![0-9])2\\.85(?![0-9])|(?<![a-z0-9])75a(?![a-z0-9])")
    // Layer 3 (Shore-A guard, Android ICU-safe): masks temperature ranges like "70-90A" / "70 - 90A" before matching Shore hardness
    private val TEMP_DASH_SHORE_A_REGEX = Regex("\\d{2,3}\\s*[-~–—]\\s*(?:95|90|85|75)a")
    private val SHORE_A_REGEX = Regex("(?<![a-z0-9\\-~–—])(?:95|90|85|75)a(?![a-z0-9°℃])")

    // Fiber-percentage suffix patterns (e.g. PETG-CF15, PLA-CF10, PA6-GF30, PA-CF, -CF, -GF) without matching GFA00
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

    // C6(e): Case-sensitive uppercase standalone PC excluding "/pc" and "10 pcs"
    private val STANDALONE_PC_REGEX = Regex("(?<![A-Z0-9/])PC(?![A-Z0-9])")
    private val PCS_EXCLUSION_REGEX = Regex("(?i)(?:\\b\\d+\\s*/?\\s*pcs?\\b|/pc\\b)")

    // C6(a) + C4 + Invariant #3: Non-material / non-color boilerplate masking
    private val SUPPORT_BOILERPLATE_REGEX = Regex("(?i)(?:customer\\s+support|tech(?:nical)?\\s+support|support@\\S+|技术支撑|技术支持|客户支持|售后支持)")
    private val NON_COLOR_BOILERPLATE_REGEX = Regex(
        "(?i)(?:nature[\\s-]+friendly|eco[\\s-]+friendly|biodegradable|" +
            "apple\\s+(?:ios|store|inc|pay|app)|" +
            "抗紫外线|防紫外线|紫外线|防紫外|红外线|红外|" +
            "闪粉(?!色)|星闪|亮粉(?!色)|防灰尘|灰尘|防灰|五金|青岛|蓝牙|空白|白纸)"
    )

    // C2 defense-in-depth: never emit COLOR_NAME pills from aliases that look like filament material names
    private val MATERIAL_ALIAS_PREFIX_REGEX = Regex("(?i)^(?:pla|petg|abs|asa|tpu|pa\\d*|paht|ppa|pps|pet-cf|pc|pva|support)(?:\\s|-|/|$)")

    // C4 + Invariant #4 + Android ICU safety: strictly fixed-length lookbehinds only (ZERO *, +, or {n,} in lookbehinds!)
    private val SINGLE_CJK_RED_REGEX = Regex(
        "(?:(?<![粉玫桃])(?<!樱花|珊瑚)红色|(?:哑光|丝绸|亮|深|浅|纯|正|大|暗|酒|砖)红(?![木外])|[a-z0-9]\\s{0,2}红(?![木外])|(?:^|[\\s/:：,])红(?=$|[\\s,，/]))"
    )
    private val GUARDED_RED_ZH_REGEX = Regex("(?<![粉玫桃])(?<!樱花|珊瑚)红色")

    private val TOKEN_REGEX_CACHE = ConcurrentHashMap<String, Regex>()
    private val SINGLE_CJK_COLOR_REGEX_CACHE = ConcurrentHashMap<String, Regex>()

    private data class KeywordRule(
        val canonical: String,
        val displayLabel: String,
        val displayLabelEn: String,
        val patterns: List<String>,
        val finishType: FinishType? = null,
    )

    private val POLYMER_RULES = listOf(
        // C6(a): Never trigger Support Material from bare "support" / "支撑" (e.g. customer support)
        KeywordRule("Support Material", "支撑材料", "Support", listOf("support for", "support material", "support w", "support g", "pva", "支撑材料", "支撑耗材", "水溶支撑", "水溶")),
        KeywordRule("PETG", "PETG", "PETG", listOf("petg", "pet-g", "pet g")),
        KeywordRule("PLA", "PLA", "PLA", listOf("pla", "聚乳酸")),
        KeywordRule("ABS", "ABS", "ABS", listOf("abs")),
        KeywordRule("ASA", "ASA", "ASA", listOf("asa")),
        // Layer 3: Bare Shore-A numbers (95A/90A/85A/75A) removed from instant frame-1 TPU rule
        // and guarded separately against misread bed temperatures ("70-90°C" -> "70-90A").
        KeywordRule("TPU", "TPU", "TPU", listOf("tpu", "软胶", "弹性体")),
        // C5: Include PA-CF / PA-GF / PACF / PAGF so nylon-CF never drifts to PLA-CF (50°C thermal hazard!)
        KeywordRule("PA", "PA/尼龙", "PA/Nylon", listOf("paht", "pa6", "pa12", "ppa", "pa-cf", "pa cf", "pacf", "pa-gf", "pa gf", "pagf", "nylon", "尼龙", "碳纤尼龙", "玻纤尼龙")),
        KeywordRule("PC", "PC", "PC", listOf("polycarbonate", "聚碳酸酯", "pc fr", "pc-fr")),
        KeywordRule("PET", "PET", "PET", listOf("pet-cf", "pet cf")),
        KeywordRule("PPS", "PPS", "PPS", listOf("pps", "pps-cf", "pps cf")),
    )

    private val FINISH_RULES = listOf(
        KeywordRule("matte", "哑光 Matte", "Matte", listOf("matte", "哑光", "亚光", "磨砂", "polyterra", "panchroma matte"), FinishType.MATTE),
        KeywordRule("silk+", "丝绸+ Silk+", "Silk+", listOf("silk+", "silk plus", "丝绸+", "加强丝绸"), FinishType.SILK),
        KeywordRule("silk", "丝绸 Silk", "Silk", listOf("silk", "丝绸", "蚕丝", "丝光"), FinishType.SILK),
        // Decoupled from FinishType.SILK so multi-color PETG (e.g. PETG Basic 彩虹糖果色) is never pushed toward PLA Silk
        KeywordRule("dual", "双色 Dual", "Dual", listOf("dual", "dual-color", "dual color", "双色", "二色", "magic"), null),
        KeywordRule("multi", "多色 Multi", "Multi", listOf("multi-color", "multicolor", "multi color", "tri-color", "tricolor", "三色", "多色", "幻彩", "彩虹", "rainbow"), null),
        KeywordRule("gradient", "渐变 Gradient", "Gradient", listOf("gradient", "渐变", "变色"), null),
        KeywordRule("cf", "碳纤 CF", "CF", listOf("carbon", "碳纤", "碳纤维"), FinishType.CF),
        KeywordRule("gf", "玻纤 GF", "GF", listOf("glass fiber", "玻纤", "玻璃纤维"), FinishType.GF),
        // C6(b) + C10: Removed bare "speed" and decoupled FinishType.BASIC (scored via rawFinishHints only!)
        KeywordRule("hf", "高速 HF", "HF", listOf("hf", "high flow", "high speed", "rapid", "hyper", "高速", "高流动", "高流", "快打"), null),
        KeywordRule("translucent", "半透/透明", "Translucent", listOf("translucent", "trans lucent", "transparent", "clear", "半透", "半透明", "透明", "冰透", "水晶", "琉璃"), FinishType.TRANSLUCENT),
        KeywordRule("metal", "金属 Metal", "Metal", listOf("metal", "metallic", "金属"), FinishType.METAL),
        KeywordRule("sparkle", "闪粉 Sparkle", "Sparkle", listOf("sparkle", "闪粉", "星闪", "亮片"), FinishType.SPARKLE),
        KeywordRule("galaxy", "银河 Galaxy", "Galaxy", listOf("galaxy", "银河", "星云", "星空"), FinishType.GALAXY),
        KeywordRule("marble", "大理石 Marble", "Marble", listOf("marble", "大理石", "花岗岩", "石纹"), FinishType.MARBLE),
        KeywordRule("wood", "木质 Wood", "Wood", listOf("wood", "木质", "木纹", "胡桃", "红木"), FinishType.WOOD),
        // C6(f): Removed bare "荧光" (neon pink/green colors are NOT glow-in-the-dark!)
        KeywordRule("glow", "夜光 Glow", "Glow", listOf("glow", "夜光", "发光", "luminous"), FinishType.GLOW),
        KeywordRule("aero", "轻质 Aero", "Aero", listOf("aero", "lw-pla", "lightweight", "发泡", "轻质"), FinishType.AERO),
        // C6(d): Removed bare "pro"; moved "pla pro" to soft "tough" so PLA Basic stays #1 on PLA Pro labels
        KeywordRule("tough+", "增强 Tough+", "Tough+", listOf("tough+", "tough plus", "韧性增强"), FinishType.TOUGH),
        KeywordRule("tough", "韧性 Tough", "Tough", listOf("tough", "pla+", "pla plus", "pla pro", "pla 2.0", "meta", "韧性", "增强"), FinishType.TOUGH),
        // C6(c): Removed bare "标准" / "通用" (avoids GB/T 执行标准 通用 boilerplate hijacking Matte!)
        KeywordRule("basic", "基础 Basic", "Basic", listOf("basic", "basi", "基础", "标准版", "经济型", "lite"), FinishType.BASIC),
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
        // C6(g): "apple green" only (never bare "apple")
        "green" to listOf("green", "bambu green", "mistletoe", "mint", "lime", "olive", "pine", "forest", "emerald", "apple green", "拓竹绿", "薄荷绿", "草绿", "翠绿", "深绿", "军绿", "橄榄绿", "荧光绿", "苹果绿", "绿色", "绿"),
        "cyan" to listOf("cyan", "turquoise", "teal", "aqua", "ice blue", "青色", "蓝绿", "青绿", "蒂芙尼", "冰蓝", "孔雀蓝", "青"),
        "blue" to listOf("blue", "cobalt", "navy", "marine", "sky blue", "baby blue", "indigo", "jeans", "royal", "钴蓝", "宝蓝", "深蓝", "天蓝", "海蓝", "藏青", "牛仔蓝", "蓝色", "蓝"),
        "purple" to listOf("purple", "violet", "lavender", "lilac", "plum", "magenta", "aurora", "薰衣草", "紫色", "深紫", "浅紫", "紫罗兰", "靛蓝", "紫"),
        "pink" to listOf("pink", "sakura", "rose", "peach", "coral", "hot pink", "magenta", "樱花粉", "粉色", "粉红", "桃红", "玫红", "珊瑚粉", "亮粉色", "粉"),
        "brown" to listOf("brown", "cocoa", "coffee", "chocolate", "walnut", "terracotta", "latte", "caramel", "可可棕", "咖啡色", "棕色", "胡桃木", "红木", "焦糖", "棕"),
        "beige" to listOf("beige", "desert", "tan", "sand", "khaki", "cream", "米色", "米白", "沙漠色", "卡其", "肤色", "奶油"),
        // C6(g): Removed bare "natural" (keep "natural color" / "nature" / "transparent" / "clear")
        "clear" to listOf("clear", "transparent", "natural color", "nature", "透明", "全透明", "本色", "原色", "无色", "琉璃", "冰透", "水晶"),
    )

    // C1: Neutral ZH HUD pill labels for generic / shared color names (NEVER finish-prefixed like 丝绸白/透明蓝!)
    private val GENERIC_COLOR_DISPLAY_ZH: Map<String, String> = mapOf(
        "black" to "黑色",
        "white" to "白色",
        "gray" to "灰色",
        "grey" to "灰色",
        "silver" to "银色",
        "red" to "红色",
        "orange" to "橙色",
        "yellow" to "黄色",
        "gold" to "金色",
        "green" to "绿色",
        "cyan" to "青色",
        "blue" to "蓝色",
        "purple" to "紫色",
        "pink" to "粉色",
        "brown" to "棕色",
        "beige" to "米色",
        "clear" to "透明",
        "transparent" to "透明",
        "nature" to "本色",
        "baby blue" to "浅蓝",
        "navy blue" to "藏青蓝",
        "lavender" to "薰衣草紫",
        "hot pink" to "亮粉",
    )

    // Neutral EN HUD pill labels for generic / shared color names (ZERO CJK!)
    private val GENERIC_COLOR_DISPLAY_EN: Map<String, String> = mapOf(
        "black" to "Black",
        "white" to "White",
        "gray" to "Gray",
        "grey" to "Gray",
        "silver" to "Silver",
        "red" to "Red",
        "orange" to "Orange",
        "yellow" to "Yellow",
        "gold" to "Gold",
        "green" to "Green",
        "cyan" to "Cyan",
        "blue" to "Blue",
        "purple" to "Purple",
        "pink" to "Pink",
        "brown" to "Brown",
        "beige" to "Beige",
        "clear" to "Clear",
        "transparent" to "Clear",
        "nature" to "Natural",
        "baby blue" to "Baby Blue",
        "navy blue" to "Navy Blue",
        "lavender" to "Lavender",
        "hot pink" to "Hot Pink",
    )

    // C1: Collapse generic CN color strings onto canonical EN family pill IDs (1 pill per color!)
    private val GENERIC_ZH_TO_CANONICAL: Map<String, String> = mapOf(
        "黑色" to "black", "纯黑" to "black",
        "白色" to "white", "纯白" to "white", "正白" to "white",
        "灰色" to "gray",
        "银色" to "silver",
        "红色" to "red", "正红" to "red",
        "橙色" to "orange", "橘色" to "orange",
        "黄色" to "yellow",
        "金色" to "gold",
        "绿色" to "green", "正绿" to "green",
        "青色" to "cyan",
        "蓝色" to "blue", "正蓝" to "blue",
        "紫色" to "purple",
        "粉色" to "pink", "粉红色" to "pink",
        "棕色" to "brown",
        "米色" to "beige",
        "透明" to "clear", "全透明" to "clear", "无色" to "clear", "原色" to "clear", "本色" to "clear",
    )

    private val GENERIC_EN_TO_CANONICAL: Map<String, String> = mapOf(
        "grey" to "gray",
        "transparent" to "clear",
    )

    // C12(f): Removed "gold"/"金" so PLA Gold on cardboard DOES trigger cardboard deprio!
    private val BROWN_FAMILY_TOKENS = setOf(
        "brown", "beige", "cocoa", "coffee", "walnut", "wood", "bronze", "champagne", "caramel", "terracotta", "latte",
        "棕", "咖", "胡桃", "米", "木", "铜", "沙", "卡其", "杏", "焦糖", "拿铁",
    )

    // C8 + Option A: Removed gray/silver AND warm chromatic cream/奶油 (PETG HF/Cream #F9DFB9 has C*=22.2)
    // so gray/silver/cream spools photographed on neutral white stickers DO trigger stickerAutoDeprioritized!
    private val WHITE_OR_LIGHT_NEUTRAL_TOKENS = setOf(
        "white", "ivory", "jade white", "bone white", "pure white", "light gray",
        "浅灰", "玉石白", "象牙白", "骨白", "米白", "白色", "纯白", "正白", "白",
    )

    private val CLEAR_OR_NEUTRAL_KEYWORDS = setOf(
        "clear", "transparent", "nature", "white", "jade white", "ivory white", "bone white",
        "透明", "全透明", "无色", "本色", "原色", "琉璃", "冰透", "水晶", "白色",
    )

    // Layer 1: Known 3rd-party brands & Bambu/SKU context cues gating bare 5-digit numeric codes
    private val THIRD_PARTY_BRAND_TOKENS = listOf(
        "r3d", "elegoo", "sunlu", "jayo", "esun", "polymaker", "aliz", "b.bamboo", "b.ba mboo",
        "tinmorry", "creality", "anycubic", "overture", "hatchbox", "eryone", "kingroon", "flashforge",
        "三绿", "天瑞", "彩格", "兰博", "易生", "创想", "纵维", "爱丽兹",
    )
    private val BAMBU_OR_CODE_CONTEXT_TOKENS = listOf(
        "bambu", "拓竹", "filament code", "color code", "sku", "料号", "色号", "编码", "code",
    )

    /** Explicit high-precision finish canonicals that safely latch on frame 1. */
    private val HIGH_PRECISION_FINISH_CANONICALS = setOf(
        "cf", "gf", "matte", "silk", "silk+", "translucent",
        "glow", "wood", "metal", "marble", "galaxy", "sparkle", "aero",
    )

    private val SPECIALTY_DISPLAY_FINISHES = setOf(
        FinishType.SILK, FinishType.TRANSLUCENT, FinishType.GALAXY, FinishType.SPARKLE,
        FinishType.METAL, FinishType.MARBLE, FinishType.WOOD, FinishType.GLOW,
        FinishType.AERO, FinishType.SUPPORT,
    )

    private fun getOrBuildIndex(catalog: List<FilamentVariant>): CatalogOcrIndex {
        cachedIndex?.let { idx ->
            if (idx.catalogRef === catalog && idx.size == catalog.size) return idx
        }
        val validCodes = HashSet<String>(catalog.size)
        val validMatIds = HashSet<String>(64)
        val validVarIds = HashSet<String>(catalog.size * 2)
        val knownMaterials = HashSet<String>(128)
        val bestVariantByEn = HashMap<String, FilamentVariant>(catalog.size)
        val bestVariantByZh = HashMap<String, FilamentVariant>(catalog.size)
        val bestVariantByAlias = HashMap<String, FilamentVariant>(catalog.size * 2)

        for (v in catalog) {
            v.filamentCode?.let { validCodes += it }
            for (m in v.materialIds) validMatIds += m.uppercase()
            for (vid in v.variantIds) validVarIds += vid.uppercase()

            val matLow = v.material.lowercase()
            val catLow = v.category.lowercase()
            knownMaterials += matLow
            knownMaterials += matLow.replace('-', ' ')
            knownMaterials += matLow.replace(' ', '-')
            knownMaterials += matLow.replace('-', '/')
            knownMaterials += catLow

            val enLow = v.nameEn.lowercase()
            val prevEn = bestVariantByEn[enLow]
            if (prevEn == null || isBetterDisplayRepresentative(v, prevEn)) {
                bestVariantByEn[enLow] = v
            }
            val zhLow = v.nameZh.lowercase()
            if (zhLow.isNotEmpty()) {
                val prevZh = bestVariantByZh[zhLow]
                if (prevZh == null || isBetterDisplayRepresentative(v, prevZh)) {
                    bestVariantByZh[zhLow] = v
                }
            }
            for (alias in v.aliases) {
                val al = alias.lowercase()
                if (al.length < 2) continue
                val prevAl = bestVariantByAlias[al]
                if (prevAl == null || isBetterDisplayRepresentative(v, prevAl)) {
                    bestVariantByAlias[al] = v
                }
            }
        }
        knownMaterials += setOf(
            "pla basic", "pla matte", "pla silk", "pla silk+", "pla tough", "pla tough+",
            "petg basic", "petg hf", "petg cf", "petg-cf", "petg matte",
            "support for pla", "support for pla/petg", "support for pla-petg",
            "support for pa/pet", "support for pa-pet", "support for abs",
        )

        val preferredZh = HashMap<String, String>(bestVariantByEn.size)
        val preferredEnByEn = HashMap<String, String>(bestVariantByEn.size)
        for ((enLow, v) in bestVariantByEn) {
            preferredZh[enLow] = GENERIC_COLOR_DISPLAY_ZH[enLow] ?: v.nameZh
            preferredEnByEn[enLow] = GENERIC_COLOR_DISPLAY_EN[enLow] ?: v.nameEn
        }
        val preferredEnByZh = HashMap<String, String>(bestVariantByZh.size)
        for ((zhLow, v) in bestVariantByZh) {
            preferredEnByZh[zhLow] = v.nameEn
        }
        val preferredEnByAlias = HashMap<String, String>(bestVariantByAlias.size)
        for ((al, v) in bestVariantByAlias) {
            preferredEnByAlias[al] = v.nameEn
        }

        val built = CatalogOcrIndex(
            catalogRef = catalog,
            size = catalog.size,
            validCodes = validCodes,
            validMatIds = validMatIds,
            validVarIds = validVarIds,
            knownMaterialStrings = knownMaterials,
            preferredNameZhByEn = preferredZh,
            preferredNameEnByEn = preferredEnByEn,
            preferredNameEnByZh = preferredEnByZh,
            preferredNameEnByAlias = preferredEnByAlias,
        )
        cachedIndex = built
        return built
    }

    private fun isBetterDisplayRepresentative(cand: FilamentVariant, prev: FilamentVariant): Boolean {
        val candSpec = if (cand.finish in SPECIALTY_DISPLAY_FINISHES) 1 else 0
        val prevSpec = if (prev.finish in SPECIALTY_DISPLAY_FINISHES) 1 else 0
        if (candSpec != prevSpec) return candSpec < prevSpec
        if (cand.isOfficial != prev.isOfficial) return cand.isOfficial
        if (cand.prior != prev.prior) return cand.prior > prev.prior
        if (cand.dumps.size != prev.dumps.size) return cand.dumps.size > prev.dumps.size
        return cand.id < prev.id
    }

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
        val index = getOrBuildIndex(catalog)

        // Mask customer/tech support boilerplate before polymer detection (C6a)
        val polymerScanLower = SUPPORT_BOILERPLATE_REGEX.replace(lower, " ")
        // Mask non-color CJK & EN boilerplate before color scanning (C4, C6g, Invariant #3)
        val colorScanLower = NON_COLOR_BOILERPLATE_REGEX.replace(polymerScanLower, " ")

        val pills = LinkedHashMap<String, StickyToken>()
        val exactCodes = LinkedHashSet<String>()
        val basePolymers = LinkedHashSet<String>()
        val finishes = LinkedHashSet<FinishType>()
        val rawFinishHints = LinkedHashSet<String>()

        // 1. Exact Bambu codes:
        //    - Globally unique Bambu materialId (GFxxx) & variantId (A00-A0) always match.
        //    - Bare 5-digit numeric codes (10100..76100) require strict alphanumeric boundaries AND
        //      Bambu/SKU context with NO known 3rd-party brand (blocks R3D batch "2504I50101D" -> 50101 TPU!).
        for (m in MATERIAL_ID_REGEX.findAll(upper)) {
            val code = m.value.replace('O', '0')
            if (code in index.validMatIds) {
                exactCodes += code
                addPill(pills, TokenKind.EXACT_CODE, code, code, code, locked = true)
            }
        }
        for (m in VARIANT_ID_REGEX.findAll(upper)) {
            val code = m.value.substring(0, 3).replace('O', '0') + m.value.substring(3)
            if (code in index.validVarIds) {
                exactCodes += code
                addPill(pills, TokenKind.EXACT_CODE, code, code, code, locked = true)
            }
        }
        val hasBambuStructId = exactCodes.isNotEmpty()
        val hasThirdPartyBrand = THIRD_PARTY_BRAND_TOKENS.any { matchesToken(lower, it) }
        val hasBambuCodeContext = hasBambuStructId || BAMBU_OR_CODE_CONTEXT_TOKENS.any { matchesToken(lower, it) }
        if (!hasThirdPartyBrand && hasBambuCodeContext) {
            for (m in CODE_5_DIGIT_REGEX.findAll(upper)) {
                val code = m.value
                if (code in index.validCodes) {
                    exactCodes += code
                    addPill(pills, TokenKind.EXACT_CODE, code, "编码 $code", "Code $code", locked = true)
                }
            }
        }

        // 2. Base polymer tokens (word-boundary safe for Latin!)
        for (rule in POLYMER_RULES) {
            if (rule.patterns.any { matchesToken(polymerScanLower, it) }) {
                basePolymers += rule.canonical
                addPill(
                    pills,
                    TokenKind.BASE_POLYMER,
                    rule.canonical,
                    "材质: ${rule.displayLabel}",
                    "Mat: ${rule.displayLabelEn}",
                    locked = true,
                )
            }
        }
        // C6(e): Case-sensitive uppercase standalone "PC" only on `norm` (never matches "1/pc" or "10 pcs")
        if (STANDALONE_PC_REGEX.containsMatchIn(norm) &&
            !PCS_EXCLUSION_REGEX.containsMatchIn(lower)
        ) {
            basePolymers += "PC"
            addPill(pills, TokenKind.BASE_POLYMER, "PC", "材质: PC", "Mat: PC", locked = true)
        }
        // Layer 3: Guarded Shore-A fallback (75A/85A/90A/95A) — only when NO other explicit polymer
        // is present and NOT preceded by a temperature dash ("70-90°C" misread as "70-90A").
        if (basePolymers.isEmpty()) {
            val shoreScan = TEMP_DASH_SHORE_A_REGEX.replace(polymerScanLower, " ")
            if (SHORE_A_REGEX.containsMatchIn(shoreScan)) {
                val hasShoreCue = matchesToken(lower, "shore") || lower.contains("硬度")
                if (hasShoreCue) {
                    basePolymers += "TPU"
                }
                addPill(pills, TokenKind.BASE_POLYMER, "TPU", "材质: TPU", "Mat: TPU", locked = hasShoreCue)
            }
        }

        // 3. Finish & 3rd-party sub-line aliases (incl. fiber-percentage suffixes PETG-CF15 / PA6-GF30)
        if (CF_SUFFIX_REGEX.containsMatchIn(lower)) {
            rawFinishHints += "cf"
            finishes += FinishType.CF
            addPill(pills, TokenKind.FINISH, "cf", "碳纤 CF", "CF", locked = true)
        }
        if (GF_SUFFIX_REGEX.containsMatchIn(lower)) {
            rawFinishHints += "gf"
            finishes += FinishType.GF
            addPill(pills, TokenKind.FINISH, "gf", "玻纤 GF", "GF", locked = true)
        }
        for (rule in FINISH_RULES) {
            if (rule.patterns.any { matchesToken(lower, it) }) {
                rawFinishHints += rule.canonical
                rule.finishType?.let { finishes += it }
                val immediate = rule.canonical in HIGH_PRECISION_FINISH_CANONICALS
                addPill(
                    pills,
                    TokenKind.FINISH,
                    rule.canonical,
                    rule.displayLabel,
                    rule.displayLabelEn,
                    locked = immediate,
                )
            }
        }
        // Special 3rd-party compound inference: "PolyTerra" implies PLA Matte even if "PLA" wasn't read
        if (matchesToken(lower, "polyterra") || matchesToken(lower, "panchroma")) {
            basePolymers += "PLA"
            addPill(pills, TokenKind.BASE_POLYMER, "PLA", "材质: PLA", "Mat: PLA", locked = true)
        }

        // 4. Color name tokens: direct catalog CN/EN/alias match (neutral generic labels) + color-family match
        val seenZh = HashSet<String>()
        val seenEn = HashSet<String>()
        val seenAlias = HashSet<String>()

        for (v in catalog) {
            val zhLow = v.nameZh.lowercase()
            if (zhLow.length >= 2 && seenZh.add(zhLow) && matchesToken(colorScanLower, zhLow)) {
                val genericCanon = GENERIC_ZH_TO_CANONICAL[zhLow]
                if (genericCanon != null) {
                    val label = GENERIC_COLOR_DISPLAY_ZH[genericCanon] ?: v.nameZh
                    val labelEn = displayFamilyEn(genericCanon)
                    addPill(pills, TokenKind.COLOR_NAME, genericCanon, "颜色: $label", "Color: $labelEn", locked = true)
                } else {
                    val dispEn = index.preferredNameEnByZh[zhLow] ?: v.nameEn
                    addPill(pills, TokenKind.COLOR_NAME, zhLow, "颜色: ${v.nameZh}", "Color: $dispEn", locked = true)
                }
            }
            val enLower = v.nameEn.lowercase()
            if (enLower.length >= 3 && seenEn.add(enLower) && matchesToken(colorScanLower, enLower)) {
                val canon = GENERIC_EN_TO_CANONICAL[enLower] ?: enLower
                val dispZh = GENERIC_COLOR_DISPLAY_ZH[canon]
                    ?: index.preferredNameZhByEn[enLower]
                    ?: v.nameZh
                val dispEn = GENERIC_COLOR_DISPLAY_EN[canon]
                    ?: index.preferredNameEnByEn[enLower]
                    ?: v.nameEn
                addPill(pills, TokenKind.COLOR_NAME, canon, "颜色: $dispZh", "Color: $dispEn", locked = true)
            }
            for (alias in v.aliases) {
                val al = alias.lowercase()
                if (al.length < 2 || !seenAlias.add(al)) continue
                // C2 defense-in-depth: skip any alias resembling a filament material name
                if (al in index.knownMaterialStrings || MATERIAL_ALIAS_PREFIX_REGEX.containsMatchIn(al)) continue
                if (matchesToken(colorScanLower, al)) {
                    val genericCanon = GENERIC_ZH_TO_CANONICAL[al] ?: GENERIC_EN_TO_CANONICAL[al]
                    if (genericCanon != null) {
                        val label = GENERIC_COLOR_DISPLAY_ZH[genericCanon] ?: alias
                        val labelEn = displayFamilyEn(genericCanon)
                        addPill(pills, TokenKind.COLOR_NAME, genericCanon, "颜色: $label", "Color: $labelEn", locked = true)
                    } else {
                        val dispEn = index.preferredNameEnByAlias[al] ?: v.nameEn
                        addPill(pills, TokenKind.COLOR_NAME, al, "颜色: $alias", "Color: $dispEn", locked = true)
                    }
                }
            }
        }

        for ((family, synonyms) in COLOR_FAMILIES) {
            for (syn in synonyms) {
                // C4 fix: Hanzi has isLetter()==true in JVM Unicode, so detect single-char CJK by code > 0x7F!
                val isSingleCjk = syn.length == 1 && syn[0].code > 0x7F
                val matched = if (isSingleCjk) {
                    singleCjkColorRegex(syn).containsMatchIn(colorScanLower)
                } else {
                    matchesToken(colorScanLower, syn)
                }
                if (matched) {
                    val label = GENERIC_COLOR_DISPLAY_ZH[family] ?: displayFamilyZh(family)
                    val labelEn = displayFamilyEn(family)
                    addPill(
                        pills,
                        TokenKind.COLOR_NAME,
                        family,
                        "颜色: $label",
                        "Color: $labelEn",
                        locked = !isSingleCjk,
                    )
                    break
                }
            }
        }

        // C11: Suppress subsumed generic parent color pills whenever a specific/multi-word color pill matched
        suppressSubsumedGenericColorPills(pills)

        // Soft clear cue when translucent finish is present with no explicit color pill
        val hasAnyColorPill = pills.values.any { it.kind == TokenKind.COLOR_NAME }
        if (FinishType.TRANSLUCENT in finishes && !hasAnyColorPill) {
            addPill(pills, TokenKind.COLOR_NAME, "clear", "颜色: 透明", "Color: Clear", locked = true)
        }

        // C13: Derive colorKeywords strictly from emitted COLOR_NAME pills (100% parity with StickyOcrAccumulator)
        val colorKeywords = LinkedHashSet<String>()
        for (p in pills.values) {
            if (p.kind == TokenKind.COLOR_NAME) {
                colorKeywords += p.canonical
            }
        }

        // 5. Optional weight, 2.85mm diameter & hotend temperature hints
        val preferredWeightG = when {
            WEIGHT_KG_REGEX.containsMatchIn(lower) -> 1000
            else -> WEIGHT_G_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
        val tempRange = TEMP_RANGE_REGEX.find(lower)?.let { m ->
            val lo = m.groupValues[1].toIntOrNull()
            val hi = m.groupValues[2].toIntOrNull()
            if (lo != null && hi != null && hi >= lo) lo..hi else null
        }
        val mentions285mm = DIAMETER_285_REGEX.containsMatchIn(lower)

        return OcrSignals(
            exactCodes = exactCodes,
            basePolymers = basePolymers,
            finishes = finishes,
            rawFinishHints = rawFinishHints,
            colorKeywords = colorKeywords,
            preferredWeightG = preferredWeightG,
            hotendTempRangeC = tempRange,
            pills = pills.values.toList(),
            mentions285mm = mentions285mm,
        )
    }

    internal fun suppressSubsumedGenericColorPills(pills: MutableMap<String, StickyToken>) {
        val specificColorCanonicals = pills.values
            .filter { it.kind == TokenKind.COLOR_NAME && it.canonical !in COLOR_FAMILIES.keys }
            .map { it.canonical }
        if (specificColorCanonicals.isEmpty()) return

        val toSuppress = HashSet<String>()
        for (spec in specificColorCanonicals) {
            for (parent in findParentFamiliesForSpecificColor(spec)) {
                toSuppress += "${TokenKind.COLOR_NAME.name}:$parent"
            }
        }
        for (id in toSuppress) {
            pills.remove(id)
        }
    }

    internal fun findParentFamiliesForSpecificColor(specLower: String): Set<String> {
        val parents = HashSet<String>()
        for ((family, synonyms) in COLOR_FAMILIES) {
            if (specLower == family) continue
            // Direct word inclusion (e.g. "hot pink" -> "pink", "dark blue" -> "blue", "maroon red" -> "red")
            if (matchesToken(specLower, family)) {
                parents += family
                continue
            }
            // Synonym membership (e.g. "bronze" -> "gold", "caramel" -> "brown", "charcoal" -> "black", "樱花粉" -> "pink")
            val hit = synonyms.any { syn ->
                if (syn.length == 1 && syn[0].code > 0x7F) {
                    // For single-char CJK suffix, guard 红 against 粉红/玫红/桃红 and guard wood names
                    if (syn == "红" && (specLower.contains("粉红") || specLower.contains("玫红") || specLower.contains("桃红") || specLower.contains("红木"))) {
                        false
                    } else if (specLower.contains("白桦") || specLower.contains("白橡") || specLower.contains("黑胡桃")) {
                        false
                    } else {
                        specLower.endsWith(syn) || specLower.endsWith("${syn}色")
                    }
                } else {
                    matchesToken(specLower, syn)
                }
            }
            if (hit) {
                parents += family
            }
        }
        return parents
    }

    internal fun matchesToken(haystackLower: String, patternLower: String): Boolean {
        if (patternLower.isEmpty()) return false
        if (patternLower == "红色") {
            return GUARDED_RED_ZH_REGEX.containsMatchIn(haystackLower)
        }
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

    internal fun singleCjkColorRegex(syn: String): Regex {
        if (syn == "红") return SINGLE_CJK_RED_REGEX
        return SINGLE_CJK_COLOR_REGEX_CACHE.computeIfAbsent(syn) { s ->
            val esc = Regex.escape(s)
            Regex(
                "(?:${esc}色|" +
                    "(?:哑光|丝绸|亮|深|浅|纯|正)${esc}(?![木纸线尘岛牙橡桦])|" +
                    "[a-z0-9]\\s{0,2}${esc}(?=$|[\\s,，/])|" +
                    "(?:^|[\\s/:：,])${esc}(?=$|[\\s,，/]))"
            )
        }
    }

    internal fun mentionsBrownOrWood(signals: OcrSignals): Boolean {
        if (FinishType.WOOD in signals.finishes) return true
        return signals.colorKeywords.any { kw -> BROWN_FAMILY_TOKENS.any { kw.contains(it) } }
    }

    internal fun mentionsWhiteOrLightNeutral(signals: OcrSignals): Boolean {
        // C8: Only bypass white-paper deprio for translucent when NO chromatic color keyword is present
        if (signals.mentionsTranslucentOrClear &&
            signals.colorKeywords.all { it in CLEAR_OR_NEUTRAL_KEYWORDS }
        ) {
            return true
        }
        return signals.colorKeywords.any { kw ->
            kw in WHITE_OR_LIGHT_NEUTRAL_TOKENS ||
                (kw != "gray" && kw != "grey" && kw != "silver" &&
                    !kw.contains("dark gray") && !kw.contains("blue gray") &&
                    !kw.contains("ash") && !kw.contains("nardo") &&
                    WHITE_OR_LIGHT_NEUTRAL_TOKENS.any { tok -> tok.length >= 2 && kw.contains(tok) })
        }
    }

    private fun addPill(
        map: MutableMap<String, StickyToken>,
        kind: TokenKind,
        canonical: String,
        displayLabel: String,
        displayLabelEn: String,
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
                displayLabelEn = displayLabelEn,
            )
        } else if (locked && !prev.locked) {
            map[id] = prev.copy(
                locked = true,
                displayLabel = displayLabel,
                displayLabelEn = displayLabelEn,
            )
        }
    }

    private fun displayFamilyZh(family: String): String =
        GENERIC_COLOR_DISPLAY_ZH[family] ?: family

    private fun displayFamilyEn(family: String): String =
        GENERIC_COLOR_DISPLAY_EN[family]
            ?: family.split(' ').joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.US) else it.toString() }
            }
}

/**
 * Scene-aware sticky cross-frame OCR token accumulator (APP-P0-1).
 *
 * Design invariants:
 * - High-precision tokens (exact codes, base polymers, explicit finishes, >=2-char color names)
 *   latch immediately on Frame 1 for instant Shutter accuracy.
 * - Text-free frames (`frame.pills.isEmpty()`) NEVER evict locked pills, preserving the 2-15s
 *   "扫贴纸 → 转90°拍料丝" workflow 100%; only unlocked pending pills expire after 4 unseen frames.
 * - On text-bearing frames, a new conflicting polymer/code/finish/color seen for 2 consecutive
 *   frames while the old pill is absent automatically replaces the old spool cleanly (no stale
 *   carry-over when moving from Spool A to Spool B).
 * - Locked `FINISH` & `EXACT_CODE` pills also decay if absent across >= 10 consecutive text-bearing
 *   frames AND >= 3,000 ms while a polymer or color IS actively read (handles `PLA Silk White` ->
 *   `SUNLU PLA White` where Spool B carries no finish word).
 * - Dismissed pills use scene-snapshot + fast-absence smart un-dismiss:
 *   they stay suppressed while pointed at the exact same sticker, and automatically un-dismiss on
 *   (a) >= 2 consecutive absent frames (~0.55s) or >= 2s absence,
 *   (b) any new token outside the dismissed scene snapshot (instant Frame-1 recovery), or
 *   (c) 2 consecutive frames with low OCR word Jaccard (< 0.45) for same-token different-brand labels.
 */
class StickyOcrAccumulator(
    private val latchThreshold: Int = 2,
) {
    private data class TrackedEntry(
        var token: StickyToken,
        var lastSeenFrame: Int,
        var lastSeenAtMs: Long,
        var nonEmptyUnseenFrames: Int = 0,
    )

    private data class DismissedEntry(
        val tokenId: String,
        val sceneTokenIds: Set<String>,
        val sceneWords: Set<String>,
        var lastPresentAtMs: Long,
        var absentFrames: Int = 0,
        var textShiftStreak: Int = 0,
    )

    private val tracked = LinkedHashMap<String, TrackedEntry>()
    private val dismissed = LinkedHashMap<String, DismissedEntry>()
    private val conflictStreaks = HashMap<String, Int>()
    private var lastNonEmptyRawFrameIds: Set<String> = emptySet()
    private var lastNonEmptyRawWords: Set<String> = emptySet()
    private var frameCounter = 0
    private var preferredWeightG: Int? = null
    private var hotendTempRangeC: IntRange? = null
    private var mentions285mm: Boolean = false

    private val finishTypeByCanonical = mapOf(
        "matte" to FinishType.MATTE,
        "silk+" to FinishType.SILK,
        "silk" to FinishType.SILK,
        // Note: "dual", "multi", "gradient", "hf" intentionally do NOT force FinishType.SILK / BASIC
        "cf" to FinishType.CF,
        "gf" to FinishType.GF,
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

    @JvmOverloads
    fun observeFrame(
        rawText: String,
        catalog: List<FilamentVariant>,
        nowMs: Long = System.currentTimeMillis(),
    ): OcrSignals {
        frameCounter += 1
        val frame = OcrNormalizer.extractFrameTokens(rawText, catalog)
        frame.preferredWeightG?.let { preferredWeightG = it }
        frame.hotendTempRangeC?.let { hotendTempRangeC = it }
        if (frame.mentions285mm) mentions285mm = true

        val rawFrameIds = frame.pills.mapTo(HashSet()) { it.id }
        val currentWords = if (rawText.isBlank()) {
            emptySet()
        } else {
            extractSceneWords(OcrNormalizer.normalizeText(rawText).lowercase())
        }

        // Smart Scene-Snapshot + Fast-Absence Un-Dismiss (before filtering frame.pills):
        // Avoids both infinite dismissal lockup across photo switches AND bounce-back on the same sticker.
        var dismissedClearedBySceneShift = false
        if (dismissed.isNotEmpty()) {
            val dismissedIter = dismissed.entries.iterator()
            while (dismissedIter.hasNext()) {
                val (id, entry) = dismissedIter.next()

                // (b) Instant New-Token Scene Change: any token outside the dismissed scene snapshot -> clear ALL!
                if (rawFrameIds.isNotEmpty() && rawFrameIds.any { it !in entry.sceneTokenIds }) {
                    dismissedClearedBySceneShift = true
                    break
                }

                // (a) Fast Absence Expiry: >= 2 consecutive absent frames (~0.55s) OR >= 2s elapsed while absent
                if (id !in rawFrameIds) {
                    entry.absentFrames += 1
                    if (entry.absentFrames >= DISMISSED_ABSENT_FRAMES ||
                        (nowMs - entry.lastPresentAtMs) >= DISMISSED_ABSENCE_EXPIRY_MS
                    ) {
                        dismissedIter.remove()
                        continue
                    }
                } else {
                    entry.absentFrames = 0
                    entry.lastPresentAtMs = nowMs
                }

                // (c) Same-Tokens Different-Label Text Shift:
                // Both Jaccard < 0.45 AND overlap coefficient < 0.65 for 2 consecutive text frames
                // (distinguishes genuine brand/spool switch from zooming/cropping into a subset of the SAME sticker!).
                if (currentWords.isNotEmpty() && entry.sceneWords.isNotEmpty()) {
                    val (jaccard, overlap) = computeWordSimilarity(currentWords, entry.sceneWords)
                    if (jaccard < SCENE_SHIFT_JACCARD_THRESHOLD && overlap < SCENE_SHIFT_OVERLAP_THRESHOLD) {
                        entry.textShiftStreak += 1
                        if (entry.textShiftStreak >= SCENE_SHIFT_CONSECUTIVE_FRAMES) {
                            dismissedClearedBySceneShift = true
                            break
                        }
                    } else {
                        entry.textShiftStreak = 0
                    }
                }
            }
            if (dismissedClearedBySceneShift) {
                dismissed.clear()
                mentions285mm = frame.mentions285mm
                preferredWeightG = frame.preferredWeightG
                hotendTempRangeC = frame.hotendTempRangeC
            }
        }

        // Snapshot latest pill-bearing label frame so dismissPill() always captures full scene context
        if (rawFrameIds.isNotEmpty()) {
            lastNonEmptyRawFrameIds = rawFrameIds
            lastNonEmptyRawWords = currentWords
        }

        val framePills = frame.pills.filter { it.id !in dismissed }
        val currentIds = framePills.mapTo(HashSet()) { it.id }

        // Always expire stale unlocked pending pills after 4 unseen frames
        val pendingIter = tracked.entries.iterator()
        while (pendingIter.hasNext()) {
            val (id, entry) = pendingIter.next()
            if (!entry.token.locked && id !in currentIds && (frameCounter - entry.lastSeenFrame) >= PENDING_EXPIRE_FRAMES) {
                pendingIter.remove()
            }
        }

        // Text-free frame (e.g. user tilted 90° to bare filament rim): NEVER evict locked pills!
        if (framePills.isEmpty()) {
            conflictStreaks.clear()
            return currentSignals(includePending = false)
        }

        // 1. Stale FINISH / EXACT_CODE absence decay on text-bearing frames (fixes Silk -> plain PLA switch)
        val hasCoreIdentity = framePills.any { it.kind == TokenKind.BASE_POLYMER || it.kind == TokenKind.COLOR_NAME }
        if (hasCoreIdentity) {
            val decayIter = tracked.entries.iterator()
            while (decayIter.hasNext()) {
                val (id, entry) = decayIter.next()
                val kind = entry.token.kind
                if (entry.token.locked &&
                    (kind == TokenKind.FINISH || kind == TokenKind.EXACT_CODE) &&
                    id !in currentIds
                ) {
                    entry.nonEmptyUnseenFrames += 1
                    if (entry.nonEmptyUnseenFrames >= STALE_FINISH_UNSEEN_FRAMES &&
                        (nowMs - entry.lastSeenAtMs) >= STALE_FINISH_UNSEEN_MS
                    ) {
                        decayIter.remove()
                    }
                }
            }
        }

        // 2. Conflicting-spool eviction (2 consecutive text-bearing frames where new token appears & old is absent)
        var spoolSwitched = false
        for (kind in listOf(TokenKind.BASE_POLYMER, TokenKind.EXACT_CODE, TokenKind.FINISH, TokenKind.COLOR_NAME)) {
            val presentOfKind = framePills.filter { it.kind == kind }
            val absentLockedOfKind = tracked.values.filter {
                it.token.locked && it.token.kind == kind && it.token.id !in currentIds
            }
            if (presentOfKind.isEmpty() || absentLockedOfKind.isEmpty()) continue

            var triggered = false
            for (p in presentOfKind) {
                val isConflicting = if (kind == TokenKind.FINISH) {
                    absentLockedOfKind.any { old -> areFinishesMutuallyExclusive(p.canonical, old.token.canonical) }
                } else {
                    true
                }
                if (isConflicting) {
                    val streak = (conflictStreaks[p.id] ?: 0) + 1
                    conflictStreaks[p.id] = streak
                    if (streak >= CONFLICT_EVICT_THRESHOLD) {
                        triggered = true
                    }
                }
            }
            if (triggered) {
                for (old in absentLockedOfKind) {
                    val shouldEvict = if (kind == TokenKind.FINISH) {
                        presentOfKind.any { p -> areFinishesMutuallyExclusive(p.canonical, old.token.canonical) }
                    } else {
                        true
                    }
                    if (shouldEvict) {
                        tracked.remove(old.token.id)
                    }
                }
                if (kind == TokenKind.BASE_POLYMER || kind == TokenKind.EXACT_CODE) {
                    spoolSwitched = true
                }
            }
        }

        if (spoolSwitched) {
            // New spool detected: evict absent finishes/colors/codes from the old spool & reset scene-scoped dismissals
            val switchIter = tracked.entries.iterator()
            while (switchIter.hasNext()) {
                val (id, entry) = switchIter.next()
                if (id !in currentIds && (frameCounter - entry.lastSeenFrame) >= CONFLICT_EVICT_THRESHOLD) {
                    switchIter.remove()
                }
            }
            dismissed.clear()
            mentions285mm = frame.mentions285mm
            preferredWeightG = frame.preferredWeightG
            hotendTempRangeC = frame.hotendTempRangeC
        }

        // Prune conflict streaks for pills not present in this frame
        val streakIter = conflictStreaks.keys.iterator()
        while (streakIter.hasNext()) {
            if (streakIter.next() !in currentIds) streakIter.remove()
        }

        // 3. Upsert observed pills
        for (pill in framePills) {
            val prev = tracked[pill.id]
            val newHits = (prev?.token?.hits ?: 0) + 1
            val isLocked = (prev?.token?.locked == true) ||
                pill.locked ||
                pill.kind == TokenKind.EXACT_CODE ||
                newHits >= latchThreshold
            tracked[pill.id] = TrackedEntry(
                token = pill.copy(hits = newHits, locked = isLocked),
                lastSeenFrame = frameCounter,
                lastSeenAtMs = nowMs,
                nonEmptyUnseenFrames = 0,
            )
        }

        // 4. Cross-frame specific-subsumes-generic cleanup
        val lockedSpecificColors = tracked.values
            .filter { it.token.locked && it.token.kind == TokenKind.COLOR_NAME && it.token.canonical !in OcrNormalizer.COLOR_FAMILIES.keys }
            .map { it.token.canonical }
        for (spec in lockedSpecificColors) {
            for (parent in OcrNormalizer.findParentFamiliesForSpecificColor(spec)) {
                tracked.remove("${TokenKind.COLOR_NAME.name}:$parent")
            }
        }

        return currentSignals(includePending = false)
    }

    @JvmOverloads
    fun dismissPill(tokenId: String, nowMs: Long = System.currentTimeMillis()): OcrSignals {
        val sceneTokens = HashSet<String>(lastNonEmptyRawFrameIds.size + tracked.size + dismissed.size + 1)
        sceneTokens.addAll(lastNonEmptyRawFrameIds)
        sceneTokens.addAll(tracked.keys)
        sceneTokens.addAll(dismissed.keys)
        sceneTokens.add(tokenId)
        dismissed[tokenId] = DismissedEntry(
            tokenId = tokenId,
            sceneTokenIds = sceneTokens,
            sceneWords = lastNonEmptyRawWords.toSet(),
            lastPresentAtMs = nowMs,
        )
        tracked.remove(tokenId)
        conflictStreaks.remove(tokenId)
        return currentSignals(includePending = false)
    }

    fun reset(): OcrSignals {
        tracked.clear()
        dismissed.clear()
        conflictStreaks.clear()
        lastNonEmptyRawFrameIds = emptySet()
        lastNonEmptyRawWords = emptySet()
        frameCounter = 0
        preferredWeightG = null
        hotendTempRangeC = null
        mentions285mm = false
        return currentSignals(includePending = false)
    }

    fun currentSignals(includePending: Boolean = false): OcrSignals {
        val activePills = if (includePending) {
            tracked.values.map { it.token }
        } else {
            tracked.values.filter { it.token.locked }.map { it.token }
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
            mentions285mm = mentions285mm,
        )
    }

    private fun areFinishesMutuallyExclusive(newCanon: String, oldCanon: String): Boolean {
        if (newCanon == oldCanon) return false
        // Non-conflicting modifier pairs (e.g. silk + dual/multi, basic + gradient/hf)
        val nonExclusiveModifiers = setOf("dual", "multi", "gradient", "hf")
        if (newCanon in nonExclusiveModifiers || oldCanon in nonExclusiveModifiers) return false
        if ((newCanon == "silk" && oldCanon == "silk+") || (newCanon == "silk+" && oldCanon == "silk")) return false
        if ((newCanon == "tough" && oldCanon == "tough+") || (newCanon == "tough+" && oldCanon == "tough")) return false
        return true
    }

    private fun extractSceneWords(normLower: String): Set<String> {
        if (normLower.isEmpty()) return emptySet()
        val words = HashSet<String>()
        val len = normLower.length
        var i = 0
        while (i < len) {
            val ch = normLower[i]
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> {
                    val start = i
                    i++
                    while (i < len && (normLower[i] in 'a'..'z' || normLower[i] in '0'..'9')) i++
                    words += normLower.substring(start, i)
                }
                ch.code in 0x4E00..0x9FFF -> {
                    val start = i
                    i++
                    while (i < len && normLower[i].code in 0x4E00..0x9FFF) i++
                    words += normLower.substring(start, i)
                }
                else -> i++
            }
        }
        return words
    }

    private fun computeWordSimilarity(a: Set<String>, b: Set<String>): Pair<Double, Double> {
        if (a.isEmpty() && b.isEmpty()) return 1.0 to 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0 to 0.0
        var intersection = 0
        val smaller = if (a.size <= b.size) a else b
        val larger = if (a.size <= b.size) b else a
        for (w in smaller) {
            if (w in larger) intersection++
        }
        val union = a.size + b.size - intersection
        val jaccard = if (union == 0) 1.0 else intersection.toDouble() / union.toDouble()
        val overlap = intersection.toDouble() / smaller.size.toDouble()
        return jaccard to overlap
    }

    companion object {
        private const val PENDING_EXPIRE_FRAMES = 4
        private const val CONFLICT_EVICT_THRESHOLD = 2
        private const val STALE_FINISH_UNSEEN_FRAMES = 10
        private const val STALE_FINISH_UNSEEN_MS = 3_000L
        private const val DISMISSED_ABSENT_FRAMES = 2
        private const val DISMISSED_ABSENCE_EXPIRY_MS = 2_000L
        private const val SCENE_SHIFT_JACCARD_THRESHOLD = 0.45
        private const val SCENE_SHIFT_OVERLAP_THRESHOLD = 0.65
        private const val SCENE_SHIFT_CONSECUTIVE_FRAMES = 2
    }
}
