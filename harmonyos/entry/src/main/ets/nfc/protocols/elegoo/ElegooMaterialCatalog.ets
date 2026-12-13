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
    const n = v.material.toUpperCase().replace(/-/g, ' ')
    const base = baseMaterial(v.category || v.material)
    const m = n.startsWith('PPA') ? 'PPA' : n.startsWith('PVA') ? 'PVA' : n.startsWith('PCTG') ? 'PC' :
      n.startsWith('RAPID ') ? baseMaterial(n) : base === 'SUPP' ? 'SUPPORT' : base
    const row = families.find((r: string[]) => r[0] === m)
    const rapid = /RAPID|HIGH SPEED| HF$/.test(n)
    const finish = v.finish
    let name = n
    if (finish === 'cf' || n.endsWith(' CF')) {
      name = (n.startsWith('PAHT') ? 'PAHT' : n.startsWith('PA6') ? 'PA6' : n.startsWith('PA12') ? 'PA12' : m) + ' CF'
    } else if (finish === 'gf' || n.endsWith(' GF')) name = m + ' GF'
    else if (rapid && m === 'PLA') name = 'RAPID PLA+'
    else if (rapid && m === 'PETG') name = 'RAPID PETG'
    else if (rapid && m === 'TPU' && n.includes('95A')) name = 'RAPID TPU 95A'
    else if (finish === 'silk' || n.includes('SILK')) name = m + ' SILK'
    else if (finish === 'glow' || n.includes('GLOW')) name = m + ' FLUO'
    else if (finish === 'tough' || n.includes('PLUS') || v.category === 'PLA+') name = m + '+'
    else if (finish === 'translucent' || v.colorType === 'clear' || v.colorType === 'translucent' ||
      !rgba(v.primaryRgbaHex).endsWith('FF')) name = m + ' TRANSLUCENT'
    else if (['matte', 'marble', 'wood', 'galaxy', 'sparkle'].includes(finish)) name = m + ' ' + finish.toUpperCase()
    const data: ElegooTagData = {
      material: m,
      subtype: row?.find((s: string) => s.replace(/-/g, ' ').toUpperCase() === name) ?? m,
      rgbaHex: rgba(v.primaryRgbaHex),
      diameterMm: v.diameterMm,
      weightG: weight
    }
    if (!row) {
      data.material = m.replace(/[^A-Z0-9]/g, '').slice(0, 4) || 'UNKN'
      data.subtype = finish === 'cf' ? 'CF' : ''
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
