// SPDX-License-Identifier: GPL-3.0-or-later
import { check, bytes, hex, inRange, utf8, decodeUtf8, view } from '../../Bytes'
import { NdefTlvCodec, NdefRecord } from '../../io/NtagTagIo'

export interface OpenTag3DData {
  material: string
  manufacturer: string
  primaryRgbaHex: string
  density: number
  weightG: number
  printTempC: number
  bedTempC: number
  version?: number
  modifiers?: string
  colorName?: string
  secondaryRgbaHex?: string[]
  diameterMm?: number
  minHotendC?: number
  maxHotendC?: number
  chamberTempC?: number
  minBedC?: number
  maxBedC?: number
  transmissionDistance?: number
}

function putText(b: Uint8Array, i: number, n: number, s: string): void {
  const t = utf8(s)
  check(t.length <= n && !t.includes(0), 'OpenTag3D text')
  b.set(t, i)
}

function field(b: Uint8Array, i: number, n: number): string {
  return decodeUtf8(b.slice(i, i + n)).replace(/[ \0]+$/, '')
}

export class OpenTag3DCodec {
  static readonly MIME: string = 'application/opentag3d'
  static encodePayload(d: OpenTag3DData): Uint8Array {
    const b = new Uint8Array(224),
      v = view(b),
      dia = d.diameterMm ?? 1.75,
      version = d.version ?? 2004,
      td = d.transmissionDistance ?? 0
    check(
      inRange(version, 1000, 2999) &&
        d.material.trim().length > 0 &&
        d.manufacturer.trim().length > 0 &&
        inRange(d.weightG, 1, 65535) &&
        dia >= 0.001 &&
        dia <= 65.535 &&
        d.density >= 0.001 &&
        d.density <= 65.535 &&
        d.printTempC > 0 &&
        td >= 0 &&
        td <= 25.5,
      'OpenTag3D range'
    )
    check(
      (!d.maxHotendC || (d.minHotendC ?? 0) <= d.maxHotendC) && (!d.maxBedC || (d.minBedC ?? 0) <= d.maxBedC),
      'Temperature range'
    )
    v.setUint16(0, version)
    putText(b, 2, 5, d.material)
    putText(b, 7, 5, d.modifiers ?? '')
    putText(b, 12, 16, d.manufacturer)
    putText(b, 28, 32, d.colorName ?? '')
    const colors: string[] = [d.primaryRgbaHex].concat(d.secondaryRgbaHex ?? [])
    check(colors.length <= 4, 'Too many colors')
    for (let i = 0; i < colors.length; i++) {
      check(/^[0-9a-fA-F]{8}$/.test(colors[i]), 'Invalid RGBA')
      b.set(bytes(colors[i]), 60 + i * 4)
    }
    v.setUint16(140, Math.round(dia * 1000))
    const temps: number[] = [
      d.printTempC,
      d.minHotendC ?? 0,
      d.maxHotendC ?? 0,
      d.chamberTempC ?? 0,
      d.bedTempC,
      d.minBedC ?? 0,
      d.maxBedC ?? 0
    ]
    for (let i = 0; i < temps.length; i++) {
      check(inRange(temps[i], 0, 1275), 'Invalid temperature')
      b[144 + i] = Math.round(temps[i] / 5)
    }
    v.setUint16(156, Math.round(d.density * 1000))
    v.setUint16(158, d.weightG)
    b[167] = Math.round(td * 10)
    return b
  }
  static decodePayload(raw: Uint8Array): OpenTag3DData {
    check(raw.length >= 160, 'Truncated OpenTag3D')
    const b = new Uint8Array(224),
      v = view(b)
    b.set(raw.subarray(0, 224))
    const colors: string[] = []
    for (let i = 64; i <= 72; i += 4) colors.push(hex(b.slice(i, i + 4)))
    while (colors[colors.length - 1] === '00000000') colors.pop()
    const d: OpenTag3DData = {
      version: v.getUint16(0),
      material: field(b, 2, 5),
      modifiers: field(b, 7, 5),
      manufacturer: field(b, 12, 16),
      colorName: field(b, 28, 32),
      primaryRgbaHex: hex(b.slice(60, 64)),
      secondaryRgbaHex: colors,
      diameterMm: v.getUint16(140) / 1000,
      printTempC: b[144] * 5,
      minHotendC: b[145] * 5,
      maxHotendC: b[146] * 5,
      chamberTempC: b[147] * 5,
      bedTempC: b[148] * 5,
      minBedC: b[149] * 5,
      maxBedC: b[150] * 5,
      density: v.getUint16(156) / 1000,
      weightG: v.getUint16(158),
      transmissionDistance: b[167] / 10
    }
    OpenTag3DCodec.encodePayload(d)
    return d
  }
  static encodeNdef(d: OpenTag3DData): Uint8Array {
    return NdefTlvCodec.encodeMessage([new NdefRecord(2, OpenTag3DCodec.MIME, OpenTag3DCodec.encodePayload(d))])
  }
  static decodeNdef(b: Uint8Array): OpenTag3DData {
    return OpenTag3DCodec.decodePayload(NdefTlvCodec.find(b, OpenTag3DCodec.MIME).payload)
  }
  static encodeTlv(d: OpenTag3DData): Uint8Array {
    return NdefTlvCodec.wrap(OpenTag3DCodec.encodeNdef(d))
  }
  static decodeTlv(b: Uint8Array): OpenTag3DData {
    return OpenTag3DCodec.decodeNdef(NdefTlvCodec.unwrap(b) ?? new Uint8Array(0))
  }
}
