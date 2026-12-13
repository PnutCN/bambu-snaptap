// SPDX-License-Identifier: GPL-3.0-or-later
import { preferences } from '@kit.ArkData'
import { nfcController } from '@kit.ConnectivityKit'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { AppSettings, defaults, FilamentVariant, HardwareState, MatchCandidate, PrinterEcosystem as Eco,
  SpoolRecord, UiServices } from '../components/UiModels'
import { protocol } from '../components/Ecosystems'
import { readCatalog } from '../components/CatalogData'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { SnapTab } from '../components/SnapTab'
import { CatalogTab } from '../components/CatalogTab'
import { InspectorTab } from '../components/InspectorTab'
import { LedgerTab } from '../components/LedgerTab'
import { EcosystemPickerSheet } from '../components/EcosystemPickerSheet'
import { CandidateSheet } from '../components/CandidateSheet'
import { TapWriteSheet } from '../components/TapWriteSheet'
import { NfcHardwareGuardBanner } from '../components/NfcHardwareGuardBanner'
import { SettingsPage } from './SettingsPage'

enum Panel { Ecosystems, Matches, Spool }

@Entry
@Component
struct Index {
  @State private settings: AppSettings = defaults()
  @State private catalog: FilamentVariant[] = []
  @State private records: SpoolRecord[] = []
  @State private hardware: HardwareState = HardwareState.Unknown
  @State private tab: number = 0
  @State private foreground: boolean = true
  @State private configuring: boolean = false
  @State private showPanel: boolean = false
  @State private panel: Panel = Panel.Ecosystems
  @State private loadFailed: boolean = false
  @State private storageError: boolean = false
  private selection?: FilamentVariant
  private candidates: MatchCandidate[] = []
  private recognition: OcrStatus = OcrStatus.Empty
  private store?: preferences.Preferences
  private manualRecords: SpoolRecord[] = []
  private tabs: TabsController = new TabsController()

  aboutToAppear(): void {
    try {
      this.store = preferences.getPreferencesSync(getContext(this), { name: 'spool_snaptap_settings' })
      this.settings = JSON.parse(this.store.getSync('settings', JSON.stringify(defaults())) as string) as AppSettings
      // The UI offers only reusable or original CUID profiles. Do not pass
      // a legacy irreversible mode through under a different visible label.
      if (this.settings.cuidAccessMode !== 'ORIGINAL_878787') {
        this.settings.cuidAccessMode = 'REUSABLE_8F0787'
      }
      this.settings.selectedEcosystemId = protocol(this.settings.selectedEcosystemId).id
      const rows = this.store.getSync('manual', []) as string[]
      this.manualRecords = rows.map((s: string) => JSON.parse(s) as SpoolRecord)
    } catch {
      this.storageError = true
    }
    this.load()
    this.refresh()
  }

  onPageShow(): void {
    this.foreground = true
    this.checkHardware()
  }

  onPageHide(): void {
    this.foreground = false
    this.showPanel = false
    UiServices.actions?.cancel()
  }

  onBackPress(): boolean {
    if (this.showPanel) {
      this.showPanel = false
      return true
    }
    if (this.configuring) {
      this.configuring = false
      return true
    }
    return false
  }

  private checkHardware(): void {
    try {
      this.hardware = UiServices.actions?.hardware() ?? (!canIUse('SystemCapability.Communication.NFC.Core') ?
        HardwareState.NoHardware : nfcController.isNfcOpen() ? HardwareState.Unknown : HardwareState.Disabled)
      if (this.settings.unsupportedMifareHardware && this.hardware === HardwareState.Unknown) {
        this.hardware = HardwareState.NoClassic
      }
    } catch {
      this.hardware = HardwareState.Unknown
    }
  }

  private async load(): Promise<void> {
    try {
      this.catalog = await readCatalog(getContext(this).resourceManager)
      this.loadFailed = !this.catalog.length
    } catch {
      this.loadFailed = true
    }
  }

  private async refresh(): Promise<void> {
    try {
      const scanned = await UiServices.actions?.ledger() ?? []
      this.records = this.manualRecords.concat(scanned)
    } catch {
      this.storageError = true
    }
    this.checkHardware()
  }

  private async saveSettings(): Promise<void> {
    try {
      this.store?.putSync('settings', JSON.stringify(this.settings))
      await this.store?.flush()
    } catch {
      this.storageError = true
    }
  }

  private async addRecord(weight: number, remaining: number): Promise<boolean> {
    const item = this.selection
    if (!item || !this.store) {
      return false
    }
    const record: SpoolRecord = {
      spoolId: 'manual-' + Date.now(), protocolId: this.settings.selectedEcosystemId, variantId: item.id, material: item.material,
      createdAt: Date.now(), emptiedAt: null, note: null, status: 'ACTIVE', accessMode: '',
      colorHex: item.primaryRgbaHex, spoolWeightG: weight, remainingWeightG: remaining, tagCount: 0
    }
    try {
      const next = [record].concat(this.manualRecords)
      this.store.putSync('manual', next.map((r: SpoolRecord) => JSON.stringify(r)))
      await this.store.flush()
      this.manualRecords = next
      await this.refresh()
      this.switchTab(3)
      return true
    } catch {
      this.storageError = true
      return false
    }
  }

