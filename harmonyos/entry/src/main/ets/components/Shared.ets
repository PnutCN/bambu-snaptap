// SPDX-License-Identifier: GPL-3.0-or-later
import { i18n } from '@kit.LocalizationKit'
import { LengthMetrics } from '@kit.ArkUI'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { pageHorizontalMargin } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { FilamentVariant, PrinterEcosystem as Eco, VariantCapacity } from './UiModels'
import { protocol } from './Ecosystems'
import { rgbHex } from './CatalogData'
import { FilamentSwatch } from './SwatchView'

export enum StatusTone {
  Brand,
  Safe,
  Info,
  Warning,
  Danger,
  Neutral
}

export function isZhLocale(): boolean {
  try {
    return i18n.System.getAppPreferredLanguage().startsWith('zh')
  } catch {
    return true
  }
}

export function localizedName(variant: FilamentVariant): string {
  return isZhLocale() && variant.nameZh ? variant.nameZh : variant.nameEn
}

export function secondaryName(variant: FilamentVariant): string {
  if (!isZhLocale() || !variant.nameZh || variant.nameZh === variant.nameEn) {
    return ''
  }
  return variant.nameEn
}

export function bilingualTitle(variant: FilamentVariant): string {
  const primary = localizedName(variant)
  const sub = secondaryName(variant)
  return sub ? primary + ' · ' + sub : primary
}

export function formatSpoolTime(ts: number): string {
  const d = new Date(ts)
  const mm = (d.getMonth() + 1).toString().padStart(2, '0')
  const dd = d.getDate().toString().padStart(2, '0')
  const hh = d.getHours().toString().padStart(2, '0')
  const mi = d.getMinutes().toString().padStart(2, '0')
  return mm + '-' + dd + ' ' + hh + ':' + mi
}

function toneBg(tone: StatusTone): Resource {
  switch (tone) {
    case StatusTone.Brand: return D.brandTint
    case StatusTone.Safe: return D.safeTint
    case StatusTone.Info: return D.infoTint
    case StatusTone.Warning: return D.warningTint
    case StatusTone.Danger: return D.dangerTint
    default: return D.neutralTint
  }
}

function toneFg(tone: StatusTone): Resource {
  switch (tone) {
    case StatusTone.Brand: return D.brandText
    case StatusTone.Safe: return D.safeText
    case StatusTone.Info: return D.infoText
    case StatusTone.Warning: return D.warningText
    case StatusTone.Danger: return D.dangerText
    default: return D.muted
  }
}

@ComponentV2
export struct StatusPill {
  @Param text: ResourceStr = ''
  @Param tone: StatusTone = StatusTone.Brand
  @Param mono: boolean = false

  build() {
    Text(this.text)
      .fontSize(11)
      .fontWeight(600)
      .fontColor(toneFg(this.tone))
      .fontFamily(this.mono ? 'monospace' : '')
      .fontFeature(D.tabularFeature)
      .maxLines(1)
      .textOverflow({ overflow: TextOverflow.Ellipsis })
      .padding({ left: 8, right: 8, top: 3, bottom: 3 })
      .backgroundColor(toneBg(this.tone))
      .borderRadius(D.badgeRadius)
  }
}

@Builder
export function statusPill(text: ResourceStr, tone: StatusTone = StatusTone.Brand, mono: boolean = false) {
  StatusPill({ text: text, tone: tone, mono: mono })
}

@Builder
export function badge(text: ResourceStr) {
  statusPill(text, StatusTone.Brand)
}

@Builder
export function detail(text: ResourceStr) {
  Text(text).fontSize(D.caption).fontColor(D.muted).width('100%').lineHeight(19)
}

@Builder
export function sectionHeader(text: ResourceStr) {
  Text(text)
    .fontSize(D.caption)
    .fontWeight(600)
    .fontColor(D.muted)
    .width('100%')
    .padding({ left: 4, top: 4, bottom: 4 })
}

@Builder
export function dots(colors: string[]) {
  Row({ space: 4 }) {
    ForEach(colors.slice(0, 4), (color: string) => {
      Column()
        .width(24)
        .height(24)
        .borderRadius(12)
        .backgroundColor(rgbHex(color))
        .border({ width: 0.5, color: D.divider })
    }, (color: string, index: number) => color + index)
  }
}

