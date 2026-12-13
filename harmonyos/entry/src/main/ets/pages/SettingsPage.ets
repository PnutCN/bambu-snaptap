// SPDX-License-Identifier: GPL-3.0-or-later
import { util } from '@kit.ArkTS'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { AppSettings, cloneSettings, mediaLabel, MODES } from '../components/UiModels'
import { sliderHapticsAvailable } from '../components/WriteFeedback'
import { protocol } from '../components/Ecosystems'
import { badge, detail, SheetPanel } from '../components/Shared'

@Component
struct PrivacyLicenseSheet {
  license: boolean = false
  close: () => void = () => {}
  @State private fullText: string = ''

  async aboutToAppear(): Promise<void> {
    if (this.license) {
      try {
        const manager = getContext(this).resourceManager
        const notice = await manager.getRawFileContent('rfid/UPSTREAM_NOTICE.txt')
        const agpl = await manager.getRawFileContent('LICENSE-BambuStudio-AGPLv3.txt')
        const gpl = await manager.getRawFileContent('rfid/LICENSE-RFID-LIBRARY-GPLv3.txt')
        this.fullText = util.TextDecoder.create('utf-8').decodeToString(notice).replace(/Bambu SnapTap/g, 'Spool SnapTap') + '\n' +
          util.TextDecoder.create('utf-8').decodeToString(gpl) + '\n' + util.TextDecoder.create('utf-8').decodeToString(agpl)
      } catch {
        // Source and attribution below stay available even if the asset pack is missing.
        this.fullText = 'https://www.gnu.org/licenses/gpl-3.0.html'
      }
    }
  }

  build() {
    SheetPanel({ title: this.license ? $r('app.string.license') : $r('app.string.privacy'), close: this.close }) {
      if (this.license) {
        badge('GPL-3.0 · AGPL-3.0')
        detail($r('app.string.license_body'))
        Text('https://github.com/PnutCN/bambu-snaptap').fontColor(D.accent).copyOption(CopyOptions.LocalDevice)
        detail($r('app.string.upstream'))
        Text(this.fullText).fontColor(D.muted).fontSize(D.caption).copyOption(CopyOptions.LocalDevice)
      } else {
        badge($r('app.string.offline'))
        detail($r('app.string.privacy_body'))
        detail($r('app.string.reason_camera'))
        detail($r('app.string.reason_nfc_tag'))
        detail($r('app.string.retention'))
        detail($r('app.string.contact'))
        Text('https://github.com/PnutCN/bambu-snaptap/issues').fontColor(D.accent).copyOption(CopyOptions.LocalDevice)
      }
    }
  }
}

// Nested in Index so the camera never stays active behind Settings.
@Component
export struct SettingsPage {
  @Link settings: AppSettings
  save: () => void = () => {}
  back: () => void = () => {}
  choose: () => void = () => {}
  @State private showNotice: boolean = false
  @State private license: boolean = false

  @Builder
  notice() {
    PrivacyLicenseSheet({ license: this.license, close: () => this.showNotice = false })
  }

  @Builder
  link(label: Resource, action: () => void) {
    Row({ space: D.gap }) {
      Text(label).fontSize(D.body).fontColor(D.ink).layoutWeight(1)
      Text('›').fontSize(D.title).fontColor(D.muted)
    }.width('100%').constraintSize({ minHeight: D.header }).padding(D.gap).accessibilityGroup(true).onClick(action)
  }

  @Builder
  toggle(label: Resource, enabled: boolean, change: (value: boolean) => void) {
    Row() {
      Text(label).fontColor(D.ink).fontSize(D.body).layoutWeight(1)
      Toggle({ type: ToggleType.Switch, isOn: enabled }).width(48).height(28).responseRegion({ x: 0, y: -14, width: 48, height: 56 })
        .selectedColor(D.blue).accessibilityText(label).onChange(change)
    }.width('100%').padding({ left: D.inset, right: D.inset }).constraintSize({ minHeight: D.header })
  }

  build() {
    Column() {
      Row({ space: D.gap }) {
        Button('‹').width(D.touch).height(D.touch).fontSize(28).fontColor(D.ink).backgroundColor(D.card)
          .accessibilityText($r('app.string.back')).onClick(this.back)
        Text($r('app.string.settings')).fontSize(D.title).fontWeight(FontWeight.Bold).fontColor(D.ink)
      }.height(D.header).width('100%').padding({ left: D.inset })
      List({ space: D.gap }) {
        ListItem() {
          Column() {
            this.link($r('app.string.ecosystem'), this.choose)
            badge(protocol(this.settings.selectedEcosystemId).name)
          }.alignItems(HorizontalAlign.Start).padding({ left: 8, bottom: 12 })
            .backgroundColor(D.card).borderRadius(D.groupRadius)
        }
        ListItem() {
          Column({ space: 4 }) {
            detail($r('app.string.media_access'))
            ForEach(MODES, (mode: string) => {
              Row() {
                Text(mode).fontColor(D.ink).layoutWeight(1).fontSize(D.body)
                if (mediaLabel(this.settings) === mode) {
                  Text('✓').fontColor(D.accent).accessibilityText($r('app.string.selected'))
                }
              }.width('100%').constraintSize({ minHeight: D.touch }).accessibilityGroup(true).onClick(() => {
                this.settings = cloneSettings(this.settings, {
                  tagType: mode === MODES[0] ? 'FUID' : 'CUID',
                  cuidAccessMode: mode === MODES[2] ? 'ORIGINAL_878787' : 'REUSABLE_8F0787'
                })
                this.save()
              })
            }, (mode: string) => mode)
            detail($r('app.string.ams_warning'))
          }.padding(D.inset).backgroundColor(D.card).borderRadius(D.groupRadius)
        }
        ListItem() {
          Column() {
            if (sliderHapticsAvailable()) {
              this.toggle($r('app.string.haptics'), this.settings.hapticsEnabled, (value: boolean) => {
                this.settings = cloneSettings(this.settings, { hapticsEnabled: value })
                this.save()
              })
            }
            this.toggle($r('app.string.sound'), this.settings.soundEnabled, (value: boolean) => {
              this.settings = cloneSettings(this.settings, { soundEnabled: value })
              this.save()
            })
          }.backgroundColor(D.card).borderRadius(D.groupRadius)
        }
        ListItem() {
          Column() {
            this.link($r('app.string.privacy'), () => {
              this.license = false
              this.showNotice = true
            })
            this.link($r('app.string.license'), () => {
              this.license = true
              this.showNotice = true
            })
          }.backgroundColor(D.card).borderRadius(D.groupRadius)
        }
      }.width('100%').layoutWeight(1).padding(D.inset)
    }.width('100%').height('100%').backgroundColor(D.canvas)
      .bindSheet($$this.showNotice, this.notice(), sheetOptions())
  }
}
