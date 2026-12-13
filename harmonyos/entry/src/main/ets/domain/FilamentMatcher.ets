// SPDX-License-Identifier: GPL-3.0-or-later
import { ColorType, FinishType } from './CatalogModels'
import type { FilamentVariant, LabColor } from './CatalogModels'
import { deltaE2000, deltaE2000Adaptive, isCardboardBrown, isNeutralPaperWhite } from './ColorMath'
import { OcrSignals, extractFrameTokens, matchesFamily, parentFamilies, mentionsBrownOrWood,
  mentionsWhiteOrLightNeutral } from './OcrNormalizer'
import { COLOR_FAMILIES, GENERIC_ZH_TO_CANONICAL } from './OcrRules'

export enum MatchMode {
  FULL_FUSION = 'FULL_FUSION',
  COLOR_ONLY = 'COLOR_ONLY',
  OCR_ONLY = 'OCR_ONLY',
}

export enum MatchReasonKind {
  EXACT_CODE = 'EXACT_CODE',
  OCR_ONLY_MAT_COLOR = 'OCR_ONLY_MAT_COLOR',
  OCR_ONLY_MAT = 'OCR_ONLY_MAT',
  OCR_ONLY_GENERIC = 'OCR_ONLY_GENERIC',
  STICKER_PRIORITY_MAT_COLOR = 'STICKER_PRIORITY_MAT_COLOR',
  STICKER_PRIORITY_MAT = 'STICKER_PRIORITY_MAT',
  STICKER_PRIORITY_COLOR = 'STICKER_PRIORITY_COLOR',
  COLOR_ONLY_DUAL = 'COLOR_ONLY_DUAL',
  COLOR_ONLY = 'COLOR_ONLY',
  FUSION_DUAL_MAT = 'FUSION_DUAL_MAT',
  FUSION_DUAL = 'FUSION_DUAL',
  FUSION_MAT_COLOR = 'FUSION_MAT_COLOR',
  FUSION_MAT = 'FUSION_MAT',
  FUSION_COLOR = 'FUSION_COLOR',
  FUSION_GENERIC = 'FUSION_GENERIC',
  FALLBACK = 'FALLBACK',
}

export enum StickerSurfaceReasonKind {
  WHITE_PAPER_CONFLICT = 'WHITE_PAPER_CONFLICT',
  CARDBOARD_CONFLICT = 'CARDBOARD_CONFLICT',
  CROSSHAIR_ON_TEXT = 'CROSSHAIR_ON_TEXT',
}

const BADGES: Map<MatchReasonKind, string> = new Map<MatchReasonKind, string>()
BADGES.set(MatchReasonKind.EXACT_CODE, '编码命中')
BADGES.set(MatchReasonKind.OCR_ONLY_MAT_COLOR, '仅文字 · 材质+色名')
BADGES.set(MatchReasonKind.OCR_ONLY_MAT, '仅文字 · 材质命中')
BADGES.set(MatchReasonKind.OCR_ONLY_GENERIC, '仅文字匹配')
BADGES.set(MatchReasonKind.STICKER_PRIORITY_MAT_COLOR, '标签优先 · 材质+色名')
BADGES.set(MatchReasonKind.STICKER_PRIORITY_MAT, '标签优先 · 材质命中')
BADGES.set(MatchReasonKind.STICKER_PRIORITY_COLOR, '标签优先 · 色名命中')
BADGES.set(MatchReasonKind.COLOR_ONLY_DUAL, '双色匹配')
BADGES.set(MatchReasonKind.COLOR_ONLY, '纯色差')
BADGES.set(MatchReasonKind.FUSION_DUAL_MAT, '材质+双色')
BADGES.set(MatchReasonKind.FUSION_DUAL, '双色匹配')
BADGES.set(MatchReasonKind.FUSION_MAT_COLOR, '材质+色名')
BADGES.set(MatchReasonKind.FUSION_MAT, '材质命中')
BADGES.set(MatchReasonKind.FUSION_COLOR, '色名命中')
BADGES.set(MatchReasonKind.FUSION_GENERIC, '融合匹配')
BADGES.set(MatchReasonKind.FALLBACK, '匹配推荐')

const SPECIALTY_FINISHES: FinishType[] = [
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
]

const NICHE_MATERIALS: string[] = [
  "pla dynamic",
  "pla basic gradient",
  "pla silk multi-color",
  "pla lite",
  "pla palette",
  "pla pure",
]

