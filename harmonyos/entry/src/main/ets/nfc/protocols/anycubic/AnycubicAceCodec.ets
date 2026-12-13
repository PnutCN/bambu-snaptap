// SPDX-License-Identifier: GPL-3.0-or-later
import { ascii, bytes, check, hex, inRange, text, view } from '../../Bytes'

export interface AnycubicTagData {
  sku: string
  material: string
  rgbaHex: string
  nozzleMinC: number
  nozzleMaxC: number
  bedMinC: number
  bedMaxC: number
  diameterMm?: number
  weightG?: number
  lengthM?: number
  brand?: string
}

function field(b: Uint8Array, i: number): string {
  return text(b, i, 20).split('\0')[0].trimEnd()
}

export class AnycubicAceCodec {
  static readonly BYTE_COUNT: number = 144
  static encode(d: AnycubicTagData): Uint8Array {
    const b = new Uint8Array(144),
      v = view(b)
    const brand = d.brand ?? 'AC',
      dia = d.diameterMm ?? 1.75,
      w = d.weightG ?? 1000
    check(
      brand.trim().length > 0 &&
        d.material.trim().length > 0 &&
        /^[0-9a-fA-F]{8}$/.test(d.rgbaHex) &&
        dia >= 0.01 &&
        dia <= 655.35,
      'Invalid ACE data'
    )
    b.set([123, 0, 101, 0])
    const fields: string[] = [d.sku, brand, d.material]
    for (let i = 0; i < 3; i++) {
      check(/^[ -~]{0,20}$/.test(fields[i]), 'ACE field length')
      b.set(ascii(fields[i]), 4 + 20 * i)
    }
    b.set(bytes(d.rgbaHex).reverse(), 64)
    const vals: number[] = [
      d.nozzleMinC,
      d.nozzleMaxC,
      d.bedMinC,
      d.bedMaxC,
      Math.round(dia * 100),
      d.lengthM ?? Math.floor((w * 330) / 1000),
      w
    ]
    check(
      vals.every((n: number) => inRange(n, 0, 65535)) && vals[0] <= vals[1] && vals[2] <= vals[3],
      'ACE range'
    )
    for (let i = 0; i < vals.length; i++) v.setUint16((i < 2 ? 80 : 96) + 2 * i, vals[i], true)
    return b
  }
  static decode(b: Uint8Array): AnycubicTagData | undefined {
    if (b.length < 144 || hex(b.slice(0, 4)) !== '7B006500') return undefined
    const v = view(b),
      u = (i: number): number => v.getUint16(i, true)
    const d: AnycubicTagData = {
      sku: field(b, 4),
      brand: field(b, 24),
      material: field(b, 44),
      rgbaHex: hex(b.slice(64, 68).reverse()),
      nozzleMinC: u(80),
      nozzleMaxC: u(82),
      bedMinC: u(100),
      bedMaxC: u(102),
      diameterMm: u(104) / 100,
      lengthM: u(106),
      weightG: u(108)
    }
    try {
      AnycubicAceCodec.encode(d)
      return d
    } catch {
      return undefined
    }
  }
}
