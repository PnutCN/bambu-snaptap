// SPDX-License-Identifier: GPL-3.0-or-later
import { check, equal, inRange, join, text, view } from '../Bytes'
import type { TagIo } from './MifareTagIo'

export enum NtagChipType {
  UNKNOWN = 0,
  ULTRALIGHT = 48,
  ULTRALIGHT_EV1_128 = 128,
  NTAG213 = 144,
  NTAG215 = 504,
  NTAG216 = 888
}

export function fromVersion(v: Uint8Array): NtagChipType {
  if (v.length === 8 && v[0] === 0 && v[1] === 4 && v[7] === 3) {
    if (v[2] === 4 && v[3] === 2) {
      if (v[6] === 15) return NtagChipType.NTAG213
      if (v[6] === 17) return NtagChipType.NTAG215
      if (v[6] === 19) return NtagChipType.NTAG216
    }
    if (v[2] === 3 && v[6] === 11) return NtagChipType.ULTRALIGHT
    if (v[2] === 3 && v[6] === 14) return NtagChipType.ULTRALIGHT_EV1_128
  }
  return NtagChipType.UNKNOWN
}

export function fromCapabilityContainer(cc: Uint8Array): NtagChipType {
  if (cc.length >= 4 && cc[0] === 225 && (cc[1] & 240) === 16) {
    switch (cc[2]) {
      case 18:
        return NtagChipType.NTAG213
      case 62:
        return NtagChipType.NTAG215
      case 109:
        return NtagChipType.NTAG216
      case 6:
        return NtagChipType.ULTRALIGHT
      case 16:
        return NtagChipType.ULTRALIGHT_EV1_128
    }
  }
  return NtagChipType.UNKNOWN
}

export interface NtagTagIo extends TagIo {
  readMultiplePages(page: number): Promise<Uint8Array>
  writeSinglePage(page: number, data: Uint8Array): Promise<void>
  detectChipType(): Promise<NtagChipType>
}

export class UnsupportedChipError extends Error {
  constructor(message: string) {
    super(message)
  }
}

export class PageTagIo {
  private io: NtagTagIo
  readonly maxUserBytes: number
  constructor(io: NtagTagIo, chip: NtagChipType) {
    if (chip <= 0) throw new UnsupportedChipError('Unsupported NTAG')
    this.io = io
    this.maxUserBytes = chip
  }
  static async open(io: NtagTagIo): Promise<PageTagIo> {
    await io.connect()
    return new PageTagIo(io, await io.detectChipType())
  }
  private async read4(page: number): Promise<Uint8Array> {
    const b = await this.io.readMultiplePages(page)
    check(b.length === 16, 'Short NTAG READ')
    return b
  }
  async readPage(page: number): Promise<Uint8Array> {
    return this.readUser(4, page)
  }
  async writePage(page: number, b: Uint8Array): Promise<void> {
    check(b.length === 4, 'Page length')
    await this.writeVerified(b, page)
  }
  async readUser(n: number = this.maxUserBytes, page: number = 4): Promise<Uint8Array> {
    check(
      inRange(page, 4, 3 + this.maxUserBytes / 4) && inRange(n, 0, this.maxUserBytes - (page - 4) * 4),
      'Tag capacity exceeded'
    )
    const out = new Uint8Array(n)
    for (let i = 0; i < n; i += 16) {
      const first = Math.min(page + i / 4, this.maxUserBytes / 4)
      const skip = (page + i / 4 - first) * 4
      out.set((await this.read4(first)).slice(skip, skip + Math.min(n - i, 16)), i)
    }
    return out
  }
  async writeVerified(data: Uint8Array, page: number = 4, reverse: boolean = true): Promise<void> {
    const end = page + Math.ceil(data.length / 4) - 1
    check(inRange(page, 4, end) && end <= 3 + this.maxUserBytes / 4, 'Tag capacity exceeded')
    const system = await this.read4(2)
    check(system[4] !== 225 || (system[7] & 15) === 0, 'Read-only CC')
    const group = this.maxUserBytes === 128 ? 1 : this.maxUserBytes === 144 ? 2 : 16
    const dynamic =
      end >= 16 && this.maxUserBytes >= 128 ? await this.read4(1 + this.maxUserBytes / 4) : new Uint8Array(16)
    for (let p = page; p <= end; p++) {
      const bit = p < 16 ? p : Math.floor((p - 16) / group)
      const v = p < 16 ? system[2 + (bit >> 3)] : dynamic[12 + (bit >> 3)]
      check((v & (1 << bit % 8)) === 0, 'Locked page ' + p)
    }
    const b = new Uint8Array((end - page + 1) * 4)
    if (!reverse && data.length % 4) b.set(await this.readPage(end), b.length - 4)
    b.set(data)
    for (let i = 0; i < b.length; i += 4) {
      const j = reverse ? b.length - 4 - i : i
      await this.io.writeSinglePage(page + j / 4, b.slice(j, j + 4))
    }
    check(equal(await this.readUser(b.length, page), b), 'Page verification failed')
  }
}

