// SPDX-License-Identifier: GPL-3.0-or-later
// Bilingual vocabulary and boundary rules shared with Android OcrNormalizer.kt.
import { FinishType } from './CatalogModels'

export interface KeywordRule {
  canonical: string
  zh: string
  en: string
  patterns: string[]
  finish: FinishType | null
}

export const POLYMER_RULES: KeywordRule[] = [
  { canonical: "Support Material", zh: "支撑材料", en: "Support", finish: null,
    patterns: ["support for", "support material", "support w", "support g", "pva", "支撑材料", "支撑耗材", "水溶支撑", "水溶"] },
  { canonical: "PETG", zh: "PETG", en: "PETG", finish: null,
    patterns: ["petg", "pet-g", "pet g"] },
  { canonical: "PLA", zh: "PLA", en: "PLA", finish: null,
    patterns: ["pla", "聚乳酸"] },
  { canonical: "ABS", zh: "ABS", en: "ABS", finish: null,
    patterns: ["abs"] },
  { canonical: "ASA", zh: "ASA", en: "ASA", finish: null,
    patterns: ["asa"] },
  { canonical: "TPU", zh: "TPU", en: "TPU", finish: null,
    patterns: ["tpu", "软胶", "弹性体"] },
  { canonical: "PA", zh: "PA/尼龙", en: "PA/Nylon", finish: null,
    patterns: ["paht", "pa6", "pa12", "ppa", "pa-cf", "pa cf", "pacf", "pa-gf", "pa gf", "pagf", "nylon", "尼龙", "碳纤尼龙", "玻纤尼龙"] },
  { canonical: "PC", zh: "PC", en: "PC", finish: null,
    patterns: ["polycarbonate", "聚碳酸酯", "pc fr", "pc-fr"] },
  { canonical: "PET", zh: "PET", en: "PET", finish: null,
    patterns: ["pet-cf", "pet cf"] },
  { canonical: "PPS", zh: "PPS", en: "PPS", finish: null,
    patterns: ["pps", "pps-cf", "pps cf"] },
]

export const FINISH_RULES: KeywordRule[] = [
  { canonical: "matte", zh: "哑光 Matte", en: "Matte", finish: FinishType.MATTE,
    patterns: ["matte", "哑光", "亚光", "磨砂", "polyterra", "panchroma matte"] },
  { canonical: "silk+", zh: "丝绸+ Silk+", en: "Silk+", finish: FinishType.SILK,
    patterns: ["silk+", "silk plus", "丝绸+", "加强丝绸"] },
  { canonical: "silk", zh: "丝绸 Silk", en: "Silk", finish: FinishType.SILK,
    patterns: ["silk", "丝绸", "蚕丝", "丝光"] },
  { canonical: "dual", zh: "双色 Dual", en: "Dual", finish: null,
    patterns: ["dual", "dual-color", "dual color", "双色", "二色", "magic"] },
  { canonical: "multi", zh: "多色 Multi", en: "Multi", finish: null,
    patterns: ["multi-color", "multicolor", "multi color", "tri-color", "tricolor", "三色", "多色", "幻彩", "彩虹", "rainbow"] },
  { canonical: "gradient", zh: "渐变 Gradient", en: "Gradient", finish: null,
    patterns: ["gradient", "渐变", "变色"] },
  { canonical: "cf", zh: "碳纤 CF", en: "CF", finish: FinishType.CF,
    patterns: ["carbon", "碳纤", "碳纤维"] },
  { canonical: "gf", zh: "玻纤 GF", en: "GF", finish: FinishType.GF,
    patterns: ["glass fiber", "玻纤", "玻璃纤维"] },
  { canonical: "hf", zh: "高速 HF", en: "HF", finish: null,
    patterns: ["hf", "high flow", "high speed", "rapid", "hyper", "高速", "高流动", "高流", "快打"] },
  { canonical: "translucent", zh: "半透/透明", en: "Translucent", finish: FinishType.TRANSLUCENT,
    patterns: ["translucent", "trans lucent", "transparent", "clear", "半透", "半透明", "透明", "冰透", "水晶", "琉璃"] },
  { canonical: "metal", zh: "金属 Metal", en: "Metal", finish: FinishType.METAL,
    patterns: ["metal", "metallic", "金属"] },
  { canonical: "sparkle", zh: "闪粉 Sparkle", en: "Sparkle", finish: FinishType.SPARKLE,
    patterns: ["sparkle", "闪粉", "星闪", "亮片"] },
  { canonical: "galaxy", zh: "银河 Galaxy", en: "Galaxy", finish: FinishType.GALAXY,
    patterns: ["galaxy", "银河", "星云", "星空"] },
  { canonical: "marble", zh: "大理石 Marble", en: "Marble", finish: FinishType.MARBLE,
    patterns: ["marble", "大理石", "花岗岩", "石纹"] },
  { canonical: "wood", zh: "木质 Wood", en: "Wood", finish: FinishType.WOOD,
    patterns: ["wood", "木质", "木纹", "胡桃", "红木"] },
  { canonical: "glow", zh: "夜光 Glow", en: "Glow", finish: FinishType.GLOW,
    patterns: ["glow", "夜光", "发光", "luminous"] },
  { canonical: "aero", zh: "轻质 Aero", en: "Aero", finish: FinishType.AERO,
    patterns: ["aero", "lw-pla", "lightweight", "发泡", "轻质"] },
  { canonical: "tough+", zh: "增强 Tough+", en: "Tough+", finish: FinishType.TOUGH,
    patterns: ["tough+", "tough plus", "韧性增强"] },
  { canonical: "tough", zh: "韧性 Tough", en: "Tough", finish: FinishType.TOUGH,
    patterns: ["tough", "pla+", "pla plus", "pla pro", "pla 2.0", "meta", "韧性", "增强"] },
  { canonical: "basic", zh: "基础 Basic", en: "Basic", finish: FinishType.BASIC,
    patterns: ["basic", "basi", "基础", "标准版", "经济型", "lite"] },
]

