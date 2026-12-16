// SPDX-License-Identifier: GPL-3.0-or-later
import { HardwareState, PrinterEcosystem as Eco, UiServices } from './UiModels'
import { protocol } from './Ecosystems'
import { HardwarePill } from './NfcHardwareGuardBanner'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { Glyph, StudioGlyph } from './StudioGlyph'

@ComponentV2
export struct HeaderTail {
  @Require @Param ecosystem: Eco
  @Param camera: boolean = false
  @Param small: boolean = false
  @Param handoff: boolean = false
  @Param resumeLabel: ResourceStr = ''
  @Event resume: () => void = () => {}
  @Event choose: () => void = () => {}
  @Event settings: () => void = () => {}

  build() {
    Row({ space: 4 }) {
      if (this.resumeLabel !== '') {
        Button({ type: ButtonType.Capsule }) {
          Row({ space: 4 }) {
            Text(this.resumeLabel).fontSize(D.body).fontColor(this.camera ? D.cameraBrandOn : D.brandText)
            StudioGlyph({ icon: Glyph.Next, diameter: 16, tint: this.camera ? D.cameraBrandOn : D.brandText })
          }.padding({ left: 10, right: 8 })
        }.height(this.small ? 40 : 48).backgroundColor(this.camera ? D.cameraBrand : D.brandTint)
          .onClick(() => this.resume())
      } else {
        if (!this.handoff) {
          Button({ type: ButtonType.Capsule }) {
            Row({ space: 4 }) {
              if (this.small || protocol(this.ecosystem).badge.length > 6) {
                StudioGlyph({ icon: Glyph.Nfc, diameter: 18, tint: this.camera ? Color.White : D.brandText })
              } else {
                Text(protocol(this.ecosystem).badge).fontSize(D.body).fontWeight(FontWeight.Medium)
                  .fontColor(this.camera ? Color.White : D.brandText)
              }
              StudioGlyph({ icon: Glyph.Down, diameter: 16, tint: this.camera ? Color.White : D.brandText })
            }.padding({ left: 10, right: 8 })
          }.height(36).backgroundColor(Color.Transparent)
            .responseRegion({ x: 0, y: this.small ? -2 : -6, width: '100%', height: this.small ? 40 : 48 })
            .accessibilityText(protocol(this.ecosystem).name).onClick(() => this.choose())
        }
        Button({ type: ButtonType.Circle }) {
          StudioGlyph({ icon: Glyph.Settings, tint: this.camera ? Color.White : D.ink })
        }.width(this.small ? 40 : 48).height(this.small ? 40 : 48)
          .backgroundColor(Color.Transparent)
          .accessibilityText($r('app.string.settings')).onClick(() => this.settings())
      }
    }.borderRadius(D.pill).backgroundColor(this.camera ? D.cameraGlass : D.card)
      .border({ width: 0.5, color: this.camera ? D.cameraGlassBorder : D.edge, radius: D.pill })
  }
}

@ComponentV2
export struct StudioHeader {
  @Require @Param title: Resource
  @Require @Param ecosystem: Eco
  @Require @Param state: HardwareState
  @Require @Param available: number
  @Param headerHeight: number = 56
  @Param showStatus: boolean = false
  @Param workbenchLocked: boolean = false
  @Param handoff: boolean = false
  @Param resumeLabel: ResourceStr = ''
  @Event resume: () => void = () => {}
  @Event device: (combined: boolean) => void = () => {}
  @Event choose: () => void = () => {}
  @Event settings: () => void = () => {}

  private narrow(): boolean { return this.available / UiServices.appearance.fontScale < 320 }

  build() {
    Row({ space: 6 }) {
      Text(this.title).fontSize(this.available < 320 ? D.title : this.available < 600 ? D.pageTitle : 28).fontColor(D.ink)
        .fontWeight(FontWeight.Bold).layoutWeight(1)
      if (this.workbenchLocked) {
        StudioGlyph({ icon: Glyph.Lock, tint: D.muted })
      } else if (!this.handoff && this.narrow() && this.resumeLabel === '') {
        Button({ type: ButtonType.Circle }) {
          StudioGlyph({ icon: Glyph.Settings, tint: this.showStatus ? D.warningText : D.ink })
        }.width(40).height(40).backgroundColor(this.showStatus ? D.warningTint : D.card)
          .responseRegion({ x: -4, y: -4, width: 48, height: 48 })
          .accessibilityText($r('app.string.studio_settings')).onClick(() => this.device(true))
      } else {
        if (this.showStatus && this.resumeLabel === '') {
          HardwarePill({ state: this.state, brief: this.available < 600, open: () => this.device(false) })
        }
        HeaderTail({ handoff: this.handoff, ecosystem: this.ecosystem, small: this.available < 320, resumeLabel: this.resumeLabel,
          resume: () => this.resume(), choose: () => this.choose(), settings: () => this.settings() })
      }
    }.width('100%').constraintSize({ minHeight: this.headerHeight }).padding({ bottom: 6 })
  }
}
