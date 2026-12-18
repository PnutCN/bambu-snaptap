// SPDX-License-Identifier: GPL-3.0-or-later
import { bundleManager } from '@kit.AbilityKit'
import { util } from '@kit.ArkTS'
import { HoverSheetHost, SectionHeader, SheetPanel } from '../components/Shared'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { AppSettings, UiServices, cloneSettings, SettingsRoute, PrinterEcosystem as Eco } from '../components/UiModels'
import { sliderHapticsAvailable } from '../components/WriteFeedback'
import { protocol } from '../components/Ecosystems'
import { MediaChoice } from '../components/MediaChoice'
import { Glyph, StudioGlyph } from '../components/StudioGlyph'

const SOURCE: string = 'https://github.com/PnutCN/bambu-snaptap'
const DOCUMENTS: string[] = [
  'rfid/UPSTREAM_NOTICE.txt', 'rfid/LICENSE-RFID-LIBRARY-GPLv3.txt', 'LICENSE-BambuStudio-AGPLv3.txt'
]

@ComponentV2
struct PrivacyLicenseSheet {
  @Require @Param route: SettingsRoute
  @Local private textValue: string = ''
  @Local private loading: boolean = false
  @Local private failed: boolean = false
  private version: number = 0

  aboutToAppear(): void { this.load() }
  aboutToDisappear(): void { this.version++ }

  @Monitor('route.document')
  async load(): Promise<void> {
    const version = ++this.version
    const index = this.route.document
    this.failed = false
    this.textValue = ''
    this.loading = index >= 0
    if (!this.loading) return
    try {
      const manager = this.getUIContext().getHostContext()?.resourceManager
      if (!manager) throw new Error('Resources unavailable')
      const file = await manager.getRawFileContent(DOCUMENTS[index])
      if (version === this.version && index === this.route.document) {
        this.textValue = util.TextDecoder.create('utf-8').decodeToString(file)
      }
    } catch {
      if (version === this.version) this.failed = true
    } finally {
      if (version === this.version) this.loading = false
    }
  }

  @Builder
  paragraph(title: Resource, text: Resource) {
    Column({ space: 8 }) {
      Text(title).fontSize(D.cardTitle).fontColor(D.ink).fontWeight(FontWeight.Medium)
      Text(text).fontSize(D.body).fontColor(D.muted)
    }.width('100%').alignItems(HorizontalAlign.Start).padding(16).backgroundColor(D.card).borderRadius(D.cardRadius)
  }

  @Builder
  address(url: string) {
    Text(url).fontSize(D.body).fontColor(D.brandText).wordBreak(WordBreak.BREAK_ALL)
      .copyOption(CopyOptions.LocalDevice).width('100%').padding(8)
  }

  @Builder
  documentRow(index: number, label: Resource) {
    Column({ space: 4 }) {
      Row({ space: 8 }) {
        Text(label).fontSize(D.cardTitle).fontColor(D.ink).layoutWeight(1)
        StudioGlyph({ icon: this.route.document === index ? Glyph.Down : Glyph.Next, diameter: 18, tint: D.muted })
      }.width('100%').constraintSize({ minHeight: 56 })
        .onClick(() => { this.route.document = this.route.document === index ? -1 : index })
      if (this.route.document === index) {
        if (this.loading) {
          LoadingProgress().width(32).height(32)
        } else if (this.failed) {
          Text($r('app.string.settings_read_error')).fontColor(D.dangerText).fontSize(D.body)
          Button($r('app.string.retry')).height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
            .onClick(() => this.load())
          this.address(SOURCE)
        } else {
          Text(this.textValue).fontSize(D.body).fontColor(D.ink).wordBreak(WordBreak.BREAK_WORD)
            .copyOption(CopyOptions.LocalDevice).width('100%')
        }
      }
    }.width('100%').padding({ left: 16, right: 16, bottom: 4 }).borderRadius(D.cardRadius).backgroundColor(D.card)
  }

  build() {
    SheetPanel({ title: this.route.license ? $r('app.string.settings_licenses') : $r('app.string.settings_privacy'),
      close: () => this.route.back() }) {
      if (this.route.license) {
        this.paragraph($r('app.string.entry_ability_label'), $r('app.string.license_body'))
        this.address(SOURCE)
        this.documentRow(0, $r('app.string.settings_upstream'))
        this.documentRow(1, $r('app.string.settings_library'))
        this.documentRow(2, $r('app.string.settings_bambu'))
      } else {
        this.paragraph($r('app.string.settings_on_device'), $r('app.string.privacy_body'))
        this.paragraph($r('app.string.settings_vision'), $r('app.string.settings_camera_use'))
        this.paragraph($r('app.string.settings_nfc'), $r('app.string.settings_nfc_use'))
        this.paragraph($r('app.string.settings_retention'), $r('app.string.settings_saved_locally'))
        this.paragraph($r('app.string.settings_permissions'), $r('app.string.settings_revoke'))
        SectionHeader({ text: $r('app.string.settings_contact') })
        this.address(SOURCE + '/issues')
        this.address(SOURCE)
      }
    }
  }
}

