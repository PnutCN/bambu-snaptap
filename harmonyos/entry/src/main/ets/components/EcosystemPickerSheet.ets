// SPDX-License-Identifier: GPL-3.0-or-later
import { LengthMetrics } from '@kit.ArkUI'
import { PrinterEcosystem as Eco } from './UiModels'
import { chipLabel, Protocol, protocols } from './Ecosystems'
import { DetailText, sectionHeader, SheetPanel, StatusPill, StatusTone } from './Shared'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@ComponentV2
export struct EcosystemPickerSheet {
  @Param active: Eco = Eco.AMS_COMPATIBLE
  @Event select: (value: Eco) => void = () => {}
  @Event close: () => void = () => {}

  @Builder
  group(open: boolean) {
    Column({ space: 6 }) {
      sectionHeader(open ? $r('app.string.open_standards') : $r('app.string.printer_ecosystems'))
      Column() {
        ForEach(protocols.filter((p: Protocol) => p.open === open), (p: Protocol, idx: number) => {
          Column() {
            if (idx > 0) {
              Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
            }
            Row({ space: 10 }) {
              Column({ space: 5 }) {
                Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
                  Text(p.name)
                    .fontSize(D.cardTitle)
                    .fontWeight(this.active === p.id ? 600 : FontWeight.Medium)
                    .fontColor(this.active === p.id ? D.brandText : D.ink)
                  StatusPill({ text: chipLabel(p.chip), tone: StatusTone.Neutral })
                  if (p.id === Eco.AMS_COMPATIBLE) {
                    Text($r('app.string.default_protocol'))
                      .fontSize(11)
                      .fontWeight(600)
                      .fontColor(this.active === p.id ? D.brandOn : D.brandText)
                      .padding({ left: 8, right: 8, top: 3, bottom: 3 })
                      .backgroundColor(this.active === p.id ? D.brand : D.brandTint)
                      .borderRadius(D.badgeRadius)
                  }
                }.width('100%')
                DetailText({ text: p.note })
              }.layoutWeight(1).alignItems(HorizontalAlign.Start)

              if (this.active === p.id) {
                Image($r('app.media.check')).width(20).height(20).fillColor(D.brand)
              }
            }
            .width('100%')
            .padding({ left: 16, right: 16, top: 12, bottom: 12 })
            .constraintSize({ minHeight: 56 })
            .backgroundColor(this.active === p.id ? D.brandTint : Color.Transparent)
            .accessibilityGroup(true)
            .onClick(() => this.select(p.id))
          }
        }, (p: Protocol) => p.id)
      }
      .width('100%')
      .backgroundColor(D.card)
      .borderRadius(D.groupRadius)
      .clip(true)
      .border({ width: 0.5, color: D.divider })
    }.width('100%')
  }

  build() {
    SheetPanel({ title: $r('app.string.ecosystem'), close: () => this.close() }) {
      this.group(false)
      this.group(true)
    }
  }
}
