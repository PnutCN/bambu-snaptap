// SPDX-License-Identifier: GPL-3.0-or-later
import { check, utf8, decodeUtf8, join, view } from '../../Bytes'
import { NdefTlvCodec, NdefRecord } from '../../io/NtagTagIo'

export interface OpenSpoolData {
  type: string
  colorHex: string
  brand: string
  minTemp: number
  maxTemp: number
}
interface SpoolJson {
  protocol: string
  version: string
  type: string
  color_hex: string
  brand: string
  min_temp: string | number
  max_temp: string | number
}

function temperature(x: string | number): number {
  check(
    (typeof x === 'string' || typeof x === 'number') && /^[+]?\d+$/.test(x.toString()),
    'Invalid temperature'
  )
  return Number(x)
}

function validate(d: OpenSpoolData): void {
  check(
    typeof d.type === 'string' &&
      d.type.trim().length > 0 &&
      typeof d.brand === 'string' &&
      d.brand.trim().length > 0 &&
      typeof d.colorHex === 'string' &&
      /^[0-9a-fA-F]{6}$/.test(d.colorHex) &&
      Number.isInteger(d.minTemp) &&
      Number.isInteger(d.maxTemp) &&
      d.minTemp >= 0 &&
      d.maxTemp >= d.minTemp &&
      d.maxTemp <= 2147483647,
    'Invalid OpenSpool fields'
  )
}

function parse(s: string): OpenSpoolData {
  const j = JSON.parse(s) as SpoolJson
  check(j.protocol === 'openspool' && j.version === '1.0', 'Unsupported OpenSpool')
  const d: OpenSpoolData = {
    type: j.type,
    colorHex: j.color_hex,
    brand: j.brand,
    minTemp: temperature(j.min_temp),
    maxTemp: temperature(j.max_temp)
  }
  validate(d)
  return d
}

export class OpenSpoolCodec {
  static readonly MIME: string = 'application/json'
  static encodePayload(d: OpenSpoolData): Uint8Array {
    validate(d)
    const j: SpoolJson = {
      protocol: 'openspool',
      version: '1.0',
      type: d.type,
      color_hex: d.colorHex,
      brand: d.brand,
      min_temp: d.minTemp.toString(),
      max_temp: d.maxTemp.toString()
    }
    return utf8(JSON.stringify(j))
  }
  static decodePayload(b: Uint8Array): OpenSpoolData {
    return parse(decodeUtf8(b))
  }
  static encodeNdef(d: OpenSpoolData, text: boolean = false): Uint8Array {
    const p = OpenSpoolCodec.encodePayload(d)
    return NdefTlvCodec.encodeMessage([
      text
        ? new NdefRecord(1, 'T', join([new Uint8Array([2, 101, 110]), p]))
        : new NdefRecord(2, OpenSpoolCodec.MIME, p)
    ])
  }
  static decodeNdef(b: Uint8Array): OpenSpoolData {
    const r = NdefTlvCodec.find(b, OpenSpoolCodec.MIME, true),
      p = r.payload
    if (r.tnf === 2) return OpenSpoolCodec.decodePayload(p)
    const i = 1 + (p[0] & 63)
    check(!(p[0] & 64) && i < p.length, 'Invalid text record')
    if (!(p[0] & 128)) return OpenSpoolCodec.decodePayload(p.slice(i))
    const dv = view(p),
      bom = dv.getUint16(i)
    let s = ''
    for (let j = i + (bom === 65534 || bom === 65279 ? 2 : 0); j < p.length; j += 2)
      s += String.fromCharCode(dv.getUint16(j, bom === 65534))
    utf8(s)
    return parse(s)
  }
  static encodeTlv(d: OpenSpoolData, text: boolean = false): Uint8Array {
    return NdefTlvCodec.wrap(OpenSpoolCodec.encodeNdef(d, text))
  }
  static decodeTlv(b: Uint8Array): OpenSpoolData {
    return OpenSpoolCodec.decodeNdef(NdefTlvCodec.unwrap(b) ?? new Uint8Array(0))
  }
}