export const COLOR_FAMILIES: Map<string, string[]> = new Map<string, string[]>()
COLOR_FAMILIES.set("black", ["black", "charcoal", "obsidian", "jet black", "炭黑", "黑色", "纯黑", "曜石黑", "墨黑", "黑"])
COLOR_FAMILIES.set("white", ["white", "jade white", "ivory", "cold white", "warm white", "bone white", "玉石白", "象牙白", "冷白", "暖白", "白色", "乳白", "纯白", "白"])
COLOR_FAMILIES.set("gray", ["gray", "grey", "ash", "slate", "nardo", "dark gray", "light gray", "蓝灰", "深灰", "浅灰", "水泥灰", "太空灰", "灰色", "灰"])
COLOR_FAMILIES.set("silver", ["silver", "titan", "titanium", "银色", "银灰", "钛灰", "亮银", "银"])
COLOR_FAMILIES.set("red", ["red", "crimson", "scarlet", "maroon", "wine", "burgundy", "brick red", "深红", "酒红", "暗红", "正红", "大红", "绯红", "中国红", "红色", "红"])
COLOR_FAMILIES.set("orange", ["orange", "pumpkin", "tangerine", "mandarin", "apricot", "南瓜橙", "橘红", "橘色", "橙色", "橙", "橘"])
COLOR_FAMILIES.set("yellow", ["yellow", "lemon", "sunflower", "amber", "canary", "柠檬黄", "向日葵黄", "明黄", "亮黄", "黄色", "黄"])
COLOR_FAMILIES.set("gold", ["gold", "golden", "brass", "bronze", "champagne", "金色", "香槟金", "流光金", "古铜", "黄铜", "金"])
COLOR_FAMILIES.set("green", ["green", "bambu green", "mistletoe", "mint", "lime", "olive", "pine", "forest", "emerald", "apple green", "拓竹绿", "薄荷绿", "草绿", "翠绿", "深绿", "军绿", "橄榄绿", "荧光绿", "苹果绿", "绿色", "绿"])
COLOR_FAMILIES.set("cyan", ["cyan", "turquoise", "teal", "aqua", "ice blue", "青色", "蓝绿", "青绿", "蒂芙尼", "冰蓝", "孔雀蓝", "青"])
COLOR_FAMILIES.set("blue", ["blue", "cobalt", "navy", "marine", "sky blue", "baby blue", "indigo", "jeans", "royal", "钴蓝", "宝蓝", "深蓝", "天蓝", "海蓝", "藏青", "牛仔蓝", "蓝色", "蓝"])
COLOR_FAMILIES.set("purple", ["purple", "violet", "lavender", "lilac", "plum", "magenta", "aurora", "薰衣草", "紫色", "深紫", "浅紫", "紫罗兰", "靛蓝", "紫"])
COLOR_FAMILIES.set("pink", ["pink", "sakura", "rose", "peach", "coral", "hot pink", "magenta", "樱花粉", "粉色", "粉红", "桃红", "玫红", "珊瑚粉", "亮粉色", "粉"])
COLOR_FAMILIES.set("brown", ["brown", "cocoa", "coffee", "chocolate", "walnut", "terracotta", "latte", "caramel", "可可棕", "咖啡色", "棕色", "胡桃木", "红木", "焦糖", "棕"])
COLOR_FAMILIES.set("beige", ["beige", "desert", "tan", "sand", "khaki", "cream", "米色", "米白", "沙漠色", "卡其", "肤色", "奶油"])
COLOR_FAMILIES.set("clear", ["clear", "transparent", "natural color", "nature", "透明", "全透明", "本色", "原色", "无色", "琉璃", "冰透", "水晶"])

