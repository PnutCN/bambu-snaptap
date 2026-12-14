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

export interface WindowLayoutMetrics {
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

/**
 * Repeat-layout lane count for card lists (Catalog & Ledger).
 */
export function cardListLanes(bp: string, widthVp: number): number {
  if (bp === 'xl') {
    return 4
  }
  if (bp === 'lg') {
    return widthVp >= 1060 ? 3 : 2
  }
  if (bp === 'md') {
    return 2
  }
  return 1
}

/**
 * HarmonyOS Responsive App Architecture: migrate bottom Tabs to left rail at >= 840vp.
 */
export function useSideRailTabs(bp: string): boolean {
  return bp === 'lg' || bp === 'xl'
}

/**
 * Shift-layout (挪移布局) for Snap viewfinder: split left viewfinder / right cockpit
 * on foldables (md), tablets/tri-fold (lg/xl), or landscape phones (heightBp === 'sm').
 */
export function useSplitSnapLayout(bp: string, widthVp: number, heightVp: number, heightBp?: string): boolean {
  if (bp === 'md' || bp === 'lg' || bp === 'xl') {
    return true
  }
  if (heightBp === 'sm' && widthVp >= 520) {
    return true
  }
  return widthVp >= 540 && widthVp > heightVp
}

/**
 * Half-folded tabletop hover layout (悬停态): when a foldable device is half-folded (foldStatus === 3)
 * with a horizontal hinge crease, split the viewfinder strictly above the crease and controls below it.
 */
export function useHoverSplitSnapLayout(
  foldStatus: number,
  creaseTopVp: number,
  creaseBottomVp: number,
  winHeightVp: number
): boolean {
  return foldStatus === 3 &&
    creaseTopVp >= 120 &&
    creaseBottomVp > creaseTopVp &&
    (winHeightVp - creaseBottomVp) >= 160
}

/**
 * Split-layout (分栏布局) for Inspector details + 16-sector grid at >= 600vp.
 */
export function useSplitInspectorLayout(bp: string): boolean {
  return bp === 'md' || bp === 'lg' || bp === 'xl'
}

/**
 * Inline toolbar (search + segmented toggle on one row) at >= 600vp.
 */
export function useInlineToolbar(bp: string): boolean {
  return bp === 'md' || bp === 'lg' || bp === 'xl'
}

/**
 * Foldable / tablet modal presentation uses centered sheet instead of edge-to-edge bottom sheet.
 */
export function useCenterSheet(bp: string): boolean {
  return bp === 'md' || bp === 'lg' || bp === 'xl'
}

/**
 * Comfortable max width for single-column inset grouped forms (Settings / empty states).
 */
export function contentMaxWidth(bp: string): number {
  if (bp === 'xl') {
    return 760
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
  const streamRatio = orientedW / orientedH
  const containerRatio = containerWidthPx / containerHeightPx
  let surfaceW = containerWidthPx
  let surfaceH = containerHeightPx
  if (containerRatio > streamRatio) {
    surfaceW = containerWidthPx
    surfaceH = containerWidthPx / streamRatio
  } else {
    surfaceH = containerHeightPx
    surfaceW = containerHeightPx * streamRatio
  }
  return {
    offsetX: Math.round((containerWidthPx - surfaceW) / 2),
    offsetY: Math.round((containerHeightPx - surfaceH) / 2),
    surfaceWidth: Math.round(surfaceW),
    surfaceHeight: Math.round(surfaceH)
  }
}
