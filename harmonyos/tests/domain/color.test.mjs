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

import { CameraPreview, centerRgb, centerSwatch, computeGlareRatio } from '../../entry/src/main/ets/vision/CoreVisionOcrService.ets'
import { deviceInfo, display, image } from './stage-kits.mjs'

test('immutable API 15 Surface PixelMap avoids in-place rotateSync/convertPixelFormat and never leaks buffers', async t => {
  const prevSdk = deviceInfo.sdkApiVersion
  const prevCreate = image.createPixelMap
  const prevFromSurface = image.createPixelMapFromSurface
  deviceInfo.sdkApiVersion = 15
  t.after(() => {
    deviceInfo.sdkApiVersion = prevSdk
    if (prevCreate === undefined) delete image.createPixelMap
    else image.createPixelMap = prevCreate
    if (prevFromSurface === undefined) delete image.createPixelMapFromSurface
    else image.createPixelMapFromSurface = prevFromSurface
  })

  // Case 1: immutable surface PixelMap (isEditable === false) rotated safely via mutable RGBA copy
  const preview = new CameraPreview()
  preview.size = { width: 1280, height: 720 }
  preview.activePreviewRotation = 90
  let surfaceReleased = 0
  let mutableRotated = 0
  let mutableReleased = 0
  const immutableSurface = {
    isEditable: false,
    async getImageInfo() { return { size: { width: 1280, height: 720 }, pixelFormat: image.PixelMapFormat.RGBA_8888 } },
    rotateSync() { throw new Error('immutable surface must not be rotated in-place') },
    async readPixels({ pixels, stride, region }) {
      assert.equal(stride, 1280 * 4)
      assert.deepEqual(region, { x: 0, y: 0, size: { width: 1280, height: 720 } })
      assert.equal(pixels.byteLength, 1280 * 720 * 4)
    },
    async release() { surfaceReleased++ }
  }
  const mutableCopy = {
    isEditable: true,
    async getImageInfo() { return { size: { width: 720, height: 1280 }, pixelFormat: image.PixelMapFormat.RGBA_8888 } },
    rotateSync(angle) { assert.equal(angle, 90); mutableRotated++ },
    async release() { mutableReleased++ }
  }
  image.createPixelMapFromSurface = async () => immutableSurface
  image.createPixelMap = async (_buf, opts) => {
    assert.equal(opts.editable, true)
    // Per ImageKit PixelMap.readPixels spec, non-YUV area reads always produce BGRA_8888 even for RGBA_8888 sources.
    assert.equal(opts.srcPixelFormat, image.PixelMapFormat.BGRA_8888)
    assert.equal(opts.pixelFormat, image.PixelMapFormat.RGBA_8888)
    return mutableCopy
  }
  const rotated = await preview.frame(720, 1280, false)
  assert.equal(rotated, mutableCopy)
  assert.equal(mutableRotated, 1)
  assert.equal(surfaceReleased, 1)
  assert.equal(mutableReleased, 0)

  // Case 1b: OCR crop of an RGBA_8888 frame also passes srcPixelFormat: BGRA_8888 (never swapping R/B)
  preview.activePreviewRotation = 0
  let rgbaCropped = false
  image.createPixelMapFromSurface = async () => ({
    isEditable: true,
    async getImageInfo() { return { size: { width: 1280, height: 720 }, pixelFormat: image.PixelMapFormat.RGBA_8888 } },
    async readPixels() {},
    async release() {}
  })
  image.createPixelMap = async (_buf, opts) => {
    assert.equal(opts.srcPixelFormat, image.PixelMapFormat.BGRA_8888)
    assert.equal(opts.pixelFormat, image.PixelMapFormat.RGBA_8888)
    rgbaCropped = true
    return { async release() {} }
  }
  await (await preview.frame(720, 720, true)).release()
  assert.equal(rgbaCropped, true)

  // Case 2: immutable non-RGBA (NV21 = 8) surface PixelMap avoids in-place convertPixelFormat
  preview.activePreviewRotation = 0
  let nv21Released = 0
  let bufferRead = false
  const immutableNv21 = {
    isEditable: false,
    async getImageInfo() { return { size: { width: 64, height: 64 }, pixelFormat: 8 } },
    getPixelBytesNumber() { return 64 * 64 * 3 / 2 },
    async readPixelsToBuffer(buf) { assert.equal(buf.byteLength, 64 * 64 * 3 / 2); bufferRead = true },
    async convertPixelFormat() { throw new Error('immutable NV21 must not convert in-place') },
    async release() { nv21Released++ }
  }
  const convertedRgba = {
    isEditable: true,
    async getImageInfo() { return { size: { width: 64, height: 64 }, pixelFormat: image.PixelMapFormat.RGBA_8888 } },
    async release() {}
  }
  image.createPixelMapFromSurface = async () => immutableNv21
  image.createPixelMap = async (_buf, opts) => {
    assert.equal(opts.editable, true)
    assert.equal(opts.srcPixelFormat, 8)
    assert.equal(opts.pixelFormat, image.PixelMapFormat.RGBA_8888)
    return convertedRgba
  }
  const nonOcr = await preview.frame(64, 64, false)
  assert.equal(nonOcr, convertedRgba)
  assert.equal(bufferRead, true)
  assert.equal(nv21Released, 1)

  // Case 2b (F05): Failed YUV (NV21/NV12) conversion MUST fail cleanly and NEVER fall back to readPixels/BGRA
  for (const yuvFmt of [8, 9]) {
    let yuvAreaReads = 0
    let yuvFailedReleased = 0
    image.createPixelMapFromSurface = async () => ({
      isEditable: false,
      async getImageInfo() { return { size: { width: 64, height: 64 }, pixelFormat: yuvFmt } },
      getPixelBytesNumber() { return 64 * 64 * 3 / 2 },
      async readPixelsToBuffer() {},
      async readPixels() { yuvAreaReads++ },
      async release() { yuvFailedReleased++ }
    })
    image.createPixelMap = async () => { throw new Error('yuv unsupported') }
    await assert.rejects(preview.frame(64, 64, false), /Frame conversion failed/)
    assert.equal(yuvAreaReads, 0)
    assert.equal(yuvFailedReleased, 1)
  }

  // Case 3: releasing source after creating OCR rgba crop does not leak rgba even if source.release() rejects
  let ocrRgbaReleased = 0
  const bgraSource = {
    isEditable: false,
    async getImageInfo() { return { size: { width: 1280, height: 720 }, pixelFormat: image.PixelMapFormat.BGRA_8888 } },
    async readPixels() {},
    async release() { throw new Error('surface already detached') }
  }
  const ocrRgba = {
    async release() { ocrRgbaReleased++ }
  }
  image.createPixelMapFromSurface = async () => bgraSource
  image.createPixelMap = async () => ocrRgba
  const cropped = await preview.frame(720, 720, true)
  assert.equal(cropped, ocrRgba)
  assert.equal(ocrRgbaReleased, 0)

  // Case 4: rotateSync failure on copied mutable PixelMap releases both mutable and source maps
  preview.activePreviewRotation = 90
  let failingSourceReleased = 0
  let failingMutableReleased = 0
  image.createPixelMapFromSurface = async () => ({
    isEditable: false,
    async getImageInfo() { return { size: { width: 1280, height: 720 }, pixelFormat: image.PixelMapFormat.RGBA_8888 } },
    async readPixels() {},
    async release() { failingSourceReleased++ }
  })
  image.createPixelMap = async () => ({
    isEditable: true,
    rotateSync() { throw new Error('gpu rotate failed') },
    async release() { failingMutableReleased++ }
  })
  await assert.rejects(preview.frame(720, 1280, false), /Invalid preview orientation/)
  assert.equal(failingMutableReleased, 1)
  assert.equal(failingSourceReleased, 1)
})

