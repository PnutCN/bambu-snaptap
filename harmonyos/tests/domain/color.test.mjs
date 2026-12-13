// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { parseHexRgb, rgbToLab, deltaE2000, deltaE2000Adaptive,
  sampleCenterSwatchRgb } from '../../entry/src/main/ets/domain/ColorMath.ets'

function near(a, b) { assert.ok(Math.abs(a - b) < 1e-4, a + ' vs ' + b) }

test('sRGB to D65 Lab vectors, RRGGBBAA parsing and clamping', () => {
  assert.deepEqual(parseHexRgb('#FF6a13ff'), { r: 255, g: 106, b: 19 })
  assert.deepEqual(parseHexRgb('0000ff'), { r: 0, g: 0, b: 255 })
  assert.throws(() => parseHexRgb('GGaaaa'))
  for (const [r, g, b, l, a, labB] of [
    [0, 0, 0, 0, 0, 0], [255, 255, 255, 100, 0, 0],
    [255, 106, 19, 63.0289584, 53.3860824, 68.3066736],
    [255, 0, 0, 53.240794, 80.09246, 67.203197],
    [0, 255, 0, 87.734722, -86.182716, 83.17932], [0, 0, 255, 32.297011, 79.18752, -107.860162]
  ]) {
    const color = rgbToLab(r, g, b)
    near(color.l, l)
    near(color.a, a)
    near(color.b, labB)
  }
  assert.deepEqual(rgbToLab(300, -20, 0), rgbToLab(255, 0, 0))
})

test('Sharma 2005 CIEDE2000 reference pairs including neutrals and hue wrap', () => {
  const pairs = [
    [50, 2.6772, -79.7751, 50, 0, -82.7485, 2.0425],
    [50, 3.1571, -77.2803, 50, 0, -82.7485, 2.8615],
    [50, 2.8361, -74.0200, 50, 0, -82.7485, 3.4412],
    [50, -1.3802, -84.2814, 50, 0, -82.7485, 1],
    [50, -1.1848, -84.8006, 50, 0, -82.7485, 1],
    [50, -0.9009, -85.5211, 50, 0, -82.7485, 1],
    [50, 0, 0, 50, -1, 2, 2.3669],
    [50, 2.49, -0.001, 50, -2.49, 0.0009, 7.1792],
    [50, 2.49, -0.001, 50, -2.49, 0.0011, 7.2195],
    [50, 2.5, 0, 50, 0, -2.5, 4.3065],
    [50, 2.5, 0, 73, 25, -18, 27.1492],
    [50, 2.5, 0, 61, -5, 29, 22.8977],
    [60.2574, -34.0099, 36.2677, 60.4626, -34.1751, 39.4387, 1.2644]
  ]
  for (const [l, a, b, l2, a2, b2, expected] of pairs) {
    const x = { l, a, b }
    const y = { l: l2, a: a2, b: b2 }
    near(deltaE2000(x, y), expected)
    near(deltaE2000(y, x), expected)
    near(deltaE2000(x, x), 0)
  }
  const x = rgbToLab(255, 106, 19)
  const y = { ...x, l: x.l + 12 }
  near(deltaE2000Adaptive(x, y), deltaE2000(x, y) / 1.5)
})

test('Circular swatch rejects glare, grooves and transparent pixels while retaining true white', () => {
  const bytes = new Uint8Array(100 * 100 * 4).fill(255)
  assert.deepEqual(sampleCenterSwatchRgb(bytes, 100, 100), { r: 255, g: 255, b: 255 })
  for (let y = 46; y <= 54; y++) {
    for (let x = 46; x <= 54; x++) {
      const pixel = x === 49 ? [255, 255, 255, 255] : x === 51 ? [0, 0, 0, 255] : [15, 120, 200, 255]
      bytes.set(pixel, 4 * (y * 100 + x))
    }
  }
  bytes.set([200, 30, 30, 0], 4 * 5050)
  assert.deepEqual(sampleCenterSwatchRgb(bytes, 100, 100), { r: 15, g: 120, b: 200 })
  assert.equal(sampleCenterSwatchRgb(bytes, 100, 99), null)
  assert.equal(sampleCenterSwatchRgb(new Uint8Array(4), 1, 1), null)
})
