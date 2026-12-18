// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyPreferencesSettingsStore } from '../domain/SettingsModels'
import { SessionStage } from '../components/WriteStage'
import { preferences } from '@kit.ArkData'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { catalogPresentation, ManagePhase, WritePhase as Phase, WriteSessionView } from '../app/WriteSession'
import { resolveModalHost, resolveNavigationMode, useSideRailTabs } from '../theme/BreakpointSystem'
import type { WindowLayoutMetrics } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { displaySettings, persistSettings, CatalogFilters, LedgerBrowse, SettingsRoute, LedgerNotes, WriteIntents, writeDraftFor, writeSettingsFor, canAllocate, WriteStatus, WriteDraft, AppSettings, cloneSettings, defaults, FilamentVariant, HardwareState, PrinterEcosystem as Eco,
  SpoolRecord, UiServices, VariantCapacity } from '../components/UiModels'
import { StudioHeader } from '../components/StudioHeader'
import { Glyph, StudioGlyph } from '../components/StudioGlyph'
import { writeBlock, canSubmitPhase, closestAvailable, hardwareStatus, parseManualSpoolRows, statusOwner, StatusOwner } from '../components/StudioPresentation'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { SnapFrozenPayload, SnapTab } from '../components/SnapTab'
import { CatalogTab } from '../components/CatalogTab'
import { InspectorTab } from '../components/InspectorTab'
import { LedgerTab } from '../components/LedgerTab'
import { EcosystemPickerSheet } from '../components/EcosystemPickerSheet'
import { CandidateSheet } from '../components/CandidateSheet'
import { playConfirmation } from '../components/WriteFeedback'
import { TapWriteSheet } from '../components/TapWriteSheet'
import { DevicePanel } from '../components/NfcHardwareGuardBanner'
import { HoverSheetHost, SheetPanel } from '../components/Shared'
import { SettingsPage } from './SettingsPage'

enum SpoolPanelKind { Ecosystems, Matches, Spool, Confirmation, Device }

@ComponentV2
struct StudioTabItem {
  @Require @Param icon: Glyph
  @Require @Param label: Resource
  @Param selected: boolean = false
  @Param horizontal: boolean = false
  @Param rail: boolean = false
  @Param barHeightVp: number = 60
  @Param safeBottomVp: number = 0
  @Param smallSquare: boolean = false

