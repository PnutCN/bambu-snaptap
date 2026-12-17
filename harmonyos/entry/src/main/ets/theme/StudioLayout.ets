// SPDX-License-Identifier: GPL-3.0-or-later
import { barHeight, isSmallSquare, pageHorizontalMargin, resolveHoverLayout, resolvePaneBudget,
  resolveSnapStudioLayout, useSideRailTabs } from './BreakpointSystem'
import type { HoverLayout, LayoutRect, PaneBudget, SnapLayout, WindowLayoutMetrics } from './BreakpointSystem'

export interface StudioLayout {
  mode: SnapLayout
  content: LayoutRect
  margin: number
  header: number
  bar: number
  rail: number
  hover?: HoverLayout
  snap: PaneBudget
  catalog: PaneBudget
  ledger: PaneBudget
  inspector: PaneBudget
  previewWidth: number
  previewHeight: number
  reticle: number
  readout: boolean
  sideDock: boolean
  trayCount: number
  hoverControls: number
  singleSafePane: boolean
}

// A measured rect is already inside both navigation and system insets, in window-local vp.
export function resolveStudioLayout(m: WindowLayoutMetrics, measured?: LayoutRect, fontScale: number = 1): StudioLayout {
  const rail = useSideRailTabs(m) ? (fontScale > 1.15 ? 96 : 84) : 0
  const bar = rail ? 0 : barHeight(m, fontScale) - m.safeBottomVp
  const box: LayoutRect = measured ?? {
    left: m.safeLeftVp + rail, top: m.safeTopVp,
    width: Math.max(0, m.winWidthVp - m.safeLeftVp - m.safeRightVp - rail),
    height: Math.max(0, m.winHeightVp - m.safeTopVp - m.safeBottomVp - bar)
  }
  const hover = resolveHoverLayout(m, box)
  const w = box.width
  const h = box.height
  const snap = resolvePaneBudget('Snap', m, h, fontScale, w)
  const mode = resolveSnapStudioLayout(m, h, !!hover, snap)
  const margin = isSmallSquare(m) ? 12 : pageHorizontalMargin(m.widthBp, m.winWidthVp)
  const header = hover || mode === 'SmallSquare' || mode === 'ShortLandscape' ? 48 : 56
  const pageH = (hover?.interactionHeight ?? h) - header
  const singleSafePane = !!hover && hover.upperEnd < 144
  const previewH = hover ? (singleSafePane ? hover.interactionHeight : hover.upperEnd) : h
  const reticle = mode === 'SmallSquare' || singleSafePane ? 60 : mode === 'ShortLandscape' ? 80 :
    mode === 'SquareFold' ? 112 : mode === 'WideStudio' ? 120 : 100
  const sideDock = mode === 'ShortLandscape' || mode === 'WideStudio' || (mode === 'SquareFold' && m.isLandscape)
  const cols = Math.floor((w - 2 * margin + 12 - (sideDock ? 100 : 0)) / (fontScale > 1.15 ? 276 : 212))
  return {
    mode: mode, content: box, margin: margin, header: header, bar: bar, rail: rail, hover: hover, snap: snap,
    catalog: resolvePaneBudget('Catalog', m, pageH, fontScale, w),
    inspector: resolvePaneBudget('Inspector', m, pageH, fontScale, w),
    ledger: resolvePaneBudget('Ledger', m, pageH, fontScale, w),
    previewWidth: w, previewHeight: previewH, reticle: reticle,
    readout: mode !== 'SmallSquare' && (hover ? hover.upperEnd >= 194 : sideDock ? previewH >= 320 : previewH >= 460),
    sideDock: sideDock,
    trayCount: mode === 'SquareFold' || mode === 'WideStudio' || mode === 'ShortLandscape' || (mode === 'Compact' && w >= 600)
      ? Math.max(1, Math.min(fontScale > 1.15 ? 2 : 3, cols)) : 1,
    singleSafePane: singleSafePane,
    hoverControls: Math.max(168, Math.min(292, Math.round(w * 0.41)))
  }
}

export function wholeCandidatePage(available: number, measuredRow: number, count: number, limit: number = 3): number {
  const row = Math.max(64, measuredRow)
  return Math.max(0, Math.min(count, limit, Math.floor((available + 8) / (row + 8))))
}
