// SPDX-License-Identifier: GPL-3.0-or-later
export enum FinishType {
  BASIC = 'basic', MATTE = 'matte', SILK = 'silk', METAL = 'metal',
  SPARKLE = 'sparkle', GALAXY = 'galaxy', MARBLE = 'marble', WOOD = 'wood',
  GLOW = 'glow', TRANSLUCENT = 'translucent', CF = 'cf', GF = 'gf',
  AERO = 'aero', TOUGH = 'tough', SUPPORT = 'support', FLEXIBLE = 'flexible'
}

export enum ColorType {
  SOLID = 'solid', DUAL = 'dual', MULTI = 'multi', GRADIENT = 'gradient',
  TRANSLUCENT = 'translucent', CLEAR = 'clear'
}

export interface LabColor {
  l: number
  a: number
  b: number
}

export interface DumpEntry {
  dumpIndex: number
  uidHex: string
  trayGroupId: number
  weightG: number
}

interface VariantIdentity {
  id: string
  category: string
  material: string
  materialIds: string[]
  variantIds: string[]
  filamentCode: string | null
  nameEn: string
  nameZh: string
  aliases: string[]
  finish: FinishType
  colorType: ColorType
  bedTempC: number
  diameterMm: number
  minNozzleMm: number
  alpha: number
  prior: number
  naturalPairCount: number
  isOfficial: boolean
  closestWritableVariantId: string | null
}

export interface FilamentVariant extends VariantIdentity {
  primaryRgbaHex: string
  colorHexes: string[]
  lab: LabColor
  labColors: LabColor[]
  compositedLabColors: LabColor[]
  nozzleTempMinC: number
  nozzleTempMaxC: number
  dryingTempC: number | null
  dryingHours: number | null
  defaultWeightG: number
  dumps: DumpEntry[]
  isWritable: boolean
}

interface RawVariant extends VariantIdentity {
  colorsRgba: string[]
  colorsLab: number[][]
  colorsLabComposited: number[][] | null
  minHotendC: number
  maxHotendC: number
  dryingTempC?: number
  dryingHours?: number
  defaultWeightG?: number
  dumps: (number | string)[][]
}

interface CatalogMetadata {
  schemaVersion: number
  upstreamCommit: string
  officialCatalogCommit: string
  builtAt: string
  dumpCount: number
}

interface RawCatalog extends CatalogMetadata {
  variants: RawVariant[]
}

export interface CatalogDocument extends CatalogMetadata {
  variants: FilamentVariant[]
}

function labFromArray(values: number[]): LabColor {
  if (!Array.isArray(values) || values.length !== 3 || !values.every((v: number) => Number.isFinite(v))) {
    throw new Error('Invalid catalog Lab value')
  }
  return { l: values[0], a: values[1], b: values[2] }
}

const HEX8: RegExp = new RegExp('^[0-9a-fA-F]{8}$')

function parseDump(tuple: (number | string)[], count: number): DumpEntry {
  const index = tuple[0]
  const uid = tuple[1]
  const group = tuple[2]
  const weight = tuple[3]
  if (!Array.isArray(tuple) || tuple.length < 4 ||
    typeof index !== 'number' || !Number.isInteger(index) || index < 0 || index >= count ||
    typeof uid !== 'string' || !HEX8.test(uid) ||
    typeof group !== 'number' || !Number.isInteger(group) || group <= 0 ||
    typeof weight !== 'number' || !Number.isInteger(weight) || weight <= 0) {
    throw new Error('Invalid catalog dump tuple')
  }
  return { dumpIndex: index, uidHex: uid.toUpperCase(), trayGroupId: group, weightG: weight }
}

function parseVariant(v: RawVariant, count: number): FilamentVariant {
  const colors = v.colorsRgba
  if (!v.id || !v.material || !v.category || !v.nameEn || typeof v.nameZh !== 'string' ||
    !Array.isArray(colors) || colors.length === 0 || colors.some((hex: string) => !HEX8.test(hex)) ||
    !Array.isArray(v.colorsLab) || v.colorsLab.length !== colors.length) {
    throw new Error('Invalid catalog variant: ' + v.id)
  }
  const labs = v.colorsLab.map(labFromArray)
  const dumps = (v.dumps ?? []).map((tuple: (number | string)[]) => parseDump(tuple, count))
  return {
    id: v.id, category: v.category, material: v.material, materialIds: v.materialIds ?? [],
    variantIds: v.variantIds ?? [], filamentCode: v.filamentCode ?? null,
    nameEn: v.nameEn, nameZh: v.nameZh, aliases: v.aliases ?? [],
    finish: v.finish ?? FinishType.BASIC, colorType: v.colorType ?? ColorType.SOLID,
    primaryRgbaHex: colors[0], colorHexes: colors, lab: labs[0], labColors: labs,
    compositedLabColors: (v.colorsLabComposited ?? []).map(labFromArray),
    alpha: v.alpha ?? 255, nozzleTempMinC: v.minHotendC ?? 190, nozzleTempMaxC: v.maxHotendC ?? 230,
    bedTempC: v.bedTempC ?? 55, dryingTempC: v.dryingTempC ?? null, dryingHours: v.dryingHours ?? null,
    diameterMm: v.diameterMm ?? 1.75, minNozzleMm: v.minNozzleMm ?? 0.2,
    defaultWeightG: v.defaultWeightG ?? 1000, prior: v.prior ?? 0, naturalPairCount: v.naturalPairCount ?? 0,
    isOfficial: v.isOfficial ?? true, closestWritableVariantId: v.closestWritableVariantId ?? null,
    dumps: dumps, isWritable: dumps.length > 0
  }
}

export function parseCatalogJson(jsonText: string): CatalogDocument {
  const doc = JSON.parse(jsonText) as RawCatalog
  if (!doc || doc.schemaVersion !== 1 || !Number.isInteger(doc.dumpCount) || doc.dumpCount < 0 ||
    !Array.isArray(doc.variants)) {
    throw new Error('Unsupported catalog header')
  }
  const variants: FilamentVariant[] = []
  const ids = new Set<string>()
  const indices = new Set<number>()
  const uids = new Set<string>()
  for (const raw of doc.variants) {
    const v = parseVariant(raw, doc.dumpCount)
    if (ids.has(v.id)) {
      throw new Error('Duplicate variant: ' + v.id)
    }
    ids.add(v.id)
    for (const entry of v.dumps) {
      if (indices.has(entry.dumpIndex) || uids.has(entry.uidHex)) {
        throw new Error('Duplicate dump index or UID')
      }
      indices.add(entry.dumpIndex)
      uids.add(entry.uidHex)
    }
    variants.push(v)
  }
  if (indices.size !== doc.dumpCount) {
    throw new Error('Catalog dump count mismatch')
  }
  return {
    schemaVersion: doc.schemaVersion, upstreamCommit: doc.upstreamCommit,
    officialCatalogCommit: doc.officialCatalogCommit ?? '', builtAt: doc.builtAt,
    dumpCount: doc.dumpCount, variants: variants
  }
}
