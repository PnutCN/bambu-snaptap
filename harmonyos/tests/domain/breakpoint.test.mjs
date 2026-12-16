// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  barHeight,
  listLanes,
  resolveNavigationMode,
  resolvePaneBudget,
  resolveHoverLayout,
  resolveModalHost,
  classifyHeightBreakpoint,
  classifyWidthBreakpoint,
  computeCameraSurfaceRect,
  hasSquareMatte,
  contentMaxWidth,
  defaultWindowLayoutMetrics,
  mapSystemHeightBreakpoint,
  mapSystemWidthBreakpoint,
  pageHorizontalMargin,
} from '../../entry/src/main/ets/theme/BreakpointSystem.ets'
import { StickyOcrAccumulator } from '../../entry/src/main/ets/domain/OcrNormalizer.ets'
import { FilamentMatcher } from '../../entry/src/main/ets/domain/FilamentMatcher.ets'
import { InMemorySpoolLedger } from '../../entry/src/main/ets/domain/SpoolLedgerModels.ets'
import { UidAllocator } from '../../entry/src/main/ets/domain/UidAllocator.ets'
import { catalog } from './fixtures.mjs'

function metrics(w, h, overrides = {}) {
  return { ...defaultWindowLayoutMetrics(), winWidthVp: w, winHeightVp: h, widthBp: classifyWidthBreakpoint(w),
    heightBp: classifyHeightBreakpoint(w, h), safeTopVp: 0, safeBottomVp: 0, ...overrides }
}

test('API 12 uses precise width and aspect ratio, system overrides remain independent', () => {
  for (const [w, bp] of [[319.9,'xs'], [320,'sm'], [599.9,'sm'], [600,'md'], [839.9,'md'], [840,'lg'],
    [1439.9,'lg'], [1440,'xl']]) assert.equal(classifyWidthBreakpoint(w), bp)
  for (const [h, bp] of [[799.9,'sm'], [800,'md'], [1199.9,'md'], [1200,'lg']]) {
    assert.equal(classifyHeightBreakpoint(1000, h), bp)
  }
  assert.equal(mapSystemWidthBreakpoint(3, 440), 'lg')
  assert.equal(mapSystemHeightBreakpoint(2, 747, 813), 'lg')
  assert.equal(pageHorizontalMargin('sm', 440), 20)
  assert.equal(pageHorizontalMargin('xs', 300), 12)
  assert.equal(contentMaxWidth('xl'), 720)
  assert.equal(defaultWindowLayoutMetrics().heightBp, 'lg')
})

test('navigation is independent of lane, studio and master-detail budgets', () => {
  for (const [w, h, nav, split, studio] of [
    [326,326,'compact',false,false], [440,707,'compact',false,false], [580,365,'compact',false,false],
    [707,440,'horizontal',false,false], [710,780,'horizontal',false,false], [747,813,'horizontal',false,false],
    [682,744,'horizontal',false,false], [709,744,'horizontal',false,false], [1061,744,'rail',true,true],
    [1107,776,'rail',true,true], [853,1888,'compact',false,false], [850,360,'rail',false,false],
    [960,1440,'rail',false,false], [840,790,'rail',false,false], [600,600,'horizontal',false,false],
    [385,780,'compact',false,false], [800,1280,'compact',false,false]
  ]) {
    const m = metrics(w,h)
    const net = h - (nav === 'rail' ? 0 : barHeight(m))
    assert.equal(resolveNavigationMode(m), nav, w + ' nav')
    assert.equal(resolvePaneBudget('Catalog', m, net - 56).split, split, w + ' catalog')
    assert.equal(resolvePaneBudget('Snap', m, net).split, studio, w + ' camera')
  }
  assert.equal(resolveNavigationMode(metrics(900,1620)), 'compact')
  assert.equal(resolveNavigationMode(metrics(900,360,{safeBottomVp:41})), 'compact')
  assert.equal(resolveNavigationMode(metrics(900,360,{safeBottomVp:40})), 'rail')
  assert.equal(barHeight(metrics(326,326,{safeBottomVp:32})),80)
  assert.equal(barHeight(metrics(319,710)),60)
  assert.equal(resolvePaneBudget('Snap',metrics(326,326),270).isSmallSquare,true)
  assert.equal(resolvePaneBudget('Snap',metrics(707,440),384).isShortLandscape,true)
})

