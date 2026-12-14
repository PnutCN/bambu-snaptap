// SPDX-License-Identifier: GPL-3.0-or-later
import { AppStorageV2 } from '@kit.ArkUI'
import type { HeightBreakpointKind, WidthBreakpoint, WindowLayoutMetrics } from './BreakpointSystem'

/**
 * ArkUI State Management V2 reactive store for window breakpoints, fold posture,
 * and safe-area insets, shared across all @ComponentV2 screens via AppStorageV2.
 */
@ObservedV2
export class WindowLayoutState {
  @Trace widthBp: WidthBreakpoint = 'sm'
  @Trace heightBp: HeightBreakpointKind = 'lg'
  @Trace winWidthVp: number = 390
  @Trace winHeightVp: number = 844
  @Trace isLandscape: boolean = false
  @Trace isFoldable: boolean = false
  @Trace foldStatus: number = 0
  @Trace safeTopVp: number = 36
  @Trace safeBottomVp: number = 16
  @Trace safeLeftVp: number = 0
  @Trace safeRightVp: number = 0
  @Trace foldCreaseTopVp: number = 0
  @Trace foldCreaseBottomVp: number = 0
  @Trace displayRotationDeg: number = 0

  apply(metrics: WindowLayoutMetrics): void {
    this.widthBp = metrics.widthBp
    this.heightBp = metrics.heightBp
    this.winWidthVp = metrics.winWidthVp
    this.winHeightVp = metrics.winHeightVp
    this.isLandscape = metrics.isLandscape
    this.isFoldable = metrics.isFoldable
    this.foldStatus = metrics.foldStatus
    this.safeTopVp = metrics.safeTopVp
    this.safeBottomVp = metrics.safeBottomVp
    this.safeLeftVp = metrics.safeLeftVp
    this.safeRightVp = metrics.safeRightVp
    this.foldCreaseTopVp = metrics.foldCreaseTopVp
    this.foldCreaseBottomVp = metrics.foldCreaseBottomVp
    this.displayRotationDeg = metrics.displayRotationDeg
  }
}

export function connectWindowLayout(): WindowLayoutState {
  const connected = AppStorageV2.connect(WindowLayoutState, 'SpoolWindowLayoutState', () => new WindowLayoutState())
  return connected ?? new WindowLayoutState()
}
