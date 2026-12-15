// SPDX-License-Identifier: GPL-3.0-or-later
import { preferences } from '@kit.ArkData'
import { HarmonyDesignTokens as D, sheetOptions } from '../theme/HarmonyDesignTokens'
import { catalogPresentation, WritePhase as Phase, WriteSessionView } from '../app/WriteSession'
import { barHeight, pageHorizontalMargin, resolveModalHost, resolveNavigationMode, useSideRailTabs } from '../theme/BreakpointSystem'
import type { WindowLayoutMetrics } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { LedgerNotes, WriteIntents, writeDraftFor, writeSettingsFor, canAllocate, WriteStatus, WriteDraft, AppSettings, cloneSettings, defaults, FilamentVariant, HardwareState, PrinterEcosystem as Eco,
  SpoolRecord, UiServices, VariantCapacity } from '../components/UiModels'
import { protocol } from '../components/Ecosystems'
import { OcrStatus } from '../vision/CoreVisionOcrService'
import { SnapFrozenPayload, SnapTab } from '../components/SnapTab'
import { CatalogTab } from '../components/CatalogTab'
import { InspectorTab } from '../components/InspectorTab'
import { LedgerTab } from '../components/LedgerTab'
import { EcosystemPickerSheet } from '../components/EcosystemPickerSheet'
import { CandidateSheet } from '../components/CandidateSheet'
import { playConfirmation } from '../components/WriteFeedback'
import { TapWriteSheet } from '../components/TapWriteSheet'
import { NfcHardwareGuardBanner } from '../components/NfcHardwareGuardBanner'
import { CircularIconBtn, HoverSheetHost, SheetPanel } from '../components/Shared'
import { SettingsPage } from './SettingsPage'