export class NdefRecord {
  tnf: number
  type: string
  payload: Uint8Array
  id: Uint8Array
  constructor(tnf: number, type: string, payload: Uint8Array, id: Uint8Array = new Uint8Array(0)) {
    check(
      inRange(tnf, 0, 5) &&
        type.length <= 255 &&
        id.length <= 255 &&
        (tnf === 0 || tnf === 5) === (type.length === 0) &&
        (tnf !== 0 || id.length + payload.length === 0),
      'Invalid NDEF record'
    )
    this.tnf = tnf
    this.type = type
    this.payload = payload
    this.id = id
  }
}

export class NdefTlvCodec {
  static wrap(msg: Uint8Array): Uint8Array {
    const n = msg.length
    check(n <= 65534, 'NDEF too large')
    return join([new Uint8Array(n < 255 ? [3, n] : [3, 255, n >> 8, n]), msg, new Uint8Array([254])])
  }
  // Return views so Type 5 updates can patch a payload without rewriting adjacent records.
  static unwrap(b: Uint8Array): Uint8Array | undefined {
    let i = 0
    while (i < b.length) {
      const tag = b[i++]
      if (tag === 0) continue
      if (tag === 254) break
      let n = b[i++]
      if (n === 255) {
        n = view(b).getUint16(i)
        i += 2
        check(inRange(n, 255, 65534), 'Invalid extended TLV')
      }
      check(i + n <= b.length, 'Truncated TLV')
      if (tag === 3) return b.subarray(i, i + n)
      i += n
    }
    return undefined
  }
  static encodeMime(type: string, payload: Uint8Array): Uint8Array {
    return NdefTlvCodec.encode([new NdefRecord(2, type, payload)])
  }
  static encode(records: NdefRecord[]): Uint8Array {
    return NdefTlvCodec.wrap(NdefTlvCodec.encodeMessage(records))
  }
  static encodeMessage(records: NdefRecord[]): Uint8Array {
    check(records.length > 0, 'Empty NDEF')
    const parts: Uint8Array[] = []
    for (let i = 0; i < records.length; i++) {
      const r = records[i],
        n = r.payload.length
      const flags =
        r.tnf |
        (i === 0 ? 128 : 0) |
        (i === records.length - 1 ? 64 : 0) |
        (n <= 255 ? 16 : 0) |
        (r.id.length ? 8 : 0)
      const h: number[] = [flags, r.type.length]
      if (n > 255) h.push(n >>> 24, n >>> 16, n >>> 8)
      h.push(n)
      if (r.id.length) h.push(r.id.length)
      const name = new Uint8Array(r.type.length)
      for (let j = 0; j < name.length; j++) {
        check(r.type.charCodeAt(j) <= 255, 'NDEF type')
        name[j] = r.type.charCodeAt(j)
      }
      parts.push(new Uint8Array(h), name, r.id, r.payload)
    }
    return join(parts)
  }
  static decode(b: Uint8Array): NdefRecord[] {
    const msg = NdefTlvCodec.unwrap(b)
    return msg && msg.length ? NdefTlvCodec.decodeMessage(msg) : []
  }
  static decodeMessage(b: Uint8Array): NdefRecord[] {
    const records: NdefRecord[] = []
    let i = 0
    while (i < b.length) {
      const f = b[i++],
        t = b[i++]
      check(
        ((f & 128) !== 0) === (records.length === 0) && (f & 32) === 0 && (f & 15) !== 8,
        'Invalid NDEF flags'
      )
      const n = f & 16 ? b[i] : view(b).getUint32(i)
      i += f & 16 ? 1 : 4
      const k = f & 8 ? b[i++] : 0
      check(i + t + k + n <= b.length, 'Truncated NDEF')
      const type = text(b, i, t)
      i += t
      const id = b.slice(i, i + k)
      i += k
      records.push(new NdefRecord(f & 7, type, b.subarray(i, i + n), id))
      i += n
      check(((f & 64) !== 0) === (i === b.length), 'Invalid ME flag')
    }
    check(records.length > 0, 'Missing NDEF')
    return records
  }
  static find(msg: Uint8Array, mime: string, allowText: boolean = false): NdefRecord {
    const records = NdefTlvCodec.decodeMessage(msg)
    const r =
      records.find((item: NdefRecord) => item.tnf === 2 && item.type.toLowerCase() === mime.toLowerCase()) ??
      records.find((item: NdefRecord) => allowText && item.tnf === 1 && item.type === 'T')
    if (!r) throw new Error('Missing ' + mime)
    return r
  }
}
