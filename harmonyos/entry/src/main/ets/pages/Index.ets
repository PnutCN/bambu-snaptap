// SPDX-License-Identifier: GPL-3.0-or-later
import { preferences } from '@kit.ArkData'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { pageHorizontalMargin, useSideRailTabs } from '../theme/BreakpointSystem'
import type { WindowLayoutMetrics } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { AppSettings, cloneSettings, defaults, FilamentVariant, HardwareState, PrinterEcosystem as Eco,
  SpoolRecord, UiServices, VariantCapacity } from '../components/UiModels'
import { protocol } from '../components/Ecosystems'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { SnapFrozenPayload, SnapTab } from '../components/SnapTab'
import { CatalogTab } from '../components/CatalogTab'
import { InspectorTab } from '../components/InspectorTab'
import { LedgerTab } from '../components/LedgerTab'
import { EcosystemPickerSheet } from '../components/EcosystemPickerSheet'
import { CandidateSheet } from '../components/CandidateSheet'
import { TapWriteSheet } from '../components/TapWriteSheet'
import { NfcHardwareGuardBanner } from '../components/NfcHardwareGuardBanner'
import { CircularIconBtn } from '../components/Shared'
import { SettingsPage } from './SettingsPage'

enum SpoolPanelKind { Ecosystems, Matches, Spool }

@Entry
@ComponentV2
struct Index {
  @Local layout: WindowLayoutState = connectWindowLayout()

  @Local private settings: AppSettings = defaults()
  @Local private catalog: FilamentVariant[] = []
  @Local private records: SpoolRecord[] = []
  @Local private hardware: HardwareState = HardwareState.Unknown
  @Local private tab: number = 0
  @Local private foreground: boolean = true
  @Local private configuring: boolean = false
  @Local private showPanel: boolean = false
  @Local private panel: SpoolPanelKind = SpoolPanelKind.Ecosystems
  @Local private loadFailed: boolean = false
  @Local private storageError: boolean = false
  @Local private capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()

  private selection?: FilamentVariant
  private frozenPayload: SnapFrozenPayload = {
    candidates: [], status: OcrStatus.Empty, primaryHex: '', secondaryHex: '', ocrText: '', ocrOnly: false, pills: []
  }
  private store?: preferences.Preferences
  private manualRecords: SpoolRecord[] = []
  private tabs: TabsController = new TabsController()

  aboutToDisappear(): void {
    UiServices.hardwareChanged = undefined
    UiServices.onWindowLayoutChanged = undefined
  }

  aboutToAppear(): void {
    if (UiServices.windowLayout) {
      this.layout.apply(UiServices.windowLayout)
    }
    UiServices.onWindowLayoutChanged = (metrics: WindowLayoutMetrics) => {
      this.layout.apply(metrics)
    }
    UiServices.hardwareChanged = () => this.checkHardware()
    this.settings = UiServices.actions?.settings() ?? defaults()
    this.catalog = UiServices.actions?.catalog() ?? []
    this.loadFailed = this.catalog.length === 0
    try {
      const hostContext = this.getUIContext().getHostContext()
      if (hostContext) {
        this.store = preferences.getPreferencesSync(hostContext, { name: 'spool_manual_records' })
        const rows = this.store.getSync('manual', []) as string[]
        this.manualRecords = rows.map((s: string) => {
          const r = JSON.parse(s) as SpoolRecord
          if (!r.category) r.category = this.catalog.find((v: FilamentVariant) => v.id === r.variantId)?.category ?? ''
          return r
        })
      }
    } catch {
      this.storageError = true
    }
    this.syncStatusBar()
    this.refresh()
  }

