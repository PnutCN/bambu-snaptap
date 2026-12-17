// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { resolveStudioLayout, wholeCandidatePage } from '../../entry/src/main/ets/theme/StudioLayout.ets'
import { classifyWidthBreakpoint, classifyHeightBreakpoint, defaultWindowLayoutMetrics,
  resolvePaneBudget } from '../../entry/src/main/ets/theme/BreakpointSystem.ets'

function metrics(w, h, extra = {}) {
  return { ...defaultWindowLayoutMetrics(), winWidthVp: w, winHeightVp: h,
    isLandscape:w > h, widthBp: classifyWidthBreakpoint(w), heightBp: classifyHeightBreakpoint(w, h),
    safeTopVp: 0, safeBottomVp: 0, ...extra }
}

test('studio tiers use the actual content box and independent bottom or side navigation', () => {
  for (const [w, h, mode, rail, bar, diameter] of [
    [327,327,'SmallSquare',0,48,60], [399,399,'SmallSquare',0,48,60], [400,400,'Compact',0,60,100],
    [707,440,'ShortLandscape',0,48,80], [346,781,'Compact',0,60,100], [366,809,'Compact',0,60,100],
    [380,814,'Compact',0,60,100], [440,707,'Compact',0,60,100], [717,781,'SquareFold',0,56,112],
    [709,744,'SquareFold',0,56,112], [683,744,'SquareFold',0,56,112], [1061,744,'WideStudio',84,0,120],
    [1440,950,'WideStudio',84,0,120], [1061,1909,'Compact',84,0,100]
  ]) {
    const s = resolveStudioLayout(metrics(w,h))
    assert.deepEqual([s.mode,s.rail,s.bar,s.reticle],[mode,rail,bar,diameter],w + '×' + h)
    assert.equal(s.content.height, h - bar)
    assert.equal(s.content.width, w - rail)
    if (mode === 'SquareFold') assert.equal(s.trayCount, 3)
    assert.equal(s.previewWidth, w - rail)
    assert.equal(s.sideDock, ['ShortLandscape', 'WideStudio'].includes(mode))
  }
  for (const [w,margin] of [[319,12],[320,16],[419,16],[420,20],[599,20],[600,24],[839,24],[840,32]]) {
    assert.equal(resolveStudioLayout(metrics(w,809)).margin,margin)
  }
})

test('near-square galleries retain a full grid while triple screens expose the editor', () => {
  for (const [w,c,i,l] of [
    [717,[669,0],[287,366],[333,320]], [683,[635,0],[635,0],[299,320]],
    [709,[661,0],[284,361],[325,320]], [1061,[493,404],[395,502],[457,440]]
  ]) {
    const s = resolveStudioLayout(metrics(w,744))
    for (const [p,expected] of [[s.catalog,c],[s.inspector,i],[s.ledger,l]]) {
      assert.deepEqual([p.left,p.right],expected,w + ' pane')
    }
  }
  const wide = resolveStudioLayout(metrics(1061,744))
  assert.deepEqual([wide.previewWidth,wide.trayCount],[977,3])
  const portraitTriFold = resolveStudioLayout(metrics(744,1061))
  assert.deepEqual([portraitTriFold.mode,portraitTriFold.trayCount],['Compact',3])
  assert.equal(resolveStudioLayout(metrics(440,707)).trayCount,1)
  assert.equal(resolveStudioLayout(metrics(781,717)).sideDock,true)
  assert.equal(resolveStudioLayout(metrics(1920,1080)).catalog.left +
    resolveStudioLayout(metrics(1920,1080)).catalog.right,1424)
})

test('no double insets on measured tabs, including large text and keyboard reflow', () => {
  const m = metrics(1061,744,{safeLeftVp:12,safeRightVp:8,safeTopVp:28,safeBottomVp:20})
  const box = {left:108,top:28,width:945,height:696}
  const s = resolveStudioLayout(m,undefined,1.45)
  assert.deepEqual(s.content,box)
  assert.deepEqual(resolveStudioLayout(m,box,1.45),s)
  assert.equal(s.rail,96)
  assert.equal(resolveStudioLayout(m,{...box,height:447}).catalog.split,false)
  assert.equal(resolveStudioLayout(m,{...box,height:448}).catalog.split,true)
  assert.equal(resolveStudioLayout(m,{...box,height:479}).mode,'ShortLandscape')
  assert.equal(resolveStudioLayout(m,{...box,height:480}).mode,'WideStudio')
  for (const [page, min] of [['Catalog',752],['Inspector',640],['Ledger',600]]) {
    for (const scale of [1.15,1.151,1.45]) for (const d of [-1,0,1]) {
      const extra = scale > 1.15 ? (page === 'Catalog' ? 164 : 64) : 0
      const b = resolvePaneBudget(page,m,500,scale,min + 80 + extra + d)
      assert.equal(b.split,d >= 0)
      if (b.split) assert.ok(b.left >= 280 + extra / 2)
    }
  }
})

