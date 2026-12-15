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
