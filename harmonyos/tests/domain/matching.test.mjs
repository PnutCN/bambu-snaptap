// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { assets, catalog, fixture } from './fixtures.mjs'
import { OcrNormalizer, extractFrameTokens, normalizeText } from '../../entry/src/main/ets/domain/OcrNormalizer.ets'
import { FilamentMatcher, MatchMode, MatchReasonKind,
  StickerSurfaceReasonKind } from '../../entry/src/main/ets/domain/FilamentMatcher.ets'

const matcher = new FilamentMatcher()

test('OCR normalizes fullwidth, traditional Chinese, common confusions and spec hints', () => {
  assert.equal(normalizeText('  Ｐ１Ａ\n啞光 海藍\t PE7G PET6 A8S 7PU  '), 'PLA 哑光 海蓝 PETG PETG ABS TPU')
  const v = fixture()
  const s = OcrNormalizer.extractFrameTokens('P1A 啞光 Marine Blue 500g 190–235℃', [v])
  assert.deepEqual([...s.basePolymers], ['PLA'])
  assert.deepEqual([...s.colorKeywords], ['marine blue'])
  assert.ok(s.finishes.has('matte'))
  assert.equal(s.preferredWeightG, 500)
  assert.deepEqual(s.hotendTempRangeC, { first: 190, last: 235 })
  assert.ok(s.pills.some(p => p.displayLabel === '颜色: 海蓝' && p.displayLabelEn === 'Color: Marine Blue'))
  assert.equal(extractFrameTokens('TPU 75A 2.85mm 1 kg', []).mentions285mm, true)
  assert.equal(extractFrameTokens('聚乳酸 1 kg', []).preferredWeightG, 1000)
  assert.ok(extractFrameTokens('PA6-GF30 尼龍', []).finishes.has('gf'))
  assert.ok(extractFrameTokens('PETG-CF15', []).finishes.has('cf'))
})

test('OCR excludes serial numbers, packaging boilerplate and ambiguous color substrings', () => {
  const vs = [fixture()]
  for (const text of ['R3D SKU 11600', '11600', 'Bambu 11600D', 'Bambu 2504I11600D']) {
    assert.equal(extractFrameTokens(text, vs).exactCodes.size, 0)
  }
  assert.deepEqual([...extractFrameTokens('Bambu SKU 11600 GFAO1 AO1-B0', vs).exactCodes],
    ['GFA01', 'A01-B0', '11600'])
  const s = extractFrameTokens('10 PCS 70-90A customer support 防紫外线 红外线 蓝牙 白纸 灰尘 nature friendly', vs)
  assert.equal(s.hasAnySignal, false)
  assert.deepEqual([...extractFrameTokens('粉红色', vs).colorKeywords], ['pink'])
  assert.ok(!extractFrameTokens('闪粉', vs).colorKeywords.has('pink'))
  assert.ok(extractFrameTokens('硬度 95A', vs).basePolymers.has('TPU'))
})

test('Scoring honors exact variants, ignores conflicting bare codes and limits top K', () => {
  const marine = fixture()
  const abs = { ...marine, id: 'ABS', category: 'ABS', material: 'ABS', finish: 'basic',
    filamentCode: '40101', materialIds: [], variantIds: [], nameEn: 'Black', nameZh: '黑色' }
  const vs = [marine, abs]
  const m = matcher.match(vs, { ocrText: 'ABS Bambu 11600' })
  assert.equal(m.candidates[0].variant.id, 'ABS')
  assert.ok(m.candidates[1].score <= 0.18)
  const exact = matcher.match(vs, { ocrText: 'A01-B0', topK: 1 })
  assert.equal(exact.candidates.length, 1)
  assert.equal(exact.candidates[0].reasonKind, MatchReasonKind.EXACT_CODE)
  assert.equal(exact.candidates[0].score, 0.98)
  assert.equal(matcher.match(vs, { materialOverride: 'abs', primaryLab: marine.lab }).candidates[0].variant.id, 'ABS')
  assert.deepEqual(matcher.match([], {}).candidates, [])
})

