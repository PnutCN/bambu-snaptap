// SPDX-License-Identifier: GPL-3.0-or-later
/**
 * HarmonyOS NEXT multi-form-factor responsive breakpoint system.
 * Covers straight phones (sm), wide-straight phones like Pura X View (sm >= 420vp),
 * wide-fold outer screens (xs < 320vp), wide-fold / dual-fold unfolded (md: 600..839vp),
 * and tri-fold Mate XT / MatePad tablets (lg: >= 840vp).
 */
export type WidthBreakpoint = 'xs' | 'sm' | 'md' | 'lg'

export class BreakpointKeys {
  static readonly WIDTH_BP: string = 'snaptap_width_bp'
  static readonly WIN_WIDTH_VP: string = 'snaptap_win_width_vp'
  static readonly WIN_HEIGHT_VP: string = 'snaptap_win_height_vp'
  static readonly IS_LANDSCAPE: string = 'snaptap_is_landscape'
  static readonly SAFE_TOP_VP: string = 'snaptap_safe_top_vp'
  static readonly SAFE_BOTTOM_VP: string = 'snaptap_safe_bottom_vp'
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
  return 'lg'
}

/**
 * Standard HarmonyOS NEXT horizontal screen margins:
 * - xs (flip outer): 12vp
 * - sm (straight phone): 16vp; wide-straight (>=420vp, e.g. Pura X View): 20vp
 * - md (wide-fold / dual-fold unfolded): 24vp
 * - lg (tri-fold / tablet): 32vp
 */
export function pageHorizontalMargin(bp: string, widthVp: number): number {
  if (bp === 'xs') {
    return 12
  }
  if (bp === 'md') {
    return 24
  }
  if (bp === 'lg') {
    return 32
  }
  return widthVp >= 420 ? 20 : 16
}

/**
 * Repeat-layout lane count for card lists (Catalog & Ledger).
 */
export function cardListLanes(bp: string, widthVp: number): number {
  if (bp === 'lg') {
    return widthVp >= 1060 ? 3 : 2
  }
  if (bp === 'md') {
    return 2
  }
  return 1
}

/**
 * HarmonyOS NEXT Responsive App Architecture: migrate bottom Tabs to left rail at >= 840vp.
 */
export function useSideRailTabs(bp: string): boolean {
  return bp === 'lg'
}

/**
 * Shift-layout (挪移布局) for Snap viewfinder: split left viewfinder / right cockpit
 * on foldables (md), tablets/tri-fold (lg), or landscape phones.
 */
export function useSplitSnapLayout(bp: string, widthVp: number, heightVp: number): boolean {
  if (bp === 'md' || bp === 'lg') {
    return true
  }
  return widthVp >= 540 && widthVp > heightVp
}

/**
 * Split-layout (分栏布局) for Inspector details + 16-sector grid at >= 600vp.
 */
export function useSplitInspectorLayout(bp: string): boolean {
  return bp === 'md' || bp === 'lg'
}

/**
 * Inline toolbar (search + segmented toggle on one row) at >= 600vp.
 */
export function useInlineToolbar(bp: string): boolean {
  return bp === 'md' || bp === 'lg'
}

/**
 * Foldable / tablet modal presentation uses centered sheet instead of edge-to-edge bottom sheet.
 */
export function useCenterSheet(bp: string): boolean {
  return bp === 'md' || bp === 'lg'
}

/**
 * Comfortable max width for single-column inset grouped forms (Settings / empty states).
 */
export function contentMaxWidth(bp: string): number {
  if (bp === 'lg') {
    return 680
  }
  if (bp === 'md') {
    return 640
  }
  return 10000
}
