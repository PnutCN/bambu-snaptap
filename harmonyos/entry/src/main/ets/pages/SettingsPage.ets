// SPDX-License-Identifier: GPL-3.0-or-later
import { bundleManager } from '@kit.AbilityKit'
import { LengthMetrics } from '@kit.ArkUI'
import { util } from '@kit.ArkTS'
import { HoverSheetHost } from '../components/Shared'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { resolveModalHost } from '../theme/BreakpointSystem'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { contentMaxWidth, pageHorizontalMargin } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { AppSettings, UiServices, cloneSettings, defaults, MODES, PrinterEcosystem as Eco } from '../components/UiModels'
import { sliderHapticsAvailable } from '../components/WriteFeedback'
import { chipLabel, protocol } from '../components/Ecosystems'
import { CircularIconBtn, detail, sectionHeader, SheetPanel, StatusPill, statusPill, StatusTone } from '../components/Shared'

@ComponentV2
struct SettingsLinkRow {
  @Require @Param label: Resource
  @Param trailingText: ResourceStr = ''
  @Event action: () => void = () => {}

  build() {
    Row({ space: 10 }) {
      Text(this.label).fontSize(D.body).fontColor(D.ink).fontWeight(FontWeight.Medium).layoutWeight(1)
      if (this.trailingText !== '') {
        Text(this.trailingText).fontSize(13).fontColor(D.muted)
      }
      Image($r('app.media.chevron_right')).width(16).height(16).fillColor(D.tertiary)
    }
    .width('100%')
    .constraintSize({ minHeight: 52 })
    .padding({ left: 16, right: 14, top: 10, bottom: 10 })
    .accessibilityGroup(true)
    .onClick(() => this.action())
  }
}

@ComponentV2
struct SettingsToggleRow {
  @Require @Param label: Resource
  @Param enabledState: boolean = true
  @Event change: (value: boolean) => void = () => {}