@ComponentV2
struct SettingsLinkRow {
  @Require @Param label: Resource
  @Param value: ResourceStr = ''
  @Event action: () => void = () => {}

  build() {
    Row({ space: 8 }) {
      Text(this.label).fontSize(D.cardTitle).fontColor(D.ink).layoutWeight(1)
      if (this.value !== '') Text(this.value).fontSize(D.body).fontColor(D.muted).layoutWeight(1).textAlign(TextAlign.End)
      StudioGlyph({ icon: Glyph.Next, diameter: 18, tint: D.muted })
    }.width('100%').constraintSize({ minHeight: 56 }).backgroundColor(D.card).padding({ left: 16, right: 16 })
      .accessibilityGroup(true).onClick(() => this.action())
  }
}

@ComponentV2
struct SettingsToggleRow {
  @Require @Param label: Resource
  @Param current: boolean = false
  @Event change: (value: boolean) => void = () => {}

  build() {
    Row({ space: 12 }) {
      Text(this.label).fontColor(D.ink).fontSize(D.cardTitle).layoutWeight(1)
      Toggle({ type: ToggleType.Switch, isOn: this.current }).width(48).height(28)
        .responseRegion({ x: 0, y: -14, width: 48, height: 56 }).selectedColor(D.brand)
        .accessibilityText(this.label).onChange((value: boolean) => { if (value !== this.current) this.change(value) })
    }.width('100%').padding({ left: 16, right: 16 }).constraintSize({ minHeight: 56 })
  }
}

@ComponentV2
export struct SettingsPage {
  @Require @Param settings: AppSettings
  @Require @Param route: SettingsRoute
  @Param readFailed: boolean = false
  @Param saveFailed: boolean = false
  @Event onUpdateSettings: (next: AppSettings) => void = () => {}
  @Event back: () => void = () => {}
  @Event choose: () => void = () => {}
  @Event retry: () => void = () => {}
  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private appVersion: string = ''
  @Local private noticeSheetToken: number = 0
  private activeNoticeToken: number = 0