test('CameraPreview honors window displayId and invalidates cached rotation across fold transitions', t => {
  const preview = new CameraPreview()
  const queriedDisplayIds = []
  const previewCalls = []
  const rotationsByDisplay = new Map([[0, 0], [2, 1]])
  t.mock.method(display, 'getDisplayByIdSync', id => {
    queriedDisplayIds.push(id)
    return { rotation: rotationsByDisplay.get(id) ?? 0 }
  })
  preview.preview = {
    getPreviewRotation(deg) { previewCalls.push(deg); return (90 + deg) % 360 },
    setPreviewRotation() {}
  }
  assert.equal(preview.syncPreviewRotation(0), true)
  assert.equal(preview.syncPreviewRotation(0), true)
  assert.deepEqual(previewCalls, [0])
  // Switching active window displayId (e.g. cover <-> inner screen) re-syncs even if rotation stayed 0
  rotationsByDisplay.set(2, 0)
  assert.equal(preview.syncPreviewRotation(2), true)
  assert.deepEqual(previewCalls, [0, 0])
  assert.deepEqual(queriedDisplayIds, [0, 0, 2])
  // Fold display-mode invalidation forces re-query even when displayId and rotation stay identical
  preview.invalidatePreviewRotation()
  assert.equal(preview.syncPreviewRotation(2), true)
  assert.deepEqual(previewCalls, [0, 0, 0])
})

