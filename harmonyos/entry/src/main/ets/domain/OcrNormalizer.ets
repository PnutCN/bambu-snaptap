// SPDX-License-Identifier: GPL-3.0-or-later
import { FinishType } from './CatalogModels'
import type { FilamentVariant } from './CatalogModels'
import * as rules from './OcrRules'

export enum TokenKind {
  EXACT_CODE = 'EXACT_CODE', BASE_POLYMER = 'BASE_POLYMER', FINISH = 'FINISH', COLOR_NAME = 'COLOR_NAME'
}

export interface StickyToken {
  id: string
  kind: TokenKind
  canonical: string
  displayLabel: string
  displayLabelEn: string
  hits: number
  locked: boolean
}

export interface TemperatureRange {
  first: number
  last: number
}

export class OcrSignals {
  exactCodes: Set<string> = new Set<string>()
  basePolymers: Set<string> = new Set<string>()
  finishes: Set<FinishType> = new Set<FinishType>()
  rawFinishHints: Set<string> = new Set<string>()
  colorKeywords: Set<string> = new Set<string>()
  preferredWeightG: number | null = null
  hotendTempRangeC: TemperatureRange | null = null
  pills: StickyToken[] = []
  mentions285mm: boolean = false

  get hasAnySignal(): boolean { return this.hasMaterialSignal || this.hasColorSignal }
  get hasColorSignal(): boolean { return this.exactCodes.size > 0 || this.colorKeywords.size > 0 }
  get hasMaterialSignal(): boolean {
    return this.exactCodes.size + this.basePolymers.size + this.finishes.size + this.rawFinishHints.size > 0
  }
  get mentionsMultiColor(): boolean {
    return ['dual', 'multi', 'gradient'].some((s: string) => this.rawFinishHints.has(s))
  }
  get mentionsTranslucentOrClear(): boolean {
    return this.finishes.has(FinishType.TRANSLUCENT) || this.rawFinishHints.has('translucent') ||
      ['clear', '透明', '全透明', '半透', '半透明', '琉璃', '冰透', 'nature'].some((s: string) => this.colorKeywords.has(s))
  }
}

export function normalizeText(raw: string): string {
  let result = ''
  for (const ch of raw.normalize('NFKC')) {
    result += rules.TRAD_TO_SIMP.get(ch) ?? ch
  }
  return result.replace(rules.CONFUSE_PLA_REGEX, 'PLA').replace(rules.CONFUSE_PETG1_REGEX, 'PETG')
    .replace(rules.CONFUSE_PETG2_REGEX, 'PETG').replace(rules.CONFUSE_ABS_REGEX, 'ABS')
    .replace(rules.CONFUSE_TPU_REGEX, 'TPU').replace(rules.NEWLINE_REGEX, ' ')
    .replace(rules.MULTI_SPACE_REGEX, ' ').trim()
}

function latin(c: string): boolean {
  return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
}

export function matchesToken(text: string, token: string): boolean {
  if (token.length === 0) return false
  if (token === '红色') return rules.GUARDED_RED_ZH_REGEX.test(text)
  let pos = text.indexOf(token)
  while (pos >= 0) {
    const end = pos + token.length
    if ((!latin(token[0]) || pos === 0 || !latin(text[pos - 1])) &&
      (!latin(token[token.length - 1]) || end === text.length || !latin(text[end]))) return true
    pos = text.indexOf(token, pos + 1)
  }
  return false
}

function matchesOne(text: string, patterns: string[]): boolean {
  return patterns.some((pattern: string) => matchesToken(text, pattern))
}

function isSingleCjk(token: string): boolean {
  return token.length === 1 && token.charCodeAt(0) > 127
}

function singleColorMatch(text: string, s: string): boolean {
  if (s === '红') return rules.SINGLE_CJK_RED_REGEX.test(text)
  if (!text.includes(s)) return false
  return new RegExp(s + '色|(?:哑光|丝绸|亮|深|浅|纯|正)' + s + '(?![木纸线尘岛牙橡桦])|' +
    '[a-z0-9]\\s{0,2}' + s + '(?=$|[\\s,，/])|(?:^|[\\s/:：,])' + s + '(?=$|[\\s,，/])').test(text)
}

