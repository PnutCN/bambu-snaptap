// SPDX-License-Identifier: GPL-3.0-or-later
import type { LabColor } from './CatalogModels'

export interface RgbColor {
  r: number
  g: number
  b: number
}

const HEX_COLOR: RegExp = new RegExp('^[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$')

export function parseHexRgb(hex: string): RgbColor {
  const trimmed = hex.trim()
  const clean = trimmed.startsWith('#') ? trimmed.substring(1) : trimmed
  if (!HEX_COLOR.test(clean)) {
    throw new Error('Expected RRGGBB or RRGGBBAA')
  }
  return {
    r: parseInt(clean.substring(0, 2), 16),
    g: parseInt(clean.substring(2, 4), 16),
    b: parseInt(clean.substring(4, 6), 16)
  }
}

function linear(channel: number): number {
  const c = Math.max(0, Math.min(255, channel)) / 255
  return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4)
}

function labF(t: number): number {
  return t > 216 / 24389 ? Math.cbrt(t) : (24389 / 27 * t + 16) / 116
}

export function rgbToLab(r: number, g: number, b: number): LabColor {
  const red = linear(r)
  const green = linear(g)
  const blue = linear(b)
  const x = labF((0.4124564 * red + 0.3575761 * green + 0.1804375 * blue) / 0.95047)
  const y = labF(0.2126729 * red + 0.7151522 * green + 0.0721750 * blue)
  const z = labF((0.0193339 * red + 0.1191920 * green + 0.9503041 * blue) / 1.08883)
  return { l: 116 * y - 16, a: 500 * (x - y), b: 200 * (y - z) }
}

const RAD: number = Math.PI / 180

function hue(a: number, b: number): number {
  if (a === 0 && b === 0) return 0
  const angle = Math.atan2(b, a) * (180 / Math.PI)
  return angle < 0 ? angle + 360 : angle
}

function chromaFactor(c: number): number {
  const power = Math.pow(c, 7)
  return Math.sqrt(power / (power + 6103515625))
}

// Sharma, Wu & Dalal (2005), kC = kH = 1. The camera path relaxes only kL.
export function deltaE2000(lab1: LabColor, lab2: LabColor, kL: number = 1): number {
  const meanC = (Math.hypot(lab1.a, lab1.b) + Math.hypot(lab2.a, lab2.b)) / 2
  const g = 0.5 * (1 - chromaFactor(meanC))
  const a1 = lab1.a * (1 + g)
  const a2 = lab2.a * (1 + g)
  const c1 = Math.hypot(a1, lab1.b)
  const c2 = Math.hypot(a2, lab2.b)
  const h1 = hue(a1, lab1.b)
  const h2 = hue(a2, lab2.b)
  let dh = h2 - h1
  let h = (h1 + h2) / 2
  if (c1 * c2 === 0) {
    dh = 0
    h = h1 + h2
  } else if (Math.abs(dh) > 180) {
    dh += dh > 180 ? -360 : 360
    h += h < 180 ? 180 : -180
  }
  const t = 1 - 0.17 * Math.cos((h - 30) * RAD) + 0.24 * Math.cos(2 * h * RAD) +
    0.32 * Math.cos((3 * h + 6) * RAD) - 0.20 * Math.cos((4 * h - 63) * RAD)
  const c = (c1 + c2) / 2
  const l2 = Math.pow((lab1.l + lab2.l) / 2 - 50, 2)
  const theta = 30 * Math.exp(-Math.pow((h - 275) / 25, 2))
  const rt = -2 * chromaFactor(c) * Math.sin(2 * theta * RAD)
  const dl = (lab2.l - lab1.l) / (kL * (1 + 0.015 * l2 / Math.sqrt(20 + l2)))
  const dc = (c2 - c1) / (1 + 0.045 * c)
  const dH = 2 * Math.sqrt(c1 * c2) * Math.sin(dh / 2 * RAD) / (1 + 0.015 * c * t)
  return Math.sqrt(Math.max(0, dl * dl + dc * dc + dH * dH + rt * dc * dH))
}

export function deltaE2000Adaptive(sample: LabColor, ref: LabColor, extra: number = 0): number {
  const c = Math.max(Math.hypot(sample.a, sample.b), Math.hypot(ref.a, ref.b))
  return deltaE2000(sample, ref, 1 + 0.5 * Math.min(1, c / 15) + Math.max(0, extra))
}

export function isCardboardBrown(lab: LabColor): boolean {
  return lab.l >= 40 && lab.l <= 72 && lab.a >= 4 && lab.a <= 18 && lab.b >= 12 && lab.b <= 32
}

export function isNeutralPaperWhite(lab: LabColor): boolean {
  return lab.l >= 72 && Math.hypot(lab.a, lab.b) < 10
}