const GENERIC_SINGLE_COLOR_EN: string[] = [
  "white", "black", "red", "blue", "green", "yellow", "orange", "gray", "grey",
  "silver", "gold", "pink", "purple", "cyan", "brown", "beige", "clear", "transparent", "nature",
]

const GENERIC_SINGLE_COLOR_ZH: string[] = [
  "白色", "黑色", "红色", "蓝色", "绿色", "黄色", "橙色", "灰色",
  "银色", "金色", "粉色", "紫色", "青色", "棕色", "米色", "透明", "本色",
  "丝绸白", "丝绸黑", "丝绸蓝", "丝绸紫", "丝绸粉", "丝绸金", "丝绸银",
]

const FLAGSHIP: Map<string, string> = new Map<string, string>()
FLAGSHIP.set('red', 'scarlet red')
FLAGSHIP.set('pink', 'sakura pink')
FLAGSHIP.set('purple', 'lilac purple')
FLAGSHIP.set('blue', 'marine blue')
FLAGSHIP.set('green', 'grass green')
FLAGSHIP.set('yellow', 'lemon yellow')
FLAGSHIP.set('orange', 'mandarin orange')
FLAGSHIP.set('gray', 'ash gray')
FLAGSHIP.set('brown', 'latte brown')

export interface SnapQuery {
  primaryLab?: LabColor | null
  secondaryLab?: LabColor | null
  highGlareRatio?: boolean
  ocrSignals?: OcrSignals
  ocrText?: string
  ignoreColor?: boolean
  materialOverride?: string | null
  topK?: number
  crosshairOverlapsText?: boolean
  importedVariantIds?: Set<string>
}

export interface MatchCandidate {
  variant: FilamentVariant
  score: number
  scorePercent: number
  deltaE: number | null
  mode: MatchMode
  reasonBadge: string
  reasonKind: MatchReasonKind
}

export interface MatchResult {
  candidates: MatchCandidate[]
  mode: MatchMode
  suggestOcrOnlyForCardboard: boolean
  stickerSurfaceAutoDeprioritized: boolean
  stickerSurfaceReason: string | null
  stickerSurfaceReasonKind: StickerSurfaceReasonKind | null
}

interface Row {
  variant: FilamentVariant
  exact: boolean
  polymer: boolean
  deltaE: number | null
  color: number
  material: number
  name: number
  raw: number
}

function distance(v: FilamentVariant, sample: LabColor, i: number, extra: number): number {
  const raw = deltaE2000Adaptive(sample, v.labColors[i], extra)
  const comp = v.compositedLabColors[i]
  return comp ? Math.min(raw, deltaE2000Adaptive(sample, comp, extra)) : raw
}

function variantDistance(v: FilamentVariant, sample: LabColor, query: SnapQuery, multi: boolean): number {
  const extra = query.highGlareRatio ? 0.3 : 0
  const second = query.secondaryLab
  const count = v.labColors.length
  if (count === 1) {
    return distance(v, sample, 0, extra) + (second && deltaE2000(sample, second) > 12 ? 18 : 0)
  }
  let best = Number.MAX_VALUE
  for (let i = 0; i < count; i++) {
    const first = distance(v, sample, i, extra)
    if (second) {
      for (let j = 0; j < count; j++) {
        if (i !== j) best = Math.min(best, 0.5 * (first + distance(v, second, j, extra)))
      }
    } else {
      best = Math.min(best, first)
    }
  }
  return best + (second || multi ? 0 : 4)
}

