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

import { profileCost, visibleCrop, unpackBgra } from '../../entry/src/main/ets/domain/ColorMath.ets'
import { computeCameraSurfaceRect } from '../../entry/src/main/ets/theme/BreakpointSystem.ets'

test('profile choice bounds OCR cost and adapts to portrait, landscape and square slots', () => {
  const profiles = [[3840,2160],[1280,720],[1280,960],[320,240]].map(([width,height]) => ({width,height}))
  const best = (w,h) => profiles.toSorted((a,b) => profileCost(a,w,h) - profileCost(b,w,h))[0]
  assert.equal(best(747,730).height,960)
  assert.equal(best(710,400).height,720)
  assert.equal(best(390,820).height,720)
})

test('one centered cover transform includes the complete slot and bounds oversize surfaces', () => {
  for (const [w,h] of [[1280,720],[1280,960],[901,901]]) {
    for (const [cw,ch] of [[2240,2178],[2440,1978],[390,844],[326,326],[1111.5,840.2]]) {
      for (const deg of [0,90,180,270]) {
        const r = computeCameraSurfaceRect(cw,ch,w,h,deg)
        const [fw,fh] = deg % 180 ? [h,w] : [w,h]
        const s = Math.max(cw/fw,ch/fh)
        assert.equal(r.surfaceWidth,Math.ceil(fw*s))
        assert.equal(r.surfaceHeight,Math.ceil(fh*s))
        assert.ok(Math.abs((r.surfaceWidth-cw)/2+r.offsetX)<=0.5)
        assert.ok(Math.abs((r.surfaceHeight-ch)/2+r.offsetY)<=0.5)
        const crop = visibleCrop({width:fw,height:fh},cw,ch,{width:fw,height:fh})
        assert.ok(Math.abs(crop.size.width-cw/s)<1 && Math.abs(crop.size.height-ch/s)<1)
        assert.ok(Math.abs(crop.x+(crop.size.width-1)/2-(fw-1)/2)<=1)
        assert.ok(Math.abs(crop.y+(crop.size.height-1)/2-(fh-1)/2)<=1)
      }
    }
  }
  const capped = computeCameraSurfaceRect(9000,20000,1920,1080,90)
  assert.equal(capped.surfaceHeight,8192)
  assert.equal(capped.surfaceWidth,4608)
})

test('transformed sensor-space PixelMap on Mate X6 swaps the crop axes exactly once', () => {
  const raw = {width:1280,height:720}
  const oriented = {width:720,height:1280}
  const a = visibleCrop(raw,2240,2178,oriented)
  const b = visibleCrop(oriented,2240,2178,oriented)
  assert.equal(a.size.width,700)
  assert.equal(a.size.height,720)
  assert.equal(a.x,290)
  assert.equal(a.y,0)
  assert.equal(a.size.width,b.size.height)
  assert.equal(a.x,b.y)
})

test('odd/even center sampling stays within one source pixel with padded BGRA rows', () => {
  for (const n of [47,48,49,50]) {
    const stride = 4*n+16
    const bgra = new Uint8Array(stride*n).fill(255)
    for(let y=0;y<n;y++) for(let x=0;x<n;x++) bgra.set([63,y,x,255],y*stride+x*4)
    const rgb = sampleCenterSwatchRgb(unpackBgra(bgra,n,n,stride),n,n,12)
    assert.equal(rgb.b,63)
    assert.ok(Math.abs(rgb.r-(n-1)/2)<=1 && Math.abs(rgb.g-(n-1)/2)<=1)
  }
  assert.throws(() => unpackBgra(new Uint8Array(8),2,2,8))
})