export const TRAD_TO_SIMP: Map<string, string> = new Map<string, string>()
TRAD_TO_SIMP.set('啞', '哑')
TRAD_TO_SIMP.set('亞', '亚')
TRAD_TO_SIMP.set('絲', '丝')
TRAD_TO_SIMP.set('綢', '绸')
TRAD_TO_SIMP.set('屬', '属')
TRAD_TO_SIMP.set('螢', '荧')
TRAD_TO_SIMP.set('藍', '蓝')
TRAD_TO_SIMP.set('綠', '绿')
TRAD_TO_SIMP.set('紅', '红')
TRAD_TO_SIMP.set('黃', '黄')
TRAD_TO_SIMP.set('銀', '银')
TRAD_TO_SIMP.set('漸', '渐')
TRAD_TO_SIMP.set('變', '变')
TRAD_TO_SIMP.set('雙', '双')
TRAD_TO_SIMP.set('纖', '纤')
TRAD_TO_SIMP.set('維', '维')
TRAD_TO_SIMP.set('膠', '胶')
TRAD_TO_SIMP.set('軟', '软')
TRAD_TO_SIMP.set('彈', '弹')
TRAD_TO_SIMP.set('龍', '龙')
TRAD_TO_SIMP.set('撐', '撑')
TRAD_TO_SIMP.set('輕', '轻')
TRAD_TO_SIMP.set('質', '质')
TRAD_TO_SIMP.set('強', '强')
TRAD_TO_SIMP.set('韌', '韧')
TRAD_TO_SIMP.set('櫻', '樱')
TRAD_TO_SIMP.set('蘭', '兰')
TRAD_TO_SIMP.set('鐵', '铁')
TRAD_TO_SIMP.set('銅', '铜')
TRAD_TO_SIMP.set('極', '极')
TRAD_TO_SIMP.set('閃', '闪')
TRAD_TO_SIMP.set('雲', '云')
TRAD_TO_SIMP.set('霧', '雾')
TRAD_TO_SIMP.set('淺', '浅')
TRAD_TO_SIMP.set('純', '纯')
TRAD_TO_SIMP.set('發', '发')
TRAD_TO_SIMP.set('紙', '纸')
TRAD_TO_SIMP.set('顏', '颜')
TRAD_TO_SIMP.set('熱', '热')
TRAD_TO_SIMP.set('溫', '温')
TRAD_TO_SIMP.set('樹', '树')
TRAD_TO_SIMP.set('脂', '脂')
TRAD_TO_SIMP.set('麗', '丽')
TRAD_TO_SIMP.set('鑽', '钻')
TRAD_TO_SIMP.set('寶', '宝')

