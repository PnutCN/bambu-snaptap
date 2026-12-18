// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { ManagePhase, WritePhase as Phase, WriteSessionView } from '../app/WriteSession'
import { allowManagement, hardwareStatus } from './StudioPresentation'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { BackupShelf, CapabilityCard, PhysicalGrid, TagDashboard, TapStage } from './TagDashboard'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { playConfirmation } from './WriteFeedback'
import { HardwareState, BackupSummary, recentBackups, AppSettings, defaults, FilamentVariant, PrinterEcosystem as Eco,
  TagAction, UiServices, UnifiedDecodedTag, WriteStatus, LiveInspectEvent, LiveInspectEventKind, SpoolActions,
  MultiProtocolWriteOutcome, PendingWipeVerification, VariantMatchCertainty } from './UiModels'

@ComponentV2
export struct InspectorTab {
  @Param settings: AppSettings = defaults()
  @Param session: WriteSessionView = new WriteSessionView()
  @Param mediaReady: boolean = true
  @Param locked: boolean = false
  @Param active: boolean = false
  @Param foreground: boolean = true
  @Param modalOpen: boolean = false
  @Param configuring: boolean = false
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param catalog: FilamentVariant[] = []
  @Param hardware: HardwareState = HardwareState.Unknown
  @Event openCatalog: () => void = () => {}
  @Event choose: () => void = () => {}
  @Event confirmRecovery: (message: Resource, accept: () => void) => void = () => {}
  @Event refresh: () => void = () => {}
  @Event cloneVariant: (variant: FilamentVariant) => void = () => {}

  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private netHeight: number = 0
  @Local private decoded: UnifiedDecodedTag | undefined = undefined
  @Local private listenerNotice: ResourceStr = ''
  @Local private listenerNoticeIsError: boolean = false
  @Local private operationNotice: ResourceStr = ''
  @Local private operationNoticeIsError: boolean = false
  @Local private listening: boolean = false
  @Local private reading: boolean = false
  @Local private managing: boolean = false
  @Local private cancelingManage: boolean = false
  @Local private probingClassic: boolean = false
  @Local private backups: string[] = []
  @Local private loading: boolean = false
  @Local private backupFailed: boolean = false
  @Local private mounted: boolean = true
  private pageGeneration: number = 0
  private readerEpoch: number = -1
  private leftScroller: Scroller = new Scroller()
  private rightScroller: Scroller = new Scroller()
  private backupVersion: number = 0
  private generation: number = 0
  private manageRunToken: number = 0
  private manageCancelledToken: number = 0
  private liveSubscriptionToken: number = 0
  private lastEcosystem: Eco = Eco.AMS_COMPATIBLE
  private wasActive: boolean = false

  @Computed
  get summaries(): BackupSummary[] { return recentBackups(this.backups) }