interface Pixel extends RgbColor {
  luma: number
  peak: number
}

function median(channel: number[]): number {
  return channel.sort((a: number, b: number) => a - b)[Math.floor(channel.length / 2)]
}

// Tightly packed RGBA_8888. Use the same circular ROI and central luminance band as Android.
export function sampleCenterSwatchRgb(
  rgbaBytes: Uint8Array,
  width: number,
  height: number,
  radiusOverride?: number
): RgbColor | null {
  if (!Number.isInteger(width) || !Number.isInteger(height) || width <= 0 || height <= 0 ||
    rgbaBytes.length !== width * height * 4) return null
  const cx = (width - 1) / 2
  const cy = (height - 1) / 2
  const radius = radiusOverride !== undefined && radiusOverride > 0
    ? Math.max(1, Math.min(Math.round(radiusOverride), Math.floor(Math.min(width, height) / 2)))
    : Math.max(4, Math.round(Math.min(width, height) * 0.04))
  const step = Math.max(1, Math.floor(radius / 16))
  const pixels: Pixel[] = []
  let white = 0
  for (let y = Math.max(0, Math.ceil(cy - radius)); y <= Math.min(height - 1, cy + radius); y += step) {
    for (let x = Math.max(0, Math.ceil(cx - radius)); x <= Math.min(width - 1, cx + radius); x += step) {
      if ((x - cx) * (x - cx) + (y - cy) * (y - cy) > radius * radius) continue
      const offset = 4 * (y * width + x)
      if (rgbaBytes[offset + 3] === 0) continue
      const r = rgbaBytes[offset]
      const g = rgbaBytes[offset + 1]
      const b = rgbaBytes[offset + 2]
      const peak = Math.max(r, g, b)
      const luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
      if (luma > 215 && (peak - Math.min(r, g, b)) / peak < 0.12) white++
      const pixel: Pixel = { r: r, g: g, b: b, luma: luma, peak: peak }
      pixels.push(pixel)
    }
  }
  if (pixels.length === 0) return null
  const retained = white / pixels.length > 0.8 ? pixels : pixels.filter((p: Pixel) => p.peak < 250)
  const working = retained.length < 4 ? pixels : retained
  working.sort((a: Pixel, b: Pixel) => a.luma - b.luma)
  const low = Math.floor(working.length / 4)
  const band = working.slice(low, Math.max(low + 1, Math.floor(working.length * 0.75)))
  return {
    r: median(band.map((p: Pixel) => p.r)),
    g: median(band.map((p: Pixel) => p.g)),
    b: median(band.map((p: Pixel) => p.b))
  }
}

export interface FrameSize { width: number; height: number }
export interface FrameCrop { x: number; y: number; size: FrameSize }

// Profile selection is independent of the device's natural orientation.
export function profileCost(size: FrameSize, w: number, h: number): number {
  const long = Math.max(size.width, size.height)
  const short = Math.min(size.width, size.height)
  if (short <= 0) return Infinity
  const ratio = Math.max(w, h) / Math.max(1, Math.min(w, h))
  const target = ratio < 1.55 ? 4 / 3 : 16 / 9
  const budget = long > 1920 || short > 1080 || short < 480 ? 10 : 0
  return budget + Math.abs(Math.log(long / short / target)) + 0.12 * Math.abs(Math.log(long / 1280))
}

// API 23+ may report sensor-space dimensions even for transformed captures.
// Invert the viewport axes in that case, without rotating the actual pixels again.
export function visibleCrop(size: FrameSize, w: number, h: number, oriented: FrameSize): FrameCrop {
  const swapped = (size.width > size.height) !== (oriented.width > oriented.height)
  const cw = swapped ? h : w
  const ch = swapped ? w : h
  const cover = Math.max(cw / size.width, ch / size.height)
  if (cover * Math.max(size.width, size.height) > 8192) return { x: 0, y: 0, size: size }
  const scale = cover
  const width = Math.max(1, Math.min(size.width, Math.floor(cw / scale)))
  const height = Math.max(1, Math.min(size.height, Math.floor(ch / scale)))
  return { x: Math.floor((size.width - width) / 2), y: Math.floor((size.height - height) / 2),
    size: { width: width, height: height } }
}

export function unpackBgra(bytes: Uint8Array, width: number, height: number, stride: number): Uint8Array {
  if (stride < width * 4 || bytes.length < (height - 1) * stride + width * 4) throw new Error('Invalid BGRA stride')
  const out = new Uint8Array(width * height * 4)
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const i = y * stride + x * 4
      const j = (y * width + x) * 4
      out[j] = bytes[i + 2]
      out[j + 1] = bytes[i + 1]
      out[j + 2] = bytes[i]
      out[j + 3] = bytes[i + 3]
    }
  }
  return out
}