test('Full fusion, label conflicts, dual swatches and color-only diversity', () => {
  const v = fixture()
  const white = { l: 94, a: 0, b: 1 }
  const cardboard = { l: 58, a: 10, b: 22 }
  const pair = { ...v, id: 'DUAL', colorHexes: ['0078BFFF', 'FFFFFFFF'], labColors: [white, v.lab] }
  const vs = [v, pair]
  const label = 'PLA Matte Marine Blue'
  const result = matcher.match(vs, { primaryLab: white, ocrText: label })
  assert.equal(result.mode, MatchMode.FULL_FUSION)
  assert.equal(result.stickerSurfaceReasonKind, StickerSurfaceReasonKind.WHITE_PAPER_CONFLICT)
  assert.equal(result.candidates[0].reasonKind, MatchReasonKind.STICKER_PRIORITY_MAT_COLOR)
  const box = matcher.match(vs, { primaryLab: cardboard, ocrText: label })
  assert.ok(box.suggestOcrOnlyForCardboard)
  assert.equal(box.stickerSurfaceReasonKind, StickerSurfaceReasonKind.CARDBOARD_CONFLICT)
  const dual = matcher.match(vs, { primaryLab: v.lab, secondaryLab: white })
  assert.equal(dual.mode, MatchMode.COLOR_ONLY)
  assert.equal(dual.candidates[0].variant.id, 'DUAL')
  assert.equal(dual.candidates[0].deltaE, 0)
  assert.equal(dual.candidates[1].deltaE, 18)
  const single = matcher.match(vs, { primaryLab: white, ignoreColor: true, ocrText: label })
  assert.equal(single.mode, MatchMode.OCR_ONLY)
  assert.equal(single.candidates[0].deltaE, null)
  assert.equal(single.candidates[0].score, 0.96)
  const tied = [v, v, v, v, { ...v, category: 'PETG' }]
  assert.equal(matcher.match(tied, { primaryLab: v.lab, topK: 3 }).candidates[2].variant.category, 'PETG')
})

test('Real bilingual labels rank Marine Blue, Silk Gold, PETG-HF and ABS first', { skip: !assets }, () => {
  for (const [id, labels] of [
    ['PLA/PLA Matte/Marine Blue', ['Marine Blue PLA Matte', '拓竹 ＰＬＡ 啞光 海藍', 'Bambu SKU 11600']],
    ['PLA/PLA Silk+/Gold', ['PLA Silk Gold', 'PLA 丝绸金', 'PLA Silk+ Gold']],
    ['PETG/PETG HF/Black', ['PETG-HF Black', 'PE7G 高速 黑色', 'PETG Rapid Black']],
    ['ABS/ABS/Black', ['A8S Black', 'ABS 黑色']],
    ['PETG/PETG Basic/Black', ['PETG Black', 'R3D PETG 黑色 2504I50101D']],
    ['PLA/PLA Matte/Scarlet Red', ['PLA Matte Red', 'PLA 哑光 红色']]
  ]) {
    for (const label of labels) {
      const result = matcher.match(catalog.variants, { ocrText: label })
      assert.equal(result.candidates[0].variant.id, id, label)
    }
  }
})

import { FrameClock, LiveMatches } from '../../entry/src/main/ets/domain/LiveMatches.ets'
const row = (id,scorePercent=88,deltaE=1,reasonKind=MatchReasonKind.COLOR_ONLY) =>
  ({variant:{id,filamentCode:'11600'},scorePercent,deltaE,reasonKind})

test('virtual clock drops overlapping samples and schedules one prioritized shutter after release', () => {
  const clock = new FrameClock()
  const first = clock.begin(0,false)
  assert.equal(first.ocr,true)
  assert.equal(clock.begin(220,false),undefined)
  assert.equal(clock.begin(300,true),undefined)
  assert.equal(clock.begin(320,true),undefined)
  assert.equal(clock.valid(first),false)
  assert.equal(clock.finish(first),true)
  const shutter = clock.begin(350,true)
  assert.equal(shutter.ocr,true)
  assert.equal(clock.finish(first),false)
  assert.equal(clock.valid(shutter),true)
  assert.equal(clock.finish(shutter),false)
  for(const [time,ocr] of [[570,false],[790,false],[1010,true]]) {
    assert.equal(clock.begin(time-1,false),undefined)
    const ticket = clock.begin(time,false)
    assert.equal(ticket.ocr,ocr)
    clock.finish(ticket)
  }
})

