// SPDX-License-Identifier: GPL-3.0-or-later
import { ascii, bytes, check, hex, inRange, join, text, view } from '../../Bytes'
import { NdefRecord, NdefTlvCodec } from '../../io/NtagTagIo'
import { ElegooMaterialCatalog as Catalog } from './ElegooMaterialCatalog'

export enum ElegooFormat {
  CANVAS = 'CANVAS',
  EPC_256 = 'EPC_256'
}

export interface ElegooTagData {
  material: string
  subtype: string
  rgbaHex: string
  nozzleMinC?: number
  nozzleMaxC?: number
  bedMinC?: number
  bedMaxC?: number
  diameterMm?: number
  weightG?: number
  productionDate?: number
  filamentCode?: number
  format?: string
  productionWord?: number
  productionSuffix?: number
}

function word(s: string): number {
  const bcd = ['PLA', 'PETG', 'ABS', 'TPU', 'PA', 'CPE', 'PC', 'PVA', 'ASA'].includes(s)
  let w = 0
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i)
    w = w * 256 + (bcd ? parseInt(c.toString(), 16) : c)
  }
  return w
}

function date(n: number): number | undefined {
  return inRange(n, 1, 9912) && n % 100 >= 1 && n % 100 <= 12 ? n : undefined
}

function field(b: Uint8Array, i: number): string {
  return text(b, i, 4).replace(/^[ \0]+|[ \0]+$/g, '')
}

export class ElegooCodec {
  static encode(d: ElegooTagData): Uint8Array {
    const epc = d.format === ElegooFormat.EPC_256,
      b = new Uint8Array(epc ? 32 : 144),
      v = view(b),
      o = epc ? 0 : 48
    const dia = d.diameterMm ?? 1.75,
      w = d.weightG ?? 1000,
      code = d.filamentCode ?? 0
    const nums: number[] = [
      d.nozzleMinC ?? 0,
      d.nozzleMaxC ?? 0,
      d.bedMinC ?? 0,
      d.bedMaxC ?? 0,
      Math.round(dia * 100),
      w,
      code,
      d.productionWord ?? 54,
      d.productionSuffix ?? 51200
    ]
    check(
      nums.every((x: number) => inRange(x, 0, 65535)) &&
        nums[0] <= nums[1] &&
        nums[2] <= nums[3] &&
        dia >= 0.01 &&
        dia <= 655.35,
      'Elegoo range'
    )
    check(
      /^[!-~]{1,4}$/.test(d.material) &&
        /^[0-9a-fA-F]{8}$/.test(d.rgbaHex) &&
        (d.productionDate === undefined || date(d.productionDate) !== undefined),
      'Invalid Elegoo data'
    )
    b[o] = 54
    v.setUint32(o + 1, 0xeeeeeeee)
    v.setUint16(o + 5, code)
    if (epc) {
      check(
        /^[ -~]{0,4}$/.test(d.subtype) && /ff$/i.test(d.rgbaHex) && !nums[1] && !nums[3],
        'EPC-256 requires RGB and no temperatures'
      )
      b.set(ascii(d.material.padEnd(4) + d.subtype.padEnd(4)), 7)
      b.set(bytes(d.rgbaHex.slice(0, 6)), 15)
      v.setUint16(18, nums[4])
      v.setUint16(20, w)
      v.setUint16(22, d.productionDate ?? 0)
    } else {
      b.set([1, 3, 160, 12, 52])
      b.set(
        NdefTlvCodec.encode([new NdefRecord(1, 'U', join([new Uint8Array([2]), ascii('elegoo.com')]))]),
        5
      )
      const sub = Catalog.subtypeCode(d.material, d.subtype)
      if (sub === undefined) throw new Error('Invalid Elegoo subtype')
      v.setUint32(56, word(d.material))
      v.setUint16(60, sub)
      b.set(bytes(d.rgbaHex), 64)
      for (let i = 0; i < 6; i++) v.setUint16(68 + 2 * i, nums[i])
      v.setUint16(80, d.productionDate ? parseInt(d.productionDate.toString(), 16) : nums[7])
      v.setUint16(82, nums[8])
    }
    return b
  }
  static decode(b: Uint8Array): ElegooTagData | undefined {
    const v = view(b)
    let d: ElegooTagData
    if (b.length >= 32 && b[0] === 54 && v.getUint32(1) === 0xeeeeeeee) {
      const prod = v.getUint16(22)
      if (prod && !date(prod)) return undefined
      d = {
        material: field(b, 7),
        subtype: field(b, 11),
        rgbaHex: hex(b.slice(15, 18)) + 'FF',
        diameterMm: v.getUint16(18) / 100,
        weightG: v.getUint16(20),
        productionDate: date(prod),
        filamentCode: v.getUint16(5),
        format: ElegooFormat.EPC_256
      }
    } else if (b.length >= 84 && b[48] === 54 && v.getUint32(49) === 0xeeeeeeee) {
      const sub = v.getUint16(60),
        m = Catalog.subtypes.get(sub & 65280),
        s = Catalog.subtypes.get(sub)
      if (!m || !s || word(m) !== v.getUint32(56)) return undefined
      const prod = v.getUint16(80),
        ym = date(Number(prod.toString(16)))
      d = {
        material: m,
        subtype: s,
        rgbaHex: hex(b.slice(64, 68)),
        nozzleMinC: v.getUint16(68),
        nozzleMaxC: v.getUint16(70),
        bedMinC: v.getUint16(72),
        bedMaxC: v.getUint16(74),
        diameterMm: v.getUint16(76) / 100,
        weightG: v.getUint16(78),
        productionDate: ym,
        productionWord: ym ? 54 : prod,
        productionSuffix: v.getUint16(82),
        filamentCode: v.getUint16(53),
        format: ElegooFormat.CANVAS
      }
    } else return undefined
    try {
      ElegooCodec.encode(d)
      return d
    } catch {
      return undefined
    }
  }
}