export function matchesFamily(family: string, text: string, zh: string, parent: boolean = false): boolean {
  const synonyms = rules.COLOR_FAMILIES.get(family) ?? []
  return synonyms.some((s: string) => {
    if (!isSingleCjk(s)) return matchesToken(text, s)
    if (zh.includes('白桦') || zh.includes('白橡') || zh.includes('黑胡桃') || (!parent && zh.includes('红木'))) return false
    if (s === '红' && (zh.includes('粉红') || zh.includes('玫红') || zh.includes('桃红') || zh.includes('红木'))) return false
    return zh.endsWith(s) || zh.endsWith(s + '色')
  })
}

export function parentFamilies(keyword: string): string[] {
  const parents: string[] = []
  for (const family of rules.COLOR_FAMILIES.keys()) {
    if (family !== keyword && matchesFamily(family, keyword, keyword, true)) parents.push(family)
  }
  return parents
}

export function mentionsBrownOrWood(ocr: OcrSignals): boolean {
  return ocr.finishes.has(FinishType.WOOD) || Array.from(ocr.colorKeywords).some((kw: string) =>
    rules.BROWN_FAMILY_TOKENS.some((s: string) => kw.includes(s)))
}

export function mentionsWhiteOrLightNeutral(ocr: OcrSignals): boolean {
  const keywords = Array.from(ocr.colorKeywords)
  if (ocr.mentionsTranslucentOrClear && keywords.every((kw: string) => rules.CLEAR_OR_NEUTRAL_KEYWORDS.includes(kw))) {
    return true
  }
  return keywords.some((kw: string) => rules.WHITE_OR_LIGHT_NEUTRAL_TOKENS.includes(kw) ||
    (!['gray', 'grey', 'silver'].includes(kw) &&
    !['dark gray', 'blue gray', 'ash', 'nardo'].some((s: string) => kw.includes(s)) &&
    rules.WHITE_OR_LIGHT_NEUTRAL_TOKENS.some((s: string) => s.length >= 2 && kw.includes(s))))
}

const SPECIALTY: FinishType[] = [FinishType.SILK, FinishType.TRANSLUCENT, FinishType.GALAXY,
  FinishType.SPARKLE, FinishType.METAL, FinishType.MARBLE, FinishType.WOOD, FinishType.GLOW,
  FinishType.AERO, FinishType.SUPPORT]

function indexName(map: Map<string, FilamentVariant>, key: string, v: FilamentVariant): void {
  const prev = map.get(key)
  if (!prev || (Number(SPECIALTY.includes(prev.finish)) - Number(SPECIALTY.includes(v.finish)) ||
    Number(v.isOfficial) - Number(prev.isOfficial) || v.prior - prev.prior || v.dumps.length - prev.dumps.length ||
    (v.id < prev.id ? 1 : -1)) > 0) {
    map.set(key, v)
  }
}

class CatalogIndex {
  catalog: FilamentVariant[]
  size: number
  codes: Set<string> = new Set<string>()
  materials: Set<string> = new Set<string>()
  variants: Set<string> = new Set<string>()
  namesZh: Map<string, FilamentVariant> = new Map<string, FilamentVariant>()
  namesEn: Map<string, FilamentVariant> = new Map<string, FilamentVariant>()
  aliases: Map<string, FilamentVariant> = new Map<string, FilamentVariant>()