export const GENERIC_COLOR_DISPLAY_ZH: Map<string, string> = new Map<string, string>()
GENERIC_COLOR_DISPLAY_ZH.set("black", "黑色")
GENERIC_COLOR_DISPLAY_ZH.set("white", "白色")
GENERIC_COLOR_DISPLAY_ZH.set("gray", "灰色")
GENERIC_COLOR_DISPLAY_ZH.set("grey", "灰色")
GENERIC_COLOR_DISPLAY_ZH.set("silver", "银色")
GENERIC_COLOR_DISPLAY_ZH.set("red", "红色")
GENERIC_COLOR_DISPLAY_ZH.set("orange", "橙色")
GENERIC_COLOR_DISPLAY_ZH.set("yellow", "黄色")
GENERIC_COLOR_DISPLAY_ZH.set("gold", "金色")
GENERIC_COLOR_DISPLAY_ZH.set("green", "绿色")
GENERIC_COLOR_DISPLAY_ZH.set("cyan", "青色")
GENERIC_COLOR_DISPLAY_ZH.set("blue", "蓝色")
GENERIC_COLOR_DISPLAY_ZH.set("purple", "紫色")
GENERIC_COLOR_DISPLAY_ZH.set("pink", "粉色")
GENERIC_COLOR_DISPLAY_ZH.set("brown", "棕色")
GENERIC_COLOR_DISPLAY_ZH.set("beige", "米色")
GENERIC_COLOR_DISPLAY_ZH.set("clear", "透明")
GENERIC_COLOR_DISPLAY_ZH.set("transparent", "透明")
GENERIC_COLOR_DISPLAY_ZH.set("nature", "本色")
GENERIC_COLOR_DISPLAY_ZH.set("baby blue", "浅蓝")
GENERIC_COLOR_DISPLAY_ZH.set("navy blue", "藏青蓝")
GENERIC_COLOR_DISPLAY_ZH.set("lavender", "薰衣草紫")
GENERIC_COLOR_DISPLAY_ZH.set("hot pink", "亮粉")

export const GENERIC_COLOR_DISPLAY_EN: Map<string, string> = new Map<string, string>()
GENERIC_COLOR_DISPLAY_EN.set("black", "Black")
GENERIC_COLOR_DISPLAY_EN.set("white", "White")
GENERIC_COLOR_DISPLAY_EN.set("gray", "Gray")
GENERIC_COLOR_DISPLAY_EN.set("grey", "Gray")
GENERIC_COLOR_DISPLAY_EN.set("silver", "Silver")
GENERIC_COLOR_DISPLAY_EN.set("red", "Red")
GENERIC_COLOR_DISPLAY_EN.set("orange", "Orange")
GENERIC_COLOR_DISPLAY_EN.set("yellow", "Yellow")
GENERIC_COLOR_DISPLAY_EN.set("gold", "Gold")
GENERIC_COLOR_DISPLAY_EN.set("green", "Green")
GENERIC_COLOR_DISPLAY_EN.set("cyan", "Cyan")
GENERIC_COLOR_DISPLAY_EN.set("blue", "Blue")
GENERIC_COLOR_DISPLAY_EN.set("purple", "Purple")
GENERIC_COLOR_DISPLAY_EN.set("pink", "Pink")
GENERIC_COLOR_DISPLAY_EN.set("brown", "Brown")
GENERIC_COLOR_DISPLAY_EN.set("beige", "Beige")
GENERIC_COLOR_DISPLAY_EN.set("clear", "Clear")
GENERIC_COLOR_DISPLAY_EN.set("transparent", "Clear")
GENERIC_COLOR_DISPLAY_EN.set("nature", "Natural")
GENERIC_COLOR_DISPLAY_EN.set("baby blue", "Baby Blue")
GENERIC_COLOR_DISPLAY_EN.set("navy blue", "Navy Blue")
GENERIC_COLOR_DISPLAY_EN.set("lavender", "Lavender")
GENERIC_COLOR_DISPLAY_EN.set("hot pink", "Hot Pink")

