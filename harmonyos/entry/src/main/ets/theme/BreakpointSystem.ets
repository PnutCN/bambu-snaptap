// SPDX-License-Identifier: GPL-3.0-or-later
/**
 * HarmonyOS 5/6/7 (API 12–26) multi-form-factor responsive breakpoint system.
 * Covers flip outer screens (xs < 320vp), straight phones (sm: 320..599vp),
 * wide-straight phones like Pura X View (sm >= 420vp), wide-fold / dual-fold unfolded
 * (md: 600..839vp), tri-fold Mate XT / MatePad tablets (lg: 840..1439vp),
 * and large 2-in-1 displays (xl: >= 1440vp).
 *
 * Also models HarmonyOS official HeightBreakpoint (aspect ratio H/W):
 * - 'sm': H/W < 0.8 (landscape / wide aspect ratio)
 * - 'md': 0.8 <= H/W < 1.2 (near-square foldable screens, e.g. Pura X / Mate X)
 * - 'lg': H/W >= 1.2 (portrait)
 */
export type WidthBreakpoint = 'xs' | 'sm' | 'md' | 'lg' | 'xl'
export type HeightBreakpointKind = 'sm' | 'md' | 'lg'

export interface LayoutRect {
  left: number
  top: number
  width: number
  height: number
}

export interface CreaseGeometry {
  displayId: number
  regionDisplayId: number
  naturalWidthPx: number
  naturalHeightPx: number
  windowRect: LayoutRect
  rects: LayoutRect[]
  live: boolean
  density: number
}

export interface WindowLayoutMetrics {
  layoutRevision: number
  geometry?: CreaseGeometry
  widthBp: WidthBreakpoint
  heightBp: HeightBreakpointKind
  winWidthVp: number
  winHeightVp: number
  isLandscape: boolean
  isFoldable: boolean
  foldStatus: number
  safeTopVp: number
  safeBottomVp: number
  safeLeftVp: number
  safeRightVp: number
  foldCreaseTopVp: number
  foldCreaseBottomVp: number
  displayRotationDeg: number
}

export interface CameraSurfaceRect {
  offsetX: number
  offsetY: number
  surfaceWidth: number
  surfaceHeight: number
}

export class BreakpointKeys {
  static readonly WIDTH_BP: string = 'snaptap_width_bp'
  static readonly HEIGHT_BP: string = 'snaptap_height_bp'
  static readonly WIN_WIDTH_VP: string = 'snaptap_win_width_vp'
  static readonly WIN_HEIGHT_VP: string = 'snaptap_win_height_vp'
  static readonly IS_LANDSCAPE: string = 'snaptap_is_landscape'
  static readonly SAFE_TOP_VP: string = 'snaptap_safe_top_vp'
  static readonly SAFE_BOTTOM_VP: string = 'snaptap_safe_bottom_vp'
}

export function defaultWindowLayoutMetrics(): WindowLayoutMetrics {
  return {
    layoutRevision: 0,
    widthBp: 'sm',
    heightBp: 'lg',
    winWidthVp: 390,
    winHeightVp: 844,
    isLandscape: false,
    isFoldable: false,
    foldStatus: 0,
    safeTopVp: 36,
    safeBottomVp: 16,
    safeLeftVp: 0,
    safeRightVp: 0,
    foldCreaseTopVp: 0,
    foldCreaseBottomVp: 0,
    displayRotationDeg: 0
  }
}

export function classifyWidthBreakpoint(widthVp: number): WidthBreakpoint {
  if (!Number.isFinite(widthVp) || widthVp <= 0) {
    return 'sm'
  }
  if (widthVp < 320) {
    return 'xs'
  }
  if (widthVp < 600) {
    return 'sm'
  }
  if (widthVp < 840) {
    return 'md'
  }
  if (widthVp < 1440) {
    return 'lg'
  }
  return 'xl'
}

export function classifyHeightBreakpoint(widthVp: number, heightVp: number): HeightBreakpointKind {
  if (!Number.isFinite(widthVp) || !Number.isFinite(heightVp) || widthVp <= 0 || heightVp <= 0) {
    return 'lg'
  }
  const ratio = heightVp / widthVp
  if (ratio < 0.8) {
    return 'sm'
  }
  if (ratio < 1.2) {
    return 'md'
  }
  return 'lg'
}

/**
 * Maps HarmonyOS API 13+ UIContext.getWindowWidthBreakpoint() enum values (0..4)
 * into semantic WidthBreakpoint tokens.
 */
export function mapSystemWidthBreakpoint(enumValue: number, fallbackWidthVp: number): WidthBreakpoint {
  switch (enumValue) {
    case 0: return 'xs'
    case 1: return 'sm'
    case 2: return 'md'
    case 3: return 'lg'
    case 4: return 'xl'
    default: return classifyWidthBreakpoint(fallbackWidthVp)
  }
}

