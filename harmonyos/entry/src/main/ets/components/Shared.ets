// SPDX-License-Identifier: GPL-3.0-or-later
import { i18n } from '@kit.LocalizationKit'
import { LengthMetrics } from '@kit.ArkUI'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { resolveHoverLayout, pageHorizontalMargin } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { FilamentVariant, PrinterEcosystem as Eco, UiServices, VariantCapacity } from './UiModels'
import { MatchReasonKind } from '../domain/FilamentMatcher'
import { protocol } from './Ecosystems'
import { filamentNames, capacityPresentation } from './StudioPresentation'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { FilamentSwatch, SwatchDot } from './SwatchView'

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
  return filamentNames(variant, isZhLocale()).primary
}

export function secondaryName(variant: FilamentVariant): string {
  return filamentNames(variant, isZhLocale()).secondary
}

export function bilingualTitle(variant: FilamentVariant): string {
  const primary = localizedName(variant)
  const sub = secondaryName(variant)
  return sub ? primary + ' · ' + sub : primary
}

export function matchReasonResource(kind: MatchReasonKind): Resource {
  switch (kind) {
    case MatchReasonKind.EXACT_CODE: return $r('app.string.match_reason_exact_code')
    case MatchReasonKind.OCR_ONLY_MAT_COLOR: return $r('app.string.match_reason_ocr_only_mat_color')
    case MatchReasonKind.OCR_ONLY_MAT: return $r('app.string.match_reason_ocr_only_mat')
    case MatchReasonKind.OCR_ONLY_GENERIC: return $r('app.string.match_reason_ocr_only_generic')
    case MatchReasonKind.STICKER_PRIORITY_MAT_COLOR: return $r('app.string.match_reason_sticker_mat_color')
    case MatchReasonKind.STICKER_PRIORITY_MAT: return $r('app.string.match_reason_sticker_mat')
    case MatchReasonKind.STICKER_PRIORITY_COLOR: return $r('app.string.match_reason_sticker_color')
    case MatchReasonKind.COLOR_ONLY_DUAL: return $r('app.string.match_reason_color_dual')
    case MatchReasonKind.COLOR_ONLY: return $r('app.string.match_reason_color_only')
    case MatchReasonKind.FUSION_DUAL_MAT: return $r('app.string.match_reason_fusion_dual_mat')
    case MatchReasonKind.FUSION_DUAL: return $r('app.string.match_reason_fusion_dual')
    case MatchReasonKind.FUSION_MAT_COLOR: return $r('app.string.match_reason_fusion_mat_color')
    case MatchReasonKind.FUSION_MAT: return $r('app.string.match_reason_fusion_mat')
    case MatchReasonKind.FUSION_COLOR: return $r('app.string.match_reason_fusion_color')
    case MatchReasonKind.FUSION_GENERIC: return $r('app.string.match_reason_fusion_generic')
    default: return $r('app.string.match_reason_fallback')
  }
}

export function formatSpoolTime(ts: number): string {
  const d = new Date(ts)
  const mm = (d.getMonth() + 1).toString().padStart(2, '0')
  const dd = d.getDate().toString().padStart(2, '0')
  const hh = d.getHours().toString().padStart(2, '0')
  const mi = d.getMinutes().toString().padStart(2, '0')
  return d.getFullYear() + '-' + mm + '-' + dd + ' ' + hh + ':' + mi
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
      .fontSize(D.micro)
      .fontWeight(600)
      .fontColor(toneFg(this.tone))
      .fontFamily(this.mono ? 'monospace' : '')
      .fontFeature(D.tabularFeature)
      .maxLines(1)

      .textOverflow({ overflow: TextOverflow.Ellipsis })
      .padding({ left: 8, right: 8, top: 3, bottom: 3 })
      .backgroundColor(toneBg(this.tone))
      .borderRadius(D.pill)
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

@ComponentV2
export struct DetailText {
  @Param text: ResourceStr = ''

  build() {
    Text(this.text).fontSize(D.caption).fontColor(D.muted).width('100%').lineHeight(D.bodyLine)
  }
}

@Builder
export function detail(text: ResourceStr) {
  DetailText({ text: text })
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
      SwatchDot({ hex: color, diameter: 24 })
    }, (color: string, index: number) => color + index)
  }
}

