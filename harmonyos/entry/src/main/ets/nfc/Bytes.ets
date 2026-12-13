// SPDX-License-Identifier: GPL-3.0-or-later
export function check(ok: boolean, message: string): void {
  if (!ok) throw new Error(message)
}

export function inRange(n: number, min: number, max: number): boolean {
  return Number.isInteger(n) && n >= min && n <= max
}

export function hex(b: Uint8Array): string {
  let s = ''
  for (let i = 0; i < b.length; i++) s += b[i].toString(16).padStart(2, '0')
  return s.toUpperCase()
}

export function bytes(s: string): Uint8Array {
  const t = s.replace(/[\s:]/g, '')
  check(/^([0-9a-fA-F]{2})*$/.test(t), 'Invalid hex')
  const b = new Uint8Array(t.length / 2)
  for (let i = 0; i < b.length; i++) b[i] = parseInt(t.slice(i * 2, i * 2 + 2), 16)
  return b
}

export function rgba(s: string): string {
  const t = s.replace(/^#/, '').toUpperCase()
  check(/^[0-9A-F]{6}([0-9A-F]{2})?$/.test(t), 'Invalid RGB(A)')
  return t.length === 6 ? t + 'FF' : t
}

export function equal(a: Uint8Array, b: Uint8Array): boolean {
  return a.length === b.length && a.every((v: number, i: number) => v === b[i])
}

export function blank(a: Uint8Array): boolean {
  return a.every((v: number) => v === 0) || a.every((v: number) => v === 255)
}

export function join(parts: Uint8Array[]): Uint8Array {
  let n = 0
  for (const p of parts) n += p.length
  const b = new Uint8Array(n)
  n = 0
  for (const p of parts) {
    b.set(p, n)
    n += p.length
  }
  return b
}

export function ascii(s: string): Uint8Array {
  const out = new Uint8Array(s.length)
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i)
    check(c < 128, 'Invalid ASCII')
    out[i] = c
  }
  return out
}

export function text(a: Uint8Array, off: number = 0, n: number = a.length - off): string {
  let s = ''
  for (let i = off; i < off + n; i++) s += String.fromCharCode(a[i])
  return s
}

export function utf8(s: string): Uint8Array {
  const t = encodeURIComponent(s)
  const out: number[] = []
  for (let i = 0; i < t.length; i++) {
    if (t[i] === '%') {
      out.push(parseInt(t.slice(i + 1, i + 3), 16))
      i += 2
    } else out.push(t.charCodeAt(i))
  }
  return new Uint8Array(out)
}

export function decodeUtf8(b: Uint8Array): string {
  let s = ''
  for (let i = 0; i < b.length; i++) s += '%' + b[i].toString(16).padStart(2, '0')
  return decodeURIComponent(s)
}

export function view(b: Uint8Array): DataView {
  return new DataView(b.buffer, b.byteOffset, b.byteLength)
}
