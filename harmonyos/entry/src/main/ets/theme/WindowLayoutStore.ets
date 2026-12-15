// SPDX-License-Identifier: GPL-3.0-or-later
import { AppStorageV2 } from '@kit.ArkUI'
import { defaultWindowLayoutMetrics } from './BreakpointSystem'
import type { HeightBreakpointKind, WidthBreakpoint, WindowLayoutMetrics } from './BreakpointSystem'

/**
 * ArkUI State Management V2 reactive store for window breakpoints, fold posture,
 * and safe-area insets, shared across all @ComponentV2 screens via AppStorageV2.
 */
@ObservedV2
export class WindowLayoutState {
  @Trace metrics: WindowLayoutMetrics = defaultWindowLayoutMetrics()

  get widthBp(): WidthBreakpoint { return this.metrics.widthBp }
  get heightBp(): HeightBreakpointKind { return this.metrics.heightBp }
  get winWidthVp(): number { return this.metrics.winWidthVp }
  get winHeightVp(): number { return this.metrics.winHeightVp }
  get isLandscape(): boolean { return this.metrics.isLandscape }
  get isFoldable(): boolean { return this.metrics.isFoldable }
  get foldStatus(): number { return this.metrics.foldStatus }
  get safeTopVp(): number { return this.metrics.safeTopVp }
  get safeBottomVp(): number { return this.metrics.safeBottomVp }
  get safeLeftVp(): number { return this.metrics.safeLeftVp }
  get safeRightVp(): number { return this.metrics.safeRightVp }
  get foldCreaseTopVp(): number { return this.metrics.foldCreaseTopVp }
  get foldCreaseBottomVp(): number { return this.metrics.foldCreaseBottomVp }
  get displayRotationDeg(): number { return this.metrics.displayRotationDeg }

  apply(metrics: WindowLayoutMetrics): void {
    if (metrics.layoutRevision > this.metrics.layoutRevision) this.metrics = metrics
  }
}

export function connectWindowLayout(): WindowLayoutState {
  const connected = AppStorageV2.connect(WindowLayoutState, 'SpoolWindowLayoutState', () => new WindowLayoutState())
  return connected ?? new WindowLayoutState()
}