@ComponentV2
export struct CapacityPill {
  @Require @Param variant: FilamentVariant
  @Param capacity: VariantCapacity | undefined = undefined

  build() {
    if (capacityPresentation(this.variant, this.capacity, Eco.AMS_COMPATIBLE).kind === 'catalog') {
      StatusPill({ text: $r('app.string.capacity_catalog_only'), tone: StatusTone.Neutral })
    } else if (this.capacity && this.capacity.maxNewDualTagSpools > 0) {
      StatusPill({ text: $r('app.string.capacity_dual', this.capacity.maxNewDualTagSpools), tone: StatusTone.Safe })
    } else if (this.capacity && this.capacity.maxNewSingleTagSpools > 0) {
      StatusPill({ text: $r('app.string.capacity_single', this.capacity.maxNewSingleTagSpools), tone: StatusTone.Warning })
    } else if (this.capacity) {
      StatusPill({ text: $r('app.string.capacity_full'), tone: StatusTone.Danger })
    } else {
      StatusPill({ text: $r('app.string.capacity_unknown'), tone: StatusTone.Neutral })
    }
  }
}

@Builder
export function capacityPill(variant: FilamentVariant, capacity?: VariantCapacity) {
  CapacityPill({ variant: variant, capacity: capacity })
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

  @Builder
  segment(index: number, label: ResourceStr) {
    Button({ type: ButtonType.Normal }) {
      Row({ space: 4 }) {
        if (index === this.selectedIndex) {
          StudioGlyph({ icon: Glyph.Check, diameter: 16, tint: D.brandText })
        }
        Text(label).fontSize(D.body).fontWeight(FontWeight.Medium)
          .fontColor(!this.enabledControl ? D.disabledInk : index === this.selectedIndex ? D.brandText : D.muted)
      }.padding(4)
    }.layoutWeight(1).constraintSize({ minHeight: D.touch }).borderRadius(12)
      .backgroundColor(!this.enabledControl ? D.disabledFill : index === this.selectedIndex ? D.card : Color.Transparent)
      .border({ width: index === this.selectedIndex ? 2 : 0, color: D.brand })
      .enabled(this.enabledControl).onClick(() => this.onSelect(index))
  }

  build() {
    Row({ space: 4 }) {
      this.segment(0, this.leftLabel)
      this.segment(1, this.rightLabel)
    }.width('100%').backgroundColor(D.neutralTint).borderRadius(D.cardRadius)
  }
}

@Builder
function defaultContent() {}

// Each SheetPanel owns its scroll view. Clip the entire host (including its header and hit targets).
@ComponentV2
export struct HoverSheetHost {
  @BuilderParam content: () => void = defaultContent
  @Local layout: WindowLayoutState = connectWindowLayout()

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Column().width('100%').height('100%').backgroundColor('#66000000').hitTestBehavior(HitTestMode.Block)
      Column() {
        this.content()
      }.width(this.studio.content.width).height(this.studio.hover?.interactionHeight ?? this.studio.content.height)
        .position({ x: this.studio.content.left, y: this.studio.content.top + (this.studio.hover?.interactionTop ?? 0) })
        .backgroundColor(D.canvas).clip(true)
    }.width('100%').height('100%')
  }

  @Computed
  get studio(): StudioLayout {
    return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale)
  }
}

@ComponentV2
export struct SheetPanel {
  @Param title: ResourceStr = $r('app.string.entry_ability_label')
  @Param subtitle: ResourceStr = ''
  @Param ownsScroll: boolean = true
  @Param closeEnabled: boolean = true
  @Param initialOffset: number = 0
  @Event rememberOffset: (y: number) => void = () => {}
  @Event close: () => void = () => {}
  @BuilderParam content: () => void = defaultContent
  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private availableHeight: number = 0
  private scroll: Scroller = new Scroller()

  @Computed
  get scrollHeader(): boolean {
    return this.ownsScroll && this.availableHeight > 0 && this.availableHeight < 216
  }

