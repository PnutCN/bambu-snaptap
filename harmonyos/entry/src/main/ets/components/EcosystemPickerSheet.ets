// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem as Eco, HardwareState } from './UiModels'
import { chipLabel, capability, Protocol, protocols } from './Ecosystems'
import { hardwareStatus } from './StudioPresentation'
import { hardwareLabel } from './NfcHardwareGuardBanner'
import { SectionHeader, SheetPanel, StatusPill, StatusTone } from './Shared'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@ComponentV2
export struct EcosystemPickerSheet {
  @Param active: Eco = Eco.AMS_COMPATIBLE
  @Param forWrite: boolean = false
  @Param hardware: HardwareState = HardwareState.Unknown
  @Event select: (value: Eco) => void = () => {}
  @Event close: () => void = () => {}
  @Local private contentWidth: number = 0

  @Builder
  group(open: boolean) {
    Column({ space: 8 }) {
      SectionHeader({ text: open ? $r('app.string.open_standards') : $r('app.string.printer_ecosystems') })
      Column() {
        ForEach(protocols.filter((p: Protocol) => p.open === open), (p: Protocol, idx: number) => {
          if (idx > 0) {
            Divider().color(D.divider).margin({ left: 16 })
          }
          Row({ space: 8 }) {
            Column({ space: 4 }) {
              Text(p.name).fontSize(D.cardTitle).fontWeight(FontWeight.Medium)
                .fontColor(p.id === this.active ? D.brandText : D.ink)
              Text(capability(p.id)).fontSize(D.body).fontColor(D.muted)
            }.layoutWeight(1).alignItems(HorizontalAlign.Start)
            StatusPill({ text: chipLabel(p.chip), tone: StatusTone.Neutral })
            if (p.id === this.active) {
              StudioGlyph({ icon: Glyph.Check, tint: D.brand, diameter: 18, selected: true })
            }
          }.width('100%').constraintSize({ minHeight: 64 }).padding(12)
            .backgroundColor(p.id === this.active ? D.brandTint : D.card)
            .accessibilityGroup(true).onClick(() => this.select(p.id))
        }, (p: Protocol) => p.id)
      }.width('100%').borderRadius(D.groupRadius).clip(true)
    }.width('100%')
  }

  build() {
    SheetPanel({ title: this.forWrite ? $r('app.string.settings_current_eco') : $r('app.string.settings_default_eco'),
      close: () => this.close() }) {
      Column({ space: D.gap }) {
        if (this.hardware !== HardwareState.Ready) {
          Text(this.hardware === HardwareState.NoClassic ? $r('app.string.eco_classic_limit') :
            hardwareLabel(hardwareStatus(this.hardware, this.active))).fontSize(D.body).fontColor(D.warningText)
            .width('100%').padding(12).backgroundColor(D.warningTint).borderRadius(12)
        }
        if (this.contentWidth >= 560) {
          Row({ space: 12 }) {
            Column() { this.group(false) }.layoutWeight(1)
            Column() { this.group(true) }.layoutWeight(1)
          }.width('100%').alignItems(VerticalAlign.Top)
        } else {
          this.group(false)
          this.group(true)
        }
      }.width('100%').onAreaChange((_old: Area, area: Area) => { this.contentWidth = Number(area.width) })
    }
  }
}