  onPageShow(): void {
    this.foreground = true
    this.syncStatusBar()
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
      this.syncStatusBar()
      return true
    }
    return false
  }

  private syncStatusBar(): void {
    // Dark status bar text on structured pages (Catalog/Inspector/Ledger/Settings); light icons on immersive dark Snap tab
    UiServices.setStatusBarDarkContent?.(this.configuring || this.tab !== 0)
  }

  private variantMap(): Map<string, FilamentVariant> {
    const map = new Map<string, FilamentVariant>()
    for (const v of this.catalog) {
      map.set(v.id, v)
    }
    return map
  }

  private checkHardware(): void {
    this.hardware = UiServices.actions?.hardware() ?? HardwareState.Unknown
  }

  private async refresh(): Promise<void> {
    try {
      const scanned = await UiServices.actions?.ledger() ?? []
      this.records = this.manualRecords.concat(scanned)
      const cap = await UiServices.actions?.capacities?.()
      if (cap) {
        this.capacities = cap
      }
    } catch {
      this.storageError = true
    }
    this.checkHardware()
  }

  private async saveSettings(): Promise<void> {
    try {
      await UiServices.actions?.saveSettings(this.settings)
    } catch {
      this.storageError = true
    }
  }

  private async markEmpty(record: SpoolRecord): Promise<void> {
    try {
      if (record.spoolId.startsWith('manual-') && this.store) {
        const next = this.manualRecords.map((r: SpoolRecord) => {
          if (r.spoolId !== record.spoolId) return r
          const empty = JSON.parse(JSON.stringify(r)) as SpoolRecord
          empty.status = 'EMPTY'
          empty.emptiedAt = Date.now()
          empty.remainingWeightG = 0
          return empty
        })
        this.store.putSync('manual', next.map((r: SpoolRecord) => JSON.stringify(r)))
        await this.store.flush()
        this.manualRecords = next
      } else if (!await UiServices.actions?.markEmpty(record.spoolId)) {
        this.storageError = true
      }
      await this.refresh()
    } catch {
      this.storageError = true
    }
  }

  private async updateRecordNote(record: SpoolRecord, note: string): Promise<void> {
    const clean = note.trim().length > 0 ? note.trim() : null
    try {
      if (record.spoolId.startsWith('manual-') && this.store) {
        const next = this.manualRecords.map((r: SpoolRecord) => {
          if (r.spoolId !== record.spoolId) return r
          const updated = JSON.parse(JSON.stringify(r)) as SpoolRecord
          updated.note = clean
          return updated
        })
        this.store.putSync('manual', next.map((r: SpoolRecord) => JSON.stringify(r)))
        await this.store.flush()
        this.manualRecords = next
      } else {
        await UiServices.actions?.updateNote?.(record.spoolId, clean)
      }
      await this.refresh()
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
      category: item.category,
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
    this.syncStatusBar()
  }

  private choose(): void {
    this.panel = SpoolPanelKind.Ecosystems
    this.showPanel = true
  }

  private pick(variant: FilamentVariant): void {
    this.selection = variant
    this.panel = SpoolPanelKind.Spool
    this.showPanel = true
  }

  private currentPageTitle(): Resource {
    if (this.tab === 1) return $r('app.string.page_title_catalog')
    if (this.tab === 2) return $r('app.string.page_title_inspector')
    if (this.tab === 3) return $r('app.string.page_title_ledger')
    return $r('app.string.entry_ability_label')
  }

  private isImmersiveTab(): boolean {
    return this.tab === 0
  }

  @Builder
  sheet() {
    if (this.panel === SpoolPanelKind.Ecosystems) {
      EcosystemPickerSheet({
        active: this.settings.selectedEcosystemId,
        close: () => { this.showPanel = false },
        select: (eco: Eco) => {
          this.settings = cloneSettings(this.settings, { selectedEcosystemId: eco })
          this.saveSettings()
          this.showPanel = false
        }
      })
    } else if (this.panel === SpoolPanelKind.Matches) {
      CandidateSheet({
        payload: this.frozenPayload,
        ecosystem: this.settings.selectedEcosystemId,
        catalogCount: this.catalog.length,
        capacities: this.capacities,
        variantsById: this.variantMap(),
        pick: (v: FilamentVariant) => this.pick(v),
        manual: () => this.switchTab(1),
        close: () => { this.showPanel = false }
      })
    } else if (this.selection) {
      TapWriteSheet({
        variant: this.selection,
        settings: this.settings,
        onUpdateSettings: (next: AppSettings) => {
          this.settings = next
          this.saveSettings()
        },
        chooseEcosystem: () => this.choose(),
        close: () => { this.showPanel = false },
        refresh: () => this.refresh(),
        save: (g: number, left: number) => this.addRecord(g, left)
      })
    }
  }

  @Builder
  structuredHeaderBar() {
    Row({ space: 10 }) {
      Text(this.currentPageTitle())
        .fontSize(this.layout.widthBp === 'xs' ? 18 : D.pageTitle)
        .fontWeight(FontWeight.Bold)
        .fontColor(D.ink)
        .layoutWeight(1)
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })

      Row({ space: 4 }) {
        Text(protocol(this.settings.selectedEcosystemId).badge)
          .fontSize(12)
          .fontWeight(600)
          .fontColor(D.brandText)
          .maxLines(1)
        Image($r('app.media.chevron_down')).width(14).height(14).fillColor(D.brandText)
      }
      .height(36)
      .padding({ left: 12, right: 10 })
      .backgroundColor(D.brandTint)
      .borderRadius(D.pill)
      .responseRegion({ x: 0, y: -6, width: '100%', height: 48 })
      .onClick(() => this.choose())

      CircularIconBtn({
        icon: $r('app.media.settings'),
        iconColor: D.ink,
        bgColor: D.card,
        ringColor: D.divider,
        label: $r('app.string.settings'),
        btnSize: 40,
        iconSize: 20,
        action: () => {
          this.configuring = true
          this.syncStatusBar()
        }
      })
    }
    .width('100%')
    .padding({
      left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp),
      right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp),
      top: Math.max(12, this.layout.safeTopVp + 6),
      bottom: 8
    })
  }

  @Builder
  tabLabel(index: number, icon: Resource, label: Resource) {
    Column({ space: 3 }) {
      Image(icon)
        .width(22)
        .height(22)
        .fillColor(index === this.tab
          ? (this.isImmersiveTab() ? D.cameraBrand : D.brandText)
          : (this.isImmersiveTab() ? '#99FFFFFF' : D.muted))
      Text(label)
        .fontSize(11)
        .fontWeight(index === this.tab ? 600 : FontWeight.Regular)
        .fontColor(index === this.tab
          ? (this.isImmersiveTab() ? D.cameraBrand : D.brandText)
          : (this.isImmersiveTab() ? '#99FFFFFF' : D.muted))
        .maxLines(1)
    }
    .width('100%')
    .height(useSideRailTabs(this.layout.widthBp) ? 68 : (this.layout.widthBp === 'xs' ? 48 : 56))
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
    .padding({ bottom: useSideRailTabs(this.layout.widthBp) ? 0 : Math.min(12, Math.floor(this.layout.safeBottomVp / 3)) })
  }

  @Builder
  tabBody() {
    Tabs({
      barPosition: useSideRailTabs(this.layout.widthBp) ? BarPosition.Start : BarPosition.End,
      controller: this.tabs,
      index: this.tab
    }) {
      TabContent() {
        SnapTab({
          active: this.foreground && this.tab === 0 && !this.configuring,
          paused: this.showPanel,
          ecosystem: this.settings.selectedEcosystemId,
          hardware: this.hardware,
          manual: () => this.switchTab(1),
          chooseEcosystem: () => this.choose(),
          openSettings: () => {
            this.configuring = true
            this.syncStatusBar()
          },
          quickWrite: (v: FilamentVariant) => this.pick(v),
          matches: (payload: SnapFrozenPayload) => {
            this.frozenPayload = payload
            this.panel = SpoolPanelKind.Matches
            this.showPanel = true
          }
        })
      }.tabBar(this.tabLabel(0, $r('app.media.snap'), $r('app.string.tab_snap')))

      TabContent() {
        Column() {
          this.structuredHeaderBar()
          NfcHardwareGuardBanner({ hardware: this.hardware, active: this.settings.selectedEcosystemId, choose: () => this.choose() })
          if (this.loadFailed) {
            Text($r('app.string.catalog_missing'))
              .fontColor(D.dangerText)
              .fontSize(13)
              .width('100%')
              .padding({ left: 16, right: 16, bottom: 8 })
          }
          CatalogTab({
            catalog: this.catalog,
            ecosystem: this.settings.selectedEcosystemId,
            capacities: this.capacities,
            pick: (v: FilamentVariant) => this.pick(v)
          }).layoutWeight(1)
        }.width('100%').height('100%').backgroundColor(D.canvas)
      }.tabBar(this.tabLabel(1, $r('app.media.catalog'), $r('app.string.tab_catalog')))

      TabContent() {
        Column() {
          this.structuredHeaderBar()
          NfcHardwareGuardBanner({ hardware: this.hardware, active: this.settings.selectedEcosystemId, choose: () => this.choose() })
          InspectorTab({
            settings: this.settings,
            ecosystem: this.settings.selectedEcosystemId,
            catalog: this.catalog,
            active: this.foreground && this.tab === 2 && !this.showPanel && !this.configuring,
            choose: () => this.choose(),
            refresh: () => this.refresh(),
            cloneVariant: (v: FilamentVariant) => this.pick(v)
          }).layoutWeight(1)
        }.width('100%').height('100%').backgroundColor(D.canvas)
      }.tabBar(this.tabLabel(2, $r('app.media.inspect'), $r('app.string.tab_inspector')))

      TabContent() {
        Column() {
          this.structuredHeaderBar()
          if (this.storageError) {
            Text($r('app.string.storage_error'))
              .fontColor(D.dangerText)
              .fontSize(13)
              .padding({ left: 16, right: 16, bottom: 6 })
          }
          LedgerTab({
            records: this.records,
            catalog: this.catalog,
            empty: (r: SpoolRecord) => this.markEmpty(r),
            editNote: (r: SpoolRecord, note: string) => this.updateRecordNote(r, note),
            writeAgain: (v: FilamentVariant, r: SpoolRecord) => {
              if (r.protocolId !== this.settings.selectedEcosystemId) {
                this.settings = cloneSettings(this.settings, { selectedEcosystemId: r.protocolId })
                this.saveSettings()
              }
              this.pick(v)
            }
          }).layoutWeight(1)
        }.width('100%').height('100%').backgroundColor(D.canvas)
      }.tabBar(this.tabLabel(3, $r('app.media.ledger'), $r('app.string.tab_ledger')))
    }
    .vertical(useSideRailTabs(this.layout.widthBp))
    .barWidth(useSideRailTabs(this.layout.widthBp) ? 84 : '100%')
    .barHeight(useSideRailTabs(this.layout.widthBp) ? '100%' : ((this.layout.widthBp === 'xs' ? 48 : 56) + Math.min(24, this.layout.safeBottomVp)))
    .barBackgroundColor(this.isImmersiveTab() ? D.cameraTabBarBg : D.card)
    .barBackgroundBlurStyle(this.isImmersiveTab() ? BlurStyle.NONE : BlurStyle.Thin)
    .scrollable(false)
    .layoutWeight(1)
    .width('100%')
    .height('100%')
    .onChange((index: number) => {
      this.tab = index
      this.syncStatusBar()
      this.checkHardware()
      if (index === 3 || index === 1) {
        this.refresh()
      }
    })
  }

  build() {
    Navigation() {
      if (this.configuring) {
        SettingsPage({
          settings: this.settings,
          onUpdateSettings: (next: AppSettings) => {
            this.settings = next
            this.saveSettings()
          },
          back: () => {
            this.configuring = false
            this.syncStatusBar()
          },
          choose: () => this.choose()
        })
      } else {
        this.tabBody()
      }
    }
    .mode(NavigationMode.Stack)
    .hideTitleBar(true)
    .backgroundColor(this.isImmersiveTab() && !this.configuring ? '#000000' : D.canvas)
    .bindSheet(this.showPanel!!, this.sheet(), sheetOptions(this.layout.widthBp))
  }
}