test('F05: centerSwatch and centerRgb always unpack BGRA readPixels without R/B swap for RGBA_8888 and BGRA_8888, and reject raw YUV', async () => {
  const makeFrame = (pixelFn, fmt) => ({
    async getImageInfo() { return { size: { width: 48, height: 48 }, pixelFormat: fmt } },
    async readPixels({ pixels }) {
      const out = new Uint8Array(pixels)
      for (let i = 0; i < 48 * 48; i++) out.set(pixelFn(i), i * 4)
    }
  })

  // E5 repro: raw BGRA bytes [B=15, G=30, R=210, A=255] MUST yield { r: 210, g: 30, b: 15 } under BOTH BGRA_8888 and RGBA_8888
  for (const fmt of [image.PixelMapFormat.BGRA_8888, image.PixelMapFormat.RGBA_8888]) {
    const redBgraFrame = makeFrame(() => [15, 30, 210, 255], fmt)
    const swatch = await centerSwatch(redBgraFrame)
    assert.deepEqual(swatch.rgb, { r: 210, g: 30, b: 15 })
    assert.equal(swatch.highGlareRatio, false)
    assert.deepEqual(await centerRgb(redBgraFrame), { r: 210, g: 30, b: 15 })
  }

  // Raw YUV PixelMap passed directly to centerSwatch/centerRgb must reject cleanly without reading YUV bytes as BGRA
  for (const yuvFmt of [8, 9]) {
    let readCalled = false
    const yuvFrame = {
      async getImageInfo() { return { size: { width: 48, height: 48 }, pixelFormat: yuvFmt } },
      async readPixels() { readCalled = true }
    }
    await assert.rejects(centerSwatch(yuvFrame), /YUV/)
    await assert.rejects(centerRgb(yuvFrame), /YUV/)
    assert.equal(readCalled, false)
  }

  // 25% specular highlight on Marine Blue (BGRA: [B=191, G=120, R=0, A=255]) triggers highGlareRatio (> 0.15) while retaining blue RGB
  const glareFrame = makeFrame(i => i % 4 === 0 ? [255, 255, 255, 255] : [191, 120, 0, 255], image.PixelMapFormat.RGBA_8888)
  const glareSample = await centerSwatch(glareFrame)
  assert.deepEqual(glareSample.rgb, { r: 0, g: 120, b: 191 })
  assert.ok(glareSample.glareRatio > 0.20)
  assert.equal(glareSample.highGlareRatio, true)
  assert.deepEqual(await centerRgb(glareFrame), { r: 0, g: 120, b: 191 })

  // True white filament (> 80% neutral white) is NOT flagged as glare
  const whiteSample = await centerSwatch(makeFrame(() => [255, 255, 255, 255], image.PixelMapFormat.RGBA_8888))
  assert.deepEqual(whiteSample.rgb, { r: 255, g: 255, b: 255 })
  assert.equal(whiteSample.glareRatio, 0)
  assert.equal(whiteSample.highGlareRatio, false)

  // Low glare (10%) remains below the 0.15 threshold
  const cleanBytes = new Uint8Array(48 * 48 * 4)
  for (let i = 0; i < 48 * 48; i++) {
    cleanBytes.set(i % 10 === 0 ? [255, 255, 255, 255] : [15, 120, 200, 255], i * 4)
  }
  assert.ok(computeGlareRatio(cleanBytes, 48, 48, 24) <= 0.15)
})