function fold(width, upper, lower) {
  const center = upper + 16
  const h = center + 40 + lower + 60
  return metrics(width,h,{isFoldable:true,foldStatus:3,geometry:{
    displayId:2,regionDisplayId:2,naturalWidthPx:width,naturalHeightPx:h,density:1,live:true,
    windowRect:{left:0,top:0,width,height:h},rects:[{left:0,top:center - 5,width,height:10}]
  }})
}

test('hover readout, fallback and safe control thresholds include the tab bar once', () => {
  for (const w of [405,406]) for (const lower of [207,208,240]) for (const upper of [143,144,193,194]) {
    const s = resolveStudioLayout(fold(w,upper,lower))
    assert.equal(s.mode,'Hover')
    assert.equal(s.readout,upper >= 194)
    assert.equal(s.singleSafePane,upper < 144)
    assert.equal(s.previewHeight,upper < 144 ? lower : upper)
    assert.equal(s.hover.upperEnd,upper)
    assert.equal(s.hover.lowerStart,upper + 56)
    assert.equal(s.hover.interactionHeight,lower)
    assert.equal(s.hover.twoColumns,w >= 406 && lower >= 208)
    assert.equal(s.catalog.split,false)
  }
  const short = resolveStudioLayout(fold(406,143,80))
  assert.equal(short.hover.interactionTop,0)
  assert.equal(short.hover.interactionHeight,143)
  const wide = fold(406,194,240)
  wide.geometry.rects[0].top = 156
  wide.geometry.rects[0].height = 108
  const h = resolveStudioLayout(wide).hover
  assert.deepEqual([h.upperEnd,h.lowerStart],[156,264])
})

test('whole pages fit every row, reserve gaps, and never assume a partial row', () => {
  assert.equal(wholeCandidatePage(240 - 72,64,6),2)
  assert.equal(wholeCandidatePage(240 - 72,81,6),1)
  assert.equal(wholeCandidatePage(63,40,6),0)
  assert.equal(wholeCandidatePage(600,80,6,6),6)
  for (let height = 0; height < 600; height++) for (const row of [48,64,71,90,128]) {
    const k = wholeCandidatePage(height,row,6)
    assert.ok(k >= 0 && k <= 3)
    assert.ok(k * (Math.max(64,row) + 8) - 8 <= height)
    assert.ok(k === 3 || (k + 1) * (Math.max(64,row) + 8) - 8 > height)
  }
})

test('D/E pages collapse independently above the camera controls and keyboard', () => {
  const window = metrics(1061,744)
  for (const [height,catalog,inspector,ledger] of [
    [407,false,false,false],[408,false,true,false],[447,false,true,false],[448,true,true,true]
  ]) {
    const s = resolveStudioLayout(window,{left:84,top:0,width:977,height})
    assert.deepEqual([s.catalog.split,s.inspector.split,s.ledger.split],[catalog,inspector,ledger])
  }
  const hover = resolveStudioLayout(fold(717,310,350))
  for (const page of [hover.catalog,hover.ledger,hover.inspector]) assert.equal(page.split,false)
})

test('settings and workbench handoff respect safe widths and font-scale thresholds', () => {
  const normal = resolveStudioLayout(metrics(717,781))
  const large = resolveStudioLayout(metrics(717,781),undefined,1.45)
  for (const key of ['catalog','inspector','ledger']) {
    assert.equal(normal[key].split,key !== 'catalog')
    assert.equal(large[key].split,false)
    assert.equal(large[key].left,669)
  }
  const inset = resolveStudioLayout(metrics(717,781,{safeLeftVp:10,safeRightVp:10}))
  assert.deepEqual([inset.catalog.split,inset.inspector.split,inset.ledger.split],[false,false,true])
})
