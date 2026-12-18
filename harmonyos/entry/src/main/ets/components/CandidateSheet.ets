// SPDX-License-Identifier: GPL-3.0-or-later
import { LengthMetrics } from '@kit.ArkUI'
import { FilamentVariant, MatchCandidate, UiServices } from './UiModels'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { materials } from './Ecosystems'
import { localizedName, matchReasonResource, DetailText, Filters, SheetPanel, StatusPill, StatusTone } from './Shared'
import { MatchMode, MatchReasonKind } from '../domain/FilamentMatcher'
import { FilamentVisual, SwatchDot } from './SwatchView'
import { Glyph, StudioGlyph } from './StudioGlyph'
import type { SnapFrozenPayload } from './SnapTab'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@ComponentV2
struct SampleChip {
  @Require @Param hex: string

  build() {
    Row({ space: 6 }) {
      SwatchDot({ hex: this.hex })
      Text(this.hex).fontColor(D.ink).fontSize(D.body).fontFeature(D.tabularFeature)
    }
  }
}

@ComponentV2
struct MatchCandidateCard {
  @Require @Param item: MatchCandidate
  @Param first: boolean = false
  @Param ocrOnly: boolean = false
  @Event pick: (variant: FilamentVariant) => void = () => {}

  build() {
    Row({ space: 12 }) {
      FilamentVisual({ variantId: this.item.variant.id, colorsHex: this.item.variant.colorHexes,
        alphaValue: this.item.variant.alpha, finish: this.item.variant.finish, colorType: this.item.variant.colorType })
      Column({ space: 4 }) {
        if (this.first) {
          Text($r('app.string.snap_closest')).fontColor(D.brandText).fontSize(D.micro).fontWeight(FontWeight.Medium)
        }
        Text(localizedName(this.item.variant)).fontSize(D.cardTitle).fontWeight(FontWeight.Medium).fontColor(D.ink)
        Text(this.item.variant.material + (this.item.variant.filamentCode ? ' · #' + this.item.variant.filamentCode : ''))
          .fontSize(D.body).fontColor(D.muted)
        Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
          Text($r('app.string.snap_score', this.item.scorePercent)).fontSize(D.body).fontColor(D.brandText)
            .fontFeature(D.tabularFeature).margin({ right: 8 })
          if (this.item.reasonKind !== MatchReasonKind.COLOR_ONLY) {
            Text(matchReasonResource(this.item.reasonKind)).fontSize(D.micro).fontColor(D.muted).margin({ right: 8 })
          }
          if (!this.ocrOnly && this.item.mode !== MatchMode.OCR_ONLY && this.item.deltaE !== null &&
            Number.isFinite(this.item.deltaE)) {
            Text('ΔE ' + this.item.deltaE.toFixed(1)).fontSize(D.micro).fontColor(D.muted).fontFeature(D.tabularFeature)
          }
        }
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      StudioGlyph({ icon: Glyph.Next, diameter: 16, tint: D.muted })
    }.width('100%').padding(12).backgroundColor(D.card).borderRadius(D.cardRadius)
      .border({ width: { left: this.first ? 4 : 0 }, color: D.brand, radius: D.cardRadius }).accessibilityGroup(true)
      .onClick(() => this.pick(this.item.variant))
  }
}

@ComponentV2
export struct CandidateSheet {
  @Param payload: SnapFrozenPayload = {
    candidates: [], status: OcrStatus.Empty, primaryHex: '', secondaryHex: '', ocrText: '', ocrOnly: false, pills: []
  }
  @Param initialOffset: number = 0
  @Event rememberOffset: (y: number) => void = () => {}
  @Event pick: (variant: FilamentVariant) => void = () => {}
  @Event close: () => void = () => {}
  @Event manual: () => void = () => {}

  @Param initialMaterial: string = ''
  @Event rememberMaterial: (material: string) => void = () => {}
  @Local private materialOverride: string = ''
  @Local private displayed: MatchCandidate[] = []

