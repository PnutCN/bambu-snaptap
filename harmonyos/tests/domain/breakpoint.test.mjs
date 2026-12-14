// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  cardListLanes,
  classifyHeightBreakpoint,
  classifyWidthBreakpoint,
  computeCameraSurfaceRect,
  contentMaxWidth,
  defaultWindowLayoutMetrics,
  mapSystemHeightBreakpoint,
  mapSystemWidthBreakpoint,
  pageHorizontalMargin,
  useCenterSheet,
  useHoverSplitSnapLayout,
  useInlineToolbar,
  useSideRailTabs,
  useSplitInspectorLayout,
  useSplitSnapLayout
} from '../../entry/src/main/ets/theme/BreakpointSystem.ets'
import { StickyOcrAccumulator } from '../../entry/src/main/ets/domain/OcrNormalizer.ets'
import { FilamentMatcher } from '../../entry/src/main/ets/domain/FilamentMatcher.ets'
import { InMemorySpoolLedger } from '../../entry/src/main/ets/domain/SpoolLedgerModels.ets'
import { UidAllocator } from '../../entry/src/main/ets/domain/UidAllocator.ets'
import { catalog } from './fixtures.mjs'

test('Multi-form-factor breakpoints cover xs, straight sm, wide-straight sm, foldable md, tri-fold lg, and 2-in-1 xl', () => {
  // Pura X outer screen (xs)
  assert.equal(classifyWidthBreakpoint(280), 'xs')
  assert.equal(pageHorizontalMargin('xs', 280), 12)
  assert.equal(cardListLanes('xs', 280), 1)
  assert.equal(useSideRailTabs('xs'), false)
  assert.equal(useCenterSheet('xs'), false)

  // Mate 90 Pro straight phone (sm: 365vp)
  assert.equal(classifyWidthBreakpoint(365), 'sm')
  assert.equal(classifyHeightBreakpoint(365, 809), 'lg')
  assert.equal(pageHorizontalMargin('sm', 365), 16)
  assert.equal(cardListLanes('sm', 365), 1)
  assert.equal(useSplitSnapLayout('sm', 365, 809, 'lg'), false)
  assert.equal(useInlineToolbar('sm'), false)

  // Pura X View wide-straight phone (sm >= 420vp: 440x744vp)
  assert.equal(classifyWidthBreakpoint(440), 'sm')
  assert.equal(pageHorizontalMargin('sm', 440), 20)
  assert.equal(cardListLanes('sm', 440), 1)
  assert.equal(useSplitSnapLayout('sm', 440, 744, 'lg'), false)

  // Landscape phone (sm width 580 > height 365, heightBp = sm -> shift layout for camera)
  assert.equal(classifyHeightBreakpoint(580, 365), 'sm')
  assert.equal(useSplitSnapLayout('sm', 580, 365, 'sm'), true)

  // Pura X wide-fold unfolded / Mate X dual-fold unfolded (md: 720x780, near-square heightBp = md)
  assert.equal(classifyWidthBreakpoint(720), 'md')
  assert.equal(classifyHeightBreakpoint(720, 780), 'md')
  assert.equal(pageHorizontalMargin('md', 720), 24)
  assert.equal(cardListLanes('md', 720), 2)
  assert.equal(useSideRailTabs('md'), false)
  assert.equal(useSplitSnapLayout('md', 720, 780, 'md'), true)
  assert.equal(useSplitInspectorLayout('md'), true)
  assert.equal(useInlineToolbar('md'), true)
  assert.equal(useCenterSheet('md'), true)
  assert.equal(contentMaxWidth('md'), 640)

  // Mate XT tri-fold unfolded / MatePad tablet (lg: 960vp & 1200vp)
  assert.equal(classifyWidthBreakpoint(960), 'lg')
  assert.equal(pageHorizontalMargin('lg', 960), 32)
  assert.equal(cardListLanes('lg', 960), 2)
  assert.equal(cardListLanes('lg', 1200), 3)
  assert.equal(useSideRailTabs('lg'), true)
  assert.equal(useSplitSnapLayout('lg', 960, 740, 'sm'), true)
  assert.equal(useCenterSheet('lg'), true)
  assert.equal(contentMaxWidth('lg'), 680)

  // 2-in-1 / large MatePad Pro (xl >= 1440vp)
  assert.equal(classifyWidthBreakpoint(1500), 'xl')
  assert.equal(cardListLanes('xl', 1500), 4)
  assert.equal(useSideRailTabs('xl'), true)
  assert.equal(useCenterSheet('xl'), true)
  assert.equal(contentMaxWidth('xl'), 760)
})