export const GENERIC_ZH_TO_CANONICAL: Map<string, string> = new Map<string, string>()
GENERIC_ZH_TO_CANONICAL.set("黑色", "black")
GENERIC_ZH_TO_CANONICAL.set("纯黑", "black")
GENERIC_ZH_TO_CANONICAL.set("白色", "white")
GENERIC_ZH_TO_CANONICAL.set("纯白", "white")
GENERIC_ZH_TO_CANONICAL.set("正白", "white")
GENERIC_ZH_TO_CANONICAL.set("灰色", "gray")
GENERIC_ZH_TO_CANONICAL.set("银色", "silver")
GENERIC_ZH_TO_CANONICAL.set("红色", "red")
GENERIC_ZH_TO_CANONICAL.set("正红", "red")
GENERIC_ZH_TO_CANONICAL.set("橙色", "orange")
GENERIC_ZH_TO_CANONICAL.set("橘色", "orange")
GENERIC_ZH_TO_CANONICAL.set("黄色", "yellow")
GENERIC_ZH_TO_CANONICAL.set("金色", "gold")
GENERIC_ZH_TO_CANONICAL.set("绿色", "green")
GENERIC_ZH_TO_CANONICAL.set("正绿", "green")
GENERIC_ZH_TO_CANONICAL.set("青色", "cyan")
GENERIC_ZH_TO_CANONICAL.set("蓝色", "blue")
GENERIC_ZH_TO_CANONICAL.set("正蓝", "blue")
GENERIC_ZH_TO_CANONICAL.set("紫色", "purple")
GENERIC_ZH_TO_CANONICAL.set("粉色", "pink")
GENERIC_ZH_TO_CANONICAL.set("粉红色", "pink")
GENERIC_ZH_TO_CANONICAL.set("棕色", "brown")
GENERIC_ZH_TO_CANONICAL.set("米色", "beige")
GENERIC_ZH_TO_CANONICAL.set("透明", "clear")
GENERIC_ZH_TO_CANONICAL.set("全透明", "clear")
GENERIC_ZH_TO_CANONICAL.set("无色", "clear")
GENERIC_ZH_TO_CANONICAL.set("原色", "clear")
GENERIC_ZH_TO_CANONICAL.set("本色", "clear")

export const GENERIC_EN_TO_CANONICAL: Map<string, string> = new Map<string, string>()
GENERIC_EN_TO_CANONICAL.set("grey", "gray")
GENERIC_EN_TO_CANONICAL.set("transparent", "clear")

export const BROWN_FAMILY_TOKENS: string[] = ["brown", "beige", "cocoa", "coffee", "walnut", "wood", "bronze", "champagne", "caramel", "terracotta", "latte", "棕", "咖", "胡桃", "米", "木", "铜", "沙", "卡其", "杏", "焦糖", "拿铁"]

export const WHITE_OR_LIGHT_NEUTRAL_TOKENS: string[] = ["white", "ivory", "jade white", "bone white", "pure white", "light gray", "浅灰", "玉石白", "象牙白", "骨白", "米白", "白色", "纯白", "正白", "白"]

export const CLEAR_OR_NEUTRAL_KEYWORDS: string[] = ["clear", "transparent", "nature", "white", "jade white", "ivory white", "bone white", "透明", "全透明", "无色", "本色", "原色", "琉璃", "冰透", "水晶", "白色"]

export const THIRD_PARTY_BRAND_TOKENS: string[] = ["r3d", "elegoo", "sunlu", "jayo", "esun", "polymaker", "aliz", "b.bamboo", "b.ba mboo", "tinmorry", "creality", "anycubic", "overture", "hatchbox", "eryone", "kingroon", "flashforge", "三绿", "天瑞", "彩格", "兰博", "易生", "创想", "纵维", "爱丽兹"]

export const BAMBU_OR_CODE_CONTEXT_TOKENS: string[] = ["bambu", "拓竹", "filament code", "color code", "sku", "料号", "色号", "编码", "code"]

