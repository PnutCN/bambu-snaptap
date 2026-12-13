// SPDX-License-Identifier: GPL-3.0-or-later
import { util } from '@kit.ArkTS'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { contentMaxWidth, pageHorizontalMargin } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { AppSettings, cloneSettings, defaults, mediaLabel, MODES } from '../components/UiModels'
import { sliderHapticsAvailable } from '../components/WriteFeedback'
import { chipLabel, protocol } from '../components/Ecosystems'
import { CircularIconBtn, detail, sectionHeader, SheetPanel, statusPill, StatusTone } from '../components/Shared'

@ComponentV2
struct PrivacyLicenseSheet {
  @Param license: boolean = false
  @Event close: () => void = () => {}
  @Local private fullText: string = ''

  async aboutToAppear(): Promise<void> {
    if (this.license) {
      try {
        const hostContext = this.getUIContext().getHostContext()
        if (!hostContext) {
          this.fullText = 'https://www.gnu.org/licenses/gpl-3.0.html'
          return
        }
        const manager = hostContext.resourceManager
        const notice = await manager.getRawFileContent('rfid/UPSTREAM_NOTICE.txt')
        const agpl = await manager.getRawFileContent('LICENSE-BambuStudio-AGPLv3.txt')
        const gpl = await manager.getRawFileContent('rfid/LICENSE-RFID-LIBRARY-GPLv3.txt')
        this.fullText = util.TextDecoder.create('utf-8').decodeToString(notice).replace(/Bambu SnapTap/g, 'Spool SnapTap') + '\n' +
          util.TextDecoder.create('utf-8').decodeToString(gpl) + '\n' + util.TextDecoder.create('utf-8').decodeToString(agpl)
      } catch {
        this.fullText = 'https://www.gnu.org/licenses/gpl-3.0.html'
      }
    }
  }

  build() {
    SheetPanel({ title: this.license ? $r('app.string.license') : $r('app.string.privacy'), close: () => this.close() }) {
      if (this.license) {
        statusPill('GPL-3.0 · AGPL-3.0', StatusTone.Brand)
        detail($r('app.string.license_body'))
        Text('https://github.com/PnutCN/bambu-snaptap')
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(D.brandText)
          .copyOption(CopyOptions.LocalDevice)
        detail($r('app.string.upstream'))
        Text(this.fullText)
          .fontColor(D.muted)
          .fontSize(12)
          .fontFamily('monospace')
          .copyOption(CopyOptions.LocalDevice)
      } else {
        statusPill($r('app.string.offline'), StatusTone.Safe)
        detail($r('app.string.privacy_body'))
        detail($r('app.string.reason_camera'))
        detail($r('app.string.reason_nfc_tag'))
        detail($r('app.string.retention'))
        detail($r('app.string.contact'))
        Text('https://github.com/PnutCN/bambu-snaptap/issues')
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(D.brandText)
          .copyOption(CopyOptions.LocalDevice)
      }
    }
  }
}

// Nested in Index so the camera never stays active behind Settings.
@ComponentV2
export struct SettingsPage {
  @Param settings: AppSettings = defaults()
  @Event onUpdateSettings: (next: AppSettings) => void = () => {}
  @Event back: () => void = () => {}
  @Event choose: () => void = () => {}

  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private showNotice: boolean = false
  @Local private license: boolean = false

  private modeDesc(index: number): Resource {
    if (index === 0) return $r('app.string.mode_desc_fuid')
    if (index === 1) return $r('app.string.mode_desc_cuid_8f')
    return $r('app.string.mode_desc_cuid_87')
  }

  @Builder
  notice() {
    PrivacyLicenseSheet({ license: this.license, close: () => { this.showNotice = false } })
  }

  @Builder
  linkRow(label: Resource, trailingText: ResourceStr, action: () => void) {
    Row({ space: 10 }) {
      Text(label).fontSize(D.body).fontColor(D.ink).fontWeight(FontWeight.Medium).layoutWeight(1)
      if (trailingText !== '') {
        Text(trailingText).fontSize(13).fontColor(D.muted)
      }
      Image($r('app.media.chevron_right')).width(16).height(16).fillColor(D.tertiary)
    }
    .width('100%')
    .constraintSize({ minHeight: 52 })
    .padding({ left: 16, right: 14, top: 10, bottom: 10 })
    .accessibilityGroup(true)
    .onClick(action)
  }

  @Builder
  toggleRow(label: Resource, enabled: boolean, change: (value: boolean) => void) {
    Row({ space: 12 }) {
      Text(label).fontColor(D.ink).fontSize(D.body).fontWeight(FontWeight.Medium).layoutWeight(1)
      Toggle({ type: ToggleType.Switch, isOn: enabled })
        .width(48)
        .height(28)
        .responseRegion({ x: 0, y: -14, width: 48, height: 56 })
        .selectedColor(D.brand)
        .accessibilityText(label)
        .onChange(change)
    }
    .width('100%')
    .padding({ left: 16, right: 16 })
    .constraintSize({ minHeight: 54 })
  }

  build() {
    Column() {
      // Top navigation bar with safe area
      Row({ space: 12 }) {
        CircularIconBtn({
          icon: $r('app.media.back'),
          iconColor: D.ink,
          bgColor: D.card,
          ringColor: D.divider,
          label: $r('app.string.back'),
          btnSize: 40,
          iconSize: 20,
          action: () => this.back()
        })
        Text($r('app.string.settings'))
          .fontSize(D.pageTitle)
          .fontWeight(FontWeight.Bold)
          .fontColor(D.ink)
          .layoutWeight(1)
      }
      .width('100%')
      .padding({
        left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp),
        right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp),
        top: Math.max(12, this.layout.safeTopVp + 6),
        bottom: 10
      })