test('API 13+ system WidthBreakpoint / HeightBreakpoint enum mapping and camera surface rect math', () => {
  assert.equal(mapSystemWidthBreakpoint(0, 390), 'xs')
  assert.equal(mapSystemWidthBreakpoint(1, 390), 'sm')
  assert.equal(mapSystemWidthBreakpoint(2, 390), 'md')
  assert.equal(mapSystemWidthBreakpoint(3, 390), 'lg')
  assert.equal(mapSystemWidthBreakpoint(4, 390), 'xl')
  assert.equal(mapSystemWidthBreakpoint(99, 720), 'md')

  assert.equal(mapSystemHeightBreakpoint(0, 390, 844), 'sm')
  assert.equal(mapSystemHeightBreakpoint(1, 390, 844), 'md')
  assert.equal(mapSystemHeightBreakpoint(2, 390, 844), 'lg')
  assert.equal(mapSystemHeightBreakpoint(-1, 800, 500), 'sm')

  // Portrait straight phone container (1080x2340) with 1280x720 camera stream -> aspect-fill center crop
  const portraitRect = computeCameraSurfaceRect(1080, 2340, 1280, 720)
  assert.ok(portraitRect)
  assert.equal(portraitRect.surfaceHeight, 2340)
  assert.ok(portraitRect.surfaceWidth > 1080)
  assert.ok(portraitRect.offsetX < 0)
  assert.equal(portraitRect.offsetY, 0)

  // Foldable near-square container (1000x1000) with 1280x720 portrait-rotated stream -> no stretch distortion
  const squareRect = computeCameraSurfaceRect(1000, 1000, 1280, 720, 90)
  assert.ok(squareRect)
  assert.equal(squareRect.surfaceWidth, 1000)
  assert.ok(squareRect.surfaceHeight > 1000)
  assert.equal(squareRect.offsetX, 0)
  assert.ok(squareRect.offsetY < 0)

  // Landscape passthrough webcam (rotation = 0) on portrait phone -> full-bleed center crop with zero top/bottom bars
  const webcamRect = computeCameraSurfaceRect(1280, 2600, 1280, 720, 0)
  assert.ok(webcamRect)
  assert.equal(webcamRect.surfaceHeight, 2600)
  assert.ok(webcamRect.surfaceWidth > 4000)
  assert.ok(webcamRect.offsetX < 0)
  assert.equal(webcamRect.offsetY, 0)

  assert.equal(computeCameraSurfaceRect(0, 1000, 1280, 720), null)
})

test('SpoolLedger updateNote and UidAllocator computeAllCapacities work cleanly', async () => {
  const ledger = new InMemorySpoolLedger()
  const allocator = new UidAllocator(ledger)
  const marine = catalog.variants.find(v => v.nameEn === 'Marine Blue' && v.material === 'PLA Matte')
  assert.ok(marine)
  const capsBefore = await allocator.computeAllCapacities(catalog.variants)
  assert.equal(capsBefore.size, catalog.variants.length)
  const beforeCap = capsBefore.get(marine.id)
  assert.ok(beforeCap && beforeCap.maxNewDualTagSpools > 0)

  const plan = await allocator.planAndReserveSpool(marine, 2, '878787')
  assert.equal(plan.kind, 'READY')
  assert.equal(await ledger.updateNote(plan.spoolId, '  AMS Slot 2  '), true)
  const rows = await ledger.listSpools()
  assert.equal(rows[0].spool.note, 'AMS Slot 2')
  assert.equal(await ledger.updateNote(plan.spoolId, '   '), true)
  assert.equal((await ledger.listSpools())[0].spool.note, null)

  const capsAfter = await allocator.computeAllCapacities(catalog.variants)
  assert.equal(capsAfter.get(marine.id).maxNewDualTagSpools, beforeCap.maxNewDualTagSpools - 1)
})

test('Half-folded hover crease avoidance and default window layout safe-area defaults', () => {
  const defaults = defaultWindowLayoutMetrics()
  assert.equal(defaults.safeLeftVp, 0)
  assert.equal(defaults.safeRightVp, 0)
  assert.equal(defaults.foldCreaseTopVp, 0)
  assert.equal(defaults.foldCreaseBottomVp, 0)
  assert.equal(defaults.displayRotationDeg, 0)

  // Half-folded tabletop posture (foldStatus === 3) with horizontal hinge at 360..396vp on 780vp display
  assert.equal(useHoverSplitSnapLayout(3, 360, 396, 780), true)
  // Unfolded flat (foldStatus === 1) or folded (2) or zero crease must not activate hover split
  assert.equal(useHoverSplitSnapLayout(1, 360, 396, 780), false)
  assert.equal(useHoverSplitSnapLayout(3, 0, 0, 780), false)
  assert.equal(useHoverSplitSnapLayout(3, 100, 120, 780), false)
  assert.equal(useHoverSplitSnapLayout(3, 600, 660, 780), false)
})

test('StickyOcrAccumulator preserves exact 5-digit codes, rawFinishHints (HF/Silk+), and frees slots on dismiss', () => {
  const acc = new StickyOcrAccumulator(6)
  // Bambu 5-digit code + PETG HF must survive into structured OcrSignals without re-parse loss
  const petgHf = catalog.variants.find(v => v.material === 'PETG HF' && v.filamentCode)
  assert.ok(petgHf)
  assert.equal(acc.ingest(`Bambu Lab PETG HF ${petgHf.filamentCode} 230-260°C`, catalog.variants), true)
  const sig = acc.buildSignals()
  assert.equal(sig.exactCodes.has(petgHf.filamentCode), true)
  assert.equal(sig.basePolymers.has('PETG'), true)
  assert.equal(sig.rawFinishHints.has('hf'), true)
  assert.deepEqual(sig.hotendTempRangeC, { first: 230, last: 260 })

  const matcher = new FilamentMatcher()
  const res = matcher.match(catalog.variants, { ocrSignals: sig, ignoreColor: true, topK: 3 })
  assert.equal(res.candidates[0].variant.id, petgHf.id)
  assert.equal(res.candidates[0].reasonKind, 'EXACT_CODE')

  // Dismissing a token removes it from signals and frees a visible slot under maxVisible
  const codeToken = acc.visibleTokens().find(t => t.canonical === petgHf.filamentCode)
  assert.ok(codeToken)
  assert.equal(acc.dismiss(codeToken.id), true)
  assert.equal(acc.buildSignals().exactCodes.has(petgHf.filamentCode), false)
})