test('freeze, background and lens changes drop stale OCR callbacks including out-of-order completion', () => {
  const clock = new FrameClock()
  const old = clock.begin(10,false)
  clock.invalidate()
  assert.equal(clock.valid(old),false)
  assert.equal(clock.begin(400,false),undefined)
  assert.equal(clock.finish(old),false)
  const fresh = clock.begin(500,false)
  assert.ok(clock.valid(fresh))
  assert.ok(!clock.valid(old))
  clock.finish(old)
  assert.ok(clock.valid(fresh))
})

test('stable ids, 520 ms throttle, score/ΔE thresholds, and two-frame rank hysteresis', () => {
  const live = new LiveMatches()
  const ab = [row('a'),row('b',85)]
  const ba = [row('b',94),row('a')]
  assert.ok(live.publish(ab,0))
  const first = live.rows[0]
  assert.ok(!live.publish([row('a',89,1.49),ab[1]],520))
  assert.equal(first.match,ab[0])
  assert.ok(live.publish([row('a',89,1.5),ab[1]],540))
  assert.equal(live.rows[0],first)
  assert.ok(!live.publish(ba,1059))
  assert.ok(live.publish(ba,1060))
  assert.equal(live.rows[1],first)
  assert.ok(!live.publish(ab,1600))
  assert.ok(!live.publish(ba,1820))
  assert.ok(!live.publish(ab,2040))
  assert.ok(live.publish(ab,2260))
  assert.equal(live.rows[0],first)
  assert.ok(live.publish([row('a',90),ab[1]],2800))
  assert.ok(live.publish([row('a',90,1,MatchReasonKind.FUSION_MAT),ab[1]],3320))
})

test('exact 5-digit hits and filter changes publish immediately, press binds variant, version and ecosystem', () => {
  const live = new LiveMatches()
  live.publish([row('a')],0)
  const exact = row('b',100,0,MatchReasonKind.EXACT_CODE)
  assert.ok(live.publish([exact],80))
  assert.ok(live.publish([row('a')],90,true))
  live.bind('a','AMS')
  assert.ok(!live.publish([exact],900))
  assert.equal(live.take('a','CFS'),undefined)
  live.bind('a','AMS')
  assert.equal(live.take('b','AMS'),undefined)
  live.bind('a','AMS')
  assert.equal(live.take('a','AMS').variant.id,'a')
  for (const prop of ['scrolling','focused']) {
    live[prop]=true
    assert.ok(!live.publish([exact],1010))
    live[prop]=false
  }
  live.clear()
  assert.equal(live.take('a','AMS'),undefined)
})

import { readFileSync } from 'node:fs'
import { StickyOcrAccumulator } from '../../entry/src/main/ets/domain/OcrNormalizer.ets'
import { CoreVisionOcrService, OcrStatus, SnapFramePipeline, ocrOverlapsCenterReticle } from '../../entry/src/main/ets/vision/CoreVisionOcrService.ets'
import { textRecognition } from './stage-kits.mjs'