  @Builder
  panelHeader() {
    Row({ space: 12 }) {
      Column({ space: 2 }) {
        Text(this.title).fontSize(D.title).fontWeight(FontWeight.Bold).fontColor(D.ink)
        if (this.subtitle !== '') {
          Text(this.subtitle).fontSize(D.caption).fontColor(D.muted)
        }
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      Button({ type: ButtonType.Circle }) {
        StudioGlyph({ icon: Glyph.Close, diameter: 20, tint: this.closeEnabled ? D.ink : D.disabledInk })
      }.width(48).height(48).backgroundColor(this.closeEnabled ? D.cardElevated : D.disabledFill)
        .accessibilityText($r('app.string.close')).enabled(this.closeEnabled).onClick(() => this.close())
    }.width('100%').constraintSize({ minHeight: 48 })
  }

  build() {
    Column({ space: 8 }) {
      if (!this.scrollHeader) this.panelHeader()
      if (this.ownsScroll) {
        Scroll(this.scroll) {
          Column({ space: D.gap }) {
            if (this.scrollHeader) this.panelHeader()
            this.content()
          }.width('100%').alignItems(HorizontalAlign.Start).padding({ bottom: 24 })
        }.width('100%').layoutWeight(1).align(Alignment.Top).scrollBar(BarState.Off)
          .initialOffset({ xOffset: 0, yOffset: this.initialOffset })
          .onDidScroll(() => this.rememberOffset(Math.max(0, this.scroll.currentOffset().yOffset)))
      } else {
        Column() { this.content() }.layoutWeight(1).width('100%')
      }
    }.width('100%').height('100%').constraintSize({ maxWidth: 600 })
      .padding({
        left: Math.min(20, pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp, this.layout.winHeightVp)),
        right: Math.min(20, pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp, this.layout.winHeightVp)),
        top: resolveHoverLayout(this.layout.metrics) ? 4 : 12, bottom: 8
      }).backgroundColor(D.canvas)
      .onAreaChange((_old: Area, area: Area) => { this.availableHeight = Number(area.height) })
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
            .height(48)
            .constraintSize({ minWidth: 52 })
            .padding({ left: 14, right: 14 })
            .fontSize(D.body)
            .fontWeight(option === this.selected ? 600 : FontWeight.Medium)
            .borderRadius(D.pill)
            .fontColor(option === this.selected ? D.brandOn : D.ink)
            .backgroundColor(option === this.selected ? D.brand : D.card)
            .border({ width: option === this.selected ? 0 : 0.5, color: D.divider })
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
  @Param matchScorePercent: number = -1
  @Param matchReasonKind: MatchReasonKind | undefined = undefined
  @Param matchDeltaE: number | null = null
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
    return parts.join(' · ')
  }

  build() {
    Column({ space: 10 }) {
      Row({ space: 12 }) {
        FilamentSwatch({
          variantId: this.variant.id, colorsHex: this.variant.colorHexes,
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
            if (this.matchScorePercent >= 0 && this.matchReasonKind !== undefined) {
              Row({ space: 4 }) {
                Text(this.matchScorePercent + '%')
                  .fontSize(D.micro)
                  .fontWeight(700)
                  .fontColor(this.matchStrong ? D.safeText : D.infoText)
                  .fontFeature(D.tabularFeature)
                Text('·')
                  .fontSize(D.micro)
                  .fontColor(this.matchStrong ? D.safeText : D.infoText)
                Text(matchReasonResource(this.matchReasonKind))
                  .fontSize(D.micro)
                  .fontWeight(600)
                  .fontColor(this.matchStrong ? D.safeText : D.infoText)
                  .maxLines(1)
                if (this.matchDeltaE !== null) {
                  Text('· ΔE ' + this.matchDeltaE.toFixed(1))
                    .fontSize(D.micro)
                    .fontWeight(600)
                    .fontColor(this.matchStrong ? D.safeText : D.infoText)
                    .fontFeature(D.tabularFeature)
                }
              }
              .padding({ left: 8, right: 8, top: 3, bottom: 3 })
              .backgroundColor(this.matchStrong ? D.safeTint : D.infoTint)
              .borderRadius(D.pill)
            } else if (this.matchBadge) {
              StatusPill({ text: this.matchBadge, tone: this.matchStrong ? StatusTone.Safe : StatusTone.Info })
            }
            if (this.isAms()) {
              CapacityPill({ variant: this.variant, capacity: this.capacity })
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
            .fontSize(D.body)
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