export const HIGH_PRECISION_FINISH_CANONICALS: string[] = ["cf", "gf", "matte", "silk", "silk+", "translucent", "glow", "wood", "metal", "marble", "galaxy", "sparkle", "aero"]
export const CODE_5_DIGIT_REGEX: RegExp = new RegExp("(?<![A-Z0-9_-])[1-7][0-9]{4}(?![A-Z0-9_-])", "g")
export const MATERIAL_ID_REGEX: RegExp = new RegExp("(?<![A-Z0-9])GF[A-Z][0-9O]{2}(?![A-Z0-9])", "g")
export const VARIANT_ID_REGEX: RegExp = new RegExp("(?<![A-Z0-9])[A-Z][0-9O]{2}-[A-Z0-9]{2,3}(?![A-Z0-9])", "g")
export const WEIGHT_KG_REGEX: RegExp = new RegExp("(?<![0-9])(1(?:\\.\\d{1,2})?)\\s*kg(?![a-z])")
export const WEIGHT_G_REGEX: RegExp = new RegExp("(?<![0-9])(250|500|1000)\\s*g(?![a-z])")
export const TEMP_RANGE_REGEX: RegExp = new RegExp("(?<![0-9])(1[789][0-9]|2[0-9]{2}|300)\\s*[-~–—to]+\\s*(1[89][0-9]|2[0-9]{2}|3[0-2][0-9])\\s*°?c?")
export const DIAMETER_285_REGEX: RegExp = new RegExp("(?<![0-9])2\\.85(?![0-9])|(?<![a-z0-9])75a(?![a-z0-9])")
export const TEMP_DASH_SHORE_A_REGEX: RegExp = new RegExp("\\d{2,3}\\s*[-~–—]\\s*(?:95|90|85|75)a", "g")
export const SHORE_A_REGEX: RegExp = new RegExp("(?<![a-z0-9\\-~–—])(?:95|90|85|75)a(?![a-z0-9°℃])")
export const CF_SUFFIX_REGEX: RegExp = new RegExp("(?<![a-z0-9])(?:(?:pla|petg|abs|asa|pa\\d*|paht|ppa|pps|pet)[-\\s]?)?cf(?:\\d{1,2})?(?![a-z])")
export const GF_SUFFIX_REGEX: RegExp = new RegExp("(?<![a-z0-9])(?:(?:pla|petg|abs|asa|pa\\d*|paht)[-\\s]?)?gf(?:\\d{1,2})?(?![a-z])")
export const CONFUSE_PLA_REGEX: RegExp = new RegExp("(?<![a-z0-9])p[1li]a(?![a-z0-9])", "gi")
export const CONFUSE_PETG1_REGEX: RegExp = new RegExp("(?<![a-z0-9])pe[7il1]g(?![a-z0-9])", "gi")
export const CONFUSE_PETG2_REGEX: RegExp = new RegExp("(?<![a-z0-9])pet6(?![a-z0-9])", "gi")
export const CONFUSE_ABS_REGEX: RegExp = new RegExp("(?<![a-z0-9])a8s(?![a-z0-9])", "gi")
export const CONFUSE_TPU_REGEX: RegExp = new RegExp("(?<![a-z0-9])7pu(?![a-z0-9])", "gi")
export const NEWLINE_REGEX: RegExp = new RegExp("[\\r\\n\\t]+", "g")
export const MULTI_SPACE_REGEX: RegExp = new RegExp("\\s{2,}", "g")
export const STANDALONE_PC_REGEX: RegExp = new RegExp("(?<![A-Z0-9/])PC(?![A-Z0-9])")
export const PCS_EXCLUSION_REGEX: RegExp = new RegExp("(?:\\b\\d+\\s*/?\\s*pcs?\\b|/pc\\b)", "i")
export const SUPPORT_BOILERPLATE_REGEX: RegExp = new RegExp("(?:customer\\s+support|tech(?:nical)?\\s+support|support@\\S+|技术支撑|技术支持|客户支持|售后支持)", "gi")
export const NON_COLOR_BOILERPLATE_REGEX: RegExp = new RegExp("(?:nature[\\s-]+friendly|eco[\\s-]+friendly|biodegradable|apple\\s+(?:ios|store|inc|pay|app)|抗紫外线|防紫外线|紫外线|防紫外|红外线|红外|闪粉(?!色)|星闪|亮粉(?!色)|防灰尘|灰尘|防灰|五金|青岛|蓝牙|空白|白纸)", "gi")
export const MATERIAL_ALIAS_PREFIX_REGEX: RegExp = new RegExp("^(?:pla|petg|abs|asa|tpu|pa\\d*|paht|ppa|pps|pet-cf|pc|pva|support)(?:\\s|-|/|$)", "i")
export const SINGLE_CJK_RED_REGEX: RegExp = new RegExp("(?:(?<![粉玫桃])(?<!樱花|珊瑚)红色|(?:哑光|丝绸|亮|深|浅|纯|正|大|暗|酒|砖)红(?![木外])|[a-z0-9]\\s{0,2}红(?![木外])|(?:^|[\\s/:：,])红(?=$|[\\s,，/]))", "")
export const GUARDED_RED_ZH_REGEX: RegExp = new RegExp("(?<![粉玫桃])(?<!樱花|珊瑚)红色", "")
