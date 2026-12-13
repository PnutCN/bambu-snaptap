// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem as Eco } from './UiModels'
import { chipLabel, Protocol, protocols } from './Ecosystems'
import { badge, detail, SheetPanel } from './Shared'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@Component
export struct EcosystemPickerSheet {
  @Prop active: Eco = Eco.AMS_COMPATIBLE
  select: (value: Eco) => void = () => {}
  close: () => void = () => {}

  @Builder
  group(open: boolean) {
    Column({ space: D.gap }) {
      detail(open ? $r('app.string.open_standards') : $r('app.string.printer_ecosystems'))
      ForEach(protocols.filter((p: Protocol) => p.open === open), (p: Protocol) => {
        Row({ space: 8 }) {
          Column({ space: 6 }) {
            Text(p.name).fontSize(D.body).fontWeight(FontWeight.Medium)
              .fontColor(this.active === p.id ? D.accent : D.ink)
            Row({ space: 8 }) {
              badge(chipLabel(p.chip))
              if (p.id === Eco.AMS_COMPATIBLE) {
                badge($r('app.string.default_protocol'))
              }
            }
            detail(p.note)
          }.layoutWeight(1).alignItems(HorizontalAlign.Start)
          if (this.active === p.id) {
            Text('✓').fontColor(D.accent).fontSize(22).accessibilityText($r('app.string.selected'))
          }
        }.width('100%').padding(D.inset).constraintSize({ minHeight: D.touch })
          .accessibilityGroup(true).onClick(() => this.select(p.id))
      }, (p: Protocol) => p.id)
    }.width('100%').backgroundColor(D.card).borderRadius(D.groupRadius)
  }

  build() {
    SheetPanel({ title: $r('app.string.ecosystem'), close: this.close }) {
      this.group(false)
      this.group(true)
    }
  }
}