@Builder
export function capacityPill(variant: FilamentVariant, capacity?: VariantCapacity) {
  if ((capacity?.totalDumps ?? variant.dumps.length) === 0) {
    statusPill($r('app.string.capacity_catalog_only'), StatusTone.Neutral)
  } else if (capacity && capacity.maxNewDualTagSpools > 0) {
    statusPill($r('app.string.capacity_dual', capacity.maxNewDualTagSpools), StatusTone.Safe)
  } else if (capacity && capacity.maxNewSingleTagSpools > 0) {
    statusPill($r('app.string.capacity_single', capacity.maxNewSingleTagSpools), StatusTone.Warning)
  } else if (capacity && capacity.totalDumps > 0) {
    statusPill($r('app.string.capacity_full'), StatusTone.Danger)
  } else {
    statusPill($r('app.string.capacity_dumps', variant.dumps.length), StatusTone.Safe)
  }
}

@ComponentV2
export struct CircularIconBtn {
  @Require @Param icon: Resource
  @Param iconColor: ResourceColor = D.ink
  @Param bgColor: ResourceColor = D.card
  @Param ringColor: ResourceColor = Color.Transparent
  @Param label: Resource = $r('app.string.close')
  @Param btnSize: number = 40
  @Param iconSize: number = 20
  @Param frosted: boolean = false
  @Event action: () => void = () => {}

  build() {
    Button({ type: ButtonType.Circle }) {
      Image(this.icon).width(this.iconSize).height(this.iconSize).fillColor(this.iconColor)
    }
    .width(this.btnSize)
    .height(this.btnSize)
    .backgroundColor(this.bgColor)
    .backgroundBlurStyle(this.frosted ? BlurStyle.Thin : BlurStyle.NONE)
    .border({ width: this.ringColor === Color.Transparent ? 0 : 0.5, color: this.ringColor })
    .responseRegion({ x: -4, y: -4, width: Math.max(48, this.btnSize + 8), height: Math.max(48, this.btnSize + 8) })
    .accessibilityText(this.label)
    .onClick(() => this.action())
  }
}

@ComponentV2
export struct SegmentedToggle {
  @Param leftLabel: ResourceStr = ''
  @Param rightLabel: ResourceStr = ''
  @Param selectedIndex: number = 0
  @Param enabledControl: boolean = true
  @Event onSelect: (index: number) => void = () => {}

  build() {
    Row({ space: 4 }) {
      Button(this.leftLabel)
        .layoutWeight(1)
        .height(36)
        .fontSize(13)
        .fontWeight(this.selectedIndex === 0 ? 600 : FontWeight.Medium)
        .fontColor(this.selectedIndex === 0 ? D.ink : D.muted)
        .backgroundColor(this.selectedIndex === 0 ? D.card : Color.Transparent)
        .borderRadius(D.pill)
        .shadow(this.selectedIndex === 0 ? { radius: 4, color: '#14000000', offsetY: 1 } : undefined)
        .enabled(this.enabledControl)
        .onClick(() => this.onSelect(0))

      Button(this.rightLabel)
        .layoutWeight(1)
        .height(36)
        .fontSize(13)
        .fontWeight(this.selectedIndex === 1 ? 600 : FontWeight.Medium)
        .fontColor(this.selectedIndex === 1 ? D.ink : D.muted)
        .backgroundColor(this.selectedIndex === 1 ? D.card : Color.Transparent)
        .borderRadius(D.pill)
        .shadow(this.selectedIndex === 1 ? { radius: 4, color: '#14000000', offsetY: 1 } : undefined)
        .enabled(this.enabledControl)
        .onClick(() => this.onSelect(1))
    }
    .width('100%')
    .height(44)
    .padding(4)
    .backgroundColor(D.cardElevated)
    .borderRadius(D.pill)
    .border({ width: 0.5, color: D.divider })
  }
}

@Builder
function defaultContent() {}

