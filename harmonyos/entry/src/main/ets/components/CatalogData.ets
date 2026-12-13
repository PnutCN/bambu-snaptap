// SPDX-License-Identifier: GPL-3.0-or-later
import { util } from '@kit.ArkTS'
import { resourceManager } from '@kit.LocalizationKit'
import type { FilamentVariant, LabColor, MatchCandidate } from './UiModels'
import { UiServices } from './UiModels'

interface RawSwatch {
  id: string
  category: string
  material: string
  nameEn: string
  nameZh: string
  aliases: string[]
  materialIds: string[]
  variantIds: string[]
  diameterMm: number
  dryingTempC?: number
  dryingHours?: number
  filamentCode: string | null
  finish: string
  colorsRgba: string[]
  colorsLab: number[][]
  minHotendC: number
  maxHotendC: number
  bedTempC: number
  defaultWeightG?: number
  dumps: (string | number)[][]
}

interface CatalogFile {
  variants: RawSwatch[]
}

export async function readCatalog(manager: resourceManager.ResourceManager): Promise<FilamentVariant[]> {
  const bytes = await manager.getRawFileContent('rfid/catalog.json')
  const catalog = JSON.parse(util.TextDecoder.create('utf-8').decodeToString(bytes)) as CatalogFile
  return catalog.variants.filter((v: RawSwatch) => v.colorsRgba.length > 0 && v.colorsLab.length > 0)
    .map((v: RawSwatch): FilamentVariant => {
      return {
        id: v.id, category: v.category, material: v.material, nameEn: v.nameEn, nameZh: v.nameZh,
        materialIds: v.materialIds ?? [], variantIds: v.variantIds ?? [], diameterMm: v.diameterMm ?? 1.75,
        dryingTempC: v.dryingTempC ?? null, dryingHours: v.dryingHours ?? null,
        aliases: v.aliases ?? [], filamentCode: v.filamentCode, finish: v.finish,
        primaryRgbaHex: v.colorsRgba[0], colorHexes: v.colorsRgba, defaultWeightG: v.defaultWeightG ?? 1000,
        labColors: v.colorsLab.map((c: number[]): LabColor => { return { l: c[0], a: c[1], b: c[2] } }),
        isWritable: v.dumps.length > 0, nozzleTempMinC: v.minHotendC, nozzleTempMaxC: v.maxHotendC, bedTempC: v.bedTempC
      }
    })
}

export function searchText(v: FilamentVariant): string {
  return [v.category, v.material, v.nameEn, v.nameZh, v.filamentCode ?? '', v.finish, v.aliases.join(' '),
    v.materialIds.join(' '), v.variantIds.join(' ')].join(' ').toLowerCase()
}

export function rgbHex(hex: string): string {
  return '#' + hex.replace('#', '').slice(0, 6).toUpperCase()
}

// Same sRGB D65 white point and CIEDE2000 weights as scripts/sync_rfid_library.py.
// Kept independent of native kits so the matcher can be replaced by the domain adapter.
function linear(channel: number): number {
  const c = channel / 255
  return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4)
}

function pivot(t: number): number {
  return t > 216 / 24389 ? Math.cbrt(t) : (24389 / 27 * t + 16) / 116
}

function lab(rgb: number[]): number[] {
  const r = linear(rgb[0])
  const g = linear(rgb[1])
  const b = linear(rgb[2])
  const x = pivot((0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047)
  const y = pivot(0.2126729 * r + 0.7151522 * g + 0.0721750 * b)
  const z = pivot((0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883)
  return [116 * y - 16, 500 * (x - y), 200 * (y - z)]
}

function chromaRatio(c: number): number {
  const power = Math.pow(c, 7)
  return Math.sqrt(power / (power + Math.pow(25, 7)))
}

const RAD: number = Math.PI / 180

export function deltaE2000(p: number[], q: number[]): number {
  const gain = 1.5 - 0.5 * chromaRatio((Math.hypot(p[1], p[2]) + Math.hypot(q[1], q[2])) / 2)
  const c1 = Math.hypot(p[1] * gain, p[2])
  const c2 = Math.hypot(q[1] * gain, q[2])
  const h1 = (Math.atan2(p[2], gain * p[1]) / RAD + 360) % 360
  const h2 = (Math.atan2(q[2], gain * q[1]) / RAD + 360) % 360
  let dh = h2 - h1
  let h = (h1 + h2) / 2
  if (c1 * c2 === 0) {
    dh = 0
    h = h1 + h2
  } else if (Math.abs(dh) > 180) {
    dh += dh > 0 ? -360 : 360
    h += h < 180 ? 180 : -180
  }
  const c = (c1 + c2) / 2
  const t = 1 - 0.17 * Math.cos((h - 30) * RAD) + 0.24 * Math.cos(2 * h * RAD)
    + 0.32 * Math.cos((3 * h + 6) * RAD) - 0.20 * Math.cos((4 * h - 63) * RAD)
  const l2 = Math.pow((p[0] + q[0]) / 2 - 50, 2)
  const dl = (q[0] - p[0]) / (1 + 0.015 * l2 / Math.sqrt(20 + l2))
  const dc = (c2 - c1) / (1 + 0.045 * c)
  const dH = 2 * Math.sqrt(c1 * c2) * Math.sin(dh * RAD / 2) / (1 + 0.015 * c * t)
  const rotation = -2 * chromaRatio(c) * Math.sin(60 * RAD * Math.exp(-Math.pow((h - 275) / 25, 2)))
  return Math.sqrt(Math.max(0, dl * dl + dc * dc + dH * dH + rotation * dc * dH))
}

export function rankMatches(catalog: FilamentVariant[], rgb: number[], label: string): MatchCandidate[] {
  const target = lab(rgb)
  if (UiServices.match) {
    return UiServices.match({ l: target[0], a: target[1], b: target[2] }, label)
  }
  const words = label.toLowerCase().replace(new RegExp('\\s+', 'g'), '')
  const ranked = catalog.map((v: FilamentVariant): MatchCandidate => {
    const code = v.filamentCode || ''
    const exact = code.length >= 5 && words.includes(code.toLowerCase())
    const names = [v.nameEn, v.nameZh].map((s: string) => s.toLowerCase().replace(new RegExp('\\s+', 'g'), ''))
    const textMatch = names.some((s: string) => s.length >= 2 && words.includes(s))
    let distance = Infinity
    v.labColors.forEach((color: LabColor) => {
      distance = Math.min(distance, deltaE2000(target, [color.l, color.a, color.b]))
    })
    // A catalog code remains usable when the center sample lands on a paper label.
    const score = exact ? 1 : Math.exp(-distance / 20) * (textMatch ? 0.99 : 0.67)
    return {
      variant: v, deltaE: distance, score: score, scorePercent: Math.round(score * 100),
      mode: exact || textMatch ? 'FULL_FUSION' : 'COLOR_ONLY',
      reasonKind: exact ? 'EXACT_CODE' : textMatch ? 'FUSION_COLOR' : 'COLOR_ONLY',
      reasonBadge: ''
    }
  })
  return ranked.sort((a: MatchCandidate, b: MatchCandidate) =>
    b.score - a.score).slice(0, 6)
}