/**
 * Maps HarmonyOS API 13+ UIContext.getWindowHeightBreakpoint() enum values (0..2)
 * into semantic HeightBreakpointKind tokens.
 */
export function mapSystemHeightBreakpoint(enumValue: number, fallbackWidthVp: number, fallbackHeightVp: number): HeightBreakpointKind {
  switch (enumValue) {
    case 0: return 'sm'
    case 1: return 'md'
    case 2: return 'lg'
    default: return classifyHeightBreakpoint(fallbackWidthVp, fallbackHeightVp)
  }
}

/**
 * Standard HarmonyOS horizontal screen margins:
 * - xs (flip outer): 12vp
 * - sm (straight phone): 16vp; wide-straight (>=420vp, e.g. Pura X View): 20vp
 * - md (wide-fold / dual-fold unfolded): 24vp
 * - lg / xl (tri-fold / tablet / 2-in-1): 32vp
 */
export function pageHorizontalMargin(bp: string, widthVp: number): number {
  if (bp === 'xs') {
    return 12
  }
  if (bp === 'md') {
    return 24
  }
  if (bp === 'lg' || bp === 'xl') {
    return 32
  }
  return widthVp >= 420 ? 20 : 16
}

export type PageKind = 'Catalog' | 'Inspector' | 'Ledger' | 'Snap'
export type NavigationChrome = 'rail' | 'horizontal' | 'compact'

export interface PaneBudget {
  split: boolean
  left: number
  right: number
  lanes: number
  inlineToolbar: boolean
  isSmallSquare: boolean
  isShortLandscape: boolean
}

export function isSmallSquare(m: WindowLayoutMetrics): boolean {
  return m.winWidthVp < 400 && m.winHeightVp < 400 && m.heightBp === 'md'
}

export function resolveNavigationMode(m: WindowLayoutMetrics): NavigationChrome {
  const ratio = m.winHeightVp / m.winWidthVp
  if ((m.widthBp === 'lg' || m.widthBp === 'xl') && ratio < 1.8 &&
    m.winHeightVp - m.safeTopVp - m.safeBottomVp >= 320) return 'rail'
  return m.widthBp === 'md' && ratio < 1.2 ? 'horizontal' : 'compact'
}

export function useSideRailTabs(m: WindowLayoutMetrics): boolean {
  return resolveNavigationMode(m) === 'rail'
}

export function barHeight(m: WindowLayoutMetrics): number {
  return (m.widthBp === 'xs' || isSmallSquare(m) ? 48 : 56) + m.safeBottomVp
}

function clamp(n: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, n))
}

export function listLanes(page: PageKind, slot: number, split: boolean): number {
  return clamp(Math.floor((slot + 12) / (page === 'Catalog' ? 240 : 236)), 1, split ? 2 : 4)
}

export function resolvePaneBudget(page: PageKind, m: WindowLayoutMetrics, netHeightVp: number): PaneBudget {
  const snap = page === 'Snap'
  const catalog = page === 'Catalog'
  const inspector = page === 'Inspector'
  const margin = snap ? 0 : pageHorizontalMargin(m.widthBp, m.winWidthVp)
  const slot = Math.max(0, m.winWidthVp - m.safeLeftVp - m.safeRightVp - (useSideRailTabs(m) ? 84 : 0) - 2 * margin)
  const budget = slot - (snap ? 1 : 16)
  const minWidth = snap ? 800 : catalog ? 624 : inspector ? 640 : 600
  const minHeight = snap ? 480 : inspector ? 360 : 400
  const split = m.heightBp !== 'lg' && m.winHeightVp / m.winWidthVp < 1.2 &&
    budget >= minWidth && netHeightVp >= minHeight && !resolveHoverLayout(m)
  let left = slot
  if (split) {
    if (snap) left = budget - clamp(budget * 0.4, 360, 440)
    else if (catalog) left = clamp(Math.round(budget * (m.widthBp === 'md' ? 0.52 : 0.56)), 280, budget - 344)
    else if (inspector) left = clamp(Math.round(budget * 0.4), 280, Math.min(400, budget - 360))
    else left = clamp(Math.round(budget * 0.55), 280, budget - 320)
  }
  const lanes = listLanes(page, left, split)
  return {
    split: split, left: left, right: split ? budget - left : 0, lanes: lanes, inlineToolbar: left >= 424,
    isSmallSquare: isSmallSquare(m), isShortLandscape: m.winWidthVp > m.winHeightVp && netHeightVp < 500
  }
}

export interface HoverLayout {
  upperEnd: number
  lowerStart: number
  interactionTop: number
  interactionHeight: number
  twoColumns: boolean
}

