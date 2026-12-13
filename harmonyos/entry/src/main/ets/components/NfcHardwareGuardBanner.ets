// SPDX-License-Identifier: GPL-3.0-or-later
import { HardwareState, PrinterEcosystem, TagChipFamily } from './UiModels'
import { protocol } from './Ecosystems'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { BreakpointKeys, pageHorizontalMargin } from '../theme/BreakpointSystem'

@Component
export struct NfcHardwareGuardBanner {
  @Prop hardware: HardwareState = HardwareState.Unknown
  @Prop active: PrinterEcosystem = PrinterEcosystem.AMS_COMPATIBLE
  choose: () => void = () => {}

  @StorageProp(BreakpointKeys.WIDTH_BP) bp: string = 'sm'
  @StorageProp(BreakpointKeys.WIN_WIDTH_VP) winWidthVp: number = 390

  build() {
    Column() {
      if (this.hardware === HardwareState.NoClassic &&
        protocol(this.active).chip === TagChipFamily.MIFARE_CLASSIC_1K) {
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
        .margin({
          left: pageHorizontalMargin(this.bp, this.winWidthVp),
          right: pageHorizontalMargin(this.bp, this.winWidthVp),
          bottom: 6
        })
        .onClick(this.choose)
      } else if (this.hardware === HardwareState.Disabled || this.hardware === HardwareState.NoHardware) {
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
        .margin({
          left: pageHorizontalMargin(this.bp, this.winWidthVp),
          right: pageHorizontalMargin(this.bp, this.winWidthVp),
          bottom: 6
        })
      }
    }.width('100%')
  }
}
