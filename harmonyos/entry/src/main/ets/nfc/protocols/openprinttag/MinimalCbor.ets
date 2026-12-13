// SPDX-License-Identifier: GPL-3.0-or-later
import { check, decodeUtf8, inRange, join, utf8, view } from '../../Bytes'

export type CborKey = number | string | bigint
export interface CborMap extends Map<CborKey, CborValue> {}
export type CborValue = CborKey | boolean | null | Uint8Array | CborValue[] | CborMap | Tagged | Float32
export class Tagged {
  tag: number | bigint
  value: CborValue
  constructor(tag: number | bigint, value: CborValue) {
    this.tag = tag
    this.value = value
  }
}

export class Float32 {
  value: number
  constructor(value: number) {
    this.value = value
  }
}

function head(major: number, n: number | bigint): Uint8Array {
  const x = BigInt(n)
  check(x >= 0n && x <= 0xffffffffffffffffn, 'CBOR range')
  if (x < 24n) return new Uint8Array([major * 32 + Number(x)])
  const ai = x <= 255n ? 24 : x <= 65535n ? 25 : x <= 4294967295n ? 26 : 27
  const out = new Uint8Array(1 + (1 << (ai - 24)))
  out[0] = major * 32 + ai
  let v = x
  for (let i = out.length - 1; i > 0; i--) {
    out[i] = Number(v & 255n)
    v >>= 8n
  }
  return out
}

function encode(value: CborValue, depth: number): Uint8Array {
  check(depth <= 32, 'CBOR nesting limit')
  if (value === null) return new Uint8Array([246])
  if (typeof value === 'boolean') return new Uint8Array([value ? 245 : 244])
  if (typeof value === 'bigint') return value < 0n ? head(1, -1n - value) : head(0, value)
  if (typeof value === 'number') {
    if (Number.isSafeInteger(value) && (value !== 0 || 1 / value !== -Infinity))
      return value < 0 ? head(1, -1 - value) : head(0, value)
    const b = new Uint8Array(9)
    b[0] = 251
    view(b).setFloat64(1, value)
    return b
  }
  if (value instanceof Float32) {
    const b = new Uint8Array(5)
    b[0] = 250
    view(b).setFloat32(1, value.value)
    return b
  }
  if (typeof value === 'string') {
    const b = utf8(value)
    return join([head(3, b.length), b])
  }
  if (value instanceof Uint8Array) return join([head(2, value.length), value])
  if (value instanceof Tagged) return join([head(6, value.tag), encode(value.value, depth + 1)])
  const parts: Uint8Array[] = []
  if (Array.isArray(value)) {
    parts.push(head(4, value.length))
    for (const item of value) parts.push(encode(item, depth + 1))
  } else {
    parts.push(head(5, value.size))
    value.forEach((item: CborValue, k: CborKey) => {
      parts.push(encode(k, depth + 1), encode(item, depth + 1))
    })
  }
  return join(parts)
}

