// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { AppSettings, cloneSettings } from './UiModels'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { StatusPill, StatusTone } from './Shared'
import type { CuidAccessMode } from '../domain/SettingsModels'

@ComponentV2
export struct MediaChoice {
  @Require @Param settings: AppSettings
  @Event change: (next: AppSettings) => void = () => {}
  @Local private technical: boolean = false

  private choose(cuid: boolean, mode?: CuidAccessMode): void {
    const saved = this.settings.cuidAccessMode
    this.change(cloneSettings(this.settings, {
      tagType: cuid ? 'CUID' : 'FUID',
      cuidAccessMode: mode ?? (saved === 'FULL_LOCK_07878F' ? 'REUSABLE_8F0787' : saved)
    }))
  }

  @Builder
  marker(active: boolean) {
    Stack() {
      if (active) {
        StudioGlyph({ icon: Glyph.Check, diameter: 16, tint: D.brand, selected: true })
      }
    }.width(24).height(24).borderRadius(12).border({ width: active ? 2 : 1, color: active ? D.brand : D.outline, radius: 12 })
  }

  @Builder
  option(cuid: boolean, selected: boolean) {
    Row({ space: 12 }) {
      this.marker(selected)
      Column({ space: 6 }) {
        if (cuid) {
          Row({ space: 8 }) {
            Text('CUID').fontSize(D.cardTitle).fontColor(D.ink).fontWeight(FontWeight.Medium)
            StatusPill({ text: $r('app.string.mode_badge_experimental'), tone: StatusTone.Warning })
          }
          Text($r('app.string.media_test_ams')).fontSize(D.body).fontColor(D.warningText)
        } else {
          Text($r('app.string.media_fuid_default')).fontSize(D.cardTitle).fontWeight(FontWeight.Medium).fontColor(D.ink)
          Text($r('app.string.media_fuid_warning')).fontSize(D.body).fontColor(D.muted)
        }
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
    }.width('100%').padding(12).constraintSize({ minHeight: 56 }).borderRadius(D.cardRadius)
      .backgroundColor(selected ? D.brandTint : D.card)
      .border({ width: selected ? 2 : 1, color: selected ? D.brand : D.divider, radius: D.cardRadius })
      .accessibilityGroup(true).onClick(() => this.choose(cuid))
  }

  @Builder
  mode(mode: CuidAccessMode, title: Resource) {
    Row({ space: 12 }) {
      this.marker(this.settings.cuidAccessMode === mode)
      Text(title).fontSize(D.body).fontColor(D.ink).layoutWeight(1).fontFeature(D.tabularFeature)
    }.width('100%').constraintSize({ minHeight: D.touch }).padding({ left: 12, right: 12 })
      .accessibilityGroup(true).onClick(() => this.choose(true, mode))
  }

  build() {
    Column({ space: 8 }) {
      if (this.settings.cuidAccessMode === 'FULL_LOCK_07878F') {
        Text($r('app.string.media_legacy')).fontColor(D.warningText).fontSize(D.body)
          .width('100%').backgroundColor(D.warningTint).padding(12).borderRadius(12)
      }
      this.option(false, this.settings.tagType === 'FUID' && this.settings.cuidAccessMode !== 'FULL_LOCK_07878F')
      Button({ type: ButtonType.Normal }) {
        Row({ space: 8 }) {
          Text($r('app.string.media_details')).fontSize(D.body).fontColor(D.brandText)
          StudioGlyph({ icon: this.technical ? Glyph.Down : Glyph.Next, diameter: 16, tint: D.brandText })
        }
      }.height(48).backgroundColor(Color.Transparent).onClick(() => { this.technical = !this.technical })
      if (this.technical) {
        Text($r('app.string.media_fuid_tech')).fontSize(D.body).fontColor(D.muted).width('100%')
      }
      this.option(true, this.settings.tagType === 'CUID' && this.settings.cuidAccessMode !== 'FULL_LOCK_07878F')
      if (this.settings.tagType === 'CUID') {
        this.mode('REUSABLE_8F0787', $r('app.string.media_reusable'))
        this.mode('ORIGINAL_878787', $r('app.string.media_original'))
        Text($r('app.string.media_self_test')).fontSize(D.body).fontColor(D.warningText).width('100%')
      }
    }.width('100%').alignItems(HorizontalAlign.Start)
  }
}