  aboutToAppear(): void {
    this.selectMaterial(this.initialMaterial)
  }

  @Monitor('payload')
  onPayloadChanged(): void {
    this.selectMaterial(this.initialMaterial)
  }

  private selectMaterial(mat: string): void {
    this.materialOverride = mat
    if (!mat) {
      this.displayed = this.payload.candidates
      return
    }
    if (UiServices.matchQuery) {
      this.displayed = UiServices.matchQuery({
        primaryLab: this.payload.primaryLab ?? null,
        secondaryLab: this.payload.secondaryLab ?? null,
        highGlareRatio: this.payload.highGlareRatio,
        ocrSignals: this.payload.ocrSignals,
        ocrText: this.payload.ocrSignals ? undefined : this.payload.ocrText,
        ignoreColor: this.payload.ocrOnly,
        crosshairOverlapsText: this.payload.crosshairOverlapsText,
        materialOverride: mat,
        topK: 6
      }).candidates
    } else {
      this.displayed = this.payload.candidates.filter((c: MatchCandidate) => c.variant.category === mat)
    }
  }

  build() {
    SheetPanel({ title: $r('app.string.snap_locked'), initialOffset: this.initialOffset,
      rememberOffset: (y: number) => this.rememberOffset(y), close: () => this.close() }) {
      if (this.payload.fromPreviousFrame) {
        StatusPill({ text: $r('app.string.snap_shutter_previous_frame'), tone: StatusTone.Warning })
      }
      if (!this.payload.ocrOnly && this.payload.primaryHex) {
        Flex({ wrap: FlexWrap.Wrap, space: { main: LengthMetrics.vp(10), cross: LengthMetrics.vp(6) } }) {
          SampleChip({ hex: this.payload.primaryHex })
          if (this.payload.secondaryHex) {
            SampleChip({ hex: this.payload.secondaryHex })
          }
        }
      }
      DetailText({
        text: this.payload.ocrOnly ? $r('app.string.candidate_subtitle_ocr_only') :
          this.displayed[0]?.mode === MatchMode.FULL_FUSION ? $r('app.string.snap_match_combined') : $r('app.string.snap_match_color')
      })
      if (this.payload.pills.length) {
        Flex({ wrap: FlexWrap.Wrap, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(6) } }) {
          ForEach(this.payload.pills, (pill: string) => {
            StatusPill({ text: pill, tone: StatusTone.Info })
          }, (p: string, i: number) => i + '-' + p)
        }
      }
      Filters({ options: materials, selected: this.materialOverride, choose: (m: string) => {
        this.rememberMaterial(m)
        this.selectMaterial(m)
      } })
      if (this.displayed.length === 0) {
        DetailText({ text: this.materialOverride ? $r('app.string.no_results') : $r('app.string.snap_empty_hint') })
        if (this.materialOverride) {
          Button($r('app.string.clear_filters')).height(48).backgroundColor(D.brandTint).fontColor(D.brandText)
            .onClick(() => { this.rememberMaterial(''); this.selectMaterial('') })
        }
      } else {
        ForEach(this.displayed, (item: MatchCandidate, index: number) => {
          MatchCandidateCard({
            item: item,
            first: index === 0,
            ocrOnly: this.payload.ocrOnly,
            pick: (variant: FilamentVariant) => this.pick(variant)
          })
        }, (item: MatchCandidate, index: number) =>
          index + '-' + item.variant.id + '-' + this.materialOverride + '-' + item.scorePercent + '-' +
            item.reasonKind + '-' + (item.deltaE !== null && Number.isFinite(item.deltaE) ? item.deltaE.toFixed(1) : 'none'))
      }
      Button($r('app.string.snap_all_colors')).height(48).width('100%').fontSize(D.body)
        .fontColor(D.brandText).backgroundColor(D.brandTint).onClick(() => this.manual())
    }
  }
}
