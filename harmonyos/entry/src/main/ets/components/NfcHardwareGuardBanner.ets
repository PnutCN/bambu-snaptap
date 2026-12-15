// SPDX-License-Identifier: GPL-3.0-or-later
import { HardwareState as State } from './UiModels'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { SheetPanel } from './Shared'

export function hardwareLabel(state: State): Resource {
  switch (state) {
    case State.Disabled: return $r('app.string.studio_disabled')
    case State.NoHardware: return $r('app.string.studio_no_hardware')
    case State.NoClassic: return $r('app.string.studio_classic')
    case State.Ready: return $r('app.string.nfc_ready')
    default: return $r('app.string.studio_unknown')
  }
}

@ComponentV2
export struct HardwarePill {
  @Require @Param state: State
  @Param brief: boolean = true
  @Event open: () => void = () => {}

  build() {
    Button({ type: ButtonType.Capsule }) {
      Row({ space: 4 }) {
        StudioGlyph({ icon: this.state === State.Unknown ? Glyph.Info : Glyph.Warning, diameter: 16, tint: D.warningText })
        Text(this.brief ? 'NFC' : hardwareLabel(this.state)).fontSize(D.micro).fontColor(D.warningText)
      }.padding({ left: 10, right: 10 })
    }.height(36).backgroundColor(D.warningTint).accessibilityText(hardwareLabel(this.state))
      .responseRegion({ x: 0, y: -6, width: '100%', height: 48 }).onClick(() => this.open())
  }
}

@ComponentV2
export struct DevicePanel {
  @Require @Param state: State
  @Param colorOnly: boolean = false
  @Param combined: boolean = false
  @Param workbench: boolean = false
  @Event choose: () => void = () => {}
  @Event settings: () => void = () => {}
  @Event manual: () => void = () => {}
  @Event retry: () => void = () => {}
  @Event close: () => void = () => {}

  build() {
    SheetPanel({ title: this.combined ? $r('app.string.studio_settings') : $r('app.string.snap_status'),
      close: () => this.close() }) {
      Column({ space: D.gap }) {
        Text(hardwareLabel(this.state)).fontSize(D.subtitle).fontColor(D.ink).fontWeight(FontWeight.Medium)
        if (this.state === State.Disabled || this.state === State.NoHardware) {
          Text(this.state === State.Disabled ? $r('app.string.nfc_off') :
            this.workbench ? $r('app.string.studio_status_manual') : $r('app.string.no_hardware'))
            .fontSize(D.body).fontColor(D.muted)
        }
        if (this.state === State.Disabled || this.state === State.Unknown) {
          Button($r('app.string.studio_retry')).height(48).backgroundColor(D.brand).fontColor(D.brandOn)
            .onClick(() => this.retry())
        } else if (this.state === State.NoHardware && !this.workbench) {
          Button($r('app.string.studio_local')).height(48).backgroundColor(D.brand).fontColor(D.brandOn)
            .onClick(() => this.manual())
        }
        if (this.colorOnly) {
          Text($r('app.string.ocr_unsupported')).fontSize(D.body).fontColor(D.muted)
        }
      }.width('100%').alignItems(HorizontalAlign.Start).padding(16).backgroundColor(D.card).borderRadius(D.groupRadius)
      if (this.combined || this.state === State.NoClassic) {
        Button(this.state === State.NoClassic ? $r('app.string.studio_other') : $r('app.string.ecosystem'))
          .width('100%').height(48).backgroundColor(D.brandTint).fontColor(D.brandText).onClick(() => this.choose())
      }
      if (this.combined) {
        Button($r('app.string.settings')).width('100%').height(48).backgroundColor(D.card)
          .fontColor(D.ink).onClick(() => this.settings())
      }
    }
  }
}
