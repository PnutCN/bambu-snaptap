// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { pageHorizontalMargin } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { DetailText, StatusPill, StatusTone } from './Shared'

/**
 * HarmonyOS NEXT AppGallery first-launch privacy consent gate.
 * Blocks camera/NFC activation until the user explicitly agrees, while exposing
 * the complete offline privacy statement inline before consent.
 */
@ComponentV2
export struct PrivacyConsentOverlay {
  @Event onAgree: () => void = () => {}
  @Event onDisagree: () => void = () => {}

  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private expanded: boolean = false

  build() {
    Column() {
      Scroll() {
        Column({ space: 16 }) {
          Column({ space: 10 }) {
            Image($r('app.media.app_icon'))
              .width(this.layout.widthBp === 'xs' ? 48 : 64)
              .height(this.layout.widthBp === 'xs' ? 48 : 64)
              .borderRadius(16)

            Text($r('app.string.privacy_consent_title'))
              .fontSize(this.layout.widthBp === 'xs' ? 18 : 20)
              .fontWeight(FontWeight.Bold)
              .fontColor(D.ink)
              .textAlign(TextAlign.Center)

            StatusPill({ text: $r('app.string.offline'), tone: StatusTone.Safe })
          }
          .width('100%')
          .alignItems(HorizontalAlign.Center)

          Text($r('app.string.privacy_consent_summary'))
            .fontSize(14)
            .fontColor(D.ink)
            .lineHeight(22)
            .width('100%')

          Row({ space: 6 }) {
            Text(this.expanded ? $r('app.string.privacy_consent_hide_full') : $r('app.string.privacy_consent_view_full'))
              .fontSize(13)
              .fontWeight(600)
              .fontColor(D.brandText)
              .layoutWeight(1)
            Image($r('app.media.chevron_down'))
              .width(14)
              .height(14)
              .fillColor(D.brandText)
              .rotate({ angle: this.expanded ? 180 : 0 })
          }
          .width('100%')
          .constraintSize({ minHeight: 40 })
          .padding({ left: 12, right: 12, top: 8, bottom: 8 })
          .backgroundColor(D.brandTint)
          .borderRadius(12)
          .onClick(() => {
            this.expanded = !this.expanded
          })

          if (this.expanded) {
            Column({ space: 8 }) {
              DetailText({ text: $r('app.string.privacy_body') })
              Divider().color(D.divider).strokeWidth(0.5)
              DetailText({ text: $r('app.string.reason_camera') })
              DetailText({ text: $r('app.string.reason_nfc_tag') })
              DetailText({ text: $r('app.string.retention') })
              DetailText({ text: $r('app.string.contact') })
            }
            .width('100%')
            .padding(12)
            .backgroundColor(D.cardElevated)
            .borderRadius(12)
            .border({ width: 0.5, color: D.divider })
          }

          Column({ space: 10 }) {
            Button($r('app.string.privacy_consent_agree'))
              .width('100%')
              .height(D.touch)
              .fontSize(15)
              .fontWeight(600)
              .fontColor(D.brandOn)
              .backgroundColor(D.brand)
              .borderRadius(D.pill)
              .onClick(() => this.onAgree())

            Button($r('app.string.privacy_consent_disagree'))
              .width('100%')
              .height(D.touch)
              .fontSize(14)
              .fontWeight(FontWeight.Medium)
              .fontColor(D.muted)
              .backgroundColor(D.cardElevated)
              .borderRadius(D.pill)
              .border({ width: 0.5, color: D.divider })
              .onClick(() => this.onDisagree())
          }
          .width('100%')
          .margin({ top: 4 })
        }
        .width('100%')
        .padding(this.layout.widthBp === 'xs' ? 16 : 22)
        .backgroundColor(D.card)
        .borderRadius(D.groupRadius)
        .border({ width: 0.5, color: D.divider })
        .shadow({ radius: 24, color: '#26000000', offsetY: 8 })
      }
      .width('100%')
      .constraintSize({ maxWidth: 440, maxHeight: '92%' })
      .scrollBar(BarState.Off)
      .edgeEffect(EdgeEffect.Spring)
    }
    .width('100%')
    .height('100%')
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
    .padding({
      left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
      right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp,
      top: Math.max(16, this.layout.safeTopVp + 8),
      bottom: Math.max(16, this.layout.safeBottomVp + 8)
    })
    .backgroundColor(D.canvas)
  }
}
