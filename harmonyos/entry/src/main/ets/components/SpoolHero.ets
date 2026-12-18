// SPDX-License-Identifier: GPL-3.0-or-later
import { FilamentVariant, UiServices } from './UiModels'
import { localizedName, secondaryName } from './Shared'
import { finishLabel } from './Ecosystems'
import { FilamentVisual, SwatchDot } from './SwatchView'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@ComponentV2
export struct SpoolHero {
  @Param variant: FilamentVariant | undefined = undefined
  @Param compact: boolean = false
  @Param spacious: boolean = false
  // An empty array explicitly means that no color was decoded.
  @Param actualColors: string[] | undefined = undefined
  @Param primary: ResourceStr = ''
  @Param identityId: string = ''
  @Param material: string = ''
  @Local private available: number = 320

  private colors(): string[] { return this.actualColors ?? this.variant?.colorHexes ?? [] }

  private diameter(): number { return this.compact ? 96 : this.spacious ? 174 : Math.max(112, Math.min(this.available * 0.42, 168)) }

  private halo(): string {
    const hex = (this.colors()[0] ?? '').replace('#', '').slice(0, 6)
    return /^[0-9A-Fa-f]{6}$/.test(hex) ? '#38' + hex : '#00000000'
  }

  private type(): string {
    if (!this.actualColors) return this.variant?.colorType ?? 'solid'
    return this.actualColors.length > 2 ? 'multi' : this.actualColors.length === 2 ? 'dual' : 'solid'
  }

  @Builder
  spool() {
    FilamentVisual({ mode: 'hero', variantId: this.identityId || this.variant?.id || '', colorsHex: this.colors(),
      colorType: this.type(), finish: this.variant?.finish ?? 'basic',
      alphaValue: this.actualColors ? 255 : this.variant?.alpha ?? 255,
      visualWidth: this.diameter(), visualHeight: this.diameter() * 0.8 })
  }

  @Builder
  identity() {
    Column({ space: 4 }) {
      Text(this.primary || (this.variant ? localizedName(this.variant) : this.material))
        .fontSize(this.spacious ? D.pageTitle : D.title).fontWeight(FontWeight.Bold).fontColor(D.ink)
      if (this.variant && this.primary !== '') {
        Text(this.variant ? localizedName(this.variant) : '').fontSize(D.body).fontColor(D.ink)
      }
      if (this.variant && secondaryName(this.variant)) {
        Text(this.variant ? secondaryName(this.variant) : '').fontSize(D.body).fontColor(D.muted)
      }
      if (this.material || (this.variant && !this.primary)) {
        Text(this.material || (this.variant?.material ?? '') +
          (this.variant?.filamentCode ? ' · #' + this.variant.filamentCode : ''))
          .fontSize(D.body).fontColor(D.muted).fontFeature(D.tabularFeature)
      }
      Row({ space: 4 }) {
        ForEach(this.colors().slice(0, 4), (hex: string) => {
          SwatchDot({ hex: hex, diameter: 16, alphaValue: this.actualColors ? 255 : this.variant?.alpha ?? 255 })
        }, (hex: string, index: number) => String(index) + hex)
        if (this.variant) {
          Text(finishLabel(this.variant?.finish ?? 'basic')).fontSize(D.micro).fontColor(D.muted)
        }
      }
    }.width('100%').alignItems(this.spacious ? HorizontalAlign.Center : HorizontalAlign.Start)
  }

  build() {
    Column({ space: this.spacious ? 6 : 0 }) {
      if (this.spacious || this.available < 280 || UiServices.appearance.fontScale > 1.15) {
        this.spool()
        this.identity()
      } else {
        Row({ space: 12 }) {
          this.spool()
          Column() { this.identity() }.layoutWeight(1)
        }.width('100%')
      }
    }.width('100%').padding(this.compact ? 6 : 12)
      .backgroundColor(D.mist).borderRadius(D.cardRadius)
      .radialGradient({ center: [this.spacious ? '50%' : '22%', this.spacious ? '30%' : '50%'],
        radius: this.diameter() * 0.85, colors: [[this.halo(), 0], ['#00000000', 1]] })
      .onAreaChange((_old: Area, area: Area) => { this.available = Number(area.width) })
  }
}