function materialScore(v: FilamentVariant, ocr: OcrSignals, polymer: boolean): number {
  if (!ocr.hasMaterialSignal) return 0.5
  if (v.materialIds.some((id: string) => ocr.exactCodes.has(id.toUpperCase()))) return 1
  if (!polymer) return 0
  const mat = v.material.toLowerCase()
  const hints = ocr.rawFinishHints
  const finishes = ocr.finishes
  const matte = mat === 'pla matte' || mat === 'petg matte'
  if (!hints.size && !finishes.size) {
    const temp = ocr.hotendTempRangeC
    if (!ocr.basePolymers.size && temp) {
      return temp.first <= v.nozzleTempMaxC + 10 && temp.last >= v.nozzleTempMinC - 10 ? 0.80 : 0.25
    }
    if (['pla basic', 'petg basic', 'abs', 'asa'].includes(mat)) return 0.92
    if (mat === 'petg hf') return 0.85
    if (mat === 'pla matte') return 0.82
    return matte ? 0.80 : 0.72
  }
  if (hints.has('hf')) {
    if (mat.includes('hf')) return 1
    if (mat === 'pla basic') return 0.95
    if (mat === 'petg basic') return 0.80
    if (!finishes.size) return NICHE_MATERIALS.includes(mat) ? 0.75 : matte ? 0.80 : 0.72
  } else if (hints.has('basic')) {
    if (mat === 'petg basic') return 1
    if (mat === 'petg hf') return 0.84
  }
  if (hints.has('silk+') && mat.startsWith('pla silk')) return mat === 'pla silk+' ? 1 : 0.85
  const dual = hints.has('dual') || hints.has('multi')
  if (dual && mat === 'pla silk multi-color') return 1
  if (hints.has('gradient') && (mat === 'pla basic gradient' || v.colorType === ColorType.GRADIENT)) return 1
  if (dual && v.colorHexes.length > 1) return 0.96
  if (hints.has('tough+') && mat === 'pla tough+') return 1
  if (hints.has('tough')) {
    if (mat === 'pla basic') return 0.95
    if (mat === 'pla tough+') return 0.88
    if (mat === 'pla tough') return 0.72
  }
  if (finishes.has(v.finish) || (v.finish === FinishType.TRANSLUCENT && hints.has('translucent'))) return 1
  if (!finishes.size && ocr.mentionsMultiColor) {
    if (mat === 'petg basic' || mat === 'pla basic') return 0.88
    if (mat === 'petg hf') return 0.84
    return matte ? 0.80 : 0.65
  }
  return 0.08
}

function colorNameScore(v: FilamentVariant, words: string[], families: Set<string>): number {
  if (!words.length) return 0.5
  const zh = v.nameZh.toLowerCase()
  const en = v.nameEn.toLowerCase()
  const aliases = v.aliases.map((alias: string) => alias.toLowerCase())
  let best = 0
  for (const word of words) {
    const family = GENERIC_ZH_TO_CANONICAL.get(word) ?? (word === 'grey' ? 'gray' : word)
    if (word === zh || word === en ||
      (family === 'white' && ['white', 'jade white', 'ivory white'].includes(en)) ||
      (family === 'black' && ['black', 'charcoal'].includes(en)) ||
      (family === 'green' && ['green', 'bambu green'].includes(en))) return 1
    if (FLAGSHIP.get(family) === en) best = Math.max(best, 0.98)
    else if (word.length >= 2 && (zh.includes(word) || en.includes(word))) best = Math.max(best, 0.92)
    else if (aliases.some((a: string) => a === word || (word.length >= 2 && a.includes(word)))) best = Math.max(best, 0.85)
  }
  if (best > 0) return best
  const text = zh + ' ' + en + ' ' + aliases.join(' ')
  for (const family of families) {
    if (matchesFamily(family, text, zh)) return 0.65
  }
  return 0.05
}

function unrequested(v: FilamentVariant, ocr: OcrSignals, dual: boolean): boolean {
  const en = v.nameEn.toLowerCase()
  const zh = v.nameZh.toLowerCase()
  if ((!GENERIC_SINGLE_COLOR_EN.includes(en) && ocr.colorKeywords.has(en)) ||
    (zh.length >= 2 && !GENERIC_SINGLE_COLOR_ZH.includes(zh) && ocr.colorKeywords.has(zh))) return false
  const f = v.finish
  const h = ocr.rawFinishHints
  const multi = ocr.mentionsMultiColor || dual
  if (SPECIALTY_FINISHES.includes(f) && !ocr.finishes.has(f)) {
    const requested = (f === FinishType.SILK && (h.has('silk') || h.has('silk+') || (v.colorHexes.length > 1 && multi))) ||
      (f === FinishType.TOUGH && (h.has('tough') || h.has('tough+'))) ||
      (f === FinishType.SUPPORT && ocr.basePolymers.has('Support Material')) ||
      (f === FinishType.CF && (h.has('cf') || (['PA', 'PET', 'PPS'].includes(v.category) && ocr.basePolymers.has(v.category)))) ||
      (f === FinishType.GF && (h.has('gf') || (v.category === 'PA' && ocr.basePolymers.has('PA'))))
    if (!requested) return true
  }
  const mat = v.material.toLowerCase()
  if (mat === 'pla basic gradient' || mat === 'pla silk multi-color') return !multi
  return NICHE_MATERIALS.includes(mat)
}

