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
