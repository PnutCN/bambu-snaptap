// SPDX-License-Identifier: GPL-3.0-or-later
import { rgba } from '../../Bytes'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { baseMaterial } from '../Profile'
import type { ElegooTagData } from './ElegooCodec'

const families: string[][] = [
  [
    'PLA',
    'PLA+',
    'PLA Pro',
    'PLA Silk',
    'PLA-CF',
    'PLA Carbon',
    'PLA Matte',
    'PLA Fluo',
    'PLA Wood',
    'PLA Basic',
    'RAPID PLA+',
    'PLA Marble',
    'PLA Galaxy',
    'PLA Red Copper',
    'PLA Sparkle'
  ],
  ['PETG', 'PETG-CF', 'PETG-GF', 'PETG Pro', 'PETG Translucent', 'RAPID PETG'],
  ['ABS', 'ABS-GF'],
  ['TPU', 'TPU 95A', 'RAPID TPU 95A'],
  ['PA', 'PA-CF', '', 'PAHT-CF', 'PA6', 'PA6-CF', 'PA12', 'PA12-CF'],
  ['CPE'],
  ['PC', 'PCTG', 'PC-FR'],
  ['PVA'],
  ['ASA'],
  ['BVOH'],
  ['EVA'],
  ['HIPS'],
  ['PP', 'PP-CF', 'PP-GF'],
  ['PPA', 'PPA-CF', 'PPA-GF'],
  ['PPS', '', 'PPS-CF']
]

function build(): Map<number, string> {
  const m = new Map<number, string>()
  for (let i = 0; i < families.length; i++)
    for (let j = 0; j < families[i].length; j++) if (families[i][j]) m.set(i * 256 + j, families[i][j])
  return m
}

export class ElegooMaterialCatalog {
  static readonly subtypes: Map<number, string> = build()
  static subtypeCode(material: string, subtype: string): number | undefined {
    const i = families.findIndex((row: string[]) => row[0] === material)
    if (i < 0 || !subtype) return undefined
    const j = families[i].findIndex((s: string) => s.toUpperCase() === subtype.toUpperCase())
    return j >= 0 ? i * 256 + j : undefined
  }
  static fromVariant(v: FilamentWriteProfile, weight: number = v.defaultWeightG): ElegooTagData {
    const n = v.material.toUpperCase().replace(/-/g, ' '),
      base = baseMaterial(v.material)
    const m = base === 'PCTG' ? 'PC' : /^(PAHT|PA6|PA12)$/.test(base) ? 'PA' : base
    const row = families.find((r: string[]) => r[0] === m)
    const rapid = /RAPID|HIGH SPEED| HF$/.test(n)
    const name =
      n.endsWith(' CF') || n.endsWith(' GF')
        ? n
        : rapid && m === 'PLA'
          ? 'RAPID PLA+'
          : rapid && m === 'PETG'
            ? 'RAPID PETG'
            : rapid && m === 'TPU' && n.includes('95A')
              ? 'RAPID TPU 95A'
              : n.includes('SILK')
                ? m + ' SILK'
                : n.includes('GLOW')
                  ? m + ' FLUO'
                  : /TOUGH|PLUS/.test(n)
                    ? m + '+'
                    : n
    const data: ElegooTagData = {
      material: m,
      subtype: row?.find((s: string) => s.replace(/-/g, ' ').toUpperCase() === name) ?? m,
      rgbaHex: rgba(v.primaryRgbaHex),
      diameterMm: v.diameterMm,
      weightG: weight
    }
    if (!row) {
      data.material = m.replace(/[^A-Z0-9]/g, '').slice(0, 4) || 'UNKN'
      data.subtype = n.endsWith(' CF') ? 'CF' : ''
      data.rgbaHex = data.rgbaHex.slice(0, 6) + 'FF'
      data.format = 'EPC_256'
    } else {
      data.nozzleMinC = v.nozzleTempMinC
      data.nozzleMaxC = v.nozzleTempMaxC
      data.bedMinC = v.bedTempC
      data.bedMaxC = v.bedTempC
    }
    return data
  }
}