  constructor(catalog: FilamentVariant[]) {
    this.catalog = catalog
    this.size = catalog.length
    const known = new Set<string>(['pla basic', 'pla matte', 'pla silk', 'pla silk+', 'pla tough', 'pla tough+',
      'petg basic', 'petg hf', 'petg cf', 'petg-cf', 'petg matte', 'support for pla', 'support for pla/petg',
      'support for pla-petg', 'support for pa/pet', 'support for pa-pet', 'support for abs'])
    for (const v of catalog) {
      if (v.filamentCode) this.codes.add(v.filamentCode)
      for (const id of v.materialIds) this.materials.add(id.toUpperCase())
      for (const id of v.variantIds) this.variants.add(id.toUpperCase())
      const m = v.material.toLowerCase()
      known.add(m).add(m.split('-').join(' ')).add(m.split(' ').join('-')).add(m.split('-').join('/'))
      known.add(v.category.toLowerCase())
      if (v.nameZh.length >= 2) indexName(this.namesZh, v.nameZh.toLowerCase(), v)
      if (v.nameEn.length >= 3) indexName(this.namesEn, v.nameEn.toLowerCase(), v)
    }
    for (const v of catalog) {
      for (const alias of v.aliases) {
        const key = alias.toLowerCase()
        if (key.length >= 2 && !known.has(key) && !rules.MATERIAL_ALIAS_PREFIX_REGEX.test(key)) {
          indexName(this.aliases, key, v)
        }
      }
    }
  }
}

let cached: CatalogIndex | null = null

const PETG_HF_COMPOUND_REGEX: RegExp = new RegExp('(?<![a-z0-9])petg[-\\s]?hf(?![a-z0-9])')
const PENDING_EXPIRE_FRAMES: number = 4

class Frame {
  signals: OcrSignals = new OcrSignals()
  private pills: Map<string, StickyToken> = new Map<string, StickyToken>()

  private add(kind: TokenKind, key: string, zh: string, en: string, locked: boolean = true): void {
    const id = kind + ':' + key
    const prev = this.pills.get(id)
    if (prev && (prev.locked || !locked)) return
    const pill: StickyToken = {
      id: id, kind: kind, canonical: key, displayLabel: zh, displayLabelEn: en, hits: 1, locked: locked
    }
    this.pills.set(id, pill)
  }

  private code(value: string, numeric: boolean = false): void {
    this.signals.exactCodes.add(value)
    this.add(TokenKind.EXACT_CODE, value, numeric ? '编码 ' + value : value, numeric ? 'Code ' + value : value)
  }

  scanCodes(lower: string, index: CatalogIndex): void {
    const upper = lower.toUpperCase()
    for (const raw of upper.match(rules.MATERIAL_ID_REGEX) ?? []) {
      const code = raw.split('O').join('0')
      if (index.materials.has(code)) this.code(code)
    }
    for (const raw of upper.match(rules.VARIANT_ID_REGEX) ?? []) {
      const code = raw.substring(0, 3).split('O').join('0') + raw.substring(3)
      if (index.variants.has(code)) this.code(code)
    }
    if (!matchesOne(lower, rules.THIRD_PARTY_BRAND_TOKENS) &&
      (this.signals.exactCodes.size > 0 || matchesOne(lower, rules.BAMBU_OR_CODE_CONTEXT_TOKENS))) {
      for (const code of upper.match(rules.CODE_5_DIGIT_REGEX) ?? []) {
        if (index.codes.has(code)) this.code(code, true)
      }
    }
  }

  private polymer(key: string, zh: string, en: string, locked: boolean = true): void {
    if (locked) this.signals.basePolymers.add(key)
    this.add(TokenKind.BASE_POLYMER, key, '材质: ' + zh, 'Mat: ' + en, locked)
  }

  private finish(key: string, zh: string, en: string, finish: FinishType | null, lockedOverride?: boolean): void {
    this.signals.rawFinishHints.add(key)
    if (finish !== null) this.signals.finishes.add(finish)
    const locked = lockedOverride !== undefined ? lockedOverride : rules.HIGH_PRECISION_FINISH_CANONICALS.includes(key)
    this.add(TokenKind.FINISH, key, zh, en, locked)
  }

