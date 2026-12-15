// SPDX-License-Identifier: GPL-3.0-or-later
import { FilamentVariant, MatchCandidate, PrinterEcosystem as Eco, UiServices, VariantCapacity } from './UiModels'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { materials } from './Ecosystems'
import { CatalogVariantCard, detail, Filters, SheetPanel, statusPill, StatusTone } from './Shared'
import { SnapFrozenPayload } from './SnapTab'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@ComponentV2
export struct CandidateSheet {
  @Param payload: SnapFrozenPayload = {
    candidates: [], status: OcrStatus.Empty, primaryHex: '', secondaryHex: '', ocrText: '', ocrOnly: false, pills: []
  }
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param catalogCount: number = 0
  @Param capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
  @Param variantsById: Map<string, FilamentVariant> = new Map<string, FilamentVariant>()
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
    this.materialOverride = ''
    this.displayed = this.payload.candidates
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

  private subtitleRes(): Resource {
    if (this.payload.status === OcrStatus.Unsupported) return $r('app.string.ocr_unsupported')
    if (this.payload.ocrOnly) return $r('app.string.candidate_subtitle_ocr_only')
    if (this.payload.status === OcrStatus.Text || this.payload.pills.length > 0) return $r('app.string.ocr_match')
    return $r('app.string.ocr_empty')
  }

  build() {
    SheetPanel({
      title: $r('app.string.candidates'),
      subtitle: this.subtitleRes(),
      samplePrimaryHex: this.payload.primaryHex,
      sampleSecondaryHex: this.payload.secondaryHex,
      close: () => this.close()
    }) {
      if (this.payload.pills.length > 0) {
        Scroll() {
          Row({ space: 6 }) {
            ForEach(this.payload.pills, (pill: string) => {
              statusPill(pill, StatusTone.Info)
            }, (pill: string) => pill)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      }

      Filters({
        options: materials,
        selected: this.materialOverride,
        choose: (m: string) => {
          this.rememberMaterial(m)
          this.selectMaterial(m)
        }
      })

      Divider().color(D.divider).strokeWidth(0.5)

      if (this.displayed.length === 0) {
        Column({ space: 10 }) {
          detail($r('app.string.no_results'))
          if (this.materialOverride) {
            Button($r('app.string.clear_filters'))
              .height(40)
              .fontSize(13)
              .fontWeight(600)
              .fontColor(D.brandText)
              .backgroundColor(D.brandTint)
              .borderRadius(D.pill)
              .onClick(() => {
                this.rememberMaterial('')
                this.selectMaterial('')
              })
          }
        }
        .width('100%')
        .padding(20)
        .backgroundColor(D.card)
        .borderRadius(D.cardRadius)
        .alignItems(HorizontalAlign.Center)
      } else {
        Column({ space: 10 }) {
          ForEach(this.displayed, (item: MatchCandidate, index: number) => {
            CatalogVariantCard({
              variant: item.variant,
              ecosystem: this.ecosystem,
              capacity: this.capacities.get(item.variant.id),
              closestWritable: item.variant.closestWritableVariantId
                ? this.variantsById.get(item.variant.closestWritableVariantId) : undefined,
              highlightTop: index === 0,
              matchScorePercent: item.scorePercent,
              matchReasonKind: item.reasonKind,
              matchDeltaE: item.deltaE,
              matchStrong: item.scorePercent >= 80,
              pick: (v: FilamentVariant) => this.pick(v)
            })
          }, (item: MatchCandidate) => item.variant.id + '-' + this.materialOverride)
        }.width('100%')
      }

      Button($r('app.string.candidate_search_all', this.catalogCount))
        .height(D.touch)
        .width('100%')
        .fontSize(14)
        .fontWeight(600)
        .fontColor(D.ink)
        .backgroundColor(D.card)
        .borderRadius(D.pill)
        .border({ width: 0.5, color: D.divider })
        .onClick(() => this.manual())
    }
  }
}
