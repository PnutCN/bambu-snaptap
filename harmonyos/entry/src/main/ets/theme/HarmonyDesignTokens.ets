// SPDX-License-Identifier: GPL-3.0-or-later
import { LengthMetrics } from '@kit.ArkUI'
import { deviceInfo } from '@kit.BasicServicesKit'
import { resolveModalHost } from './BreakpointSystem'
import type { WindowLayoutMetrics } from './BreakpointSystem'

export class HarmonyDesignTokens {
  // Core surfaces
  static readonly canvas: Resource = $r('app.color.canvas')
  static readonly card: Resource = $r('app.color.card')
  static readonly cardElevated: Resource = $r('app.color.card_elevated')
  static readonly divider: Resource = $r('app.color.divider')
  static readonly neutralTint: Resource = $r('app.color.neutral_tint')

  static readonly edge: Resource = $r('app.color.surface_edge')
  static readonly mist: Resource = $r('app.color.surface_mist')

  // Filament Jade
  static readonly brand: Resource = $r('app.color.brand')
  static readonly brandText: Resource = $r('app.color.brand_text')
  static readonly brandTint: Resource = $r('app.color.brand_tint')
  static readonly brandOn: Resource = $r('app.color.brand_on')

  // Backward-compatible aliases
  static readonly blue: Resource = $r('app.color.brand')
  static readonly accent: Resource = $r('app.color.accent_text')
  static readonly tint: Resource = $r('app.color.tint')

  // Semantic accents
  static readonly info: Resource = $r('app.color.info')
  static readonly infoText: Resource = $r('app.color.info_text')
  static readonly infoTint: Resource = $r('app.color.info_tint')
  static readonly safe: Resource = $r('app.color.safe')
  static readonly safeText: Resource = $r('app.color.safe_text')
  static readonly safeTint: Resource = $r('app.color.safe_tint')
  static readonly warning: Resource = $r('app.color.warning')
  static readonly warningText: Resource = $r('app.color.warning_text')
  static readonly warningTint: Resource = $r('app.color.warning_tint')
  static readonly danger: Resource = $r('app.color.danger')
  static readonly dangerText: Resource = $r('app.color.danger_text')
  static readonly dangerTint: Resource = $r('app.color.danger_tint')
  static readonly dangerOn: Resource = $r('app.color.danger_on')

  static readonly outline: Resource = $r('app.color.outline')
  static readonly disabledInk: Resource = $r('app.color.disabled_ink')
  static readonly disabledFill: Resource = $r('app.color.disabled_fill')
  static readonly gauge: Resource = $r('app.color.gauge')
  static readonly track: Resource = $r('app.color.track')
  static readonly cameraMuted: string = '#D2E2DD'
  static readonly cameraWarning: string = '#FFD493'
  static readonly sectionGap: number = 24
  static readonly wideGap: number = 32
  static readonly value: number = 30
  static readonly subtitle: number = 18
  static readonly valueLine: number = 38
  static readonly pageLine: number = 32
  static readonly titleLine: number = 28
  static readonly labelLine: number = 24
  static readonly bodyLine: number = 20
  static readonly microLine: number = 16

  // Typography colors
  static readonly ink: Resource = $r('app.color.ink')
  static readonly muted: Resource = $r('app.color.muted')
  static readonly tertiary: Resource = $r('app.color.tertiary')

  // Adaptive camera overlay surfaces (follow system Light / OLED Dark theme seamlessly)
  static readonly hudGlass: Resource = $r('app.color.hud_glass')
  static readonly cameraSurface: Resource = $r('app.color.camera_surface')
  static readonly cameraGlass: string = '#CC101817'
  static readonly cameraGlassStrong: string = '#101817'
  static readonly cameraGlassBorder: string = '#3DFFFFFF'
  static readonly cameraCardBg: string = '#101817'
  static readonly cameraBrand: string = '#83F2CA'
  static readonly cameraBrandOn: string = '#05251B'
  static readonly cameraTabBarBg: string = '#090E0D'

  // HarmonyOS spacing & geometry tokens (4/8vp grid)
  static readonly touch: number = 48
  static readonly compactTouch: number = 40
  static readonly header: number = 56
  static readonly inset: number = 16
  static readonly gap: number = 12
  static readonly smallGap: number = 8
  static readonly microGap: number = 4
  static readonly badgeRadius: number = 4
  static readonly swatchRadius: number = 12
  static readonly cardRadius: number = 20
  static readonly groupRadius: number = 24
  static readonly sheetRadius: number = 32
  static readonly pill: number = 999

  // HarmonyOS typography scale
  static readonly pageTitle: number = 24
  static readonly title: number = 20
  static readonly cardTitle: number = 16
  static readonly body: number = 14
  static readonly caption: number = 14
  static readonly micro: number = 12
  static readonly tabularFeature: string = '"tnum" 1'
}

/**
 * Multi-form-factor HarmonyOS SheetOptions:
 * - xs / sm (straight & wide-straight phone): native bottom half-modal sheet
 * - md / lg / xl (Pura X, Mate X, Mate XT, MatePad): centered sheet with API 14+ foldable hover-mode
 *   and API 15+ explicit LengthMetrics corner radius.
 */
export function sheetOptions(metrics: WindowLayoutMetrics, dismiss: () => boolean, locked: boolean = false,
  compactDetent: boolean = false, onDisappear?: () => void): SheetOptions {
  const host = resolveModalHost(metrics)
  // A hover sheet is rendered in the clipped app host, never bound to a native sheet.
  if (host === 'hoverLower') return { showClose: false, dragBar: false }
  const options: SheetOptions = host === 'center'
    ? {
        preferType: SheetType.CENTER,
        dragBar: false,
        showClose: false,
        backgroundColor: HarmonyDesignTokens.canvas
      }
    : {
        preferType: SheetType.BOTTOM,
        height: SheetSize.LARGE,
        detents: compactDetent && !locked ? [SheetSize.LARGE, SheetSize.MEDIUM] : [SheetSize.LARGE],
        dragBar: !locked,
        showClose: false,
        backgroundColor: HarmonyDesignTokens.canvas
      }

  options.onWillDismiss = (action: DismissSheetAction) => {
    if (dismiss()) action.dismiss()
  }
  if (onDisappear) {
    options.onDisappear = onDisappear
  }
  if (deviceInfo.sdkApiVersion >= 14) {
    if (host === 'center') options.enableHoverMode = true
  }
  if (deviceInfo.sdkApiVersion >= 15) {
    options.radius = LengthMetrics.vp(HarmonyDesignTokens.sheetRadius)
  }
  return options
}
