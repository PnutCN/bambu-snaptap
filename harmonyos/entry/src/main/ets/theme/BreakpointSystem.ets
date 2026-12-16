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
export function pageHorizontalMargin(bp: string, widthVp: number, heightVp: number = 0): number {
  if (bp === 'xs' || (widthVp < 400 && heightVp < 400 && classifyHeightBreakpoint(widthVp, heightVp) === 'md')) {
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
  if (resolveHoverLayout(m)) return m.widthBp === 'sm' || m.widthBp === 'xs' ? 'compact' : 'horizontal'
  if ((m.widthBp === 'lg' || m.widthBp === 'xl') && ratio < 1.8 &&
    m.winHeightVp - m.safeTopVp - m.safeBottomVp >= 320) return 'rail'
  return m.widthBp === 'md' && ratio < 1.2 ? 'horizontal' : 'compact'
}

export function useSideRailTabs(m: WindowLayoutMetrics): boolean {
  return resolveNavigationMode(m) === 'rail'
}

export function barHeight(m: WindowLayoutMetrics, fontScale: number = 1): number {
  const short = isSmallSquare(m) || (m.winWidthVp > m.winHeightVp && m.winHeightVp < 528)
  const base = short ? 48 : resolveNavigationMode(m) === 'horizontal' ? 56 : 60
  return base + Math.ceil(16 * Math.max(0, fontScale - 1)) + m.safeBottomVp
}

function clamp(n: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, n))
}

export function listLanes(page: PageKind, slot: number, split: boolean, scale: number = 1): number {
  if (page === 'Ledger' && slot < 480) return 1
  // On compact phones fit two swatches. Use wider captions for three or more lanes.
  const min = scale > 1.15 ? 264 : page === 'Catalog' ? (slot < 480 ? 158 : 198) : 232
  return clamp(Math.floor((slot + 12) / (min + 12)), 1, 4)
}

export function resolvePaneBudget(page: PageKind, m: WindowLayoutMetrics, netHeightVp: number,
  fontScale: number = 1, measuredWidth?: number): PaneBudget {
  const snap = page === 'Snap'
  const catalog = page === 'Catalog'
  const inspector = page === 'Inspector'
  const extra = fontScale > 1.15 ? 32 : 0
  const margin = snap ? 0 : isSmallSquare(m) ? 12 : pageHorizontalMargin(m.widthBp, m.winWidthVp)
  const rail = useSideRailTabs(m) ? (extra ? 96 : 84) : 0
  const width = measuredWidth ?? m.winWidthVp - m.safeLeftVp - m.safeRightVp - rail
  const slot = Math.max(0, snap ? width : Math.min(1440, width - 2 * margin))
  const budget = slot - (snap ? 1 : 16)
  // Inline editing is useful only when two full swatches and the editor both fit.
  const galleryMin = fontScale > 1.15 ? 540 : 408
  const minWidth = snap ? 800 : catalog ? galleryMin + 344 + extra : (inspector ? 640 : 600) + extra * 2
  const minHeight = snap ? 480 : inspector ? 360 : 400
  const split = m.winHeightVp / m.winWidthVp < 1.2 && budget >= minWidth &&
    netHeightVp >= minHeight && !resolveHoverLayout(m)
  let left = slot
  if (split) {
    if (snap) left = budget - clamp(Math.round(budget * 0.4), 360, 440)
    else if (catalog) left = clamp(Math.round(budget * 0.55), galleryMin, budget - 344 - extra)
    else if (inspector) left = clamp(Math.round(budget * 0.44), 280 + extra, Math.min(440, budget - 360 - extra))
    else left = clamp(Math.round(budget * 0.51), 280 + extra, budget - 320 - extra)
  }
  return {
    split: split, left: left, right: split ? budget - left : 0, lanes: listLanes(page, left, split, fontScale),
    inlineToolbar: left >= 424 + extra, isSmallSquare: isSmallSquare(m),
    isShortLandscape: m.winWidthVp > m.winHeightVp && netHeightVp < 480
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

// Some sources embed a square picture in a rectangular stream. Require flat, dark,
// symmetric margins ending precisely at the square boundary, never just a dark scene.
export function hasSquareMatte(line: Uint8Array, shortSide: number): boolean {
  const long = line.length / 4
  const pad = (long - shortSide) / 2
  if (!Number.isInteger(pad) || pad < 16 || shortSide < 32 || Math.max(line[0], line[1], line[2]) > 24) return false
  for (let i = 0; i < pad; i++) {
    for (let c = 0; c < 3; c++) {
      if (line[i * 4 + c] !== line[c] || line[(long - i - 1) * 4 + c] !== line[c]) return false
    }
  }
  for (const edge of [pad, long - pad - 1]) {
    if (line[edge * 4] === line[0] && line[edge * 4 + 1] === line[1] && line[edge * 4 + 2] === line[2]) return false
  }
  return true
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
  previewRotationDeg: number = 90,
  squareMatte: boolean = false
): CameraSurfaceRect | null {
  if (containerWidthPx <= 0 || containerHeightPx <= 0 || streamWidthPx <= 0 || streamHeightPx <= 0) {
    return null
  }
  const normalizedRot = ((previewRotationDeg % 360) + 360) % 360
  const swapAxes = normalizedRot === 90 || normalizedRot === 270
  const orientedW = swapAxes ? streamHeightPx : streamWidthPx
  const orientedH = swapAxes ? streamWidthPx : streamHeightPx
  const cover = squareMatte ? Math.max(containerWidthPx, containerHeightPx) / Math.min(orientedW, orientedH) :
    Math.max(containerWidthPx / orientedW, containerHeightPx / orientedH)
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

export type SnapLayout = 'SmallSquare' | 'ShortLandscape' | 'Compact' | 'SquareFold' | 'WideStudio' | 'Hover'

export function resolveSnapStudioLayout(m: WindowLayoutMetrics, net: number, hover: boolean, measured?: PaneBudget): SnapLayout {
  const b = measured ?? resolvePaneBudget('Snap', m, net)
  if (hover) return 'Hover'
  if (b.isSmallSquare) return 'SmallSquare'
  if (b.isShortLandscape) return 'ShortLandscape'
  if (b.split) return 'WideStudio'
  return m.winWidthVp >= 600 && m.winHeightVp / m.winWidthVp < 1.2 && net >= 480 ? 'SquareFold' : 'Compact'
}