enum SpoolPanelKind { Ecosystems, Matches, Spool, Confirmation }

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
  private navigating: boolean = false
  @Local private panel: SpoolPanelKind = SpoolPanelKind.Ecosystems
  @Local private loadFailed: boolean = false
  @Local private ledgerFailed: boolean = false
  @Local private notes: LedgerNotes = new LedgerNotes()
  @Local private storageError: boolean = false
  @Local private capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
  @Local private snapMore: boolean = false
  @Local private catalogSplit: boolean = false
  @Local private selectionTab: number = -1
  private returnToMatches: boolean = false
  private choosingForWrite: boolean = false
  private candidateMaterial: string = ''
  @Local private selection: FilamentVariant | undefined = undefined
  @Local private frozenPayload: SnapFrozenPayload = {
    candidates: [], status: OcrStatus.Empty, primaryHex: '', secondaryHex: '', ocrText: '', ocrOnly: false, pills: []
  }

  private store?: preferences.Preferences
  private manualRecords: SpoolRecord[] = []
  private manualLoadFailed: boolean = false
  private manualSeq: number = 0
  private manualQueue: Promise<void> = Promise.resolve()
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
    if (this.session.isActive && this.session.params) this.resumeSession()
    try {
      const hostContext = this.getUIContext().getHostContext()
      if (hostContext) {
        this.store = preferences.getPreferencesSync(hostContext, { name: 'spool_manual_records' })
        const rows = this.store.getSync('manual', []) as string[]
        const parsed: SpoolRecord[] = []
        let corruptCount = 0
        for (const s of rows) {
          try {
            const r = JSON.parse(s) as SpoolRecord
            if (!r || !r.spoolId) {
              corruptCount++
              continue
            }
            if (!r.category) r.category = this.catalog.find((v: FilamentVariant) => v.id === r.variantId)?.category ?? ''
            parsed.push(r)
          } catch {
            corruptCount++
          }
        }
        this.manualRecords = parsed
        if (corruptCount > 0) {
          this.storageError = true
        }
      }
    } catch {
      this.manualLoadFailed = true
      this.storageError = true
    }
    this.syncStatusBar()
    this.refresh()
  }

  onPageShow(): void {
    this.foreground = true
    UiServices.actions?.resumeForeground()
    this.syncStatusBar()
    this.checkHardware()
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

  private syncHost(): void {
    const hover = resolveModalHost(this.layout.metrics) === 'hoverLower'
    if (this.tab === 1 && this.selectionTab === 1 && this.selection &&
      (!this.showPanel || this.panel === SpoolPanelKind.Spool)) {
      const handoff = this.session.ownerTab === 1 && this.session.isActive && this.session.presentation === 'inline'
      const host = catalogPresentation(this.catalogSplit, hover, handoff, this.showPanel)
      if (host !== 'none') this.panel = SpoolPanelKind.Spool
      this.showPanel = host === 'sheet' || host === 'hoverLower'
      UiServices.actions?.present(host)
      return
    }
    UiServices.actions?.present(!this.showPanel ? 'none' : hover ? 'hoverLower' : 'sheet')
  }

  private setPanel(open: boolean): void {
    this.showPanel = open
    this.syncHost()
  }

  // Synchronous Tabs veto, followed by one deferred navigation after the reader drains.
  private canRoute(retry: () => void): boolean {
    if (this.draft.saving || this.navigating) return false
    const s = this.session
    if (s.canLeaveTab) return true
    if (s.phase === Phase.CommittingRf || s.phase === Phase.ReconcilingLedger) return false
    const port = UiServices.actions
    if (!port || !s.readerOwner) return false
    this.navigating = true
    const wait = s.readerOwner === 'write' ? port.cancelTap(s.operationId, s.tapEpoch) : port.cancelInspector(s.tapEpoch)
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
      this.configuring = false
      this.syncStatusBar()
      return true
    }
    return false
  }

  private syncStatusBar(): void {
    // Dark status bar text on light pages (Catalog/Inspector/Ledger/Settings); light icons on dark Snap tab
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
    const version = ++this.refreshVersion
    try {
      const scanned = await UiServices.actions?.ledger() ?? []
      if (version !== this.refreshVersion) return
      const cap = await UiServices.actions?.capacities?.()
      if (version !== this.refreshVersion) return
      this.ledgerFailed = false
      this.records = this.manualRecords.concat(scanned)
      if (cap) {
        this.capacities = cap
      }
    } catch {
      if (version === this.refreshVersion) this.ledgerFailed = true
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

  private enqueueManual(work: () => Promise<boolean>): Promise<boolean> {
    const run = this.manualQueue.then(work, work)
    this.manualQueue = run.then(() => {}, () => {})
    return run
  }

  private async persistManual(next: SpoolRecord[]): Promise<boolean> {
    if (!this.store || this.manualLoadFailed) {
      this.storageError = true
      return false
    }
    const prev = this.manualRecords
    try {
      this.store.putSync('manual', next.map((r: SpoolRecord) => JSON.stringify(r)))
      await this.store.flush()
      this.manualRecords = next
      return true
    } catch {
      this.manualRecords = prev
      this.storageError = true
      return false
    }
  }

  private async markEmpty(record: SpoolRecord): Promise<void> {
    if (this.session.isLocked || this.draft.saving || record.pendingUids) return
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
    }
  }

  private async updateRecordNote(record: SpoolRecord, note: string): Promise<boolean> {
    if (this.session.isLocked || this.draft.saving) return false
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
    if (this.draft.saving || !this.session.canEdit) return false
    this.draft.saving = true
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
      if (!ok) return false
      await this.refresh()
    } finally {
      this.draft.saving = false
    }
    this.switchTab(3)
    return true
  }

  private retryCatalogLoad(): void {
    const loaded = UiServices.actions?.catalog() ?? []
    this.catalog = loaded
    this.loadFailed = loaded.length === 0
    if (!this.loadFailed) {
      this.refresh()
    }
  }

  private switchTab(index: number): void {
    if (!this.canRoute(() => this.switchTab(index))) return
    this.setPanel(false)
    this.tab = index
    this.tabs.changeIndex(index)
    this.syncStatusBar()
  }

  private choose(): void {
    if (!this.canRoute(() => this.choose()) || !this.session.canSwitchSelection) return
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

  private resumeSession(): void {
    const p = this.session.params
    if (!p || !this.session.isActive) return
    this.selection = this.catalog.find((v: FilamentVariant) => v.id === p.variantId)
    this.selectionTab = p.sourceTab
    this.tab = p.sourceTab
    this.writeSettings = cloneSettings(this.settings, {
      selectedEcosystemId: p.ecosystemId, tagType: p.tagType, cuidAccessMode: p.cuidAccessMode
    })
    this.draft.weight = p.spoolWeightG
    this.draft.remaining = p.remainingWeightG ?? p.spoolWeightG
    this.draft.count = p.dualTag ? 2 : 1
    this.draft.targetSpoolId = p.targetSpoolId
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
    this.draft = variant ? writeDraftFor(variant, this.writeSettings.selectedEcosystemId, record) : new WriteDraft()
    if (this.tab === 1) this.syncHost()
  }

  private pick(variant: FilamentVariant, record?: SpoolRecord): void {
    if (!this.session.canSwitchSelection || this.draft.saving || record?.pendingUids) return
    this.returnToMatches = this.showPanel && this.panel === SpoolPanelKind.Matches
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
    if (!variant || this.selectionTab !== this.tab || !session.canStartTap || draft.saving ||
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
      if (this.session.canEdit) UiServices.actions?.resetDraft()
    } else this.dismiss()
  }

  private intents: WriteIntents = {
    startWrite: () => this.submit(),
    confirmOverwrite: (uid: string) => this.submit(uid),
    cancelTap: () => UiServices.actions?.cancelTap(this.session.operationId, this.session.tapEpoch),
    abandonSession: async () => {
      if (await UiServices.actions?.abandonSession(this.session.sessionId)) {
        this.refresh()
        this.closeWorkbench()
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
      this.choosingForWrite = this.showPanel && this.panel === SpoolPanelKind.Spool
      this.choose()
    },
    openSettings: () => this.openSettings(),
    updateSettings: (next: AppSettings) => {
      if (!this.session.canEdit || this.draft.saving) return
      this.writeSettings = next
      this.settings = cloneSettings(next, { selectedEcosystemId: this.settings.selectedEcosystemId })
      this.saveSettings()
    },
    closest: (variant: FilamentVariant) => this.pick(variant),
    close: () => this.closeWorkbench(),
    refresh: () => this.refresh()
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
    if (this.panel === SpoolPanelKind.Confirmation) {
      SheetPanel({ title: $r('app.string.confirm'), close: () => this.dismiss() }) {
        Text(this.confirmation).fontColor(D.ink)
        Button($r('app.string.confirm')).onClick(() => {
          this.dismiss()
          if (this.session.canEdit) this.accept()
        })
        Button($r('app.string.cancel')).onClick(() => this.dismiss())
      }
    } else if (this.panel === SpoolPanelKind.Ecosystems) {
      EcosystemPickerSheet({
        active: this.settings.selectedEcosystemId,
        close: () => this.dismiss(),
        select: (eco: Eco) => {
          if (!this.session.canSwitchSelection || this.draft.saving) return
          if (this.choosingForWrite && this.selection) {
            this.writeSettings = cloneSettings(this.writeSettings, { selectedEcosystemId: eco })
            this.draft = writeDraftFor(this.selection, eco)
            this.dismiss()
            return
          }
          this.settings = cloneSettings(this.settings, { selectedEcosystemId: eco })
          this.saveSettings()
          this.setPanel(false)
        }
      })
    } else if (this.panel === SpoolPanelKind.Matches) {
      CandidateSheet({
        payload: this.frozenPayload,
        initialMaterial: this.candidateMaterial,
        rememberMaterial: (material: string) => { this.candidateMaterial = material },
        ecosystem: this.settings.selectedEcosystemId,
        catalogCount: this.catalog.length,
        capacities: this.capacities,
        variantsById: this.variantMap(),
        pick: (v: FilamentVariant) => this.pick(v),
        manual: () => this.switchTab(1),
        close: () => this.dismiss()
      })
    } else if (!this.selection && this.session.phase === Phase.SafetyStopped) {
      SheetPanel({ title: $r('app.string.write_safety_stop'), close: () => this.dismiss() }) {
        Text($r('app.string.unknown_write')).fontColor(D.dangerText)
        Button($r('app.string.confirm')).onClick(async () => {
          if (await UiServices.actions?.abandonSession(this.session.sessionId)) this.dismiss()
        })
      }
    } else if (this.selection) {
      TapWriteSheet({
        variant: this.selection,
        settings: this.writeSettings,
        intents: this.intents, session: this.session, draft: this.draft, hardware: this.hardware,
        capacity: this.capacities.get(this.selection.id),
        closest: this.variantMap().get(this.selection.closestWritableVariantId ?? '')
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
          .maxFontScale(1.2)
        Image($r('app.media.chevron_down')).width(14).height(14).fillColor(D.brandText)
      }
      .constraintSize({ minHeight: 36 })
      .padding({ left: 12, right: 10, top: 6, bottom: 6 })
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
        action: () => this.openSettings()
      })
    }
    .width('100%')
    .padding({
      left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
      right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp,
      top: this.session.isActive && !this.showPanel && !this.inlineCatalog() ? 12 : Math.max(12, this.layout.safeTopVp + 6),
      bottom: 8
    })
  }

  @Builder
  tabLabel(index: number, icon: Resource, label: Resource) {
    Flex({
      direction: resolveNavigationMode(this.layout.metrics) === 'horizontal' ? FlexDirection.Row : FlexDirection.Column,
      alignItems: ItemAlign.Center, justifyContent: FlexAlign.Center
    }) {
      Image(icon)
        .width(22)
        .height(22)
        .fillColor(index === this.tab
          ? (this.isImmersiveTab() ? D.cameraBrand : D.brandText)
          : (this.isImmersiveTab() ? '#99FFFFFF' : D.muted))
      Text(label)
        .margin({ left: resolveNavigationMode(this.layout.metrics) === 'horizontal' ? 8 : 0 })
        .fontSize(resolveNavigationMode(this.layout.metrics) === 'horizontal' ? 14 : 11)
        .fontWeight(index === this.tab ? 600 : FontWeight.Regular)
        .fontColor(index === this.tab
          ? (this.isImmersiveTab() ? D.cameraBrand : D.brandText)
          : (this.isImmersiveTab() ? '#99FFFFFF' : D.muted))
        .maxLines(1)
        .maxFontScale(1.15)
    }
    .width('100%')
    .height(useSideRailTabs(this.layout.metrics) ? 68 : barHeight(this.layout.metrics))
    .padding({ bottom: useSideRailTabs(this.layout.metrics) ? 0 : this.layout.safeBottomVp })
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
          paused: this.showPanel, capacities: this.capacities,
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
            this.frozenPayload = payload
            this.panel = SpoolPanelKind.Matches
            this.setPanel(true)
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
              .padding({
                left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
                right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp,
                bottom: 8
              })
              .onClick(() => this.retryCatalogLoad())
          }
          CatalogTab({
            active: this.tab === 1, settings: this.writeSettings, draft: this.draft, session: this.session,
            hardware: this.hardware, intents: this.intents,
            selected: this.selectionTab === 1 ? this.selection : undefined,
            browse: (v?: FilamentVariant) => { if (this.tab === 1 && !this.showPanel) this.browse(v) },
            resume: () => this.resumeSession(),
            splitChanged: (split: boolean) => {
              this.catalogSplit = split
              this.syncHost()
            },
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
            locked: this.session.isActive,
            confirmRecovery: (message: Resource, accept: () => void) => this.confirmAction(message, accept),
            settings: this.settings,
            ecosystem: this.settings.selectedEcosystemId,
            catalog: this.catalog,
            active: this.foreground && this.tab === 2 && (!this.showPanel || this.panel === SpoolPanelKind.Confirmation) && !this.configuring,
            hardware: this.hardware,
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
            records: this.records, notes: this.notes, loadFailed: this.ledgerFailed, retry: () => this.refresh(),
            catalog: this.catalog,
            locked: this.session.isLocked,
            confirmEmpty: (r: SpoolRecord) => this.confirmAction($r('app.string.confirm_empty'), () => this.markEmpty(r)),
            editNote: (r: SpoolRecord, note: string) => this.updateRecordNote(r, note),
            writeAgain: (v: FilamentVariant, r: SpoolRecord) => this.pick(v, r)
          }).layoutWeight(1)
        }.width('100%').height('100%').backgroundColor(D.canvas)
      }.tabBar(this.tabLabel(3, $r('app.media.ledger'), $r('app.string.tab_ledger')))
    }
    .vertical(useSideRailTabs(this.layout.metrics))
    .barWidth(useSideRailTabs(this.layout.metrics) ? 84 : '100%')
    .barHeight(useSideRailTabs(this.layout.metrics) ? '100%' : barHeight(this.layout.metrics))
    .barBackgroundColor(this.isImmersiveTab() ? D.cameraTabBarBg : D.card)
    .barBackgroundBlurStyle(this.isImmersiveTab() ? BlurStyle.NONE : BlurStyle.Thin)
    .scrollable(false)
    .layoutWeight(1)
    .width('100%')
    .height('100%')
    .onContentWillChange((_from: number, to: number) => this.canRoute(() => this.switchTab(to)))
    .onChange((index: number) => {
      this.tab = index
      this.syncHost()
      this.syncStatusBar()
      this.checkHardware()
      if (index === 3 || index === 1) {
        this.refresh()
      }
    })
  }

  build() {
    Stack() {
      Navigation() {
        if (this.configuring) {
          SettingsPage({
            settings: this.settings,
            onUpdateSettings: (next: AppSettings) => {
              this.settings = next
              if (this.tab === 1 && this.session.canEdit) this.writeSettings = writeSettingsFor(next)
              this.saveSettings()
            },
            back: () => {
              this.configuring = false
              this.syncStatusBar()
            },
            choose: () => this.choose()
          })
        } else {
          Column() {
            if (this.session.isActive && !this.session.params) {
              Text($r('app.string.unknown_write')).fontColor(D.dangerText)
                .padding({ top: this.layout.safeTopVp, bottom: 8, left: 16, right: 16 })
            } else if (this.session.isActive && !this.showPanel && !this.inlineCatalog()) {
              Button(this.session.phase === Phase.AwaitingSideTwo ?
                $r('app.string.resume_second') : $r('app.string.resume_session'))
                .width('100%').height(D.touch).borderRadius(0).backgroundColor(D.brand)
                .fontColor(D.brandOn).margin({ top: this.layout.safeTopVp }).onClick(() => this.resumeSession())
            }
            this.tabBody()
          }.width('100%').height('100%')
        }
      }
      .mode(NavigationMode.Stack)
      .hideTitleBar(true)
      .backgroundColor(this.isImmersiveTab() && !this.configuring ? '#000000' : D.canvas)
      if (this.showPanel && resolveModalHost(this.layout.metrics) === 'hoverLower') {
        HoverSheetHost() { this.sheet() }
      }
    }
    .width('100%')
    .height('100%')
    .bindSheet(this.showPanel && resolveModalHost(this.layout.metrics) !== 'hoverLower', this.sheet(),
      sheetOptions(this.layout.metrics, () => this.showPanel && resolveModalHost(this.layout.metrics) !== 'hoverLower' && this.dismiss(),
        !this.session.canDismissHost || this.draft.saving))
  }
}
