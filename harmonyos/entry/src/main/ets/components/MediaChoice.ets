// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { AppSettings, cloneSettings } from './UiModels'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { StatusPill, StatusTone } from './Shared'
import type { CuidAccessMode } from '../domain/SettingsModels'

@ComponentV2
struct ChoiceMarker {
  @Param active: boolean = false

  build() {
    Stack() {
      if (this.active) {
        StudioGlyph({ icon: Glyph.Check, diameter: 16, tint: D.brand, selected: true })
      }
    }.width(24).height(24).borderRadius(12)
      .border({ width: this.active ? 2 : 1, color: this.active ? D.brand : D.outline, radius: 12 })
  }
}

@ComponentV2
struct MediaOptionCard {
  @Param cuid: boolean = false
  @Param selected: boolean = false
  @Event choose: () => void = () => {}

  build() {
    Row({ space: 12 }) {
      ChoiceMarker({ active: this.selected })
      Column({ space: 6 }) {
        if (this.cuid) {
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
      .backgroundColor(this.selected ? D.brandTint : D.card)
      .border({
        width: this.selected ? 2 : 1,
        color: this.selected ? D.brand : D.divider,
        radius: D.cardRadius
      })
      .accessibilityGroup(true).onClick(() => this.choose())
  }
}

@ComponentV2
struct CuidModeRow {
  @Require @Param title: Resource
  @Param selected: boolean = false
  @Event choose: () => void = () => {}

  build() {
    Row({ space: 12 }) {
      ChoiceMarker({ active: this.selected })
      Text(this.title).fontSize(D.body)
        .fontColor(this.selected ? D.brandText : D.ink)
        .fontWeight(this.selected ? FontWeight.Medium : FontWeight.Normal)
        .layoutWeight(1).fontFeature(D.tabularFeature)
    }.width('100%').constraintSize({ minHeight: D.touch }).padding({ left: 12, right: 12 })
      .borderRadius(12)
      .backgroundColor(this.selected ? D.brandTint : Color.Transparent)
      .accessibilityGroup(true).onClick(() => this.choose())
  }
}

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

  build() {
    Column({ space: 8 }) {
      if (this.settings.cuidAccessMode === 'FULL_LOCK_07878F') {
        Text($r('app.string.media_legacy')).fontColor(D.warningText).fontSize(D.body)
          .width('100%').backgroundColor(D.warningTint).padding(12).borderRadius(12)
      }
      MediaOptionCard({
        cuid: false,
        selected: this.settings.tagType === 'FUID' && this.settings.cuidAccessMode !== 'FULL_LOCK_07878F',
        choose: () => this.choose(false)
      })
      Button({ type: ButtonType.Normal }) {
        Row({ space: 8 }) {
          Text($r('app.string.media_details')).fontSize(D.body).fontColor(D.brandText)
          StudioGlyph({ icon: this.technical ? Glyph.Down : Glyph.Next, diameter: 16, tint: D.brandText })
        }
      }.height(48).backgroundColor(Color.Transparent).onClick(() => { this.technical = !this.technical })
      if (this.technical) {
        Text($r('app.string.media_fuid_tech')).fontSize(D.body).fontColor(D.muted).width('100%')
      }
      MediaOptionCard({
        cuid: true,
        selected: this.settings.tagType === 'CUID' && this.settings.cuidAccessMode !== 'FULL_LOCK_07878F',
        choose: () => this.choose(true)
      })
      if (this.settings.tagType === 'CUID') {
        CuidModeRow({
          title: $r('app.string.media_reusable'),
          selected: this.settings.cuidAccessMode === 'REUSABLE_8F0787',
          choose: () => this.choose(true, 'REUSABLE_8F0787')
        })
        CuidModeRow({
          title: $r('app.string.media_original'),
          selected: this.settings.cuidAccessMode === 'ORIGINAL_878787',
          choose: () => this.choose(true, 'ORIGINAL_878787')
        })
        Text($r('app.string.media_self_test')).fontSize(D.body).fontColor(D.warningText).width('100%')
      }
    }.width('100%').alignItems(HorizontalAlign.Start)
  }
}