function fuse(row: Row, mode: MatchMode, ocr: OcrSignals, sticker: boolean, strong: boolean): number {
  const prior = Math.min(0.04, Math.max(0, row.variant.prior))
  const c = row.color
  const m = row.material
  const n = row.name
  if (mode === MatchMode.COLOR_ONLY) return 0.95 * c + prior
  if (mode === MatchMode.OCR_ONLY) {
    if (row.exact) return 0.98 + prior * 0.5
    if (ocr.hasMaterialSignal && ocr.hasColorSignal) return 0.50 * m + 0.46 * n + prior
    if (ocr.hasMaterialSignal) return 0.82 * m + 0.14 * (prior / 0.04) + prior
    return ocr.hasColorSignal ? 0.88 * n + prior : prior
  }
  if (row.exact) return 0.95 + 0.05 * c
  if (sticker && strong && ocr.hasMaterialSignal) return 0.08 * c + 0.48 * m + 0.40 * n + prior
  if (sticker && strong) return 0.10 * c + 0.85 * n + prior
  if (sticker && ocr.mentionsTranslucentOrClear) return 0.15 * c + 0.80 * m + prior
  if (ocr.hasMaterialSignal && ocr.hasColorSignal) return 0.42 * c + 0.35 * m + 0.20 * n + prior
  if (ocr.hasMaterialSignal) return 0.55 * c + 0.42 * m + prior
  return 0.62 * c + 0.33 * n + prior
}

function diverse(rows: Row[], limit: number): Row[] {
  if (rows.length <= limit) return rows
  const threshold = (rows[0].deltaE ?? 0) + 3
  const cluster = rows.filter((r: Row) => (r.deltaE ?? Number.MAX_VALUE) <= threshold)
  if (cluster.length <= limit) return rows.slice(0, limit)
  const counts = new Map<string, number>()
  const selected: Row[] = []
  const extra: Row[] = []
  for (const row of cluster) {
    const category = row.variant.category
    const count = counts.get(category) ?? 0
    if (count < 2) selected.push(row)
    else extra.push(row)
    counts.set(category, count + 1)
  }
  return selected.concat(extra).slice(0, limit)
}

function reason(row: Row, mode: MatchMode, sticker: boolean, dual: boolean): MatchReasonKind {
  if (row.exact) return MatchReasonKind.EXACT_CODE
  const mat = row.material >= 0.8
  if (mode === MatchMode.OCR_ONLY) {
    if (mat && row.name >= 0.6) return MatchReasonKind.OCR_ONLY_MAT_COLOR
    return mat ? MatchReasonKind.OCR_ONLY_MAT : MatchReasonKind.OCR_ONLY_GENERIC
  }
  if (sticker && mat && row.name >= 0.8) return MatchReasonKind.STICKER_PRIORITY_MAT_COLOR
  if (sticker && mat) return MatchReasonKind.STICKER_PRIORITY_MAT
  if (sticker && row.name >= 0.8) return MatchReasonKind.STICKER_PRIORITY_COLOR
  if (mode === MatchMode.COLOR_ONLY) return dual ? MatchReasonKind.COLOR_ONLY_DUAL : MatchReasonKind.COLOR_ONLY
  if (dual) return mat ? MatchReasonKind.FUSION_DUAL_MAT : MatchReasonKind.FUSION_DUAL
  if (mat && row.name >= 0.8) return MatchReasonKind.FUSION_MAT_COLOR
  if (mat) return MatchReasonKind.FUSION_MAT
  return row.name >= 0.6 ? MatchReasonKind.FUSION_COLOR : MatchReasonKind.FUSION_GENERIC
}

function candidate(row: Row, mode: MatchMode, sticker: boolean, dual: boolean): MatchCandidate {
  const score = Math.max(0, Math.min(1, row.raw))
  const kind = reason(row, mode, sticker, dual)
  let badge = BADGES.get(kind) ?? ''
  if (row.exact && row.deltaE === null) badge = '官方编码命中'
  if (row.deltaE !== null && !kind.startsWith('STICKER_')) badge += ' · ΔE ' + row.deltaE.toFixed(1)
  return {
    variant: row.variant, score: score, scorePercent: Math.max(1, Math.round(score * 100)),
    mode: mode, deltaE: row.deltaE, reasonKind: kind, reasonBadge: badge
  }
}

