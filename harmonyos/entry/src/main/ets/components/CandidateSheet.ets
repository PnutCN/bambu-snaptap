// SPDX-License-Identifier: GPL-3.0-or-later
import { FilamentVariant, MatchCandidate } from './UiModels'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { detail, SheetPanel, SwatchRow } from './Shared'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'

@Component
export struct CandidateSheet {
  items: MatchCandidate[] = []
  status: OcrStatus = OcrStatus.Empty
  pick: (variant: FilamentVariant) => void = () => {}
  close: () => void = () => {}
  manual: () => void = () => {}

  build() {
    SheetPanel({ title: $r('app.string.candidates'), close: this.close }) {
      detail(this.status === OcrStatus.Unsupported ? $r('app.string.ocr_unsupported') :
        (this.status === OcrStatus.Empty ? $r('app.string.ocr_empty') : $r('app.string.ocr_match')))
      if (this.items.length === 0) {
        detail($r('app.string.catalog_missing'))
      }
      ForEach(this.items, (item: MatchCandidate) => {
        SwatchRow({ variant: item.variant, metric: item.deltaE === null ? '' : 'ΔE ' + item.deltaE.toFixed(1), pick: () => this.pick(item.variant) })
      }, (item: MatchCandidate) => item.variant.id)
      Button($r('app.string.manual_search')).height(D.touch).width('100%')
        .fontColor(D.accent).backgroundColor(D.tint).onClick(this.manual)
    }
  }
}