  scanMaterial(norm: string, lower: string, scan: string): void {
    for (const rule of rules.POLYMER_RULES) {
      if (matchesOne(scan, rule.patterns)) this.polymer(rule.canonical, rule.zh, rule.en)
    }
    if (rules.STANDALONE_PC_REGEX.test(norm) && !rules.PCS_EXCLUSION_REGEX.test(lower)) {
      this.polymer('PC', 'PC', 'PC')
    }
    if (this.signals.basePolymers.size === 0 && rules.SHORE_A_REGEX.test(scan.replace(rules.TEMP_DASH_SHORE_A_REGEX, ' '))) {
      this.polymer('TPU', 'TPU', 'TPU', matchesToken(lower, 'shore') || lower.includes('硬度'))
    }
    if (rules.CF_SUFFIX_REGEX.test(lower)) this.finish('cf', '碳纤 CF', 'CF', FinishType.CF)
    if (rules.GF_SUFFIX_REGEX.test(lower)) this.finish('gf', '玻纤 GF', 'GF', FinishType.GF)
    if (PETG_HF_COMPOUND_REGEX.test(lower)) this.finish('hf', '高速 HF', 'HF', null, true)
    for (const rule of rules.FINISH_RULES) {
      if (matchesOne(lower, rule.patterns)) this.finish(rule.canonical, rule.zh, rule.en, rule.finish)
    }
    if (matchesOne(lower, ['polyterra', 'panchroma'])) this.polymer('PLA', 'PLA', 'PLA')
  }

  private color(key: string, zh: string, en: string, locked: boolean = true): void {
    const canonical = rules.GENERIC_ZH_TO_CANONICAL.get(key) ?? rules.GENERIC_EN_TO_CANONICAL.get(key) ?? key
    this.add(TokenKind.COLOR_NAME, canonical, '颜色: ' + (rules.GENERIC_COLOR_DISPLAY_ZH.get(canonical) ?? zh),
      'Color: ' + (rules.GENERIC_COLOR_DISPLAY_EN.get(canonical) ?? en), locked)
  }

  scanColors(text: string, index: CatalogIndex): void {
    index.namesZh.forEach((v: FilamentVariant, key: string) => {
      if (matchesToken(text, key)) this.color(key, v.nameZh, v.nameEn)
    })
    index.namesEn.forEach((v: FilamentVariant, key: string) => {
      if (matchesToken(text, key)) this.color(key, v.nameZh, v.nameEn)
    })
    index.aliases.forEach((v: FilamentVariant, key: string) => {
      if (matchesToken(text, key)) this.color(key, key, v.nameEn)
    })
    rules.COLOR_FAMILIES.forEach((synonyms: string[], family: string) => {
      for (const s of synonyms) {
        const single = isSingleCjk(s)
        if (single ? singleColorMatch(text, s) : matchesToken(text, s)) {
          this.color(family, family, family, !single)
          break
        }
      }
    })
    this.pills.forEach((p: StickyToken) => {
      if (p.kind === TokenKind.COLOR_NAME && !rules.COLOR_FAMILIES.has(p.canonical)) {
        for (const family of parentFamilies(p.canonical)) this.pills.delete(TokenKind.COLOR_NAME + ':' + family)
      }
    })
    this.pills.forEach((p: StickyToken) => {
      if (p.kind === TokenKind.COLOR_NAME) this.signals.colorKeywords.add(p.canonical)
    })
    if (this.signals.finishes.has(FinishType.TRANSLUCENT) && this.signals.colorKeywords.size === 0) {
      this.color('clear', '透明', 'Clear')
      this.signals.colorKeywords.add('clear')
    }
    this.signals.pills = Array.from(this.pills.values())
  }
}

