// SPDX-License-Identifier: GPL-3.0-or-later
import { FilamentVariant, MatchCandidate, UiServices } from './UiModels'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { materials } from './Ecosystems'
import { localizedName, matchReasonResource, detail, Filters, SheetPanel, statusPill, StatusTone } from './Shared'
import { MatchMode, MatchReasonKind } from '../domain/FilamentMatcher'
import { FilamentVisual, SwatchDot } from './SwatchView'
import { Glyph, StudioGlyph } from './StudioGlyph'
import type { SnapFrozenPayload } from './SnapTab'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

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
        ocrSignals: this.payload.ocrSignals,
        ocrText: this.payload.ocrSignals ? undefined : this.payload.ocrText,
        ignoreColor: this.payload.ocrOnly,
        materialOverride: mat,
        topK: 6
      }).candidates
    } else {
      this.displayed = this.payload.candidates.filter((c: MatchCandidate) => c.variant.category === mat)
    }
  }

  @Builder
  sample(hex: string) {
    Row({ space: 6 }) {
      SwatchDot({ hex: hex })
      Text(hex).fontColor(D.ink).fontSize(D.body).fontFeature(D.tabularFeature)
    }
  }

  @Builder
  matchCard(item: MatchCandidate, first: boolean) {
    Row({ space: 12 }) {
      FilamentVisual({ variantId: item.variant.id, colorsHex: item.variant.colorHexes,
        alphaValue: item.variant.alpha, finish: item.variant.finish, colorType: item.variant.colorType })
      Column({ space: 4 }) {
        if (first) {
          Text($r('app.string.snap_closest')).fontColor(D.brandText).fontSize(D.micro).fontWeight(FontWeight.Medium)
        }
        Text(localizedName(item.variant)).fontSize(D.cardTitle).fontWeight(FontWeight.Medium).fontColor(D.ink)
        Text(item.variant.material + (item.variant.filamentCode ? ' · #' + item.variant.filamentCode : ''))
          .fontSize(D.body).fontColor(D.muted)
        Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
          Text($r('app.string.snap_score', item.scorePercent)).fontSize(D.body).fontColor(D.brandText)
            .fontFeature(D.tabularFeature).margin({ right: 8 })
          if (item.reasonKind !== MatchReasonKind.COLOR_ONLY) {
            Text(matchReasonResource(item.reasonKind)).fontSize(D.micro).fontColor(D.muted).margin({ right: 8 })
          }
          if (!this.payload.ocrOnly && item.mode !== MatchMode.OCR_ONLY && item.deltaE !== null &&
            Number.isFinite(item.deltaE)) {
            Text('ΔE ' + item.deltaE.toFixed(1)).fontSize(D.micro).fontColor(D.muted).fontFeature(D.tabularFeature)
          }
        }
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
      StudioGlyph({ icon: Glyph.Next, diameter: 16, tint: D.muted })
    }.width('100%').padding(12).backgroundColor(D.card).borderRadius(D.cardRadius)
      .border({ width: { left: first ? 4 : 0 }, color: D.brand, radius: D.cardRadius }).accessibilityGroup(true)
      .onClick(() => this.pick(item.variant))
  }

  build() {
    SheetPanel({ title: $r('app.string.snap_locked'), initialOffset: this.initialOffset,
      rememberOffset: (y: number) => this.rememberOffset(y), close: () => this.close() }) {
      if (!this.payload.ocrOnly && this.payload.primaryHex) {
        Flex({ wrap: FlexWrap.Wrap }) {
          this.sample(this.payload.primaryHex)
          if (this.payload.secondaryHex) {
            this.sample(this.payload.secondaryHex)
          }
        }
      }
      detail(this.payload.ocrOnly ? $r('app.string.candidate_subtitle_ocr_only') :
        this.displayed[0]?.mode === MatchMode.FULL_FUSION ? $r('app.string.snap_match_combined') : $r('app.string.snap_match_color'))
      if (this.payload.pills.length) {
        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(this.payload.pills, (pill: string) => {
            statusPill(pill, StatusTone.Info)
          })
        }
      }
      Filters({ options: materials, selected: this.materialOverride, choose: (m: string) => {
        this.rememberMaterial(m)
        this.selectMaterial(m)
      } })
      if (this.displayed.length === 0) {
        detail(this.materialOverride ? $r('app.string.no_results') : $r('app.string.snap_empty_hint'))
        if (this.materialOverride) {
          Button($r('app.string.clear_filters')).height(48).backgroundColor(D.brandTint).fontColor(D.brandText)
            .onClick(() => { this.rememberMaterial(''); this.selectMaterial('') })
        }
      } else {
        ForEach(this.displayed, (item: MatchCandidate, index: number) => {
          this.matchCard(item, index === 0)
        }, (item: MatchCandidate) => item.variant.id + '-' + this.materialOverride)
      }
      Button($r('app.string.snap_all_colors')).height(48).width('100%').fontSize(D.body)
        .fontColor(D.brandText).backgroundColor(D.brandTint).onClick(() => this.manual())
    }
  }
}