  @Computed
  get studio(): StudioLayout { return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale) }

  @Computed
  get wide(): boolean {
    return !this.studio.hover && this.layout.winWidthVp - this.layout.safeLeftVp - this.layout.safeRightVp -
      2 * this.studio.margin >= 960 && UiServices.appearance.fontScale <= 1.15
  }

  @Computed
  get compactHost(): boolean {
    return !!this.studio.hover || this.studio.mode === 'SmallSquare' || this.studio.mode === 'ShortLandscape'
  }

  aboutToAppear(): void {
    try {
      this.appVersion = bundleManager.getBundleInfoForSelfSync(bundleManager.BundleFlag.GET_BUNDLE_INFO_DEFAULT).versionName
    } catch {
      this.appVersion = ''
    }
  }

  private open(license: boolean): void {
    this.route.document = -1
    this.route.license = license
    this.route.notice = true
    this.syncNoticeToken()
  }

  private syncNoticeToken(): void {
    if (this.route.notice && !this.compactHost) {
      if (this.activeNoticeToken === 0) {
        this.noticeSheetToken++
        this.activeNoticeToken = this.noticeSheetToken
      }
    } else if (this.activeNoticeToken !== 0) {
      this.noticeSheetToken++
      this.activeNoticeToken = 0
    }
  }

  @Monitor('compactHost', 'route.notice')
  onNoticeHostChanged(): void {
    this.syncNoticeToken()
  }

  private noticeDisappearCallback(): () => void {
    const token = this.noticeSheetToken
    return () => {
      if (token === 0 || token !== this.activeNoticeToken) return
      if (!this.compactHost && this.route.notice) {
        this.route.document = -1
        this.route.notice = false
        this.syncNoticeToken()
      }
    }
  }

  @Builder
  media() {
    Column({ space: 24 }) {
      Column() {
        SettingsLinkRow({
          label: $r('app.string.settings_default_eco'),
          value: protocol(this.settings.selectedEcosystemId).name,
          action: () => this.choose()
        })
      }.width('100%').borderRadius(D.groupRadius).clip(true)
      if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
        Column({ space: 8 }) {
          SectionHeader({ text: $r('app.string.media_label') })
          MediaChoice({ settings: this.settings, change: (next: AppSettings) => this.onUpdateSettings(next) })
        }.width('100%').alignItems(HorizontalAlign.Start)
      }
    }.width('100%')
  }

  @Builder
  about() {
    Column({ space: 24 }) {
      if (!this.readFailed) {
        Column({ space: 8 }) {
          SectionHeader({ text: $r('app.string.settings_feedback') })
          Column() {
            SettingsToggleRow({
              label: $r('app.string.sound'),
              current: this.settings.soundEnabled,
              change: (value: boolean) => this.onUpdateSettings(cloneSettings(this.settings, { soundEnabled: value }))
            })
            if (sliderHapticsAvailable()) {
              Divider().color(D.divider).margin({ left: 16 })
              SettingsToggleRow({
                label: $r('app.string.haptics'),
                current: this.settings.hapticsEnabled,
                change: (value: boolean) => this.onUpdateSettings(cloneSettings(this.settings, { hapticsEnabled: value }))
              })
            }
          }.width('100%').borderRadius(D.groupRadius).backgroundColor(D.card)
        }.width('100%').alignItems(HorizontalAlign.Start)
      }
      Column() {
        SettingsLinkRow({ label: $r('app.string.settings_privacy'), action: () => this.open(false) })
        Divider().color(D.divider).margin({ left: 16 })
        SettingsLinkRow({ label: $r('app.string.settings_licenses'), action: () => this.open(true) })
      }.width('100%').borderRadius(D.groupRadius).clip(true)
      Column({ space: 4 }) {
        Text($r('app.string.entry_ability_label')).fontSize(D.body).fontColor(D.muted)
        if (this.appVersion) {
          Text($r('app.string.settings_footer_version', this.appVersion)).fontSize(D.micro).fontColor(D.muted)
        }
      }
    }.width('100%').padding({ bottom: 24 })
  }

  @Builder
  notice() { PrivacyLicenseSheet({ route: this.route }) }

  private dismissNotice(): boolean {
    if (this.compactHost || !this.route.notice) return false
    this.route.back()
    this.syncNoticeToken()
    return !this.route.notice
  }

  build() {
    Stack() {
      Column({ space: 8 }) {
        Row({ space: 8 }) {
          Button({ type: ButtonType.Circle }) {
            StudioGlyph({ icon: Glyph.Back, tint: D.ink })
          }.height(48).width(48).backgroundColor(D.card).accessibilityText($r('app.string.back')).onClick(() => this.back())
          Text($r('app.string.settings')).fontSize(D.pageTitle).fontColor(D.ink).fontWeight(FontWeight.Bold).layoutWeight(1)
        }.height(56).width('100%')
        if (this.saveFailed || this.readFailed) {
          Row({ space: 8 }) {
            Text(this.readFailed ? $r('app.string.settings_read_error') : $r('app.string.settings_save_error')).fontColor(D.warningText).fontSize(D.body).layoutWeight(1)
            Button($r('app.string.retry')).height(48).fontColor(D.warningText).backgroundColor(D.warningTint)
              .onClick(() => this.retry())
          }.width('100%')
        }
        if (this.readFailed) {
          Scroll() { this.about() }.width('100%').layoutWeight(1).align(Alignment.Top).scrollBar(BarState.Off)
        } else if (this.wide) {
          Row({ space: 24 }) {
            Scroll() { this.media() }.layoutWeight(1).height('100%').align(Alignment.Top).scrollBar(BarState.Off)
            Scroll() { this.about() }.layoutWeight(1).height('100%').align(Alignment.Top).scrollBar(BarState.Off)
          }.width('100%').layoutWeight(1)
        } else {
          Scroll() {
            Column({ space: 24 }) {
              this.media()
              this.about()
            }.width('100%')
          }.width('100%').layoutWeight(1).align(Alignment.Top).scrollBar(BarState.Off)
        }
      }.width('100%').height('100%').constraintSize({ maxWidth: this.wide ? 1120 :
        this.layout.widthBp === 'xl' ? 720 : this.layout.widthBp === 'lg' ? 680 : 640 })
        .padding({ top: this.layout.safeTopVp,
          bottom: this.layout.safeBottomVp, left: this.layout.safeLeftVp + this.studio.margin,
          right: this.layout.safeRightVp + this.studio.margin })
        .enabled(!this.route.notice || !this.compactHost)
        .accessibilityLevel(this.route.notice && this.compactHost ? 'no-hide-descendants' : 'auto')
      if (this.route.notice && this.compactHost) {
        HoverSheetHost({ dismiss: () => { this.route.back() } }) { this.notice() }
      }
    }.width('100%').height('100%').backgroundColor(D.canvas)
      .bindSheet(this.route.notice && !this.compactHost, this.notice(),
        sheetOptions(this.layout.metrics, () => this.dismissNotice(), false, false, this.noticeDisappearCallback()))
  }
}