  build() {
    Column() {
      if (this.horizontal) {
        Row({ space: 8 }) {
          StudioGlyph({ icon: this.icon, diameter: this.barHeightVp < 56 ? 20 : 24,
            selected: this.selected, tint: this.selected ? D.brandText : D.muted })
          Text(this.label).fontSize(D.micro).fontWeight(FontWeight.Medium)
            .fontColor(this.selected ? D.brandText : D.muted)
        }.padding({ left: 12, right: 12, top: 6, bottom: 6 }).borderRadius(D.pill)
          .backgroundColor(this.selected ? D.brandTint : Color.Transparent)
      } else {
        Column({ space: this.rail ? 4 : 2 }) {
          Stack() {
            StudioGlyph({ icon: this.icon, diameter: this.smallSquare ? 20 : 24,
              selected: this.selected, tint: this.selected ? D.brandText : D.muted })
          }.width(this.rail ? 60 : 56).height(this.rail ? 32 : this.barHeightVp < 56 ? 24 : 28)
            .borderRadius(D.pill).backgroundColor(this.selected ? D.brandTint : Color.Transparent)
          Text(this.label).fontSize(D.micro).fontWeight(FontWeight.Medium)
            .fontColor(this.selected ? D.brandText : D.muted)
        }
      }
    }.width('100%').height(this.rail ? 72 : this.barHeightVp + this.safeBottomVp)
      .justifyContent(FlexAlign.Center).padding({ bottom: this.rail ? 0 : this.safeBottomVp })
      .accessibilityGroup(true).accessibilityText(this.label)
  }
}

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
  @Local private session: WriteSessionView = UiServices.actions?.session ?? new WriteSessionView()
  @Local private draft: WriteDraft = new WriteDraft()
  @Local private writeSettings: AppSettings = defaults()
  @Local private confirmation: Resource = $r('app.string.confirm')
  private accept: () => void = () => {}
  private refreshVersion: number = 0
  private activatedTab: number = 0
  private navigating: boolean = false
  @Local private panel: SpoolPanelKind = SpoolPanelKind.Ecosystems
  @Local private loadFailed: boolean = false
  @Local private ledgerFailed: boolean = false
  @Local private catalogFilters: CatalogFilters = new CatalogFilters()
  @Local private ledgerBrowse: LedgerBrowse = new LedgerBrowse()
  @Local private settingsRoute: SettingsRoute = new SettingsRoute()
  @Local private settingsFailed: boolean = false
  @Local private ledgerLoading: boolean = true
  @Local private manualReady: boolean = false
  private scanned: SpoolRecord[] = []
  @Local private loadingSettings: boolean = true
  @Local private unreadableSettings: boolean = false
  private preferencesStore?: HarmonyPreferencesSettingsStore
  private settingsQueue: Promise<void> = Promise.resolve()
  @Local private notes: LedgerNotes = new LedgerNotes()
  @Local private storageError: boolean = false
  @Local private capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
  @Local private snapMore: boolean = false
  @Local private catalogSplit: boolean = false
  @Local private selectionTab: number = -1
  private returnToMatches: boolean = false
  @Local private choosingForWrite: boolean = false
  private candidateMaterial: string = ''
  private candidateScroll: number = 0
  @Local private deviceCombined: boolean = false
  @Local private deviceColorOnly: boolean = false
  @Local private selection: FilamentVariant | undefined = undefined
  @Local private frozenPayload: SnapFrozenPayload = {
    candidates: [], status: OcrStatus.Empty, primaryHex: '', secondaryHex: '', ocrText: '', ocrOnly: false, pills: []
  }

  private store?: preferences.Preferences
  private manualRecords: SpoolRecord[] = []
  private manualPreservedRaw: string[] = []
  private manualLoadFailed: boolean = false
  @Local private manualCorrupt: boolean = false
  @Local private sheetPresentationToken: number = 0
  private activeNativeSheetToken: number = 0
  private manualSeq: number = 0
  private manualQueue: Promise<void> = Promise.resolve()
  private reopening: boolean = false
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
      this.syncHost()
    }
    UiServices.hardwareChanged = () => this.checkHardware()
    this.settings = UiServices.actions?.settings() ?? defaults()
    this.catalog = UiServices.actions?.catalog() ?? []
    this.loadFailed = this.catalog.length === 0
    this.loadSettings()
    this.loadManual()
    this.syncStatusBar()
    this.refresh()
  }

  private newDraft(variant?: FilamentVariant, eco?: Eco, record?: SpoolRecord, targetSpoolId?: string): WriteDraft {
    const draft = variant ? writeDraftFor(variant, eco ?? this.writeSettings.selectedEcosystemId, record) : new WriteDraft()
    if (targetSpoolId !== undefined) draft.targetSpoolId = targetSpoolId
    draft.mediaUnknown = this.unreadableSettings
    draft.settingsFailed = this.settingsFailed
    return draft
  }

  private async loadSettings(): Promise<void> {
    this.loadingSettings = true
    try {
      const context = this.getUIContext().getHostContext()
      if (!context) throw new Error('Context unavailable')
      this.preferencesStore = new HarmonyPreferencesSettingsStore(context)
      const wasUnreadable = this.unreadableSettings
      this.settings = await displaySettings(this.settings, this.preferencesStore)
      this.writeSettings = writeSettingsFor(this.settings)
      this.unreadableSettings = false
      if (wasUnreadable && this.selection && !this.session.isActive) {
        this.draft = this.newDraft(this.selection, this.writeSettings.selectedEcosystemId)
      }
    } catch {
      this.unreadableSettings = true
    } finally {
      this.loadingSettings = false
    }
    this.draft.mediaUnknown = this.unreadableSettings
    if (this.session.isActive) this.resumeSession(true)
  }

  private loadManual(): void {
    try {
      const hostContext = this.getUIContext().getHostContext()
      if (hostContext) {
        this.store = preferences.getPreferencesSync(hostContext, { name: 'spool_manual_records' })
        const rows = this.store.getSync('manual', []) as string[]
        if (!Array.isArray(rows) || rows.some((item: string) => typeof item !== 'string')) {
          throw new Error('Invalid manual record list')
        }
        const parsedRows = parseManualSpoolRows(rows, this.catalog)
        this.manualRecords = parsedRows.records
        this.manualPreservedRaw = parsedRows.preservedRaw
        this.manualLoadFailed = false
        this.manualCorrupt = parsedRows.preservedRaw.length > 0
        if (this.manualCorrupt) this.storageError = true
        else if (!this.ledgerFailed) this.storageError = false
      }
    } catch {
      this.manualLoadFailed = true
      this.manualCorrupt = false
    }
    this.manualReady = !!this.store && !this.manualLoadFailed
  }

  onPageShow(): void {
    UiServices.actions?.resumeForeground()
    this.checkHardware()
    this.foreground = true
    this.syncStatusBar()
  }

  onPageHide(): void {
    this.foreground = false
    UiServices.actions?.pauseForBackground()
  }

  @Monitor('session.revision')
  onStorageChanged(): void { this.refresh() }

  private inlineCatalog(): boolean {
    return this.tab === 1 && this.catalogSplit && resolveModalHost(this.layout.metrics) !== 'hoverLower' &&
      (!this.session.isActive || (this.session.ownerTab === 1 && !!this.selection))
  }

  private syncNativeSheetToken(): void {
    const showingNative = this.showPanel && !this.customHost()
    if (showingNative) {
      if (this.activeNativeSheetToken === 0) {
        this.sheetPresentationToken++
        this.activeNativeSheetToken = this.sheetPresentationToken
      }
    } else if (this.activeNativeSheetToken !== 0) {
      this.sheetPresentationToken++
      this.activeNativeSheetToken = 0
    }
  }

  private syncHost(): void {
    const hover = resolveModalHost(this.layout.metrics) === 'hoverLower'
    if (this.tab === 1 && this.selectionTab === 1 && this.selection &&
      (!this.showPanel || this.panel === SpoolPanelKind.Spool)) {
      const handoff = this.session.ownerTab === 1 && this.session.isActive && this.session.presentation === 'inline'
      const host = catalogPresentation(this.catalogSplit, hover, handoff, this.showPanel)
      if (host !== 'none') this.panel = SpoolPanelKind.Spool
      this.showPanel = host === 'sheet' || host === 'hoverLower'
      this.syncNativeSheetToken()
      UiServices.actions?.present(host)
      return
    }
    this.syncNativeSheetToken()
    UiServices.actions?.present(!this.showPanel ? 'none' : hover ? 'hoverLower' : 'sheet')
  }

  private setPanel(open: boolean): void {
    if (!open) this.choosingForWrite = false
    this.showPanel = open
    this.syncHost()
  }

  // Synchronous Tabs veto, followed by one deferred navigation after the reader drains.
  private canRoute(retry: () => void): boolean {
    if (this.draft.saving || this.navigating) return false
    const s = this.session
    if (s.canLeaveTab) return true
    if (s.phase === Phase.CommittingRf || s.phase === Phase.ReconcilingLedger ||
      s.managePhase === ManagePhase.CommittingRf || s.managePhase === ManagePhase.Verifying) return false
    const port = UiServices.actions
    if (!port || !s.readerOwner) return false
    this.navigating = true
    const wait = s.readerOwner === 'write' ? port.cancelTap(s.operationId, s.tapEpoch) :
      s.readerOwner === 'manage' ? port.cancelManage(s.tapEpoch) : port.cancelInspector(s.tapEpoch)
    wait.then(() => {
      this.navigating = false
      if (this.foreground && s.canLeaveTab) retry()
    })
    return false
  }

  private dismiss(): boolean {
    if (!this.canRoute(() => this.dismiss()) || !this.session.canDismissHost) return false
    if (this.choosingForWrite && this.panel === SpoolPanelKind.Ecosystems) {
      this.choosingForWrite = false
      this.panel = SpoolPanelKind.Spool
      this.setPanel(true)
      return false
    }
    if (this.panel === SpoolPanelKind.Spool && this.returnToMatches && !this.session.isActive &&
      this.session.phase === Phase.Idle) {
      this.returnToMatches = false
      this.panel = SpoolPanelKind.Matches
      return false
    }
    this.returnToMatches = false
    this.setPanel(false)
    return true
  }

  private openSettings(): void {
    if (!this.canRoute(() => this.openSettings()) || !this.session.canEdit) return
    this.choosingForWrite = false
    this.returnToMatches = false
    this.setPanel(false)
    this.configuring = true
    this.syncStatusBar()
  }

  onBackPress(): boolean {
    if (!this.canRoute(() => this.onBackPress())) return true
    if (this.showPanel) {
      this.dismiss()
      return true
    }
    if (this.snapMore) {
      this.snapMore = false
      return true
    }
    if (this.configuring) {
      if (this.settingsRoute.back()) return true
      this.configuring = false
      this.syncStatusBar()
      return true
    }
    if (this.tab === 3 && this.ledgerBrowse.detail && !this.studio.ledger.split) {
      this.ledgerBrowse.detail = false
      return true
    }
    if (this.tab === 3 && this.ledgerBrowse.filtering) {
      this.ledgerBrowse.filtering = false
      return true
    }
    if (this.tab === 1 && this.catalogFilters.expanded) {
      this.catalogFilters.expanded = false
      return true
    }
    return false
  }

  private syncStatusBar(): void {
    // Always follow the system Light / OLED Dark theme consistently across all tabs.
    UiServices.setStatusBarDarkContent?.(true)
  }

  private variantMap(): Map<string, FilamentVariant> {
    const map = new Map<string, FilamentVariant>()
    for (const v of this.catalog) {
      map.set(v.id, v)
    }
    return map
  }

  private nearby(item: FilamentVariant): FilamentVariant | undefined {
    const id = item.closestWritableVariantId ?? ''
    const v = this.variantMap().get(id)
    return closestAvailable(item, v, this.capacities.get(id)) ? v : undefined
  }

  private checkHardware(): void {
    this.hardware = UiServices.actions?.hardware() ?? HardwareState.Unknown
    const runtimeSettings = UiServices.actions?.settings()
    if (runtimeSettings && this.settings.unsupportedMifareHardware !== runtimeSettings.unsupportedMifareHardware) {
      const unsupported = runtimeSettings.unsupportedMifareHardware
      this.settings = cloneSettings(this.settings, { unsupportedMifareHardware: unsupported })
      this.writeSettings = cloneSettings(this.writeSettings, { unsupportedMifareHardware: unsupported })
      if (this.settings.cuidAccessMode === 'FULL_LOCK_07878F') {
        this.saveSettings()
      }
    }
  }

  private async refresh(): Promise<void> {
    const version = ++this.refreshVersion
    this.ledgerLoading = true
    const port = UiServices.actions
    try {
      if (!port) throw new Error('Ledger unavailable')
      const scanned = await port.ledger()
      if (version !== this.refreshVersion) return
      this.scanned = scanned
      this.ledgerFailed = false
    } catch {
      if (version !== this.refreshVersion) return
      this.ledgerFailed = true
    }
    this.records = this.manualRecords.concat(this.scanned)
    this.ledgerLoading = false
    this.checkHardware()
    try {
      const cap = await port?.capacities?.()
      if (version === this.refreshVersion) this.capacities = cap ?? new Map<string, VariantCapacity>()
    } catch {
      if (version === this.refreshVersion) this.capacities = new Map<string, VariantCapacity>()
    }
  }

  private saveSettings(): void {
    if (this.unreadableSettings) return
    const next = this.settings
    this.settingsQueue = this.settingsQueue.then(async () => {
      try {
        const port = UiServices.actions
        if (!port || !this.preferencesStore) throw new Error('Settings unavailable')
        await persistSettings(next, port, this.preferencesStore)
        if (this.settings === next) this.settingsFailed = false
      } catch {
        if (this.settings === next) this.settingsFailed = true
      }
      this.draft.settingsFailed = this.settingsFailed
    })
  }

  private enqueueManual(work: () => Promise<boolean>): Promise<boolean> {
    const run = this.manualQueue.then(work, work)
    this.manualQueue = run.then(() => {}, () => {})
    return run
  }

  private serializedManual(records: SpoolRecord[]): string[] {
    return records.map((r: SpoolRecord) => JSON.stringify(r)).concat(this.manualPreservedRaw)
  }

  private async persistManual(next: SpoolRecord[]): Promise<boolean> {
    if (!this.store || this.manualLoadFailed) {
      this.storageError = true
      return false
    }
    const prev = this.manualRecords
    try {
      this.store.putSync('manual', this.serializedManual(next))
      await this.store.flush()
      this.manualRecords = next
      this.manualCorrupt = this.manualPreservedRaw.length > 0
      return true
    } catch {
      this.manualRecords = prev
      try {
        this.store.putSync('manual', this.serializedManual(prev))
      } catch {
        // Best-effort Preferences cache rollback.
      }
      this.storageError = true
      return false
    }
  }

  private async markEmpty(record: SpoolRecord): Promise<void> {
    const hasPendingRecovery = record.hasPendingWipe === true || record.hasPendingRollback === true ||
      !!UiServices.actions?.hasPendingWipeForSpool?.(record.spoolId) ||
      !!UiServices.actions?.hasPendingRollbackForSpool?.(record.spoolId)
    if (this.session.isLocked || this.draft.saving || record.pendingUids || hasPendingRecovery || record.status !== 'ACTIVE' ||
      !this.records.some((r: SpoolRecord) => r.spoolId === record.spoolId && !r.pendingUids &&
        !r.hasPendingWipe && !r.hasPendingRollback && r.status === 'ACTIVE')) return
    this.draft.saving = true
    this.storageError = this.manualCorrupt
    try {
      if (record.spoolId.startsWith('manual-')) {
        await this.enqueueManual(async () => {
          const next = this.manualRecords.map((r: SpoolRecord) => {
            if (r.spoolId !== record.spoolId) return r
            const empty = JSON.parse(JSON.stringify(r)) as SpoolRecord
            empty.status = 'EMPTY'
            empty.emptiedAt = Date.now()
            empty.remainingWeightG = 0
            return empty
          })
          return this.persistManual(next)
        })
      } else if (!await UiServices.actions?.markEmpty(record.spoolId)) {
        this.storageError = true
      }
      await this.refresh()
    } catch {
      this.storageError = true
    } finally {
      this.draft.saving = false
    }
  }

  private async updateRecordNote(record: SpoolRecord, note: string): Promise<boolean> {
    if (this.session.isLocked || this.draft.saving) return false
    this.storageError = this.manualCorrupt
    const clean = note.trim().length > 0 ? note.trim() : null
    try {
      if (record.spoolId.startsWith('manual-')) {
        const saved = await this.enqueueManual(async () => {
          if (!this.manualRecords.some((r: SpoolRecord) => r.spoolId === record.spoolId)) return false
          const next = this.manualRecords.map((r: SpoolRecord) => {
            if (r.spoolId !== record.spoolId) return r
            const updated = JSON.parse(JSON.stringify(r)) as SpoolRecord
            updated.note = clean
            return updated
          })
          return this.persistManual(next)
        })
        if (!saved) return false
      } else {
        const updated = await UiServices.actions?.updateNote?.(record.spoolId, clean)
        if (!updated) {
          this.storageError = true
          return false
        }
      }
      await this.refresh()
      return true
    } catch {
      this.storageError = true
      return false
    }
  }

  private async addRecord(weight: number, remaining: number): Promise<boolean> {
    const item = this.selection
    if (!item || !this.store || this.manualLoadFailed) {
      this.storageError = true
      return false
    }
    if (this.draft.saving || !this.session.canEdit || this.session.phase !== Phase.Idle ||
      this.selectionTab !== this.tab || !this.foreground) return false
    this.draft.saving = true
    this.draft.manualFailed = false
    this.storageError = this.manualCorrupt
    const record: SpoolRecord = {
      spoolId: 'manual-' + Date.now() + '-' + (++this.manualSeq),
      protocolId: this.writeSettings.selectedEcosystemId,
      variantId: item.id,
      material: item.material,
      category: item.category,
      createdAt: Date.now(),
      emptiedAt: null,
      note: null,
      status: 'ACTIVE',
      accessMode: '',
      colorHex: item.primaryRgbaHex,
      spoolWeightG: weight,
      remainingWeightG: this.writeSettings.selectedEcosystemId === Eco.OPEN_PRINT_TAG ? remaining : undefined,
      tagCount: 0
    }
    try {
      const ok = await this.enqueueManual(() => this.persistManual([record].concat(this.manualRecords)))
      if (!ok) {
        this.draft.manualFailed = true
        return false
      }
      await this.refresh()
    } finally {
      this.draft.saving = false
    }
    this.ledgerBrowse.showNew(record.spoolId)
    this.switchTab(3)
    return true
  }

  private async retryCatalogLoad(): Promise<void> {
    if (this.reopening) return
    if (!UiServices.actions && UiServices.reopenRuntime) {
      this.reopening = true
      try {
        await UiServices.reopenRuntime()
      } catch {
        // Leave loadFailed = true so user can retry again.
      } finally {
        this.reopening = false
      }
    }
    const actions = UiServices.actions
    if (actions) {
      this.session = actions.session
      if (!this.unreadableSettings) {
        this.settings = actions.settings()
        this.writeSettings = writeSettingsFor(this.settings)
      }
    }
    const loaded = actions?.catalog() ?? []
    this.catalog = loaded
    this.loadFailed = loaded.length === 0
    if (!this.loadFailed) {
      this.loadSettings()
      this.refresh()
    }
  }

  private switchTab(index: number): void {
    if (!this.canRoute(() => this.switchTab(index))) return
    this.choosingForWrite = false
    this.returnToMatches = false
    this.setPanel(false)
    this.tab = index
    this.tabs.changeIndex(index)
    this.onTabActivated(index)
  }

  private choose(forWrite: boolean = false): void {
    if (!this.canRoute(() => this.choose(forWrite)) || !this.session.canSwitchSelection) return
    if (this.unreadableSettings) {
      this.choosingForWrite = false
      this.openSettings()
      return
    }
    this.choosingForWrite = forWrite
    this.panel = SpoolPanelKind.Ecosystems
    this.setPanel(true)
  }

  private confirmAction(message: Resource, accept: () => void): void {
    if (!this.session.canEdit || this.draft.saving) return
    this.confirmation = message
    this.accept = accept
    this.panel = SpoolPanelKind.Confirmation
    this.setPanel(true)
  }

  private resumeSession(restoring: boolean = false): void {
    const p = this.session.params
    // A recovered receipt must be visible even while navigation is locked for reconciliation.
    if (!this.session.isActive || (!restoring && !this.canRoute(() => this.resumeSession()))) return
    this.choosingForWrite = false
    if (!p) {
      this.selection = undefined
      this.draft = this.newDraft()
      this.panel = SpoolPanelKind.Spool
      this.setPanel(true)
      return
    }
    this.selection = this.catalog.find((v: FilamentVariant) => v.id === p.variantId)
    this.selectionTab = p.sourceTab
    this.activatedTab = p.sourceTab
    this.tab = p.sourceTab
    this.tabs.changeIndex(p.sourceTab)
    this.writeSettings = cloneSettings(this.settings, {
      selectedEcosystemId: p.ecosystemId, tagType: p.tagType, cuidAccessMode: p.cuidAccessMode
    })
    const next = new WriteDraft()
    next.weight = p.spoolWeightG
    next.remaining = p.remainingWeightG ?? p.spoolWeightG
    next.count = p.dualTag ? 2 : 1
    next.targetSpoolId = p.targetSpoolId
    next.mediaUnknown = this.unreadableSettings
    next.settingsFailed = this.settingsFailed
    this.draft = next
    this.panel = SpoolPanelKind.Spool
    this.setPanel(true)
    this.syncStatusBar()
  }

  private browse(variant?: FilamentVariant, record?: SpoolRecord): void {
    if (!this.session.canSwitchSelection || this.draft.saving || record?.pendingUids) return
    UiServices.actions?.resetDraft()
    this.selectionTab = this.tab
    this.selection = variant
    this.writeSettings = writeSettingsFor(this.settings, record)
    this.draft = this.newDraft(variant, this.writeSettings.selectedEcosystemId, record)
    if (this.tab === 1) this.syncHost()
  }

  private pick(variant: FilamentVariant, record?: SpoolRecord): void {
    if (!this.session.canSwitchSelection || this.draft.saving || record?.pendingUids) return
    if (this.panel !== SpoolPanelKind.Spool) this.returnToMatches = this.showPanel && this.panel === SpoolPanelKind.Matches
    this.browse(variant, record)
    this.panel = SpoolPanelKind.Spool
    this.setPanel(true)
  }

  private async submit(confirmedUid?: string): Promise<void> {
    const variant = this.selection
    const draft = this.draft
    const session = this.session
    const settings = this.writeSettings
    const eco = settings.selectedEcosystemId
    if (!this.foreground || !variant || this.selectionTab !== this.tab || !session.canStartTap || draft.saving ||
      (this.unreadableSettings && !session.isActive) || !canSubmitPhase(session.phase, session.overwriteUid, confirmedUid) ||
      writeBlock(settings, this.hardware, variant, this.capacities.get(variant.id), draft.count, session.isActive) !== 'none' ||
      session.completedSides >= draft.count || !canAllocate(eco, variant, draft.count, this.capacities.get(variant.id),
        session.isActive)) return
    this.returnToMatches = false
    const result = await UiServices.actions?.write({
      sourceTab: this.tab, targetSpoolId: draft.targetSpoolId,
      confirmedUid: confirmedUid, settings: settings, variant: variant, dualTagCount: draft.count,
      tagIndex: session.completedSides + 1, previousUid: session.firstUid, customWeightG: draft.weight,
      remainingWeightG: eco === Eco.OPEN_PRINT_TAG ? draft.remaining : undefined
    })
    if (result?.status === WriteStatus.Success && settings.soundEnabled) playConfirmation().catch(() => {})
  }

  private closeWorkbench(): void {
    if (this.inlineCatalog()) {
      if (this.session.canEdit) {
        UiServices.actions?.resetDraft()
        if (this.selection) this.draft = this.newDraft(this.selection, this.writeSettings.selectedEcosystemId)
      }
    } else this.dismiss()
  }

  private intents: WriteIntents = {
    startWrite: () => this.submit(),
    confirmOverwrite: (uid: string) => this.submit(uid),
    cancelTap: () => UiServices.actions?.cancelTap(this.session.operationId, this.session.tapEpoch),
    abandonSession: async () => {
      const id = this.session.sessionId
      if (this.draft.saving || !this.session.canLeaveTab) return
      this.draft.saving = true
      try {
        this.draft.endingFailed = !await UiServices.actions?.abandonSession(id)
      } catch {
        this.draft.endingFailed = true
      } finally {
        this.draft.saving = false
      }
      if (!this.draft.endingFailed) {
        this.refresh()
        if (this.session.isActive && this.session.sessionId !== id) this.resumeSession()
        else if (!this.session.isActive) this.closeWorkbench()
      }
    },
    saveManual: () => this.addRecord(this.draft.weight, this.draft.remaining),
    updateDraft: (weight: number, remaining: number, count: number) => {
      if (!this.session.canEdit || this.draft.saving) return
      this.draft.weight = weight
      this.draft.remaining = remaining
      this.draft.count = count
    },
    chooseEcosystem: () => {
      this.choose(this.inlineCatalog() || (this.showPanel && this.panel === SpoolPanelKind.Spool))
    },
    openSettings: () => this.openSettings(),
    updateSettings: (next: AppSettings) => {
      if (!this.session.canEdit || this.draft.saving) return
      this.writeSettings = next
      this.settings = cloneSettings(next, { selectedEcosystemId: this.settings.selectedEcosystemId,
        unsupportedMifareHardware: this.settings.unsupportedMifareHardware })
      this.saveSettings()
    },
    closest: (variant: FilamentVariant) => {
      if (!this.selection || !closestAvailable(this.selection, variant, this.capacities.get(variant.id)) ||
        !this.session.canSwitchSelection || this.draft.saving) return
      const target = this.draft.targetSpoolId
      if (this.tab === 1) this.catalogFilters.clear()
      this.selection = variant
      this.draft = this.newDraft(variant, this.writeSettings.selectedEcosystemId, undefined, target)
    },
    close: () => this.closeWorkbench(),
    refresh: () => this.refresh()
  }

  @Builder
  sheet() {
    if (this.panel === SpoolPanelKind.Device) {
      DevicePanel({ state: hardwareStatus(this.hardware, this.settings.selectedEcosystemId),
        colorOnly: this.deviceColorOnly, combined: this.deviceCombined, close: () => this.dismiss(),
        settings: () => this.openSettings(), choose: () => {
          this.choosingForWrite = false
          this.choose()
        }, manual: () => this.switchTab(1),
        retry: () => { this.checkHardware(); this.dismiss() } })
    } else if (this.panel === SpoolPanelKind.Confirmation) {
      SheetPanel({ title: $r('app.string.confirm'), close: () => this.dismiss() }) {
        Text(this.confirmation).fontColor(D.ink)
        Button($r('app.string.confirm')).height(48).width('100%').fontColor(D.dangerOn).backgroundColor(D.danger)
          .onClick(() => {
            const accept = this.accept
            if (this.dismiss() && this.session.canEdit && this.foreground) accept()
          })
        Button($r('app.string.cancel')).height(48).width('100%').fontColor(D.ink).backgroundColor(D.card).onClick(() => this.dismiss())
      }
    } else if (this.panel === SpoolPanelKind.Ecosystems) {
      EcosystemPickerSheet({
        forWrite: this.choosingForWrite, hardware: this.hardware,
        active: this.choosingForWrite ? this.writeSettings.selectedEcosystemId : this.settings.selectedEcosystemId,
        close: () => this.dismiss(),
        select: (eco: Eco) => {
          if (!this.session.canSwitchSelection || this.draft.saving) return
          if (this.choosingForWrite && this.selection) {
            this.writeSettings = cloneSettings(this.writeSettings, { selectedEcosystemId: eco })
            const target = this.draft.targetSpoolId
            this.draft = this.newDraft(this.selection, eco, this.records.find((r: SpoolRecord) => r.spoolId === target), target)
            this.dismiss()
            return
          }
          this.settings = cloneSettings(this.settings, { selectedEcosystemId: eco })
          if (this.selectionTab === 1 && this.selection) {
            this.writeSettings = writeSettingsFor(this.settings)
            this.draft = this.newDraft(this.selection, eco)
          }
          this.saveSettings()
          this.setPanel(false)
        }
      })
    } else if (this.panel === SpoolPanelKind.Matches) {
      CandidateSheet({
        payload: this.frozenPayload,
        initialMaterial: this.candidateMaterial,
        rememberMaterial: (material: string) => { this.candidateMaterial = material },
        initialOffset: this.candidateScroll,
        rememberOffset: (y: number) => { this.candidateScroll = y },
        pick: (v: FilamentVariant) => this.pick(v),
        manual: () => this.switchTab(1),
        close: () => this.dismiss()
      })
    } else if (!this.selection && this.session.isActive) {
      SheetPanel({ title: $r('app.string.write_safety_stop'), close: () => this.dismiss() }) {
        if (this.session.params) {
          Text($r('app.string.write_missing_variant')).fontColor(D.dangerText)
        }
        SessionStage({
          session: this.session,
          draft: this.draft,
          intents: this.intents,
          ready: (this.session.phase === Phase.AwaitingRollbackRecovery || !!this.session.rollbackRecoveryUid) &&
            hardwareStatus(this.hardware, this.session.params?.ecosystemId ?? Eco.AMS_COMPATIBLE) === HardwareState.Ready,
          hardwareState: hardwareStatus(this.hardware, this.session.params?.ecosystemId ?? Eco.AMS_COMPATIBLE),
          variantId: this.session.params?.variantId ?? ''
        })
      }
    } else if (this.selection) {
      TapWriteSheet({
        manualReady: this.manualReady,
        variant: this.selection,
        settings: this.writeSettings,
        intents: this.intents, session: this.session, draft: this.draft, hardware: this.hardware,
        capacity: this.selection ? this.capacities.get(this.selection.id) : undefined,
        closest: this.selection ? this.nearby(this.selection) : undefined
      })
    }
  }

  @Computed
  get studio(): StudioLayout {
    return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale)
  }

  private owner(): StatusOwner {
    return statusOwner({ tab: this.tab, hardware: this.hardware, ecosystem: this.settings.selectedEcosystemId,
      activeSession: this.session.isActive, modal: this.showPanel,
      workbench: this.inlineCatalog() && this.selectionTab === 1 && !!this.selection })
  }

  private resumeLabel(): ResourceStr {
    if (this.owner() !== 'resume') return ''
    if (this.session.phase === Phase.AwaitingSideTwo) return $r('app.string.resume_second')
    if (this.session.phase === Phase.AwaitingRetapSameTag) return $r('app.string.resume_retap')
    if (this.session.phase === Phase.AwaitingRollbackRecovery || !!this.session.rollbackRecoveryUid) {
      return $r('app.string.write_rollback_recovery_action')
    }
    return $r('app.string.resume_session')
  }

  private device(combined: boolean, colorOnly: boolean): void {
    if (this.session.isActive || !this.canRoute(() => this.device(combined, colorOnly))) return
    this.snapMore = false
    this.deviceCombined = combined
    this.deviceColorOnly = colorOnly
    this.panel = SpoolPanelKind.Device
    this.setPanel(true)
  }

  private dismissNativeSheet(): boolean {
    if (!this.showPanel || this.customHost() || !this.session.canDismissHost || this.draft.saving) return false
    return this.dismiss()
  }

  private nativeDisappearCallback(): () => void {
    const token = this.sheetPresentationToken
    return () => this.reconcileSheetDisappear(token)
  }

  private reconcileSheetDisappear(token: number): void {
    if (token === 0 || token !== this.activeNativeSheetToken) return
    if (this.showPanel && !this.customHost() && this.session.canDismissHost && !this.draft.saving) {
      this.choosingForWrite = false
      this.returnToMatches = false
      this.setPanel(false)
    }
  }

  private customHost(): boolean {
    return !!this.studio.hover || this.studio.mode === 'SmallSquare' || this.studio.mode === 'ShortLandscape'
  }

  @Builder
  structuredHeaderBar(title: Resource) {
    StudioHeader({ title: title, ecosystem: this.settings.selectedEcosystemId,
      available: this.studio.content.width - this.studio.margin * 2, headerHeight: this.studio.header,
      handoff: this.inlineCatalog() && this.selectionTab === 1 && !!this.selection,
      workbenchLocked: this.session.isActive && this.owner() === 'workbench',
      state: hardwareStatus(this.hardware, this.settings.selectedEcosystemId), showStatus: this.owner() === 'header',
      resumeLabel: this.resumeLabel(), resume: () => this.resumeSession(), device: (combined: boolean) => this.device(combined, false),
      choose: () => this.choose(), settings: () => this.openSettings() })
      .padding({ top: this.layout.safeTopVp,
        left: this.studio.margin + this.layout.safeLeftVp, right: this.studio.margin + this.layout.safeRightVp })
  }

  private onTabActivated(index: number): void {
    if (this.activatedTab === index && this.tab === index) return
    this.activatedTab = index
    this.snapMore = false
    this.tab = index
    this.syncHost()
    this.syncStatusBar()
    this.checkHardware()
    if (index === 3 || index === 1) {
      this.refresh()
    }
  }

  @Builder
  tabLabel(index: number, icon: Glyph, label: Resource) {
    StudioTabItem({
      icon: icon,
      label: label,
      selected: index === this.tab,
      horizontal: resolveNavigationMode(this.layout.metrics) === 'horizontal',
      rail: this.studio.rail > 0,
      barHeightVp: this.studio.bar,
      safeBottomVp: this.layout.safeBottomVp,
      smallSquare: this.studio.mode === 'SmallSquare'
    })
  }

  @Builder
  tabBody() {
    Tabs({
      barPosition: useSideRailTabs(this.layout.metrics) ? BarPosition.Start : BarPosition.End,
      controller: this.tabs,
      index: this.tab
    }) {
      TabContent() {
        SnapTab({
          active: this.foreground && this.tab === 0 && !this.configuring,
          paused: this.showPanel, resumeLabel: this.resumeLabel(), resume: () => this.resumeSession(),
          device: (colorOnly: boolean) => this.device(false, colorOnly),
          more: this.snapMore, setMore: (open: boolean) => { this.snapMore = open },
          ecosystem: this.settings.selectedEcosystemId,
          hardware: this.hardware,
          manual: () => this.switchTab(1),
          chooseEcosystem: () => this.choose(),
          openSettings: () => this.openSettings(),
          quickWrite: (v: FilamentVariant) => this.pick(v),
          matches: (payload: SnapFrozenPayload) => {
            if (!this.session.canSwitchSelection || this.draft.saving) return
            this.candidateMaterial = ''
            this.candidateScroll = 0
            this.frozenPayload = payload
            this.panel = SpoolPanelKind.Matches
            this.setPanel(true)
          }
        })
      }.tabBar(this.tabLabel(0, Glyph.Snap, $r('app.string.tab_snap')))

      TabContent() {
        Column() {
          this.structuredHeaderBar($r('app.string.page_title_catalog'))
          if (this.loadFailed) {
            Column({ space: 12 }) {
              Text($r('app.string.catalog_missing')).fontColor(D.dangerText).fontSize(D.body)
              Button($r('app.string.catalog_reload')).height(48).backgroundColor(D.brand).fontColor(D.brandOn)
                .onClick(() => this.retryCatalogLoad())
            }.width('100%').layoutWeight(1).justifyContent(FlexAlign.Center).padding(16)
          } else {
            CatalogTab({
              manualReady: this.manualReady, filters: this.catalogFilters,
              active: this.tab === 1, settings: this.writeSettings, draft: this.draft, session: this.session,
              hardware: this.hardware, intents: this.intents,
              selected: this.selectionTab === 1 ? this.selection : undefined,
              browse: (v?: FilamentVariant) => { if (this.tab === 1 && !this.showPanel) this.browse(v) },
              splitChanged: (split: boolean) => {
                this.catalogSplit = split
                this.syncHost()
              },
              catalog: this.catalog,
              ecosystem: this.settings.selectedEcosystemId,
              capacities: this.capacities,
              pick: (v: FilamentVariant) => this.pick(v)
            }).layoutWeight(1)
          }
        }.width('100%').height('100%').backgroundColor(D.canvas)
      }.tabBar(this.tabLabel(1, Glyph.Colors, $r('app.string.tab_catalog')))

      TabContent() {
        Column() {
          this.structuredHeaderBar($r('app.string.page_title_inspector'))
          InspectorTab({
            mediaReady: !this.unreadableSettings,
            session: this.session,
            locked: this.session.isActive,
            choose: () => this.choose(),
            openCatalog: () => this.switchTab(1),
            confirmRecovery: (message: Resource, accept: () => void) => this.confirmAction(message, accept),
            settings: this.settings,
            ecosystem: this.settings.selectedEcosystemId,
            catalog: this.catalog,
            active: this.tab === 2,
            foreground: this.foreground,
            modalOpen: this.showPanel,
            configuring: this.configuring,
            hardware: this.hardware,
            refresh: () => this.refresh(),
            cloneVariant: (v: FilamentVariant) => this.pick(v)
          }).layoutWeight(1)
        }.width('100%').height('100%').backgroundColor(D.canvas)
      }.tabBar(this.tabLabel(2, Glyph.Nfc, $r('app.string.tab_inspector')))

      TabContent() {
        Column() {
          this.structuredHeaderBar($r('app.string.page_title_ledger'))
          if (this.storageError) {
            Text($r('app.string.storage_error'))
              .fontColor(D.dangerText)
              .fontSize(13)
              .padding({ left: 16, right: 16, bottom: 6 })
          }
          LedgerTab({
            records: this.records, notes: this.notes, loadFailed: this.ledgerFailed || !this.manualReady || this.manualCorrupt,
            browse: this.ledgerBrowse, hardware: this.hardware, loading: this.ledgerLoading,
            snap: () => this.switchTab(0), openCatalog: () => this.switchTab(1),
            retry: () => {
              this.loadManual()
              this.refresh()
            },
            catalog: this.catalog,
            locked: this.session.isLocked || this.draft.saving,
            confirmEmpty: (r: SpoolRecord) => this.confirmAction(r.spoolId.startsWith('manual-') ?
              $r('app.string.ledger_mark_manual') : $r('app.string.ledger_reclaim'), () => this.markEmpty(r)),
            editNote: (r: SpoolRecord, note: string) => this.updateRecordNote(r, note),
            writeAgain: (v: FilamentVariant, r: SpoolRecord) => this.pick(v, r)
          }).layoutWeight(1)
        }.width('100%').height('100%').backgroundColor(D.canvas)
      }.tabBar(this.tabLabel(3, Glyph.Archive, $r('app.string.tab_ledger')))
    }
    .vertical(useSideRailTabs(this.layout.metrics))
    .barWidth(this.studio.rail ? this.studio.rail : '100%')
    .barHeight(useSideRailTabs(this.layout.metrics) ? '100%' : this.studio.bar + this.layout.safeBottomVp)
    .barOverlap(false)
    .barBackgroundColor(D.card)
    .barBackgroundBlurStyle(BlurStyle.NONE)
    .animationDuration(0)
    .scrollable(false)
    .layoutWeight(1)
    .width('100%')
    .height('100%')
    .onContentWillChange((_from: number, to: number) => this.canRoute(() => this.switchTab(to)))
    .onAnimationStart((_from: number, target: number) => {
      if (this.tab !== target) {
        this.onTabActivated(target)
      }
    })
    .onChange((index: number) => {
      this.onTabActivated(index)
    })
  }

  build() {
    Stack() {
      Navigation() {
        if (this.loadingSettings) {
          Column() {
            LoadingProgress().width(48).height(48)
          }.width('100%').height('100%').justifyContent(FlexAlign.Center).backgroundColor(D.canvas)
        } else {
          Stack() {
            Column() {
              this.tabBody()
            }.width('100%').height('100%')
              .visibility(this.configuring ? Visibility.None : Visibility.Visible)
              .enabled(!this.configuring)
              .accessibilityLevel(this.configuring ? 'no-hide-descendants' : 'auto')
            if (this.configuring) {
              SettingsPage({
                route: this.settingsRoute, saveFailed: this.settingsFailed, readFailed: this.unreadableSettings,
                retry: () => { if (this.unreadableSettings) this.loadSettings(); else this.saveSettings() },
                settings: this.settings,
                onUpdateSettings: (next: AppSettings) => {
                  this.settings = next
                  if (this.selectionTab === 1 && this.session.canEdit) {
                    this.writeSettings = cloneSettings(next, { selectedEcosystemId: this.writeSettings.selectedEcosystemId })
                  }
                  this.saveSettings()
                },
                back: () => {
                  this.configuring = false
                  this.syncStatusBar()
                },
                choose: () => this.choose()
              })
            }
          }.width('100%').height('100%')
        }
      }
      .enabled(!this.showPanel || !this.customHost())
      .accessibilityLevel(this.showPanel && this.customHost() ? 'no-hide-descendants' : 'auto')
      .mode(NavigationMode.Stack)
      .hideTitleBar(true)
      .backgroundColor(D.canvas)
      if (this.showPanel && this.customHost()) {
        HoverSheetHost({ dismiss: () => { this.dismiss() } }) { this.sheet() }
      }
    }
    .width('100%')
    .height('100%')
    .bindSheet(this.showPanel && !this.customHost(), this.sheet(),
      sheetOptions(this.layout.metrics, () => this.dismissNativeSheet(),
        !this.session.canDismissHost || this.draft.saving, this.panel === SpoolPanelKind.Matches,
        this.nativeDisappearCallback()))
  }
}
