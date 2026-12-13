// SPDX-License-Identifier: GPL-3.0-or-later
export class HarmonyDesignTokens {
  static readonly canvas: Resource = $r('app.color.canvas')
  static readonly card: Resource = $r('app.color.card')
  static readonly ink: Resource = $r('app.color.ink')
  static readonly muted: Resource = $r('app.color.muted')
  static readonly blue: Resource = $r('app.color.brand')
  static readonly accent: Resource = $r('app.color.accent_text')
  static readonly tint: Resource = $r('app.color.tint')
  static readonly danger: Resource = $r('app.color.danger')
  static readonly safe: Resource = $r('app.color.safe')
  static readonly warning: Resource = $r('app.color.warning')
  static readonly touch: number = 48
  static readonly header: number = 56
  static readonly inset: number = 16
  static readonly gap: number = 12
  static readonly cardRadius: number = 16
  static readonly groupRadius: number = 20
  static readonly sheetRadius: number = 24
  static readonly pill: number = 999
  static readonly title: number = 20
  static readonly body: number = 16
  static readonly caption: number = 14
}

// API 12 uses the platform sheet outline. Round the inner panel separately.
export function sheetOptions(): SheetOptions {
  return {
    height: SheetSize.LARGE,
    detents: [SheetSize.MEDIUM, SheetSize.LARGE],
    dragBar: true,
    showClose: false,
    backgroundColor: HarmonyDesignTokens.canvas
  }
}