export class FilamentMatcher {
  match(variants: FilamentVariant[], query: SnapQuery): MatchResult {
    const override = query.materialOverride?.trim().toLowerCase() ?? ''
    const filtered = override ? variants.filter((v: FilamentVariant) =>
      v.material.toLowerCase() === override || v.category.toLowerCase() === override) : variants
    const pool = filtered.length ? filtered : variants
    const lab = query.ignoreColor ? null : query.primaryLab
    const dual = query.secondaryLab != null
    const ocr = query.ocrSignals ?? extractFrameTokens(query.ocrText ?? '', variants)
    const mode = !variants.length ? MatchMode.COLOR_ONLY : !lab ? MatchMode.OCR_ONLY :
      ocr.hasAnySignal ? MatchMode.FULL_FUSION : MatchMode.COLOR_ONLY
    const confirmed = !override && ocr.basePolymers.size > 0
    const words = Array.from(ocr.colorKeywords)
    const families = new Set<string>()
    for (const word of words) {
      if (COLOR_FAMILIES.has(word)) families.add(word)
      else for (const parent of parentFamilies(word)) families.add(parent)
    }
    const polymers = Array.from(ocr.basePolymers).map((p: string) => p.toLowerCase())
    let bestName = 0
    const rows: Row[] = []
    for (const v of pool) {
      const polymer = !polymers.length || polymers.includes(v.category.toLowerCase())
      const exact = v.variantIds.some((id: string) => ocr.exactCodes.has(id.toUpperCase())) ||
        (polymer && v.filamentCode !== null && ocr.exactCodes.has(v.filamentCode))
      const de = lab ? variantDistance(v, lab, query, ocr.mentionsMultiColor) : null
      const name = colorNameScore(v, words, families)
      if (polymer) bestName = Math.max(bestName, name)
      const row: Row = {
        variant: v, polymer: polymer, exact: exact, deltaE: de, name: name,
        color: de === null ? 0 : Math.exp(-Math.pow(de / 18, 2)), material: materialScore(v, ocr, polymer), raw: 0
      }
      rows.push(row)
    }

    const strong = ocr.hasColorSignal && bestName >= 0.65
    const cardboard = lab != null && isCardboardBrown(lab) && !mentionsBrownOrWood(ocr)
    let surface: StickerSurfaceReasonKind | null = null
    let message: string | null = null
    if (mode === MatchMode.FULL_FUSION && lab && !dual) {
      if (strong && isNeutralPaperWhite(lab) && !mentionsWhiteOrLightNeutral(ocr)) {
        surface = StickerSurfaceReasonKind.WHITE_PAPER_CONFLICT
        message = '白色标签纸与文字颜色冲突，已按标签文字优先匹配'
      } else if (strong && cardboard) {
        surface = StickerSurfaceReasonKind.CARDBOARD_CONFLICT
        message = '纸盒/牛皮纸标签干扰，已按标签文字优先匹配'
      } else if (query.crosshairOverlapsText && (strong || ocr.mentionsTranslucentOrClear)) {
        surface = StickerSurfaceReasonKind.CROSSHAIR_ON_TEXT
        message = '准星位于标签文字区，已按标签文字优先匹配'
      }
    }
    const sticker = surface !== null
    for (const row of rows) {
      const v = row.variant
      row.raw = fuse(row, mode, ocr, sticker, strong)
      if (!row.exact && !override) {
        if (!ocr.mentionsTranslucentOrClear && (v.finish === FinishType.TRANSLUCENT ||
          v.colorType === ColorType.CLEAR || v.colorType === ColorType.TRANSLUCENT)) row.raw -= 0.10
        if (unrequested(v, ocr, dual)) row.raw -= confirmed ? 0.06 : 0.09
        if (v.diameterMm > 2 && !ocr.mentions285mm) row.raw -= 0.25
      }
      if (v.isWritable || query.importedVariantIds?.has(v.id)) row.raw += 0.02
      if (confirmed && !row.polymer && !row.exact) row.raw = Math.min(row.raw * 0.15, 0.18)
    }
    // Sort before clamping scores. Several strong candidates can exceed 1.0.
    rows.sort((a: Row, b: Row) =>
      (confirmed ? Number(b.polymer || b.exact) - Number(a.polymer || a.exact) : 0) ||
      b.raw - a.raw || (a.deltaE ?? Number.MAX_VALUE) - (b.deltaE ?? Number.MAX_VALUE) ||
      b.variant.prior - a.variant.prior || b.variant.dumps.length - a.variant.dumps.length)
    const limit = Math.max(0, Math.floor(query.topK ?? 5))
    const selected = mode === MatchMode.COLOR_ONLY && !override ? diverse(rows, limit) : rows.slice(0, limit)
    return {
      candidates: selected.map((r: Row) => candidate(r, mode, sticker, dual)), mode: mode,
      suggestOcrOnlyForCardboard: cardboard && ocr.hasMaterialSignal && bestName >= 0.65,
      stickerSurfaceAutoDeprioritized: sticker, stickerSurfaceReason: message, stickerSurfaceReasonKind: surface
    }
  }
}