@ComponentV2
export struct SheetPanel {
  @Param title: ResourceStr = $r('app.string.entry_ability_label')
  @Param subtitle: ResourceStr = ''
  @Param swatchHexes: string[] = []
  @Param swatchColorType: string = 'solid'
  @Param swatchFinish: string = 'basic'
  @Param swatchAlpha: number = 255
  @Param samplePrimaryHex: string = ''
  @Param sampleSecondaryHex: string = ''
  @Param closeEnabled: boolean = true
  @Event close: () => void = () => {}
  @BuilderParam content: () => void = defaultContent
  @Local layout: WindowLayoutState = connectWindowLayout()

  build() {
    Column({ space: D.gap }) {
      Row({ space: 12 }) {
        if (this.swatchHexes.length > 0) {
          FilamentSwatch({
            colorsHex: this.swatchHexes,
            colorType: this.swatchColorType,
            finish: this.swatchFinish,
            alphaValue: this.swatchAlpha,
            boxSize: 48,
            cornerRadius: D.swatchRadius
          })
        } else if (this.samplePrimaryHex.length > 0) {
          Row({ space: 4 }) {
            Column()
              .width(36)
              .height(36)
              .backgroundColor(this.samplePrimaryHex)
              .borderRadius(8)
              .border({ width: 0.5, color: D.divider })
            if (this.sampleSecondaryHex.length > 0) {
              Column()
                .width(36)
                .height(36)
                .backgroundColor(this.sampleSecondaryHex)
                .borderRadius(8)
                .border({ width: 0.5, color: D.divider })
            }
          }
        }
        Column({ space: 2 }) {
          Text(this.title)
            .fontSize(D.title)
            .fontWeight(FontWeight.Bold)
            .fontColor(D.ink)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          if (this.subtitle !== '') {
            Text(this.subtitle)
              .fontSize(D.caption)
              .fontColor(D.muted)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)

        CircularIconBtn({
          icon: $r('app.media.close'),
          iconColor: this.closeEnabled ? D.ink : D.tertiary,
          bgColor: D.cardElevated,
          label: $r('app.string.close'),
          btnSize: 36,
          iconSize: 18,
          action: () => {
            if (this.closeEnabled) {
              this.close()
            }
          }
        })
      }
      .width('100%')
      .padding({ top: 4 })

      Scroll() {
        Column({ space: D.gap }) {
          this.content()
        }.width('100%').alignItems(HorizontalAlign.Start).padding({ bottom: 32 })
      }
      .layoutWeight(1)
      .scrollBar(BarState.Off)
      .edgeEffect(EdgeEffect.Spring)
    }
    .width('100%')
    .height('100%')
    .padding({
      left: Math.min(20, pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp)),
      right: Math.min(20, pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp)),
      top: 16,
      bottom: 8
    })
    .backgroundColor(D.canvas)
  }
}

@ComponentV2
export struct Filters {
  @Param options: string[] = []
  @Param selected: string = ''
  @Event choose: (value: string) => void = () => {}

  build() {
    Scroll() {
      Row({ space: 8 }) {
        ForEach(this.options, (option: string) => {
          Button(option === '' ? $r('app.string.all') :
            (option === 'Support Material' ? $r('app.string.finish_support') : option))
            .height(36)
            .constraintSize({ minWidth: 52 })
            .padding({ left: 14, right: 14 })
            .fontSize(13)
            .fontWeight(option === this.selected ? 600 : FontWeight.Medium)
            .borderRadius(D.pill)
            .fontColor(option === this.selected ? D.brandOn : D.ink)
            .backgroundColor(option === this.selected ? D.brand : D.card)
            .border({ width: option === this.selected ? 0 : 0.5, color: D.divider })
            .responseRegion({ x: 0, y: -6, width: '100%', height: 48 })
            .onClick(() => this.choose(option))
        }, (option: string) => option)
      }.padding({ top: 2, bottom: 2 })
    }
    .scrollable(ScrollDirection.Horizontal)
    .scrollBar(BarState.Off)
    .width('100%')
    .align(Alignment.Start)
  }
}

