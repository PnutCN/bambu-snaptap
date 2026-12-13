// SPDX-License-Identifier: GPL-3.0-or-later
import { i18n } from '@kit.LocalizationKit'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { FilamentVariant } from './UiModels'
import { finishLabel } from './Ecosystems'
import { rgbHex } from './CatalogData'

@Builder
export function badge(text: ResourceStr) {
  Text(text).fontSize(12).fontWeight(FontWeight.Medium).fontColor(D.accent)
    .padding({ left: 10, right: 10, top: 4, bottom: 4 }).backgroundColor(D.tint).borderRadius(D.pill)
}

@Builder
export function detail(text: ResourceStr) {
  Text(text).fontSize(D.caption).fontColor(D.muted).width('100%')
}

@Builder
export function dots(colors: string[]) {
  Row({ space: 4 }) {
    ForEach(colors.slice(0, 4), (color: string) => {
      Circle().width(32).height(32).fill(rgbHex(color)).stroke($r('app.color.divider')).strokeWidth(1)
    }, (color: string, index: number) => color + index)
  }
}

@Builder
function defaultContent() {}

@Component
export struct SheetPanel {
  title: Resource = $r('app.string.entry_ability_label')
  close: () => void = () => {}
  @BuilderParam content: () => void = defaultContent

  build() {
    Column({ space: D.gap }) {
      Row({ space: 8 }) {
        Text(this.title).fontSize(D.title).fontWeight(FontWeight.Bold).fontColor(D.ink).layoutWeight(1)
        Button($r('app.string.close')).height(D.touch).constraintSize({ minWidth: D.touch })
          .backgroundColor(D.tint).fontColor(D.accent).onClick(this.close)
      }.width('100%')
      Scroll() {
        Column({ space: D.gap }) {
          this.content()
        }.width('100%').alignItems(HorizontalAlign.Start).padding({ bottom: 32 })
      }.layoutWeight(1)
    }.width('100%').height('100%').padding(D.inset).backgroundColor(D.canvas).borderRadius(D.sheetRadius).clip(true)
  }
}

@Component
export struct Filters {
  options: string[] = []
  @Prop selected: string = ''
  choose: (value: string) => void = () => {}

  build() {
    Scroll() {
      Row({ space: 8 }) {
        ForEach(this.options, (option: string) => {
          Button(option === '' ? $r('app.string.all') :
            (option === 'Support Material' ? $r('app.string.finish_support') : option))
            .height(D.touch).constraintSize({ minWidth: D.touch }).fontSize(D.caption).borderRadius(D.pill)
            .fontColor(option === this.selected ? Color.White : D.ink)
            .backgroundColor(option === this.selected ? D.blue : D.card)
            .onClick(() => this.choose(option))
        }, (option: string) => option)
      }
    }.scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off).width('100%').align(Alignment.Start)
  }
}

export function localizedName(variant: FilamentVariant): string {
  return i18n.System.getAppPreferredLanguage().startsWith('zh') && variant.nameZh ? variant.nameZh : variant.nameEn
}

@Component
export struct SwatchRow {
  @Require @Prop variant: FilamentVariant
  metric: string = ''
  pick: () => void = () => {}

  build() {
    Row({ space: D.gap }) {
      Circle().width(48).height(48).fill(rgbHex(this.variant.primaryRgbaHex))
        .stroke($r('app.color.divider')).strokeWidth(1)
      Column({ space: 4 }) {
        Text(localizedName(this.variant)).fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.ink)
        detail(this.variant.material + ' · ' + rgbHex(this.variant.primaryRgbaHex))
        if (this.variant.colorHexes.length > 1) {
          dots(this.variant.colorHexes)
        }
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      Column({ space: 4 }) {
        badge(finishLabel(this.variant.finish))
        if (this.metric) {
          Text(this.metric).fontSize(12).fontColor(D.muted)
        }
      }
    }.width('100%').padding(D.gap).borderRadius(D.cardRadius).backgroundColor(D.card)
      .accessibilityGroup(true).onClick(this.pick)
  }
}