export class CborReader {
  pos: number
  private b: Uint8Array
  private end: number
  constructor(b: Uint8Array, start: number = 0, end: number = b.length) {
    check(inRange(start, 0, end) && inRange(end, start, b.length), 'CBOR range')
    this.b = b
    this.pos = start
    this.end = end
  }
  private peek(): number {
    check(this.pos < this.end, 'Truncated CBOR')
    return this.b[this.pos]
  }
  private take(n: number): Uint8Array {
    check(inRange(n, 0, this.end - this.pos), 'Truncated CBOR')
    this.pos += n
    return this.b.slice(this.pos - n, this.pos)
  }
  private argument(ai: number): number | bigint {
    if (ai < 24) return ai
    check(ai <= 27, 'Invalid CBOR length')
    const b = this.take(1 << (ai - 24))
    let v = 0n
    for (let i = 0; i < b.length; i++) v = (v << 8n) + BigInt(b[i])
    return v <= 9007199254740991n ? Number(v) : v
  }
  private items(ai: number, consume: () => void): void {
    if (ai === 31) {
      while (this.peek() !== 255) consume()
      this.pos++
    } else {
      const n = Number(this.argument(ai))
      check(n <= this.end - this.pos, 'Invalid item count')
      for (let i = 0; i < n; i++) consume()
    }
  }
  read(depth: number = 0): CborValue {
    check(depth <= 32, 'CBOR nesting limit')
    const first = this.peek(),
      m = first >> 5,
      ai = first & 31
    this.pos++
    if (m === 0 || m === 1) {
      const n = this.argument(ai)
      if (m === 0) return n
      return typeof n === 'bigint' || n === Number.MAX_SAFE_INTEGER ? -1n - BigInt(n) : -1 - n
    }
    if (m === 2 || m === 3) {
      const parts: Uint8Array[] = []
      if (ai === 31) {
        this.items(ai, () => {
          const h = this.peek()
          this.pos++
          check(h >> 5 === m && (h & 31) !== 31, 'Invalid string chunk')
          const b = this.take(Number(this.argument(h & 31)))
          if (m === 3) decodeUtf8(b)
          parts.push(b)
        })
      } else parts.push(this.take(Number(this.argument(ai))))
      const b = join(parts)
      return m === 2 ? b : decodeUtf8(b)
    }
    if (m === 4) {
      const arr: CborValue[] = []
      this.items(ai, () => {
        arr.push(this.read(depth + 1))
      })
      return arr
    }
    if (m === 5) {
      const map: CborMap = new Map<CborKey, CborValue>()
      this.items(ai, () => {
        const k = this.read(depth + 1)
        if (typeof k !== 'number' && typeof k !== 'string' && typeof k !== 'bigint')
          throw new Error('Invalid CBOR map key')
        check(!map.has(k), 'Duplicate CBOR key')
        map.set(k, this.read(depth + 1))
      })
      return map
    }
    if (m === 6) return new Tagged(this.argument(ai), this.read(depth + 1))
    if (ai === 20 || ai === 21) return ai === 21
    if (ai === 22) return null
    if (ai === 26) return view(this.take(4)).getFloat32(0)
    if (ai === 27) return view(this.take(8)).getFloat64(0)
    if (ai === 25) {
      const bits = view(this.take(2)).getUint16(0),
        exp = (bits >> 10) & 31,
        frac = bits & 1023
      const x =
        exp === 0
          ? frac * Math.pow(2, -24)
          : exp === 31
            ? frac
              ? NaN
              : Infinity
            : (1024 + frac) * Math.pow(2, exp - 25)
      return bits & 32768 ? -x : x
    }
    throw new Error('Unsupported CBOR value')
  }
  // Copy all unrelated entries verbatim, including non-canonical numeric widths.
  replaceMapValue(key: number, value: CborValue): Uint8Array {
    const first = this.peek(),
      ai = first & 31
    this.pos++
    check(first >> 5 === 5, 'Missing CBOR map')
    const parts: Uint8Array[] = []
    let found = false,
      count = 0
    this.items(ai, () => {
      const start = this.pos,
        k = this.read(1),
        offset = this.pos
      this.read(1)
      if (k === key) {
        check(!found, 'Duplicate CBOR key')
        parts.push(this.b.slice(start, offset), encode(value, 1))
        found = true
      } else parts.push(this.b.slice(start, this.pos))
      count++
    })
    if (!found) {
      parts.push(encode(key, 1), encode(value, 1))
      count++
    }
    parts.unshift(ai === 31 ? new Uint8Array([191]) : head(5, count))
    if (ai === 31) parts.push(new Uint8Array([255]))
    return join(parts)
  }
}

export class MinimalCbor {
  static encode(value: CborValue): Uint8Array {
    return encode(value, 0)
  }
  static decode(bytes: Uint8Array): CborValue {
    const reader = new CborReader(bytes),
      result = reader.read()
    check(reader.pos === bytes.length, 'Trailing CBOR data')
    return result
  }
}