function orientedRect(g: CreaseGeometry, degrees: number): LayoutRect {
  const r = g.rects[0]
  if (g.live || degrees === 0) return r
  const x = g.naturalWidthPx - r.left - r.width
  const y = g.naturalHeightPx - r.top - r.height
  if (degrees === 90) return { left: y, top: r.left, width: r.height, height: r.width }
  if (degrees === 180) return { left: x, top: y, width: r.width, height: r.height }
  return { left: r.top, top: x, width: r.height, height: r.width }
}

// The container is in window-local vp. Physical and live crease sources are in px.
export function resolveHoverLayout(m: WindowLayoutMetrics, container?: LayoutRect): HoverLayout | undefined {
  const g = m.geometry
  if (!m.isFoldable || m.foldStatus !== 3 || !g || g.displayId !== g.regionDisplayId ||
    g.rects.length !== 1 || !(g.density > 0) || ![0, 90, 180, 270].includes(m.displayRotationDeg)) return undefined
  const rect = orientedRect(g, m.displayRotationDeg)
  const w = container?.width ?? m.winWidthVp
  const h = container?.height ?? m.winHeightVp
  const left = (rect.left - g.windowRect.left) / g.density - (container?.left ?? 0)
  const top = (rect.top - g.windowRect.top) / g.density - (container?.top ?? 0)
  const bottom = top + rect.height / g.density
  if (!(rect.width > rect.height && rect.height > 0 && left <= 0 && left + rect.width / g.density >= w &&
    top < h && bottom > 0 && w > 0 && h > 0)) return undefined
  const center = (top + bottom) / 2
  const upper = Math.max(0, Math.min(top, center - 16))
  const lower = Math.min(h, Math.max(bottom, center + 40))
  const useUpper = upper < 144 && upper > h - lower
  return {
    upperEnd: upper, lowerStart: lower, interactionTop: useUpper ? 0 : lower,
    interactionHeight: useUpper ? upper : h - lower, twoColumns: !useUpper && w >= 406 && h - lower >= 208
  }
}

export type ModalHost = 'hoverLower' | 'center' | 'bottom'

export function resolveModalHost(m: WindowLayoutMetrics): ModalHost {
  if (resolveHoverLayout(m)) return 'hoverLower'
  return m.winWidthVp >= 600 ? 'center' : 'bottom'
}

/**
 * Comfortable max width for single-column inset grouped forms (Settings / empty states).
 */
export function contentMaxWidth(bp: string): number {
  if (bp === 'xl') {
    return 720
  }
  if (bp === 'lg') {
    return 680
  }
  if (bp === 'md') {
    return 640
  }
  return 10000
}

/**
 * Computes a center-crop (aspect-fill) surface rect for XComponent camera preview across
 * portrait straight phones, 1:1 square foldables (Mate X), 16:10 wide-fold (Pura X),
 * and 3:2 tri-fold (Mate XT) without stretching the live preview.
 */
export function computeCameraSurfaceRect(
  containerWidthPx: number,
  containerHeightPx: number,
  streamWidthPx: number,
  streamHeightPx: number,
  previewRotationDeg: number = 90
): CameraSurfaceRect | null {
  if (containerWidthPx <= 0 || containerHeightPx <= 0 || streamWidthPx <= 0 || streamHeightPx <= 0) {
    return null
  }
  const normalizedRot = ((previewRotationDeg % 360) + 360) % 360
  const swapAxes = normalizedRot === 90 || normalizedRot === 270
  const orientedW = swapAxes ? streamHeightPx : streamWidthPx
  const orientedH = swapAxes ? streamWidthPx : streamHeightPx
  const cover = Math.max(containerWidthPx / orientedW, containerHeightPx / orientedH)
  const limit = 8192 / Math.max(orientedW, orientedH)
  const scale = cover <= limit ? cover : Math.min(containerWidthPx / orientedW, containerHeightPx / orientedH, limit)
  const w = Math.min(8192, Math.ceil(orientedW * scale))
  const h = Math.min(8192, Math.ceil(orientedH * scale))
  return {
    offsetX: Math.round((containerWidthPx - w) / 2),
    offsetY: Math.round((containerHeightPx - h) / 2),
    surfaceWidth: w, surfaceHeight: h
  }
}

export type SnapLayout = 'SmallSquare' | 'ShortLandscape' | 'Compact' | 'SquareFold' | 'ExpandedWide' | 'HoverTabletop'

export function resolveSnapStudioLayout(m: WindowLayoutMetrics, net: number, hover: boolean): SnapLayout {
  const b = resolvePaneBudget('Snap', m, net)
  if (hover) return 'HoverTabletop'
  if (b.isSmallSquare) return 'SmallSquare'
  if (b.split) return 'ExpandedWide'
  if (b.isShortLandscape) return 'ShortLandscape'
  return m.winWidthVp >= 600 && m.winHeightVp / m.winWidthVp < 1.2 && net >= 500 ? 'SquareFold' : 'Compact'
}