  @Computed
  get studio(): StudioLayout {
    return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale)
  }

  @Computed
  get state(): HardwareState { return hardwareStatus(this.hardware, this.ecosystem) }

  @Computed
  get activeNotice(): ResourceStr {
    return this.operationNotice || this.listenerNotice
  }

  @Computed
  get activeNoticeIsError(): boolean {
    return this.operationNotice ? this.operationNoticeIsError : this.listenerNoticeIsError
  }

  @Computed
  get manageCommitting(): boolean {
    return this.session.managePhase === ManagePhase.CommittingRf || this.session.managePhase === ManagePhase.Verifying
  }

  @Computed
  get pendingWipes(): PendingWipeVerification[] {
    const count = this.session.pendingWipeCount
    const fallbackOpId = this.session.pendingWipeOperationId
    const fallbackUid = this.session.pendingWipeUid
    const fallbackPhase = this.session.pendingWipePhase
    const rev = this.session.revision
    const list = rev >= 0 ? UiServices.actions?.pendingWipeVerifications?.() : undefined
    if (list && list.length > 0) return list.slice()
    if (count > 0 || fallbackUid) {
      return [{
        operationId: fallbackOpId,
        media: 'CUID',
        oldUidHex: fallbackUid,
        expectedUidHex: this.session.pendingWipeExpectedUid,
        expectedBlock0Hex: '',
        hasLocalRecord: true,
        phase: fallbackPhase === 'CardVerifiedPendingLedger' ? 'CardVerifiedPendingLedger' :
          fallbackPhase === 'RequiresManualReview' ? 'RequiresManualReview' : 'AwaitingCardVerify',
        createdAt: 0
      }]
    }
    return []
  }

  @Computed
  get hasRollbackRecovery(): boolean {
    return this.session.phase === Phase.AwaitingRollbackRecovery || !!this.session.rollbackRecoveryUid
  }

  @Computed
  get canListen(): boolean {
    return this.mounted && this.active && this.foreground && !this.modalOpen && !this.configuring &&
      !(this.locked && !this.hasRollbackRecovery) &&
      !this.managing && !this.probingClassic && this.state === HardwareState.Ready
  }

  aboutToAppear(): void {
    this.mounted = true
    this.pageGeneration++
    this.lastEcosystem = this.ecosystem
    this.wasActive = this.active
    if (this.active && this.foreground && !this.configuring) {
      this.consumePendingManageReceipt()
    }
    if (this.active) {
      this.loadBackups()
    }
    this.syncLiveInspect()
  }

  aboutToDisappear(): void {
    this.mounted = false
    this.pageGeneration++
    this.generation++
    this.backupVersion++
    if (this.managing) {
      this.tryCancelManageOnLeave()
    }
    this.disarmLiveInspect(true)
    this.decoded = undefined
    this.listenerNotice = ''
    this.listenerNoticeIsError = false
    this.operationNotice = ''
    this.operationNoticeIsError = false
  }

  @Monitor('active', 'foreground', 'modalOpen', 'configuring', 'locked', 'session.phase', 'session.rollbackRecoveryUid', 'ecosystem', 'hardware')
  onScopeChanged(): void {
    const ecoChanged = this.lastEcosystem !== this.ecosystem
    const prevActive = this.wasActive
    this.lastEcosystem = this.ecosystem
    this.wasActive = this.active

    if (ecoChanged) {
      this.generation++
      if (this.managing) {
        this.tryCancelManageOnLeave()
      }
      this.disarmLiveInspect(true)
      this.decoded = undefined
      this.listenerNotice = ''
      this.listenerNoticeIsError = false
      this.operationNotice = ''
      this.operationNoticeIsError = false
    } else if (prevActive && !this.active) {
      this.generation++
      if (this.managing) {
        this.tryCancelManageOnLeave()
      }
      this.disarmLiveInspect(false)
    } else if (!prevActive && this.active) {
      this.consumePendingManageReceipt()
      this.loadBackups()
    }

    if (this.active && this.foreground && !this.configuring) {
      this.consumePendingManageReceipt()
    }

    if (this.managing && (!this.foreground || this.configuring || (this.locked && !this.hasRollbackRecovery))) {
      this.generation++
      this.tryCancelManageOnLeave()
    }

    this.syncLiveInspect()
  }

  @Monitor('session.managePhase', 'session.revision')
  onSessionUpdated(): void {
    if (!this.mounted || !this.active || !this.foreground || this.configuring || this.managing) return
    this.consumePendingManageReceipt()
    this.syncLiveInspect()
  }

  private async tryCancelManageOnLeave(): Promise<void> {
    if (!this.managing || this.manageCommitting) return
    const port = UiServices.actions
    if (!port) return
    const runToken = this.manageRunToken
    try {
      const aborted = await port.cancelManage(this.readerEpoch)
      if (aborted && runToken === this.manageRunToken) {
        this.manageCancelledToken = runToken
        this.managing = false
        this.operationNotice = ''
        this.operationNoticeIsError = false
      }
    } catch {
      // Keep awaiting real outcome if cancellation failed.
    }
  }

  private consumePendingManageReceipt(): void {
    if (!this.mounted || !this.active || !this.foreground || this.configuring) return
    const receipt = UiServices.actions?.consumeManageReceipt?.()
    if (!receipt) return
    this.applyManageOutcome(receipt.action, receipt.outcome)
    this.loadBackups()
    this.refresh()
  }

  private disarmLiveInspect(clearInspected: boolean): void {
    const token = this.liveSubscriptionToken
    this.liveSubscriptionToken = 0
    if (token > 0) {
      UiServices.actions?.stopLiveInspect(token, clearInspected)
    }
    this.listening = false
    this.reading = false
  }

  private armLiveInspect(port: SpoolActions): void {
    if (!this.mounted) return
    if (this.liveSubscriptionToken > 0) {
      const prev = this.liveSubscriptionToken
      this.liveSubscriptionToken = 0
      port.stopLiveInspect(prev, false)
    }
    let assignedToken: number = 0
    const token = port.startLiveInspect(this.ecosystem, (event: LiveInspectEvent) => {
      if (!this.mounted) return
      const expected = assignedToken || this.liveSubscriptionToken
      if (event.token !== undefined && expected > 0 && event.token !== expected) return
      if (assignedToken > 0 && this.liveSubscriptionToken !== assignedToken) return
      this.onLiveEvent(event)
    })
    assignedToken = token
    this.liveSubscriptionToken = token
    if (token <= 0) {
      this.listening = false
      this.reading = false
      if (!this.listenerNotice) {
        this.listenerNotice = $r('app.string.nfc_unavailable')
        this.listenerNoticeIsError = true
      }
    }
  }

  private syncLiveInspect(): void {
    if (!this.mounted || !this.canListen) {
      this.disarmLiveInspect(false)
      return
    }
    if (this.liveSubscriptionToken > 0 && this.listening) return
    const port = UiServices.actions
    if (!port) {
      this.disarmLiveInspect(false)
      this.listenerNotice = $r('app.string.nfc_unavailable')
      this.listenerNoticeIsError = true
      return
    }
    this.armLiveInspect(port)
  }

  private onLiveEvent(event: LiveInspectEvent): void {
    if (!this.mounted || event.ecosystem !== this.ecosystem) return
    switch (event.kind) {
      case LiveInspectEventKind.Armed:
        this.listening = true
        this.reading = false
        if (this.listenerNoticeIsError) {
          this.listenerNotice = ''
          this.listenerNoticeIsError = false
        }
        break
      case LiveInspectEventKind.Reading:
        this.listening = true
        this.reading = true
        this.listenerNotice = ''
        this.listenerNoticeIsError = false
        this.operationNotice = ''
        this.operationNoticeIsError = false
        break
      case LiveInspectEventKind.Decoded:
        this.listening = true
        this.reading = false
        if (event.tag && event.tag.ecosystem === this.ecosystem) {
          this.decoded = event.tag
          this.listenerNotice = ''
          this.listenerNoticeIsError = false
          this.operationNotice = ''
          this.operationNoticeIsError = false
          if (this.settings.soundEnabled) {
            playConfirmation().catch(() => {})
          }
        }
        break
      case LiveInspectEventKind.Error:
        this.reading = false
        this.listenerNoticeIsError = true
        if (event.errorCode === 'NoClassic') {
          this.listening = false
          this.listenerNotice = $r('app.string.no_classic')
          this.refresh()
        } else if (event.errorCode === 'WrongChip') {
          this.listenerNotice = $r('app.string.wrong_chip')
        } else if (event.errorCode === 'Busy') {
          this.listenerNoticeIsError = false
          this.listenerNotice = ''
        } else if (event.errorCode === 'NFC off' || event.errorCode === 'NFC unavailable') {
          this.listenerNotice = $r('app.string.nfc_unavailable')
        } else {
          this.listenerNotice = $r('app.string.operation_failed')
        }
        break
      case LiveInspectEventKind.Stopped:
        // Preserve liveSubscriptionToken so disarmLiveInspect() always unregisters runtime watch on hide/Settings!
        this.listening = false
        this.reading = false
        if (event.errorCode && event.errorCode !== 'Preempted' && event.errorCode !== 'Background') {
          this.listenerNotice = event.errorCode === 'NoClassic' ? $r('app.string.no_classic') : $r('app.string.nfc_unavailable')
          this.listenerNoticeIsError = true
        }
        break
    }
  }

  private retryListen(): void {
    this.disarmLiveInspect(false)
    this.listenerNotice = ''
    this.listenerNoticeIsError = false
    this.refresh()
    this.syncLiveInspect()
  }

  private async probeClassic(): Promise<void> {
    const port = UiServices.actions
    const blockedByLock = this.locked && !this.hasRollbackRecovery
    if (!this.mounted || !port?.probeClassicHardware || this.probingClassic || blockedByLock || this.managing) return
    const startGen = this.pageGeneration
    this.probingClassic = true
    this.disarmLiveInspect(false)
    this.listenerNotice = $r('app.string.inspector_probing_classic')
    this.listenerNoticeIsError = false
    try {
      const nextState = await port.probeClassicHardware()
      if (!this.mounted || startGen !== this.pageGeneration) return
      this.refresh()
      if (nextState === HardwareState.Ready) {
        this.listenerNotice = ''
        this.listenerNoticeIsError = false
      } else {
        this.listenerNotice = $r('app.string.no_classic')
        this.listenerNoticeIsError = true
      }
    } catch {
      if (!this.mounted || startGen !== this.pageGeneration) return
      this.listenerNotice = $r('app.string.operation_failed')
      this.listenerNoticeIsError = true
    } finally {
      this.probingClassic = false
      if (this.mounted && startGen === this.pageGeneration) {
        this.syncLiveInspect()
      }
    }
  }

  private applyManageOutcome(action: TagAction, result: MultiProtocolWriteOutcome): void {
    const safeAborted = result.status === WriteStatus.ReadOnlyBlock0AbortedSafely && result.rollbackSucceeded === true
    const rollbackFailed = result.status === WriteStatus.ReadOnlyBlock0RollbackFailed ||
      (result.status === WriteStatus.ReadOnlyBlock0AbortedSafely && result.rollbackSucceeded !== true)
    const wipePending = result.status === WriteStatus.WipeVerificationPending
    this.operationNoticeIsError = result.status !== WriteStatus.Success
    if (result.status === WriteStatus.Success) {
      this.operationNotice = action === TagAction.Backup ?
        (result.partialBackup ? $r('app.string.inspector_backup_partial_done') :
          result.hasUnknownAcl ? $r('app.string.inspector_backup_acl_unknown_done') :
            $r('app.string.inspector_backup_done')) :
        $r('app.string.verified')
    } else if (safeAborted) {
      this.operationNotice = $r('app.string.write_read_only_block0_safe')
    } else if (rollbackFailed) {
      this.operationNotice = $r('app.string.write_read_only_block0_rollback_failed')
    } else if (wipePending) {
      this.operationNotice = $r('app.string.inspector_wipe_verify_pending')
    } else if (result.status === WriteStatus.ReaderUnavailable) {
      this.operationNotice = $r('app.string.nfc_unavailable')
    } else if (result.status === WriteStatus.WrittenLedgerFailed) {
      this.operationNotice = $r('app.string.written_ledger_failed')
    } else if (result.status === WriteStatus.UnsupportedChip) {
      this.operationNotice = $r('app.string.wrong_chip')
    } else {
      this.operationNotice = $r('app.string.operation_failed')
    }
    if (action !== TagAction.Backup && !safeAborted) {
      this.decoded = undefined
    }
  }

  private async runManageTask(action: TagAction, task: (port: SpoolActions) => Promise<MultiProtocolWriteOutcome>,
    needsTap: boolean = true): Promise<void> {
    const port = UiServices.actions
    if (!this.mounted || !port || this.managing) return
    const runToken = ++this.manageRunToken
    const startGen = this.pageGeneration
    this.managing = true
    this.disarmLiveInspect(false)
    this.operationNoticeIsError = false
    this.operationNotice = (action === TagAction.Backup || !needsTap) ? $r('app.string.saving') : $r('app.string.retap')
    try {
      const pending = task(port)
      this.readerEpoch = port.session.tapEpoch
      const result = await pending
      if (!this.mounted || startGen !== this.pageGeneration) {
        return
      }
      const visibleNow = this.active && this.foreground && !this.configuring
      if (runToken !== this.manageCancelledToken && visibleNow) {
        const opId = result.operationId || port.session.manageOperationId || undefined
        port.consumeManageReceipt?.(opId)
        this.applyManageOutcome(action, result)
      }
    } catch {
      if (this.mounted && startGen === this.pageGeneration && runToken !== this.manageCancelledToken) {
        this.operationNotice = $r('app.string.operation_failed')
        this.operationNoticeIsError = true
        if (action !== TagAction.Backup) this.decoded = undefined
      }
    } finally {
      if (runToken === this.manageRunToken) {
        this.managing = false
        if (this.mounted && startGen === this.pageGeneration && this.active && this.foreground && !this.configuring) {
          this.loadBackups()
          this.refresh()
          this.syncLiveInspect()
        }
      }
    }
  }

  private async manage(tag: UnifiedDecodedTag, action: TagAction): Promise<void> {
    const port = UiServices.actions
    const rollbackRestore = action === TagAction.Restore && tag.needsSector0RollbackRecovery === true
    const blockedByLock = this.locked && !(rollbackRestore && this.hasRollbackRecovery)
    if (!port || !this.active || !this.foreground || this.configuring || blockedByLock || this.managing ||
      this.decoded?.uidHex !== tag.uidHex || tag.ecosystem !== this.ecosystem) {
      return
    }
    if (!allowManagement(tag, this.settings, action)) return
    if (action !== TagAction.Backup && this.state !== HardwareState.Ready) return
    if (action !== TagAction.Backup && !rollbackRestore && !this.mediaReady) return
    await this.runManageTask(action, (p: SpoolActions) =>
      rollbackRestore && p.recoverSector0Rollback ? p.recoverSector0Rollback(tag.uidHex) : p.manage(action, tag, this.settings))
  }

  private async recoverPendingRollback(): Promise<void> {
    const port = UiServices.actions
    if (!port?.recoverSector0Rollback || !this.session.rollbackRecoveryUid || this.managing || this.state !== HardwareState.Ready) return
    const uid = this.session.rollbackRecoveryUid
    const fallback: MultiProtocolWriteOutcome = { status: WriteStatus.Error }
    await this.runManageTask(TagAction.Restore, (p: SpoolActions) =>
      p.recoverSector0Rollback ? p.recoverSector0Rollback(uid) : Promise.resolve(fallback))
  }

  private async verifyPendingWipe(operationId?: string): Promise<void> {
    const port = UiServices.actions
    if (!port?.verifyPendingWipe || !this.pendingWipes.length || this.managing || this.state !== HardwareState.Ready) return
    const fallback: MultiProtocolWriteOutcome = { status: WriteStatus.Error }
    await this.runManageTask(TagAction.Wipe, (p: SpoolActions) =>
      p.verifyPendingWipe ? p.verifyPendingWipe(operationId || undefined) : Promise.resolve(fallback))
  }

  private async retryPendingWipeLedger(operationId?: string): Promise<void> {
    const port = UiServices.actions
    if (!port?.retryPendingWipeLedger || !this.pendingWipes.length || this.managing) return
    const fallback: MultiProtocolWriteOutcome = { status: WriteStatus.Error }
    await this.runManageTask(TagAction.Wipe, (p: SpoolActions) =>
      p.retryPendingWipeLedger ? p.retryPendingWipeLedger(operationId || undefined) : Promise.resolve(fallback), false)
  }

  private async dismissLegacyPendingWipe(operationId: string): Promise<void> {
    const port = UiServices.actions
    if (!this.mounted || !port?.dismissLegacyPendingWipe || !operationId || this.managing) return
    const startGen = this.pageGeneration
    try {
      const dismissed = await port.dismissLegacyPendingWipe(operationId)
      if (!this.mounted || startGen !== this.pageGeneration) return
      if (dismissed) {
        this.operationNotice = $r('app.string.inspector_wipe_legacy_dismissed')
        this.operationNoticeIsError = false
        this.refresh()
      } else {
        this.operationNotice = $r('app.string.operation_failed')
        this.operationNoticeIsError = true
      }
    } catch {
      if (!this.mounted || startGen !== this.pageGeneration) return
      this.operationNotice = $r('app.string.operation_failed')
      this.operationNoticeIsError = true
    }
  }

  private async cancelManage(): Promise<void> {
    if (!this.mounted || !this.managing || this.manageCommitting || this.cancelingManage) return
    const port = UiServices.actions
    if (!port) return
    const runToken = this.manageRunToken
    const startGen = this.pageGeneration
    this.cancelingManage = true
    try {
      const aborted = await port.cancelManage(this.readerEpoch)
      if (!this.mounted || startGen !== this.pageGeneration) return
      if (aborted && runToken === this.manageRunToken) {
        this.manageCancelledToken = runToken
        this.operationNotice = ''
        this.operationNoticeIsError = false
        this.managing = false
        this.refresh()
        this.loadBackups()
        this.syncLiveInspect()
      }
    } finally {
      this.cancelingManage = false
    }
  }

  private async loadBackups(): Promise<void> {
    if (!this.mounted) return
    const token = ++this.backupVersion
    this.loading = true
    this.backupFailed = false
    try {
      const port = UiServices.actions
      if (!port) throw new Error('Backups unavailable')
      const saved = await port.listBackups()
      if (!this.mounted || this.backupVersion !== token) return
      this.backups = saved
    } catch {
      if (!this.mounted || this.backupVersion !== token) return
      this.backupFailed = true
    } finally {
      if (this.mounted && this.backupVersion === token) this.loading = false
    }
  }

  private request(tag: UnifiedDecodedTag, action: TagAction): void {
    if (action === TagAction.Backup || (action === TagAction.Restore && tag.needsSector0RollbackRecovery === true)) {
      this.manage(tag, action)
      return
    }
    const token = this.generation
    const suffix = tag.uidHex.slice(-4)
    this.confirmRecovery(action === TagAction.Wipe ? $r('app.string.confirm_recovery', suffix) :
      $r('app.string.inspector_restore_confirm', suffix), () => {
      if (this.generation === token && this.decoded === tag) this.manage(tag, action)
    })
  }

  @Computed
  get matched(): FilamentVariant | undefined {
    const tag = this.decoded
    if (!tag || !tag.matchedVariantId) return undefined
    if (tag.matchCertainty && tag.matchCertainty !== VariantMatchCertainty.Exact) return undefined
    return this.catalog.find((v: FilamentVariant) => v.id === tag.matchedVariantId)
  }

  private compare(): void {
    if (this.matched && this.decoded &&
      (!this.decoded.matchCertainty || this.decoded.matchCertainty === VariantMatchCertainty.Exact) &&
      !this.decoded.isReadOnlyStockSignature && this.ecosystem !== Eco.SNAPMAKER_U1) {
      this.cloneVariant(this.matched)
    } else {
      this.openCatalog()
    }
  }

  @Builder
  shelf() {
    BackupShelf({ summaries: this.summaries, values: this.backups, loading: this.loading, failed: this.backupFailed,
      reload: () => this.loadBackups() })
  }

  @Builder
  actions() {
    if (this.decoded) {
      TagDashboard({
        tag: this.decoded,
        settings: this.settings,
        variant: this.matched,
        locked: this.locked,
        managing: this.managing,
        managePhase: this.session.managePhase,
        cancelingManage: this.cancelingManage,
        listening: this.listening,
        reading: this.reading,
        ready: this.mediaReady && this.state === HardwareState.Ready,
        hardwareReady: this.state === HardwareState.Ready,
        hardwareState: this.state,
        probingClassic: this.probingClassic,
        canProbeClassic: !(this.locked && !this.hasRollbackRecovery),
        message: this.activeNotice,
        error: this.activeNoticeIsError,
        pendingWipes: this.pendingWipes,
        cancelManage: () => { void this.cancelManage() },
        retryListen: () => this.retryListen(),
        probeClassic: () => { void this.probeClassic() },
        verifyPendingWipe: (operationId: string) => { void this.verifyPendingWipe(operationId) },
        retryPendingWipeLedger: (operationId: string) => { void this.retryPendingWipeLedger(operationId) },
        dismissLegacyPendingWipe: (operationId: string) => { void this.dismissLegacyPendingWipe(operationId) },
        compare: () => this.compare(),
        action: (kind: TagAction) => { if (this.decoded) this.request(this.decoded, kind) }
      })
    } else {
      TapStage({
        state: this.state,
        listening: this.listening,
        reading: this.reading,
        managing: this.managing,
        managePhase: this.session.managePhase,
        cancelingManage: this.cancelingManage,
        probingClassic: this.probingClassic,
        canProbeClassic: !(this.locked && !this.hasRollbackRecovery),
        locked: this.locked,
        saved: this.summaries.length > 0,
        compact: this.studio.inspector.left >= 480 && this.netHeight < 400,
        small: this.studio.inspector.isSmallSquare,
        stageHeight: this.studio.inspector.split ? Math.min(452, this.netHeight - 24) : Math.min(360, Math.max(260, this.netHeight * 0.5)),
        message: this.activeNotice,
        error: this.activeNoticeIsError,
        pendingWipes: this.pendingWipes,
        pendingRollbackUid: this.hasRollbackRecovery ? this.session.rollbackRecoveryUid : '',
        cancelManage: () => { void this.cancelManage() },
        retryListen: () => this.retryListen(),
        probeClassic: () => { void this.probeClassic() },
        verifyPendingWipe: (operationId: string) => { void this.verifyPendingWipe(operationId) },
        retryPendingWipeLedger: (operationId: string) => { void this.retryPendingWipeLedger(operationId) },
        dismissLegacyPendingWipe: (operationId: string) => { void this.dismissLegacyPendingWipe(operationId) },
        recoverRollback: () => this.recoverPendingRollback(),
        choose: () => this.choose(),
        retry: () => this.refresh(),
        offline: () => {
          if (!this.summaries.length) this.openCatalog()
          else if (this.studio.inspector.split) this.rightScroller.scrollEdge(Edge.Bottom)
          else this.leftScroller.scrollEdge(Edge.Bottom)
        }
      })
    }
  }

  @Builder
  information() {
    if (this.decoded) {
      PhysicalGrid({ tag: this.decoded })
    } else {
      CapabilityCard({ ecosystem: this.ecosystem, enabledControl: !this.managing && !this.locked && !this.probingClassic,
        choose: () => this.choose() })
    }
  }

  build() {
    Row({ space: 16 }) {
      Scroll(this.leftScroller) {
        Column({ space: 12 }) {
          this.actions()
          if (!this.studio.inspector.split) this.information()
          if (this.decoded || !this.studio.inspector.split) this.shelf()
        }.width('100%').padding({ bottom: 16 })
      }.width(this.studio.inspector.left).height('100%').align(Alignment.Top).scrollBar(BarState.Off)
      if (this.studio.inspector.split) {
        Scroll(this.rightScroller) {
          Column({ space: 12 }) {
            this.information()
            if (!this.decoded) this.shelf()
          }.width('100%').padding({ bottom: 16 })
        }.width(this.studio.inspector.right).height('100%').align(Alignment.Top).scrollBar(BarState.Off)
      }
    }.width('100%').height('100%').justifyContent(FlexAlign.Center)
      .padding({ left: this.studio.margin + this.layout.safeLeftVp, right: this.studio.margin + this.layout.safeRightVp,
        bottom: this.studio.rail ? this.layout.safeBottomVp : 0 })
      .onAreaChange((_old: Area, area: Area) => { this.netHeight = Number(area.height) })
  }
}