export function extractFrameTokens(rawText: string, catalog: FilamentVariant[]): OcrSignals {
  const norm = normalizeText(rawText)
  if (!norm) return new OcrSignals()
  if (!cached || cached.catalog !== catalog || cached.size !== catalog.length) cached = new CatalogIndex(catalog)
  const lower = norm.toLowerCase()
  const scan = lower.replace(rules.SUPPORT_BOILERPLATE_REGEX, ' ')
  const frame = new Frame()
  frame.scanCodes(lower, cached)
  frame.scanMaterial(norm, lower, scan)
  frame.scanColors(scan.replace(rules.NON_COLOR_BOILERPLATE_REGEX, ' '), cached)
  const signals = frame.signals
  const grams = lower.match(rules.WEIGHT_G_REGEX)
  signals.preferredWeightG = rules.WEIGHT_KG_REGEX.test(lower) ? 1000 : grams ? Number(grams[1]) : null
  const temp = lower.match(rules.TEMP_RANGE_REGEX)
  if (temp && Number(temp[2]) >= Number(temp[1])) {
    signals.hotendTempRangeC = { first: Number(temp[1]), last: Number(temp[2]) }
  }
  signals.mentions285mm = rules.DIAMETER_285_REGEX.test(lower)
  return signals
}

export class StickyOcrAccumulator {
  private readonly tokens: StickyToken[] = []
  private readonly lastSeenFrames: Map<string, number> = new Map<string, number>()
  private readonly dismissedIds: Set<string> = new Set<string>()
  private preferredWeightG: number | null = null
  private hotendTempRangeC: TemperatureRange | null = null
  private mentions285mm: boolean = false
  private fallbackText: string = ''
  private frameCounter: number = 0
  private readonly maxVisible: number
  private readonly latchThreshold: number

  constructor(maxVisible: number = 6, latchThreshold: number = 2) {
    this.maxVisible = maxVisible
    this.latchThreshold = Math.max(1, Math.floor(latchThreshold))
  }

  private static finishForCanonical(canonical: string): FinishType | null {
    if (canonical === 'cf') return FinishType.CF
    if (canonical === 'gf') return FinishType.GF
    for (const rule of rules.FINISH_RULES) {
      if (rule.canonical === canonical) return rule.finish
    }
    return null
  }

  private isEligible(token: StickyToken): boolean {
    return !this.dismissedIds.has(token.id) && (token.locked || token.hits >= this.latchThreshold)
  }

  private pruneExpiredPending(presentIds: Set<string>): void {
    for (let i = this.tokens.length - 1; i >= 0; i--) {
      const token = this.tokens[i]
      if (!token.locked && token.hits < this.latchThreshold && !presentIds.has(token.id)) {
        const lastSeen = this.lastSeenFrames.get(token.id) ?? 0
        if (this.frameCounter - lastSeen >= PENDING_EXPIRE_FRAMES) {
          this.tokens.splice(i, 1)
          this.lastSeenFrames.delete(token.id)
        }
      }
    }
  }

  ingest(rawText: string, catalog: FilamentVariant[]): boolean {
    this.frameCounter++
    const trimmed = rawText.trim()
    if (!trimmed) {
      this.pruneExpiredPending(new Set<string>())
      return false
    }
    const frame = extractFrameTokens(trimmed, catalog)
    const presentIds = new Set<string>()
    for (const pill of frame.pills) presentIds.add(pill.id)
    this.pruneExpiredPending(presentIds)

    let changed = false
    if (frame.preferredWeightG !== null && this.preferredWeightG === null) {
      this.preferredWeightG = frame.preferredWeightG
      changed = true
    }
    if (frame.hotendTempRangeC !== null && this.hotendTempRangeC === null) {
      this.hotendTempRangeC = frame.hotendTempRangeC
      changed = true
    }
    if (frame.mentions285mm && !this.mentions285mm) {
      this.mentions285mm = true
      changed = true
    }
    if (frame.pills.length === 0) {
      if (!this.fallbackText) {
        this.fallbackText = trimmed
        changed = true
      }
      return changed
    }
    let visibleCount = this.visibleTokens().length
    for (const pill of frame.pills) {
      if (this.dismissedIds.has(pill.id)) continue
      const existing = this.tokens.find((t: StickyToken) => t.id === pill.id)
      if (existing) {
        const wasEligible = this.isEligible(existing)
        existing.hits++
        this.lastSeenFrames.set(existing.id, this.frameCounter)
        if (pill.locked || existing.hits >= this.latchThreshold) {
          existing.locked = true
        }
        if (!wasEligible && this.isEligible(existing) && visibleCount < this.maxVisible) {
          visibleCount++
          changed = true
        }
        continue
      }
      const immediatelyLocked = pill.locked || pill.hits >= this.latchThreshold
      if (immediatelyLocked && visibleCount >= this.maxVisible) continue
      const next: StickyToken = {
        id: pill.id,
        kind: pill.kind,
        canonical: pill.canonical,
        displayLabel: pill.displayLabel,
        displayLabelEn: pill.displayLabelEn,
        hits: pill.hits,
        locked: immediatelyLocked
      }
      this.tokens.push(next)
      this.lastSeenFrames.set(next.id, this.frameCounter)
      if (this.isEligible(next)) {
        visibleCount++
        changed = true
      }
    }
    return changed
  }