  private switchTab(index: number): void {
    this.showPanel = false
    this.tab = index
    this.tabs.changeIndex(index)
  }

  private choose(): void {
    this.panel = Panel.Ecosystems
    this.showPanel = true
  }

  private pick(variant: FilamentVariant): void {
    this.selection = variant
    this.panel = Panel.Spool
    this.showPanel = true
  }

  @Builder
  sheet() {
    if (this.panel === Panel.Ecosystems) {
      EcosystemPickerSheet({ active: this.settings.selectedEcosystemId, close: () => this.showPanel = false,
        select: (eco: Eco) => {
          this.settings.selectedEcosystemId = eco
          this.saveSettings()
          this.showPanel = false
        } })
    } else if (this.panel === Panel.Matches) {
      CandidateSheet({ items: this.candidates, status: this.recognition, pick: (v: FilamentVariant) => this.pick(v),
        manual: () => this.switchTab(1), close: () => this.showPanel = false })
    } else if (this.selection) {
      TapWriteSheet({ variant: this.selection, settings: this.settings, close: () => this.showPanel = false,
        refresh: () => this.refresh(), save: (g: number, left: number) => this.addRecord(g, left) })
    }
  }

  @Builder
  bar() {
    Row({ space: 8 }) {
      Text($r('app.string.app_name')).fontSize(D.title).fontWeight(FontWeight.Bold).fontColor(D.ink)
        .layoutWeight(1).maxLines(1).minFontSize(14).maxFontSize(20)
      Button(protocol(this.settings.selectedEcosystemId).badge).height(D.touch).constraintSize({ minWidth: D.touch })
        .borderRadius(D.pill).backgroundColor(D.tint).fontColor(D.accent).fontSize(D.caption).onClick(() => this.choose())
      Button({ type: ButtonType.Circle }) {
        Image($r('app.media.settings')).fillColor(D.ink).width(24).height(24)
      }.width(D.touch).height(D.touch).backgroundColor(D.card).accessibilityText($r('app.string.settings'))
        .onClick(() => this.configuring = true)
    }.width('100%').height(D.header).padding({ left: D.inset, right: D.inset })
  }

  @Builder
  tabLabel(index: number, icon: Resource, label: Resource) {
    Column({ space: 4 }) {
      Image(icon).width(24).height(24).fillColor(index === this.tab ? D.accent : D.muted)
      Text(label).fontSize(12).fontColor(index === this.tab ? D.accent : D.muted).maxLines(1)
    }.width('100%').height(D.header).justifyContent(FlexAlign.Center)
  }

  @Builder
  home() {
    Column() {
      this.bar()
      NfcHardwareGuardBanner({ hardware: this.hardware, active: this.settings.selectedEcosystemId, choose: () => this.choose() })
      if (this.loadFailed && this.tab < 2) {
        Text($r('app.string.catalog_missing')).fontColor(D.accent).width('100%').padding(D.inset)
          .constraintSize({ minHeight: D.touch }).onClick(() => this.load())
      }
      if (this.storageError) {
        Text($r('app.string.storage_error')).fontColor(D.ink).padding(D.gap)
      }
      Tabs({ barPosition: BarPosition.End, controller: this.tabs, index: this.tab }) {
        TabContent() {
          SnapTab({ catalog: $catalog, active: this.foreground && this.tab === 0 && !this.showPanel,
            manual: () => this.switchTab(1), matches: (items: MatchCandidate[], status: OcrStatus) => {
              this.candidates = items
              this.recognition = status
              this.panel = Panel.Matches
              this.showPanel = true
            } })
        }.tabBar(this.tabLabel(0, $r('app.media.snap'), $r('app.string.tab_snap')))
        TabContent() {
          CatalogTab({ catalog: $catalog, pick: (v: FilamentVariant) => this.pick(v) })
        }.tabBar(this.tabLabel(1, $r('app.media.catalog'), $r('app.string.tab_catalog')))
        TabContent() {
          InspectorTab({ settings: $settings, ecosystem: this.settings.selectedEcosystemId,
            active: this.foreground && this.tab === 2 && !this.showPanel,
            choose: () => this.choose(), refresh: () => this.refresh() })
        }.tabBar(this.tabLabel(2, $r('app.media.inspect'), $r('app.string.tab_inspector')))
        TabContent() {
          LedgerTab({ records: $records })
        }.tabBar(this.tabLabel(3, $r('app.media.ledger'), $r('app.string.tab_ledger')))
      }.layoutWeight(1).width('100%').barHeight(D.header).barBackgroundColor(D.card).scrollable(false)
        .onChange((index: number) => {
          this.tab = index
          this.checkHardware()
          if (index === 3) {
            this.refresh()
          }
        })
    }.height('100%').width('100%')
  }

  build() {
    Navigation() {
      if (this.configuring) {
        SettingsPage({ settings: $settings, back: () => this.configuring = false,
          save: () => this.saveSettings(), choose: () => this.choose() })
      } else {
        this.home()
      }
    }.mode(NavigationMode.Stack).hideTitleBar(true).backgroundColor(D.canvas)
      .bindSheet($$this.showPanel, this.sheet(), sheetOptions())
  }
}
