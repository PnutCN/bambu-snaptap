// SPDX-License-Identifier: GPL-3.0-or-later
import { check, join, hex } from '../../Bytes'

const K: number[] = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98,
  0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786,
  0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8,
  0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
  0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819,
  0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a,
  0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
  0xc67178f2
]

function rot(x: number, n: number): number {
  return (x >>> n) | (x << (32 - n))
}

export function sha256(data: Uint8Array): Uint8Array {
  const pad = new Uint8Array(Math.ceil((data.length + 9) / 64) * 64)
  pad.set(data)
  pad[data.length] = 128
  const dv = new DataView(pad.buffer)
  dv.setUint32(pad.length - 8, Math.floor(data.length / 0x20000000))
  dv.setUint32(pad.length - 4, data.length * 8)
  const state = new Uint32Array([
    0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
  ])
  const w = new Uint32Array(64)
  for (let off = 0; off < pad.length; off += 64) {
    for (let i = 0; i < 16; i++) w[i] = dv.getUint32(off + 4 * i)
    for (let i = 16; i < 64; i++) {
      const x = w[i - 15],
        y = w[i - 2]
      w[i] =
        w[i - 16] + (rot(x, 7) ^ rot(x, 18) ^ (x >>> 3)) + w[i - 7] + (rot(y, 17) ^ rot(y, 19) ^ (y >>> 10))
    }
    let a = state[0],
      b = state[1],
      c = state[2],
      d = state[3],
      e = state[4],
      f = state[5],
      g = state[6],
      h = state[7]
    for (let i = 0; i < 64; i++) {
      const t = h + (rot(e, 6) ^ rot(e, 11) ^ rot(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i]
      const u = (rot(a, 2) ^ rot(a, 13) ^ rot(a, 22)) + ((a & b) ^ (a & c) ^ (b & c))
      h = g
      g = f
      f = e
      e = (d + t) >>> 0
      d = c
      c = b
      b = a
      a = (t + u) >>> 0
    }
    const v: number[] = [a, b, c, d, e, f, g, h]
    for (let i = 0; i < 8; i++) state[i] += v[i]
  }
  for (let i = 0; i < 8; i++) dv.setUint32(i * 4, state[i])
  return pad.slice(0, 32)
}

export function hmacSha256(key: Uint8Array, data: Uint8Array): Uint8Array {
  const k = key.length > 64 ? sha256(key) : key
  const inner = new Uint8Array(64).fill(0x36),
    outer = new Uint8Array(64).fill(0x5c)
  for (let i = 0; i < k.length; i++) {
    inner[i] ^= k[i]
    outer[i] ^= k[i]
  }
  return sha256(join([outer, sha256(join([inner, data]))]))
}

export function hkdfSha256(ikm: Uint8Array, salt: Uint8Array, info: Uint8Array, length: number): Uint8Array {
  check(Number.isInteger(length) && length >= 0 && length <= 255 * 32, 'Invalid HKDF length')
  const prk = hmacSha256(salt, ikm),
    out = new Uint8Array(length)
  let t: Uint8Array = new Uint8Array(0)
  for (let i = 0; i < length; i += 32) {
    t = hmacSha256(prk, join([t, info, new Uint8Array([1 + i / 32])]))
    out.set(t.slice(0, length - i), i)
  }
  return out
}

export class DerivedKeySet {
  readonly uidHex: string
  private a: Uint8Array
  private b: Uint8Array
  constructor(uid: Uint8Array, a: Uint8Array, b: Uint8Array) {
    check(uid.length === 4 && a.length === 96 && b.length === 96, 'Invalid key set')
    this.uidHex = hex(uid)
    this.a = a
    this.b = b
  }
  keyA(s: number): Uint8Array {
    return this.a.slice(s * 6, s * 6 + 6)
  }
  keyB(s: number): Uint8Array {
    return this.b.slice(s * 6, s * 6 + 6)
  }
}
// FIPS 197, state stored column-major. Compute S-boxes once in GF(2^8).
function mul(x: number, y: number): number {
  let z = 0
  while (y > 0) {
    if (y & 1) z ^= x
    x = (x << 1) ^ (x & 128 ? 0x11b : 0)
    y >>>= 1
  }
  return z
}

const S = new Uint8Array(256),
  INV = new Uint8Array(256)
for (let i = 0; i < 256; i++) {
  let p = 1
  for (let j = 7; j >= 0; j--) {
    p = mul(p, p)
    if (j > 0) p = mul(p, i)
  }
  const x = p | (p << 8)
  S[i] = p ^ (x >> 7) ^ (x >> 6) ^ (x >> 5) ^ (x >> 4) ^ 0x63
  INV[S[i]] = i
}

function schedule(key: Uint8Array): Uint8Array {
  check(key.length === 16, 'AES-128 needs 16 key bytes')
  const k = new Uint8Array(176)
  k.set(key)
  let rc = 1
  for (let i = 16; i < 176; i += 4) {
    for (let j = 0; j < 4; j++) {
      const v = i % 16 === 0 ? S[k[i - 4 + ((j + 1) % 4)]] ^ (j === 0 ? rc : 0) : k[i - 4 + j]
      k[i + j] = k[i + j - 16] ^ v
    }
    if (i % 16 === 0) rc = mul(rc, 2)
  }
  return k
}

function mix(a: Uint8Array, inverse: boolean): void {
  const factors: number[] = inverse ? [14, 11, 13, 9] : [2, 3, 1, 1]
  const src = a.slice()
  for (let i = 0; i < 16; i++) {
    let v = 0
    for (let j = 0; j < 4; j++) v ^= mul(src[(i & 12) + ((i + j) & 3)], factors[j])
    a[i] = v
  }
}

function addKey(a: Uint8Array, k: Uint8Array, r: number): void {
  for (let i = 0; i < 16; i++) a[i] ^= k[16 * r + i]
}

function ecb(key: Uint8Array, data: Uint8Array, inverse: boolean): Uint8Array {
  check(data.length % 16 === 0, 'AES requires whole blocks')
  const k = schedule(key),
    out = data.slice()
  for (let i = 0; i < out.length; i += 16) {
    const a = out.subarray(i, i + 16)
    addKey(a, k, inverse ? 10 : 0)
    for (let r = 1; r <= 10; r++) {
      const src = a.slice()
      for (let j = 0; j < 16; j++) {
        const x = src[(j + (inverse ? 12 : 4) * (j % 4)) % 16]
        a[j] = inverse ? INV[x] : S[x]
      }
      if (!inverse && r !== 10) mix(a, false)
      addKey(a, k, inverse ? 10 - r : r)
      if (inverse && r !== 10) mix(a, true)
    }
  }
  return out
}

export function aes128EcbEncrypt(key: Uint8Array, data: Uint8Array): Uint8Array {
  return ecb(key, data, false)
}

export function aes128EcbDecrypt(key: Uint8Array, data: Uint8Array): Uint8Array {
  return ecb(key, data, true)
}
