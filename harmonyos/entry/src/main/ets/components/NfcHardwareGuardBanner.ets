// SPDX-License-Identifier: GPL-3.0-or-later
import { HardwareState, PrinterEcosystem, TagChipFamily } from './UiModels'
import { protocol } from './Ecosystems'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@Component
export struct NfcHardwareGuardBanner {
  @Prop hardware: HardwareState = HardwareState.Unknown
  @Prop active: PrinterEcosystem = PrinterEcosystem.AMS_COMPATIBLE
  choose: () => void = () => {}

  build() {
    Column() {
      if (this.hardware === HardwareState.NoClassic &&
        protocol(this.active).chip === TagChipFamily.MIFARE_CLASSIC_1K) {
        Text($r('app.string.no_classic')).width('100%').constraintSize({ minHeight: D.touch })
          .fontSize(D.caption).fontColor(D.accent).padding(D.gap).backgroundColor(D.tint).onClick(this.choose)
      } else if (this.hardware === HardwareState.Disabled || this.hardware === HardwareState.NoHardware) {
        Text(this.hardware === HardwareState.Disabled ? $r('app.string.nfc_off') : $r('app.string.no_hardware'))
          .fontColor(D.ink).fontSize(D.caption).padding(D.gap).width('100%').backgroundColor(D.card)
      }
    }.width('100%')
  }
}