interface Metric {
  id: string
  label: Resource
  value: string
}

@ComponentV2
export struct ThermalStrip {
  @Param variant: FilamentVariant | undefined = undefined
  @Local private expanded: boolean = false
  @Local private widthVp: number = 320

  @Monitor('variant')
  onSelectionChanged(): void { this.expanded = false }

  private metrics(): Metric[] {
    const v = this.variant
    if (!v) return []
    const rows: Metric[] = []
    if (v.nozzleTempMinC > 0 && v.nozzleTempMaxC >= v.nozzleTempMinC) {
      rows.push({ id: 'nozzle', label: $r('app.string.studio_nozzle'), value: v.nozzleTempMinC + '–' + v.nozzleTempMaxC + ' °C' })
    }
    if (v.bedTempC > 0) rows.push({ id: 'bed', label: $r('app.string.studio_bed'), value: v.bedTempC + ' °C' })
    if (v.dryingTempC && v.dryingTempC > 0 && v.dryingHours && v.dryingHours > 0) {
      rows.push({ id: 'dry', label: $r('app.string.studio_dry'), value: v.dryingTempC + ' °C · ' + v.dryingHours + ' h' })
    }
    if (v.diameterMm > 0) rows.push({ id: 'diameter', label: $r('app.string.studio_diameter'), value: v.diameterMm + ' mm' })
    if (v.minNozzleMm > 0) rows.push({ id: 'minNozzle', label: $r('app.string.studio_min_nozzle'), value: v.minNozzleMm + ' mm' })
    if (this.expanded && v.defaultWeightG > 0) rows.push({ id: 'weight', label: $r('app.string.studio_weight'), value: v.defaultWeightG + ' g' })
    return rows
  }

  build() {
    if (this.variant) {
      Column({ space: 8 }) {
        Row({ space: 8 }) {
          if (!this.expanded && this.metrics().length) {
            ForEach(this.metrics().slice(0, Math.min(3, Math.max(1, Math.floor((this.widthVp - 32) /
              (100 * UiServices.appearance.fontScale))))), (m: Metric) => {
              Column({ space: 4 }) {
                Text(m.label).fontSize(D.micro).fontColor(D.muted)
                Text(m.value).fontSize(D.body).fontWeight(FontWeight.Bold).fontFeature(D.tabularFeature).fontColor(D.brandText)
              }.layoutWeight(1).alignItems(HorizontalAlign.Start)
            }, (m: Metric) => m.id + '-' + m.value)
          } else {
            Text($r('app.string.thermal_details')).fontColor(D.ink).fontSize(D.body).layoutWeight(1)
          }
          StudioGlyph({ icon: this.expanded ? Glyph.Down : Glyph.Next, diameter: 16, tint: D.muted })
        }.width('100%')
        if (this.expanded) {
          ForEach(this.metrics(), (m: Metric) => {
            Row() {
              Text(m.label).fontSize(D.body).fontColor(D.muted).layoutWeight(1)
              Text(m.value).fontSize(D.body).fontColor(D.ink).fontFeature(D.tabularFeature)
            }.width('100%')
          }, (m: Metric) => m.id + '-' + m.value)
          Text((this.variant?.colorHexes ?? []).map((h: string) => '#' + h.replace('#', '')).join(' · '))
            .fontSize(D.body).fontColor(D.ink).width('100%')
          Text([this.variant?.filamentCode ?? '', ...(this.variant?.materialIds ?? []), ...(this.variant?.variantIds ?? [])]
            .filter((s: string) => !!s).join(' · ')).fontSize(D.body).fontColor(D.muted).width('100%')
        }
      }.width('100%').constraintSize({ minHeight: 54 }).padding({ left: 12, right: 12, top: 8, bottom: 8 }).backgroundColor(D.neutralTint).borderRadius(16)
        .onAreaChange((_old: Area, area: Area) => { this.widthVp = Number(area.width) })
        .onClick(() => { this.expanded = !this.expanded })
    }
  }
}