  build() {
    Row({ space: 12 }) {
      Text(this.label).fontColor(D.ink).fontSize(D.body).fontWeight(FontWeight.Medium).layoutWeight(1)
      Toggle({ type: ToggleType.Switch, isOn: this.enabledState })
        .width(48)
        .height(28)
        .responseRegion({ x: 0, y: -14, width: 48, height: 56 })
        .selectedColor(D.brand)
        .accessibilityText(this.label)
        .onChange((val: boolean) => this.change(val))
    }
    .width('100%')
    .padding({ left: 16, right: 16 })
    .constraintSize({ minHeight: 54 })
  }
}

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
        detail($r('app.string.reason_vibrate'))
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
  @Computed
  get studio(): StudioLayout {
    return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale)
  }

  @Local private showNotice: boolean = false
  @Local private license: boolean = false
  @Local private appVersion: string = '1.0.0'

  aboutToAppear(): void {
    try {
      const info = bundleManager.getBundleInfoForSelfSync(bundleManager.BundleFlag.GET_BUNDLE_INFO_DEFAULT)
      if (info.versionName) {
        this.appVersion = info.versionName
      }
    } catch {
      this.appVersion = '1.0.0'
    }
  }

  @Builder
  notice() {
    PrivacyLicenseSheet({ license: this.license, close: () => { this.showNotice = false } })
  }

  @Builder
  settingsContent() {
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
        top: this.studio.hover ? 4 : Math.max(12, this.layout.safeTopVp + 6),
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
                    StatusPill({ text: protocol(this.settings.selectedEcosystemId).badge, tone: StatusTone.Brand })
                    StatusPill({ text: chipLabel(protocol(this.settings.selectedEcosystemId).chip), tone: StatusTone.Neutral })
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

          // 2. AMS Tag Type (FUID Recommended vs CUID Experimental — matches Android 1:1)
          if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
            Column({ space: 6 }) {
              sectionHeader($r('app.string.media_access'))
              Column() {
                // FUID Recommended row
                Row({ space: 10 }) {
                  Column({ space: 5 }) {
                    Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
                      Text(MODES[0])
                        .fontColor(this.settings.tagType === 'FUID' ? D.brandText : D.ink)
                        .fontSize(D.body)
                        .fontWeight(this.settings.tagType === 'FUID' ? 600 : FontWeight.Medium)
                        .fontFamily('monospace')
                      StatusPill({ text: $r('app.string.settings_fuid_badge'), tone: StatusTone.Safe })
                    }.width('100%')
                    Text($r('app.string.mode_desc_fuid'))
                      .fontColor(D.muted)
                      .fontSize(12)
                      .lineHeight(18)
                  }.layoutWeight(1).alignItems(HorizontalAlign.Start)

                  if (this.settings.tagType === 'FUID') {
                    Image($r('app.media.check')).width(20).height(20).fillColor(D.brand)
                  }
                }
                .width('100%')
                .padding({ left: 16, right: 16, top: 14, bottom: 14 })
                .constraintSize({ minHeight: 60 })
                .backgroundColor(this.settings.tagType === 'FUID' ? D.brandTint : Color.Transparent)
                .accessibilityGroup(true)
                .onClick(() => {
                  this.onUpdateSettings(cloneSettings(this.settings, { tagType: 'FUID' }))
                })

                Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })

                // CUID Experimental row
                Row({ space: 10 }) {
                  Column({ space: 5 }) {
                    Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
                      Text($r('app.string.settings_cuid_title'))
                        .fontColor(this.settings.tagType === 'CUID' ? D.warningText : D.ink)
                        .fontSize(D.body)
                        .fontWeight(this.settings.tagType === 'CUID' ? 600 : FontWeight.Medium)
                      StatusPill({ text: $r('app.string.settings_cuid_badge'), tone: StatusTone.Warning })
                    }.width('100%')
                    Text($r('app.string.settings_cuid_sub'))
                      .fontColor(D.muted)
                      .fontSize(12)
                      .lineHeight(18)
                  }.layoutWeight(1).alignItems(HorizontalAlign.Start)

                  if (this.settings.tagType === 'CUID') {
                    Image($r('app.media.check')).width(20).height(20).fillColor(D.warning)
                  }
                }
                .width('100%')
                .padding({ left: 16, right: 16, top: 14, bottom: 14 })
                .constraintSize({ minHeight: 60 })
                .backgroundColor(this.settings.tagType === 'CUID' ? D.warningTint : Color.Transparent)
                .accessibilityGroup(true)
                .onClick(() => {
                  this.onUpdateSettings(cloneSettings(this.settings, { tagType: 'CUID' }))
                })

                Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
                Row() {
                  detail($r('app.string.ams_warning'))
                }.padding({ left: 16, right: 16, top: 10, bottom: 12 })
              }
              .width('100%')
              .backgroundColor(D.card)
              .borderRadius(D.groupRadius)
              .clip(true)
              .border({ width: 0.5, color: D.divider })
            }.width('100%')

            // Dedicated Experimental CUID Access Bits sub-card when CUID is selected
            if (this.settings.tagType === 'CUID') {
              Column({ space: 6 }) {
                sectionHeader($r('app.string.settings_section_cuid_acl'))
                Column() {
                  // 8F 07 87 Reusable Experimental
                  Row({ space: 10 }) {
                    Column({ space: 5 }) {
                      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
                        Text(MODES[1])
                          .fontColor(this.settings.cuidAccessMode !== 'ORIGINAL_878787' ? D.warningText : D.ink)
                          .fontSize(D.body)
                          .fontWeight(this.settings.cuidAccessMode !== 'ORIGINAL_878787' ? 600 : FontWeight.Medium)
                          .fontFamily('monospace')
                        StatusPill({ text: $r('app.string.mode_badge_experimental'), tone: StatusTone.Warning })
                      }.width('100%')
                      Text($r('app.string.mode_desc_cuid_8f'))
                        .fontColor(D.muted)
                        .fontSize(12)
                        .lineHeight(18)
                    }.layoutWeight(1).alignItems(HorizontalAlign.Start)

                    if (this.settings.cuidAccessMode !== 'ORIGINAL_878787') {
                      Image($r('app.media.check')).width(20).height(20).fillColor(D.warning)
                    }
                  }
                  .width('100%')
                  .padding({ left: 16, right: 16, top: 12, bottom: 12 })
                  .constraintSize({ minHeight: 58 })
                  .backgroundColor(this.settings.cuidAccessMode !== 'ORIGINAL_878787' ? D.warningTint : Color.Transparent)
                  .accessibilityGroup(true)
                  .onClick(() => {
                    this.onUpdateSettings(cloneSettings(this.settings, {
                      tagType: 'CUID',
                      cuidAccessMode: 'REUSABLE_8F0787'
                    }))
                  })

                  Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })

                  // 87 87 87 Original ACL Experimental Control
                  Row({ space: 10 }) {
                    Column({ space: 5 }) {
                      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
                        Text(MODES[2])
                          .fontColor(this.settings.cuidAccessMode === 'ORIGINAL_878787' ? D.warningText : D.ink)
                          .fontSize(D.body)
                          .fontWeight(this.settings.cuidAccessMode === 'ORIGINAL_878787' ? 600 : FontWeight.Medium)
                          .fontFamily('monospace')
                        StatusPill({ text: $r('app.string.mode_badge_experimental'), tone: StatusTone.Warning })
                      }.width('100%')
                      Text($r('app.string.mode_desc_cuid_87'))
                        .fontColor(D.muted)
                        .fontSize(12)
                        .lineHeight(18)
                    }.layoutWeight(1).alignItems(HorizontalAlign.Start)

                    if (this.settings.cuidAccessMode === 'ORIGINAL_878787') {
                      Image($r('app.media.check')).width(20).height(20).fillColor(D.warning)
                    }
                  }
                  .width('100%')
                  .padding({ left: 16, right: 16, top: 12, bottom: 12 })
                  .constraintSize({ minHeight: 58 })
                  .backgroundColor(this.settings.cuidAccessMode === 'ORIGINAL_878787' ? D.warningTint : Color.Transparent)
                  .accessibilityGroup(true)
                  .onClick(() => {
                    this.onUpdateSettings(cloneSettings(this.settings, {
                      tagType: 'CUID',
                      cuidAccessMode: 'ORIGINAL_878787'
                    }))
                  })
                }
                .width('100%')
                .backgroundColor(D.card)
                .borderRadius(D.groupRadius)
                .clip(true)
                .border({ width: 0.5, color: D.warning })
              }.width('100%')
            }
          }

          // 3. Feedback Preferences
          Column({ space: 6 }) {
            sectionHeader($r('app.string.settings_section_feedback'))
            Column() {
              if (sliderHapticsAvailable()) {
                SettingsToggleRow({
                  label: $r('app.string.haptics'),
                  enabledState: this.settings.hapticsEnabled,
                  change: (value: boolean) => {
                    this.onUpdateSettings(cloneSettings(this.settings, { hapticsEnabled: value }))
                  }
                })
                Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
              }
              SettingsToggleRow({
                label: $r('app.string.sound'),
                enabledState: this.settings.soundEnabled,
                change: (value: boolean) => {
                  this.onUpdateSettings(cloneSettings(this.settings, { soundEnabled: value }))
                }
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
              SettingsLinkRow({
                label: $r('app.string.privacy'),
                trailingText: $r('app.string.offline'),
                action: () => {
                  this.license = false
                  this.showNotice = true
                }
              })
              Divider().color(D.divider).strokeWidth(0.5).margin({ left: 16, right: 16 })
              SettingsLinkRow({
                label: $r('app.string.license'),
                trailingText: 'GPL-3.0',
                action: () => {
                  this.license = true
                  this.showNotice = true
                }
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
            Text($r('app.string.settings_footer_version', this.appVersion))
              .fontSize(11)
              .fontColor(D.tertiary)
          }
          .width('100%')
          .alignItems(HorizontalAlign.Center)
          .padding({ top: 10, bottom: Math.max(24, this.layout.safeBottomVp + 16) })
        }
        .width('100%')
        .padding({ top: 4 })
      }
      .width('100%')
      .layoutWeight(1)
      .align(Alignment.Top)
      .scrollBar(BarState.Off)
      .edgeEffect(EdgeEffect.Spring)
    }
    .width('100%')
    .height('100%')
    .constraintSize({ maxWidth: contentMaxWidth(this.layout.widthBp) })
  }

  build() {
    Stack() {
      Row() {
        this.settingsContent()
      }.width('100%').height(this.studio.hover?.interactionHeight ?? '100%')
        .position({ x: 0, y: this.studio.hover ? this.studio.content.top + this.studio.hover.interactionTop : 0 })
        .clip(true).justifyContent(FlexAlign.Center).backgroundColor(D.canvas)
        .padding({
          left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
          right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp
        })
      if (this.showNotice && resolveModalHost(this.layout.metrics) === 'hoverLower') {
        HoverSheetHost() { this.notice() }
      }
    }
    .width('100%')
    .height('100%')
    .bindSheet(this.showNotice && resolveModalHost(this.layout.metrics) !== 'hoverLower', this.notice(),
      sheetOptions(this.layout.metrics, () => {
        if (resolveModalHost(this.layout.metrics) === 'hoverLower') return false
        this.showNotice = false
        return true
      }))
  }
}