@ComponentV2
export struct CatalogVariantCard {
  @Require @Param variant: FilamentVariant
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param capacity: VariantCapacity | undefined = undefined
  @Param closestWritable: FilamentVariant | undefined = undefined
  @Param highlightTop: boolean = false
  @Param matchBadge: string = ''
  @Param matchStrong: boolean = true
  @Event pick: (variant: FilamentVariant) => void = () => {}

  private isAms(): boolean {
    return this.ecosystem === Eco.AMS_COMPATIBLE
  }

  private totalDumps(): number {
    return this.capacity?.totalDumps ?? this.variant.dumps.length
  }

  private canSelectPrimary(): boolean {
    return !this.isAms() || this.totalDumps() > 0
  }

  private metaSummary(): string {
    const parts: string[] = []
    if (this.variant.filamentCode) {
      parts.push('#' + this.variant.filamentCode)
    }
    if (!this.isAms()) {
      parts.push(protocol(this.ecosystem).badge)
    }
    if (this.variant.nozzleTempMinC > 0 && this.variant.nozzleTempMaxC > 0) {
      parts.push(this.variant.nozzleTempMinC + '-' + this.variant.nozzleTempMaxC + '°C')
    }
    if (this.isAms() && this.totalDumps() > 0 && isZhLocale()) {
      parts.push(this.totalDumps() + '卡库')
    }
    return parts.join(' · ')
  }

  build() {
    Column({ space: 10 }) {
      Row({ space: 12 }) {
        FilamentSwatch({
          colorsHex: this.variant.colorHexes,
          colorType: this.variant.colorType,
          finish: this.variant.finish,
          alphaValue: this.variant.alpha,
          boxSize: this.highlightTop ? 52 : 48,
          cornerRadius: D.swatchRadius
        })

        Column({ space: 4 }) {
          Row({ space: 6 }) {
            Text(localizedName(this.variant))
              .fontSize(D.cardTitle)
              .fontWeight(600)
              .fontColor(D.ink)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .constraintSize({ maxWidth: '72%' })
            if (secondaryName(this.variant)) {
              Text(secondaryName(this.variant))
                .fontSize(12)
                .fontColor(D.muted)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .layoutWeight(1)
            }
          }.width('100%').alignItems(VerticalAlign.Center)

          Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
            statusPill(this.variant.material, StatusTone.Neutral)
            if (this.metaSummary()) {
              Text(this.metaSummary())
                .fontSize(12)
                .fontColor(D.muted)
                .fontFeature(D.tabularFeature)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
            }
          }.width('100%')

          Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
            if (this.matchBadge) {
              StatusPill({ text: this.matchBadge, tone: this.matchStrong ? StatusTone.Safe : StatusTone.Info })
            }
            if (this.isAms()) {
              capacityPill(this.variant, this.capacity)
            }
          }.width('100%')
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)

        Text(this.ecosystem === Eco.SNAPMAKER_U1 ? $r('app.string.action_view') :
          (this.canSelectPrimary() ? $r('app.string.action_write') : $r('app.string.action_ledger')))
          .fontSize(14)
          .fontWeight(600)
          .fontColor(this.canSelectPrimary() ? D.brandText : D.muted)
          .maxLines(1)
      }.width('100%').alignItems(VerticalAlign.Center)

      if (!this.canSelectPrimary()) {
        Divider().color(D.divider).strokeWidth(0.5)
        Text($r('app.string.catalog_only'))
          .fontSize(12)
          .fontColor(D.muted)
          .width('100%')
        if (this.closestWritable) {
          Button($r('app.string.use_closest_writable', localizedName(this.closestWritable)))
            .width('100%')
            .height(40)
            .fontSize(13)
            .fontWeight(600)
            .fontColor(D.brandText)
            .backgroundColor(D.brandTint)
            .borderRadius(D.pill)
            .onClick(() => {
              if (this.closestWritable) {
                this.pick(this.closestWritable)
              }
            })
        }
      }
    }
    .width('100%')
    .padding(14)
    .borderRadius(D.cardRadius)
    .backgroundColor(this.highlightTop ? D.brandTint : D.card)
    .border({
      width: this.highlightTop ? 1 : 0.5,
      color: this.highlightTop ? D.brand : D.divider
    })
    .accessibilityGroup(true)
    .onClick(() => this.pick(this.variant))
  }
}