for (const [page, width, height] of [['Catalog',752,400], ['Inspector',640,360], ['Ledger',600,400], ['Snap',800,480]]) {
  test(page + ' gates both independent net dimensions, ±1vp with lateral insets', () => {
    for (const dw of [-1,0,1]) for (const dh of [-1,0,1]) {
      const m = metrics(width + dw + (page === 'Snap' ? 85 : page === 'Catalog' ? 164 : 64) + 18, 700, {safeLeftVp:11, safeRightVp:7})
      const b = resolvePaneBudget(page,m,height + dh)
      assert.equal(b.split,dw >= 0 && dh >= 0)
      assert.equal(b.left + b.right, width + dw + (b.split ? 0 : page === 'Snap' ? 1 : 16))
      if (b.split) assert.ok(b.left >= (page === 'Snap' ? 440 : 280))
    }
  })
}

test('lane and toolbar decisions use the actual left slot, without a phantom gap on single panes', () => {
  for (const [w,l,r] of [[710,662,0],[747,699,0],[840,692,0],[1000,460,376],[1061,493,404]]) {
    const b = resolvePaneBudget('Catalog',metrics(w,780),600)
    assert.deepEqual([b.left,b.right,b.lanes,b.inlineToolbar],[l,r,l >= 618 ? 3 : 2,l >= 424])
  }
  for (const [page, min] of [['Catalog',328],['Ledger',480]]) {
    for (const d of [-1,0,1]) {
      const b = resolvePaneBudget(page,metrics(min+(page === 'Catalog' ? 32 : 40)+d,900),500)
      assert.equal(b.left,min+d)
      assert.equal(b.lanes,d < 0 ? 1 : 2)
      assert.equal(resolvePaneBudget(page,metrics(464+d,780),480).inlineToolbar,d >= 0)
    }
  }
  assert.equal(resolvePaneBudget('Ledger',metrics(1440,2000),1000).lanes,4)
  assert.equal(resolvePaneBudget('Snap',metrics(1000,750),750).right,366)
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

function folded(rotation, rect, live = false) {
  return metrics(440,707,{foldStatus:3,isFoldable:true,displayRotationDeg:rotation,geometry:{
    displayId:1,regionDisplayId:1,naturalWidthPx:rotation % 180 ? 1600 : 1000,
    naturalHeightPx:rotation % 180 ? 1000 : 1600, density:2, live,
    windowRect:{left:40,top:80,width:880,height:1414},rects:[rect]
  }})
}

test('all physical rotations and already oriented rectangles honor window and Snap origins', () => {
  const oriented = {left:0,top:680,width:1000,height:40}
  const bounds = {left:10,top:30,width:420,height:600}
  for (const [degrees,rect] of [[0,oriented], [90,{left:680,top:0,width:40,height:1000}],
    [180,{...oriented,top:880}], [270,{left:880,top:0,width:40,height:1000}]]) {
    for (const m of [folded(degrees,rect), folded(degrees,oriented,true)]) {
      assert.deepEqual(resolveHoverLayout(m,bounds),{upperEnd:264,lowerStart:320,interactionTop:320,
        interactionHeight:280,twoColumns:true})
      assert.equal(resolveModalHost(m),'hoverLower')
    }
  }
})

test('reject ambiguous, off-window, foreign, vertical, multi-axis and XT2 creases', () => {
  const rect = {left:0,top:680,width:1000,height:40}
  const m = folded(0,rect)
  for (const status of [0,1,2,13,21,22,23]) assert.equal(resolveHoverLayout({...m,foldStatus:status}),undefined)
  for (const r of [{...rect,width:2},{...rect,width:500},{...rect,top:1550}]) {
    assert.equal(resolveHoverLayout(folded(0,r)),undefined)
  }
  for (const overrides of [{regionDisplayId:2},{rects:[rect,rect]},{rects:[]}]) {
    assert.equal(resolveHoverLayout({...m,geometry:{...m.geometry,...overrides}}),undefined)
  }
})

test('short upper pane stays in safe half and all versions override an already open bottom or center sheet', () => {
  const short = folded(0,{left:0,top:260,width:1000,height:40})
  const h = resolveHoverLayout(short)
  assert.ok(h.upperEnd < 144)
  assert.equal(h.interactionTop,h.lowerStart)
  assert.equal(h.interactionHeight+h.lowerStart,707)
  assert.equal(resolveModalHost(metrics(440,707)), 'bottom')
  assert.equal(resolveModalHost(metrics(747,813)), 'center')
  assert.equal(resolveModalHost(short),'hoverLower')
})

test('sheet options track native support and interactive dismissal checks the live lock', async t => {
  const { deviceInfo } = await import('./stage-kits.mjs')
  const previous = deviceInfo.sdkApiVersion
  globalThis.$r = name => name
  globalThis.SheetType = { CENTER: 'center', BOTTOM: 'bottom' }
  globalThis.SheetSize = { LARGE: 'large', MEDIUM: 'medium' }
  t.after(() => {
    deviceInfo.sdkApiVersion = previous
    delete globalThis.$r
    delete globalThis.SheetType
    delete globalThis.SheetSize
  })
  const { sheetOptions } = await import('../../entry/src/main/ets/theme/HarmonyDesignTokens.ets')
  const short = folded(0,{left:0,top:260,width:1000,height:40})
  for (const sdk of [12,13,14,15,20,26]) {
    deviceInfo.sdkApiVersion = sdk
    let allowed = false
    const canDismiss = () => allowed
    const center = sheetOptions(metrics(747,813),canDismiss)
    assert.equal(center.preferType,'center')
    assert.equal(center.enableHoverMode,sdk >= 14 ? true : undefined)
    assert.equal(center.radius,sdk >= 15 ? 32 : undefined)
    const bottom = sheetOptions(metrics(440,707),canDismiss)
    assert.equal(bottom.preferType,'bottom')
    assert.equal(bottom.enableHoverMode,undefined)
    assert.equal(sheetOptions(short,canDismiss).preferType,undefined)
    let count = 0
    const action = { dismiss: () => count++ }
    bottom.onWillDismiss(action)
    assert.equal(count,0)
    allowed = true
    bottom.onWillDismiss(action)
    assert.equal(count,1)
  }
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

import { resolveSnapStudioLayout } from '../../entry/src/main/ets/theme/BreakpointSystem.ets'
import { catalogPresentation } from '../../entry/src/main/ets/app/WriteSession.ets'

test('studio requires both slot and height, hover overrides all immersive modes', () => {
  for (const [w,h,net,mode] of [[326,326,266,'SmallSquare'],[707,440,352,'ShortLandscape'],
    [440,707,610,'Compact'],[716,780,682,'SquareFold'],[747,813,700,'SquareFold'],
    [840,744,690,'SquareFold'],[884,744,690,'SquareFold'],[885,744,480,'WideStudio'],
    [1061,744,479,'ShortLandscape'],[1061,744,480,'WideStudio'],[853,1888,1700,'Compact']]) {
    assert.equal(resolveSnapStudioLayout(metrics(w,h),net,false),mode)
    assert.equal(resolveSnapStudioLayout(metrics(w,h),net,true),'Hover')
  }
})

test('a catalog browse preview collapses silently, held operations follow the available host', () => {
  assert.equal(catalogPresentation(true,false,false,false),'inline')
  assert.equal(catalogPresentation(false,false,false,false),'none')
  assert.equal(catalogPresentation(false,true,false,false),'none')
  assert.equal(catalogPresentation(false,false,true,false),'sheet')
  assert.equal(catalogPresentation(false,true,true,false),'hoverLower')
  assert.equal(catalogPresentation(true,false,true,true),'inline')
  assert.equal(catalogPresentation(false,false,false,true),'sheet')
})

test('catalog and ledger keep their own minimum card widths with 12 vp gutters', () => {
  for (const split of [false,true]) {
    for (const [page,width] of [['Catalog',328],['Ledger',480]]) {
      assert.equal(listLanes(page,width-1,split),1)
      assert.equal(listLanes(page,width,split),2)
      assert.equal(listLanes(page,539,split,1.151),1)
      assert.equal(listLanes(page,540,split,1.45),2)
      assert.equal(listLanes(page,4096,split,1.45),4)
    }
  }
})

test('square content inside a camera stream fills the viewport only with exact symmetric padding', () => {
  const line = new Uint8Array(1280 * 4)
  assert.equal(hasSquareMatte(line,720),false)
  line.fill(120,280*4,1000*4)
  assert.equal(hasSquareMatte(line,720),true)
  assert.equal(hasSquareMatte(line,718),false)
  line[8] = 3
  assert.equal(hasSquareMatte(line,720),false)
  for (const [w,h,rot] of [[1080,2440,90],[1320,2120,270],[2120,1320,0],[2240,2440,180]]) {
    const r = computeCameraSurfaceRect(w,h,1280,720,rot,true)
    assert.equal(Math.min(r.surfaceWidth,r.surfaceHeight),Math.max(w,h))
    assert.ok(Math.abs(r.offsetX * 2 + r.surfaceWidth - w) <= 1)
    assert.ok(Math.abs(r.offsetY * 2 + r.surfaceHeight - h) <= 1)
  }
})