test('CoreVisionOcrService handles real SDK error codes 801, 1001400001 (transient retry/degrade), and 1001400002', async t => {
  const prevInit = textRecognition.init
  const prevRecognize = textRecognition.recognizeText
  const prevRelease = textRecognition.release
  t.after(() => {
    if (prevInit === undefined) delete textRecognition.init
    else textRecognition.init = prevInit
    if (prevRecognize === undefined) delete textRecognition.recognizeText
    else textRecognition.recognizeText = prevRecognize
    if (prevRelease === undefined) delete textRecognition.release
    else textRecognition.release = prevRelease
  })

  const dummyMap = { async getImageInfo() { return { size: { width: 1000, height: 1000 } } } }
  textRecognition.init = async () => true
  textRecognition.release = async () => {}

  // 801 immediately marks unsupported and stops invoking recognizeText
  let calls = 0
  textRecognition.recognizeText = async () => { calls++; throw { code: 801 } }
  const svc801 = new CoreVisionOcrService()
  assert.equal((await svc801.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Unsupported)
  assert.equal((await svc801.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Unsupported)
  assert.equal(calls, 1)

  // 1001400002 (service abnormal) immediately marks unsupported
  calls = 0
  textRecognition.recognizeText = async () => { calls++; throw { code: 1001400002 } }
  const svcAbnormal = new CoreVisionOcrService()
  assert.equal((await svcAbnormal.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Unsupported)
  assert.equal((await svcAbnormal.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Unsupported)
  assert.equal(calls, 1)

  // 1001400001 (transient) returns Empty, retries and recovers on success, and degrades after 5 consecutive failures
  calls = 0
  textRecognition.recognizeText = async () => {
    calls++
    if (calls <= 2) throw { code: 1001400001 }
    if (calls === 3) return { value: 'PLA Matte', blocks: [] }
    throw { code: 1001400001 }
  }
  const svcTransient = new CoreVisionOcrService()
  assert.equal((await svcTransient.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Empty)
  assert.equal((await svcTransient.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Empty)
  const recovered = await svcTransient.recognizeFromPixelMap(dummyMap)
  assert.equal(recovered.status, OcrStatus.Text)
  assert.equal(recovered.text, 'PLA Matte')
  // Counter reset on success -> 4 more Empty, then 5th degrades to Unsupported
  for (let i = 0; i < 4; i++) {
    assert.equal((await svcTransient.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Empty)
  }
  assert.equal((await svcTransient.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Unsupported)
  const countBeforeShortCircuit = calls
  assert.equal((await svcTransient.recognizeFromPixelMap(dummyMap)).status, OcrStatus.Unsupported)
  assert.equal(calls, countBeforeShortCircuit)
  await svcTransient.release()
})

test('StickyOcrAccumulator requires locked || hits >= 2 for weak tokens, expires stale pending hits, and resets cleanly', () => {
  const vs = [fixture()]
  const acc = new StickyOcrAccumulator(6)

  // Frame 1: single-CJK color '红' + weak finish 'basic' must NOT be emitted yet; strong 'PLA' locks immediately
  assert.equal(acc.ingest('PLA Basic 红', vs), true)
  let sig = acc.buildSignals()
  assert.deepEqual([...sig.basePolymers], ['PLA'])
  assert.equal(sig.colorKeywords.has('red'), false)
  assert.equal(sig.finishes.has('basic'), false)
  assert.equal(acc.visibleTokens().some(t => t.canonical === 'red' || t.canonical === 'basic'), false)

  // Frame 2: second hit promotes weak tokens into visibleTokens() and buildSignals()
  assert.equal(acc.ingest('PLA Basic 红', vs), true)
  sig = acc.buildSignals()
  assert.equal(sig.colorKeywords.has('red'), true)
  assert.equal(sig.finishes.has('basic'), true)
  assert.equal(acc.visibleTokens().some(t => t.canonical === 'red' && t.locked && t.hits >= 2), true)

  // Stale 1-frame weak token ('dual') expires after 4 unseen frames so a later isolated glitch does not latch
  assert.equal(acc.ingest('PLA dual', vs), false)
  assert.equal(acc.buildSignals().rawFinishHints.has('dual'), false)
  for (let i = 0; i < 4; i++) acc.ingest('PLA', vs)
  assert.equal(acc.ingest('PLA dual', vs), false)
  assert.equal(acc.buildSignals().rawFinishHints.has('dual'), false)

  // Bare Shore-A '95A' without 'Shore'/'硬度' requires 2 hits
  acc.reset()
  assert.equal(acc.visibleTokens().length, 0)
  assert.equal(acc.ingest('95A', vs), false)
  assert.equal(acc.buildSignals().basePolymers.has('TPU'), false)
  assert.equal(acc.ingest('95A', vs), true)
  assert.equal(acc.buildSignals().basePolymers.has('TPU'), true)

  // Clean reset clears locked tokens, dismissed set and spec hints
  acc.dismiss('BASE_POLYMER:TPU')
  acc.reset()
  assert.equal(acc.hasActiveContent(), false)
  assert.equal(acc.visibleTokens().length, 0)
  assert.equal(acc.ingest('PLA Matte Marine Blue', vs), true)
  assert.equal(acc.buildSignals().colorKeywords.has('marine blue'), true)
})

test('OCR reticle overlap and glare signaling activate CROSSHAIR_ON_TEXT and adaptive ΔE in FilamentMatcher', async t => {
  const prevInit = textRecognition.init
  const prevRecognize = textRecognition.recognizeText
  t.after(() => {
    if (prevInit === undefined) delete textRecognition.init
    else textRecognition.init = prevInit
    if (prevRecognize === undefined) delete textRecognition.recognizeText
    else textRecognition.recognizeText = prevRecognize
  })

  // Center text block intersects [0.44..0.56] reticle
  const centerBlocks = [{
    value: 'PLA Matte Marine Blue',
    lines: [{
      value: 'PLA Matte Marine Blue',
      cornerPoints: [{ x: 460, y: 470 }, { x: 560, y: 470 }, { x: 560, y: 530 }, { x: 460, y: 530 }],
      words: []
    }]
  }]
  // Edge text block stays outside reticle
  const edgeBlocks = [{
    value: 'PLA Matte Marine Blue',
    lines: [{
      value: 'PLA Matte Marine Blue',
      cornerPoints: [{ x: 50, y: 50 }, { x: 300, y: 50 }, { x: 300, y: 120 }, { x: 50, y: 120 }],
      words: []
    }]
  }]
  assert.equal(ocrOverlapsCenterReticle(centerBlocks, 1000, 1000), true)
  assert.equal(ocrOverlapsCenterReticle(edgeBlocks, 1000, 1000), false)

  textRecognition.init = async () => true
  textRecognition.recognizeText = async () => ({ value: 'PLA Matte Marine Blue', blocks: centerBlocks })
  const svc = new CoreVisionOcrService()
  const ocrRes = await svc.recognizeFromPixelMap({ async getImageInfo() { return { size: { width: 1000, height: 1000 } } } })
  assert.equal(ocrRes.status, OcrStatus.Text)
  assert.equal(ocrRes.crosshairOverlapsText, true)

  const v = fixture()
  const redSample = { l: 50, a: 60, b: 40 }
  const overlapped = matcher.match([v], {
    primaryLab: redSample,
    ocrText: ocrRes.text,
    crosshairOverlapsText: ocrRes.crosshairOverlapsText
  })
  assert.equal(overlapped.stickerSurfaceAutoDeprioritized, true)
  assert.equal(overlapped.stickerSurfaceReasonKind, StickerSurfaceReasonKind.CROSSHAIR_ON_TEXT)
  assert.equal(overlapped.candidates[0].reasonKind, MatchReasonKind.STICKER_PRIORITY_MAT_COLOR)

  // highGlareRatio relaxes lightness sensitivity in adaptive ΔE
  const brightShift = { l: v.lab.l + 14, a: v.lab.a, b: v.lab.b }
  const normal = matcher.match([v], { primaryLab: brightShift, highGlareRatio: false })
  const glare = matcher.match([v], { primaryLab: brightShift, highGlareRatio: true })
  assert.ok(glare.candidates[0].deltaE < normal.candidates[0].deltaE)
})

test('ocrOnly without primaryLab works cleanly and clearing ocrOnly restores dual-color ranking', () => {
  const marine = fixture()
  const white = { l: 94, a: 0, b: 1 }
  const dual = { ...marine, id: 'DUAL', nameEn: 'Dual Blue White', nameZh: '双色蓝白',
    colorHexes: ['0078BFFF', 'FFFFFFFF'], labColors: [marine.lab, white] }
  const vs = [marine, dual]

  // ocrOnly mode without primaryLab ranks via OCR only
  const ocrOnlyRes = matcher.match(vs, {
    primaryLab: null,
    secondaryLab: white,
    ignoreColor: true,
    ocrText: 'PLA Matte Marine Blue'
  })
  assert.equal(ocrOnlyRes.mode, MatchMode.OCR_ONLY)
  assert.equal(ocrOnlyRes.candidates[0].variant.id, marine.id)
  assert.equal(ocrOnlyRes.candidates[0].deltaE, null)

  // Clearing ocrOnly (as toggleSecondColor() does) immediately activates dual-color ranking
  const dualRes = matcher.match(vs, {
    primaryLab: marine.lab,
    secondaryLab: white,
    ignoreColor: false
  })
  assert.equal(dualRes.mode, MatchMode.COLOR_ONLY)
  assert.equal(dualRes.candidates[0].variant.id, 'DUAL')
  assert.equal(dualRes.candidates[0].reasonKind, MatchReasonKind.COLOR_ONLY_DUAL)
})

test('F16 (E5): SnapFramePipeline advances weak-token expiry on empty OCR frames without decaying on non-OCR color frames', async () => {
  const marine = fixture()
  const vs = [marine]
  let clockMs = 0
  let ocrCalls = 0
  let nextOcr = { status: OcrStatus.Text, text: '95A', crosshairOverlapsText: false }
  const pipeline = new SnapFramePipeline({
    now: () => clockMs,
    isZh: () => false,
    catalog: () => vs,
    matchQuery: q => matcher.match(vs, q).candidates,
    captureFrame: async () => ({ async release() {} }),
    sampleSwatch: async () => ({ rgb: { r: 0, g: 120, b: 191 }, glareRatio: 0, highGlareRatio: false }),
    recognizeOcr: async () => { ocrCalls++; return nextOcr },
    onStateSync: () => {},
    onMatches: () => {},
    onPreviewFailed: () => { throw new Error('preview must not fail') }
  })

  // Frame 1 (t=0, OCR pass): weak token '95A' stays pending (not locked)
  await pipeline.sample(false)
  assert.equal(ocrCalls, 1)
  assert.equal(pipeline.ocrTokens.length, 0)

  // Two non-OCR color-only frames (t=220, t=440) MUST NOT invoke OCR or decay pending '95A'
  clockMs = 220
  await pipeline.sample(false)
  clockMs = 440
  await pipeline.sample(false)
  assert.equal(ocrCalls, 1)

  // Next OCR pass (t=660) sees '95A' again -> hits === 2 locks TPU
  clockMs = 660
  await pipeline.sample(false)
  assert.equal(ocrCalls, 2)
  assert.equal(pipeline.ocrTokens.some(t => t.canonical === 'TPU'), true)

  // E5 repro: strong token locks immediately & survives 5 empty OCR frames, while '95A' expires after 5 empty OCR frames
  pipeline.clearSignals()
  pipeline.invalidate()
  clockMs = 2000
  nextOcr = { status: OcrStatus.Text, text: 'PLA Matte 95A', crosshairOverlapsText: false }
  await pipeline.sample(false)
  assert.deepEqual(pipeline.ocrTokens.map(t => t.canonical), ['PLA', 'matte'])

  nextOcr = { status: OcrStatus.Empty, text: '', crosshairOverlapsText: false }
  for (let i = 1; i <= 5; i++) {
    clockMs += 660
    await pipeline.sample(false)
  }
  // 6th OCR pass sees '95A' again -> MUST NOT lock TPU, while locked PLA + matte remain preserved
  clockMs += 660
  nextOcr = { status: OcrStatus.Text, text: '95A', crosshairOverlapsText: false }
  await pipeline.sample(false)
  assert.equal(pipeline.ocrTokens.some(t => t.canonical === 'TPU'), false)
  assert.equal(pipeline.ocrAcc.buildSignals().basePolymers.has('TPU'), false)
  assert.deepEqual(pipeline.ocrTokens.map(t => t.canonical), ['PLA', 'matte'])
})

test('F17 (E12): SnapFramePipeline handles first-frame failure notice, coherent fallback snapshot, release rejection, and ocrOnly/dual transitions', async () => {
  const marine = fixture()
  const white = { l: 94, a: 0, b: 1 }
  const red = { ...marine, id: 'RED', nameEn: 'Scarlet Red', nameZh: '正红',
    colorHexes: ['D21E0FFF'], lab: { l: 47, a: 66, b: 51 }, labColors: [{ l: 47, a: 66, b: 51 }] }
  const dual = { ...marine, id: 'DUAL', nameEn: 'Dual Blue White', nameZh: '双色蓝白',
    colorHexes: ['0078BFFF', 'FFFFFFFF'], labColors: [marine.lab, white] }
  const vs = [marine, red, dual]

  let clockMs = 0
  let failCapture = true
  let failOcr = false
  let failRelease = false
  let nextRgb = { r: 0, g: 120, b: 191 }
  let nextOcrText = 'PLA Matte Marine Blue'
  const matchesCalls = []
  const notices = []
  let previewFailed = 0

  const pipeline = new SnapFramePipeline({
    now: () => clockMs,
    isZh: () => false,
    catalog: () => vs,
    matchQuery: q => matcher.match(vs, q).candidates,
    captureFrame: async () => {
      if (failCapture) throw new Error('surface buffer unavailable')
      return {
        async release() {
          if (failRelease) throw new Error('surface already detached')
        }
      }
    },
    sampleSwatch: async () => ({ rgb: nextRgb, glareRatio: 0, highGlareRatio: false }),
    recognizeOcr: async () => {
      if (failOcr) throw new Error('ocr frame failed')
      return { status: nextOcrText ? OcrStatus.Text : OcrStatus.Empty, text: nextOcrText, crosshairOverlapsText: false }
    },
    onStateSync: () => {},
    onMatches: payload => matchesCalls.push(payload),
    onShutterNotice: kind => notices.push(kind),
    onPreviewFailed: () => { previewFailed++ }
  })

  // Case 1 (E12): First-frame shutter failure with NO cached snapshot -> retry notice, 0 matches, preview stays alive
  await pipeline.sample(true)
  assert.equal(matchesCalls.length, 0)
  assert.equal(pipeline.shutterNotice, 'retry')
  assert.equal(notices.at(-1), 'retry')
  assert.equal(previewFailed, 0)
  assert.equal(pipeline.busy, false)

  // R12: Normal live preview frame 220ms later caches Marine Blue snapshot WITHOUT yanking away 'retry' notice
  failCapture = false
  clockMs = 220
  await pipeline.sample(false)
  assert.equal(pipeline.shutterNotice, 'retry')
  assert.equal(pipeline.live.rows[0].id, marine.id)
  // Explicit user dismiss clears 'retry' cleanly
  pipeline.dismissShutterNotice()
  assert.equal(pipeline.shutterNotice, 'none')

  // Case 2 (E12): Shutter fails AFTER sampling a DIFFERENT color (Red) -> falls back ONLY to coherent Marine Blue snapshot
  pipeline.live.focused = true
  nextRgb = { r: 210, g: 30, b: 15 }
  failOcr = true
  clockMs = 1000
  await pipeline.sample(true)
  assert.equal(matchesCalls.length, 1)
  assert.equal(matchesCalls[0].fromPreviousFrame, true)
  assert.equal(matchesCalls[0].primaryHex, '#0078BF')
  assert.equal(matchesCalls[0].candidates[0].variant.id, marine.id)
  assert.equal(pipeline.shutterNotice, 'previous_frame')
  assert.equal(previewFailed, 0)
  assert.equal(pipeline.busy, false)

  // Case 3 (E12): Post-publish frame.release() rejection MUST publish matches EXACTLY ONCE (never double-fire)
  pipeline.live.focused = false
  failOcr = false
  failRelease = true
  nextRgb = { r: 0, g: 120, b: 191 }
  clockMs = 1800
  await pipeline.sample(true)
  assert.equal(matchesCalls.length, 2)
  assert.equal(matchesCalls[1].fromPreviousFrame, false)
  assert.equal(pipeline.shutterNotice, 'none')
  assert.equal(previewFailed, 0)
  assert.equal(pipeline.busy, false)

  // Case 4: ocrOnly reranks without rgb (primaryLab guarded undefined), toggleSecondColor clears ocrOnly, clearSignals drops cached snapshot
  failRelease = false
  pipeline.ocrOnly = true
  pipeline.rgb = []
  pipeline.rerank()
  assert.equal(pipeline.live.rows[0].id, marine.id)
  assert.equal(pipeline.live.rows[0].match.mode, MatchMode.OCR_ONLY)

  pipeline.rgb = [255, 255, 255]
  pipeline.toggleSecondColor()
  assert.equal(pipeline.ocrOnly, false)
  assert.deepEqual(pipeline.secondRgb, [255, 255, 255])

  pipeline.clearSignals()
  failCapture = true
  clockMs = 2600
  await pipeline.sample(true)
  assert.equal(matchesCalls.length, 2)
  assert.equal(pipeline.shutterNotice, 'retry')
})

test('R12: Ordinary preview ticks preserve retry notice, and empty live frames clear cached shutter fallback', async () => {
  const marine = fixture()
  const vs = [marine]
  let clockMs = 10000
  let failCapture = true
  let failRelease = false
  let emptyRanking = false
  const matchesCalls = []
  const noticeLog = []

  const pipeline = new SnapFramePipeline({
    now: () => clockMs,
    isZh: () => false,
    catalog: () => vs,
    matchQuery: q => emptyRanking ? [] : matcher.match(vs, q).candidates,
    captureFrame: async () => {
      if (failCapture) throw new Error('surface frame unavailable')
      return {
        async release() {
          if (failRelease) throw new Error('release rejected')
        }
      }
    },
    sampleSwatch: async () => ({ rgb: { r: 0, g: 120, b: 191 }, glareRatio: 0, highGlareRatio: false }),
    recognizeOcr: async () => ({ status: OcrStatus.Text, text: 'PLA Matte Marine Blue', crosshairOverlapsText: false }),
    onStateSync: () => {},
    onMatches: payload => matchesCalls.push(payload),
    onShutterNotice: kind => noticeLog.push([clockMs, kind]),
    onPreviewFailed: () => { throw new Error('preview must not fail') }
  })

  // 1) First shutter capture fails at t=10000 -> retry notice appears
  await pipeline.sample(true)
  assert.deepEqual(noticeLog, [[10000, 'retry']])
  assert.equal(pipeline.shutterNotice, 'retry')
  assert.equal(matchesCalls.length, 0)

  // Ordinary preview ticks at +220ms, +440ms, +660ms succeed -> MUST NOT clear 'retry'
  failCapture = false
  for (const t of [10220, 10440, 10660]) {
    clockMs = t
    await pipeline.sample(false)
    assert.equal(pipeline.shutterNotice, 'retry')
  }
  assert.deepEqual(noticeLog, [[10000, 'retry']])

  // Tapping shutter retry clears 'retry' and publishes once even if release() rejects
  failRelease = true
  clockMs = 10900
  await pipeline.sample(true)
  assert.equal(pipeline.shutterNotice, 'none')
  assert.equal(matchesCalls.length, 1)
  assert.equal(matchesCalls[0].fromPreviousFrame, false)
  assert.deepEqual(noticeLog, [[10000, 'retry'], [10900, 'none']])

  // 2) Valid live frame with non-empty candidates -> later valid live frame with EMPTY candidates -> shutter failure
  // MUST NOT resurrect the older non-empty Marine Blue snapshot!
  failRelease = false
  emptyRanking = false
  clockMs = 20000
  await pipeline.sample(false)

  emptyRanking = true
  clockMs = 20300
  await pipeline.sample(false)

  failCapture = true
  clockMs = 20600
  await pipeline.sample(true)
  assert.equal(matchesCalls.length, 1)
  assert.equal(pipeline.shutterNotice, 'retry')

  // Explicit dismiss clears retry notice
  pipeline.dismissShutterNotice()
  assert.equal(pipeline.shutterNotice, 'none')
})

test('SnapTab, CandidateSheet and SnapControls maintain ArkUI V2 component structure and F17 UI bindings', () => {
  const readEts = rel => readFileSync(new URL('../../entry/src/main/ets/' + rel, import.meta.url), 'utf8')
  const snapTab = readEts('components/SnapTab.ets')
  assert.match(snapTab, /struct LiveMatchCard/)
  assert.doesNotMatch(snapTab, /@Builder\s+liveCard\s*\(/)
  assert.match(snapTab, /new SnapFramePipeline\(/)
  assert.match(snapTab, /app\.string\.snap_shutter_retry/)

  const candidateSheet = readEts('components/CandidateSheet.ets')
  assert.match(candidateSheet, /struct MatchCandidateCard/)
  assert.doesNotMatch(candidateSheet, /@Builder\s+matchCard\s*\(/)
  assert.match(candidateSheet, /StatusPill\(\{\s*text:\s*pill,\s*tone:\s*StatusTone\.Info\s*\}\)/)
  assert.match(candidateSheet, /app\.string\.snap_shutter_previous_frame/)
  assert.doesNotMatch(candidateSheet, /\bstatusPill\s*\(/)

  const snapControls = readEts('components/SnapControls.ets')
  assert.match(snapControls, /Flex\(\{[\s\S]*?space:\s*\{\s*main:\s*LengthMetrics\.vp\(/)
})