      Scroll() {
        Column({ space: 14 }) {
          // 1. Printer Ecosystem
          Column({ space: 6 }) {
            sectionHeader($r('app.string.ecosystem'))
            Column() {
              Row({ space: 10 }) {
                Column({ space: 6 }) {
                  Text(protocol(this.settings.selectedEcosystemId).name)
                    .fontSize(D.cardTitle)
                    .fontWeight(600)
                    .fontColor(D.ink)
                  Row({ space: 6 }) {
                    statusPill(protocol(this.settings.selectedEcosystemId).badge, StatusTone.Brand)
                    statusPill(chipLabel(protocol(this.settings.selectedEcosystemId).chip), StatusTone.Neutral)
                  }
                }.layoutWeight(1).alignItems(HorizontalAlign.Start)
                Image($r('app.media.chevron_right')).width(18).height(18).fillColor(D.tertiary)
              }
              .width('100%')
              .padding(16)
              .accessibilityGroup(true)
              .onClick(() => this.choose())
            }
            .width('100%')
            .backgroundColor(D.card)
            .borderRadius(D.groupRadius)
            .border({ width: 0.5, color: D.divider })
          }.width('100%')

          // 2. AMS Media & Access Bits
          Column({ space: 6 }) {
            sectionHeader($r('app.string.media_access'))
            Column() {
              ForEach(MODES, (mode: string, idx: number) => {
                Column() {
                  if (idx > 0) {
                    Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
                  }
                  Row({ space: 10 }) {
                    Column({ space: 3 }) {
                      Text(mode)
                        .fontColor(mediaLabel(this.settings) === mode ? D.brandText : D.ink)
                        .fontSize(D.body)
                        .fontWeight(mediaLabel(this.settings) === mode ? 600 : FontWeight.Medium)
                        .fontFamily('monospace')
                      Text(this.modeDesc(idx))
                        .fontColor(D.muted)
                        .fontSize(12)
                    }.layoutWeight(1).alignItems(HorizontalAlign.Start)

                    if (mediaLabel(this.settings) === mode) {
                      Image($r('app.media.check')).width(20).height(20).fillColor(D.brand)
                    }
                  }
                  .width('100%')
                  .padding({ left: 16, right: 16, top: 12, bottom: 12 })
                  .constraintSize({ minHeight: 56 })
                  .accessibilityGroup(true)
                  .onClick(() => {
                    const next = cloneSettings(this.settings, {
                      tagType: mode === MODES[0] ? 'FUID' : 'CUID',
                      cuidAccessMode: mode === MODES[2] ? 'ORIGINAL_878787' : 'REUSABLE_8F0787'
                    })
                    this.onUpdateSettings(next)
                  })
                }
              }, (mode: string) => mode)

              Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
              Row() {
                detail($r('app.string.ams_warning'))
              }.padding({ left: 16, right: 16, top: 10, bottom: 12 })
            }
            .width('100%')
            .backgroundColor(D.card)
            .borderRadius(D.groupRadius)
            .border({ width: 0.5, color: D.divider })
          }.width('100%')

          // 3. Feedback Preferences
          Column({ space: 6 }) {
            sectionHeader($r('app.string.settings_section_feedback'))
            Column() {
              if (sliderHapticsAvailable()) {
                this.toggleRow($r('app.string.haptics'), this.settings.hapticsEnabled, (value: boolean) => {
                  this.onUpdateSettings(cloneSettings(this.settings, { hapticsEnabled: value }))
                })
                Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
              }
              this.toggleRow($r('app.string.sound'), this.settings.soundEnabled, (value: boolean) => {
                this.onUpdateSettings(cloneSettings(this.settings, { soundEnabled: value }))
              })
            }
            .width('100%')
            .backgroundColor(D.card)
            .borderRadius(D.groupRadius)
            .border({ width: 0.5, color: D.divider })
          }.width('100%')

          // 4. Privacy & Open Source License
          Column({ space: 6 }) {
            sectionHeader($r('app.string.settings_section_about'))
            Column() {
              this.linkRow($r('app.string.privacy'), $r('app.string.offline'), () => {
                this.license = false
                this.showNotice = true
              })
              Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
              this.linkRow($r('app.string.license'), 'GPL-3.0', () => {
                this.license = true
                this.showNotice = true
              })
            }
            .width('100%')
            .backgroundColor(D.card)
            .borderRadius(D.groupRadius)
            .border({ width: 0.5, color: D.divider })
          }.width('100%')

          // Footer brand & version pill
          Column({ space: 4 }) {
            Text($r('app.string.entry_ability_label'))
              .fontSize(13)
              .fontWeight(600)
              .fontColor(D.muted)
            Text('v1.0.0 · 100% Offline · HarmonyOS')
              .fontSize(11)
              .fontColor(D.tertiary)
          }
          .width('100%')
          .alignItems(HorizontalAlign.Center)
          .padding({ top: 10, bottom: Math.max(24, this.layout.safeBottomVp + 16) })
        }
        .width('100%')
        .constraintSize({ maxWidth: contentMaxWidth(this.layout.widthBp) })
        .padding({
          left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp),
          right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp),
          top: 4
        })
      }
      .width('100%')
      .layoutWeight(1)
      .align(Alignment.Top)
      .scrollBar(BarState.Off)
      .edgeEffect(EdgeEffect.Spring)
    }
    .width('100%')
    .height('100%')
    .backgroundColor(D.canvas)
    .bindSheet(this.showNotice!!, this.notice(), sheetOptions(this.layout.widthBp))
  }
}
