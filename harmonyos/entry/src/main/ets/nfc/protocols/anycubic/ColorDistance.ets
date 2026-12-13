// SPDX-License-Identifier: GPL-3.0-or-later
// Same D65 CIELAB / CIEDE2000 metric as the Android SKU selector.
function linear(c: number): number {
  const x = c / 255
  return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4)
}

function f(t: number): number {
  return t > 216 / 24389 ? Math.cbrt(t) : ((24389 * t) / 27 + 16) / 116
}

function lab(rgb: number): number[] {
  const r = linear(rgb >> 16),
    g = linear((rgb >> 8) & 255),
    b = linear(rgb & 255)
  const x = f((0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047)
  const y = f(0.2126729 * r + 0.7151522 * g + 0.072175 * b)
  const z = f((0.0193339 * r + 0.119192 * g + 0.9503041 * b) / 1.08883)
  return [116 * y - 16, 500 * (x - y), 200 * (y - z)]
}

function ratio(c: number): number {
  const p = Math.pow(c, 7)
  return Math.sqrt(p / (p + 6103515625))
}

const rad = Math.PI / 180
function cos(deg: number): number {
  return Math.cos(deg * rad)
}

export function distance(color: string, rgb: number): number {
  const a: number[] = color.endsWith('00') ? [86, 0, 2] : lab(parseInt(color.slice(0, 6), 16)),
    b = lab(rgb)
  const g = 1.5 - 0.5 * ratio((Math.hypot(a[1], a[2]) + Math.hypot(b[1], b[2])) / 2)
  const c1 = Math.hypot(a[1] * g, a[2]),
    c2 = Math.hypot(b[1] * g, b[2])
  const h1 = (Math.atan2(a[2], a[1] * g) / rad + 360) % 360,
    h2 = (Math.atan2(b[2], b[1] * g) / rad + 360) % 360
  const diff = h2 - h1,
    sum = h1 + h2
  const dh = c1 * c2 === 0 ? 0 : Math.abs(diff) <= 180 ? diff : diff > 180 ? diff - 360 : diff + 360
  const h = c1 * c2 === 0 ? sum : Math.abs(diff) <= 180 ? sum / 2 : (sum + (sum < 360 ? 360 : -360)) / 2
  const c = (c1 + c2) / 2,
    l = Math.pow((a[0] + b[0]) / 2 - 50, 2)
  const t = 1 - 0.17 * cos(h - 30) + 0.24 * cos(h * 2) + 0.32 * cos(3 * h + 6) - 0.2 * cos(4 * h - 63)
  const dl = (b[0] - a[0]) / (1 + (0.015 * l) / Math.sqrt(20 + l)),
    dc = (c2 - c1) / (1 + 0.045 * c)
  const hue = (2 * Math.sqrt(c1 * c2) * Math.sin((dh * rad) / 2)) / (1 + 0.015 * c * t)
  const rt = -2 * ratio(c) * Math.sin(rad * 60 * Math.exp(-Math.pow((h - 275) / 25, 2)))
  return Math.sqrt(dl * dl + dc * dc + hue * hue + rt * dc * hue)
}