  dismiss(tokenId: string): boolean {
    if (this.dismissedIds.has(tokenId)) return false
    this.dismissedIds.add(tokenId)
    const idx = this.tokens.findIndex((t: StickyToken) => t.id === tokenId)
    if (idx >= 0) this.tokens.splice(idx, 1)
    this.lastSeenFrames.delete(tokenId)
    return true
  }

  clearPending(): void {
    for (let i = this.tokens.length - 1; i >= 0; i--) {
      const token = this.tokens[i]
      if (!token.locked && token.hits < this.latchThreshold) {
        this.tokens.splice(i, 1)
        this.lastSeenFrames.delete(token.id)
      }
    }
  }

  reset(): void {
    this.tokens.length = 0
    this.lastSeenFrames.clear()
    this.dismissedIds.clear()
    this.preferredWeightG = null
    this.hotendTempRangeC = null
    this.mentions285mm = false
    this.fallbackText = ''
    this.frameCounter = 0
  }

  visibleTokens(): StickyToken[] {
    return this.tokens.filter((t: StickyToken) => this.isEligible(t)).slice(0, this.maxVisible)
  }

  hasActiveContent(): boolean {
    return this.visibleTokens().length > 0 || this.hotendTempRangeC !== null ||
      this.preferredWeightG !== null || this.mentions285mm
  }

  buildSignals(): OcrSignals {
    const out = new OcrSignals()
    const active = this.visibleTokens()
    for (const t of active) {
      if (t.kind === TokenKind.EXACT_CODE) {
        out.exactCodes.add(t.canonical)
      } else if (t.kind === TokenKind.BASE_POLYMER) {
        out.basePolymers.add(t.canonical)
      } else if (t.kind === TokenKind.FINISH) {
        out.rawFinishHints.add(t.canonical)
        const mapped = StickyOcrAccumulator.finishForCanonical(t.canonical)
        if (mapped !== null) out.finishes.add(mapped)
      } else if (t.kind === TokenKind.COLOR_NAME) {
        out.colorKeywords.add(t.canonical)
      }
    }
    out.preferredWeightG = this.preferredWeightG
    out.hotendTempRangeC = this.hotendTempRangeC
    out.mentions285mm = this.mentions285mm
    out.pills = active.slice()
    return out
  }

  summaryText(useZh: boolean): string {
    const active = this.visibleTokens()
    if (active.length > 0) {
      return active.map((t: StickyToken) => useZh ? t.displayLabel : t.displayLabelEn).join(' ')
    }
    return this.dismissedIds.size > 0 ? '' : this.fallbackText
  }
}

export class OcrNormalizer {
  static normalizeText(raw: string): string { return normalizeText(raw) }
  static extractFrameTokens(raw: string, catalog: FilamentVariant[]): OcrSignals {
    return extractFrameTokens(raw, catalog)
  }
}
