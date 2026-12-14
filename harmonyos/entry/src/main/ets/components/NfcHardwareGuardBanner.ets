// SPDX-License-Identifier: GPL-3.0-or-later
import { HardwareState, PrinterEcosystem, TagChipFamily } from './UiModels'
import { protocol } from './Ecosystems'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { pageHorizontalMargin } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'

@ComponentV2
export struct NfcHardwareGuardBanner {
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param active: PrinterEcosystem = PrinterEcosystem.AMS_COMPATIBLE
  @Event choose: () => void = () => {}

  @Local layout: WindowLayoutState = connectWindowLayout()

  build() {
    if (this.hardware === HardwareState.NoClassic &&
      protocol(this.active).chip === TagChipFamily.MIFARE_CLASSIC_1K) {
      Column() {
        Row({ space: 10 }) {
          Image($r('app.media.warning')).width(18).height(18).fillColor(D.warning)
          Text($r('app.string.no_classic'))
            .fontSize(13)
            .fontColor(D.warningText)
            .layoutWeight(1)
            .lineHeight(18)
          Image($r('app.media.chevron_right')).width(16).height(16).fillColor(D.warningText)
        }
        .width('100%')
        .padding({ left: 14, right: 12, top: 10, bottom: 10 })
        .backgroundColor(D.warningTint)
        .borderRadius(12)
        .border({ width: 0.5, color: D.warning })
        .onClick(() => this.choose())
      }
      .width('100%')
      .padding({
        left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
        right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp,
        bottom: 6
      })
    } else if (this.hardware === HardwareState.Disabled || this.hardware === HardwareState.NoHardware) {
      Column() {
        Row({ space: 10 }) {
          Image($r('app.media.warning')).width(18).height(18).fillColor(D.warning)
          Text(this.hardware === HardwareState.Disabled ? $r('app.string.nfc_off') : $r('app.string.no_hardware'))
            .fontSize(13)
            .fontColor(D.ink)
            .layoutWeight(1)
            .lineHeight(18)
        }
        .width('100%')
        .padding({ left: 14, right: 14, top: 10, bottom: 10 })
        .backgroundColor(D.warningTint)
        .borderRadius(12)
        .border({ width: 0.5, color: D.warning })
      }
      .width('100%')
      .padding({
        left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
        right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp,
        bottom: 6
      })
    }
  }
}
