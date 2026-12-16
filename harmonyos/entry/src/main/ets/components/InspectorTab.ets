// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { allowManagement, hardwareStatus } from './StudioPresentation'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { BackupShelf, CapabilityCard, PhysicalGrid, TagDashboard, TapStage } from './TagDashboard'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { HardwareState, BackupSummary, recentBackups, AppSettings, defaults, FilamentVariant, PrinterEcosystem as Eco, TagAction, UiServices, UnifiedDecodedTag, WriteStatus } from './UiModels'

@ComponentV2
export struct InspectorTab {
  @Param settings: AppSettings = defaults()
  @Param mediaReady: boolean = true
  @Param locked: boolean = false
  @Event openCatalog: () => void = () => {}
  @Event choose: () => void = () => {}
  @Event confirmRecovery: (message: Resource, accept: () => void) => void = () => {}
  @Local private netHeight: number = 0
  private readerEpoch: number = -1
  @Param active: boolean = false
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param catalog: FilamentVariant[] = []
  @Param hardware: HardwareState = HardwareState.Unknown
  @Event refresh: () => void = () => {}
  @Event cloneVariant: (variant: FilamentVariant) => void = () => {}

  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private decoded: UnifiedDecodedTag | undefined = undefined
  @Local private notice: ResourceStr = ''
  @Local private noticeIsError: boolean = false
  @Local private busy: boolean = false
  @Local private backups: string[] = []
  @Local private loading: boolean = false
  @Local private backupFailed: boolean = false
  private leftScroller: Scroller = new Scroller()
  private rightScroller: Scroller = new Scroller()
  private backupVersion: number = 0
  private generation: number = 0

  @Computed
  get summaries(): BackupSummary[] { return recentBackups(this.backups) }

  @Computed
  get studio(): StudioLayout {
    return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale)
  }

  @Computed
  get state(): HardwareState { return hardwareStatus(this.hardware, this.ecosystem) }

  aboutToAppear(): void { if (this.active) this.loadBackups() }

  @Monitor('active', 'ecosystem')
  onScopeChanged(): void {
    this.invalidate()
    if (this.active) this.loadBackups()
  }

  private invalidate(): void {
    this.generation++
    this.backupVersion++
    this.backups = []
    if (this.busy) {
      UiServices.actions?.cancelInspector(this.readerEpoch)
    }
    this.busy = false
    this.decoded = undefined
    this.notice = ''
    this.noticeIsError = false
  }

  aboutToDisappear(): void {
    this.invalidate()
  }

  private async inspect(): Promise<void> {
    const port = UiServices.actions
    if (!this.active || this.locked || this.busy) return
    if (this.state !== HardwareState.Ready) {
      this.decoded = undefined
      this.notice = ''
      return
    }
    if (!port) {
      this.notice = $r('app.string.nfc_unavailable')
      this.noticeIsError = true
      return
    }
    const token = ++this.generation
    this.busy = true
    this.decoded = undefined
    this.notice = $r('app.string.hold_tag')
    this.noticeIsError = false
    try {
      const pending = port.inspect(this.ecosystem)
      this.readerEpoch = port.session.tapEpoch
      const tag = await pending
      if (token === this.generation) {
        this.decoded = tag?.ecosystem === this.ecosystem ? tag : undefined
        this.noticeIsError = !this.decoded
        this.notice = this.decoded ? '' :
          port.readerError() === 'NoClassic' ? $r('app.string.no_classic') :
            port.readerError() === 'Timeout' ? $r('app.string.reader_timeout') :
              port.readerError() ? $r('app.string.nfc_unavailable') : $r('app.string.wrong_chip')
      }
    } catch {
      if (token === this.generation) {
        this.notice = $r('app.string.operation_failed')
        this.noticeIsError = true
      }
    } finally {
      if (token === this.generation) {
        this.busy = false
      }
    }
  }

  private async manage(tag: UnifiedDecodedTag, action: TagAction): Promise<void> {
    const port = UiServices.actions
    if (!port || !this.active || this.locked || this.busy || this.decoded?.uidHex !== tag.uidHex || tag.ecosystem !== this.ecosystem) {
      return
    }
    if (!allowManagement(tag, this.settings, action) || (action !== TagAction.Backup && (!this.mediaReady || this.state !== HardwareState.Ready))) {
      return
    }
    const token = ++this.generation
    this.busy = true
    this.noticeIsError = false
    this.notice = action === TagAction.Backup ? $r('app.string.saving') : $r('app.string.retap')
    try {
      const pending = port.manage(action, tag, this.settings)
      this.readerEpoch = port.session.tapEpoch
      const result = await pending
      if (token === this.generation) {
        this.noticeIsError = result.status !== WriteStatus.Success
        this.notice = result.status === WriteStatus.Success ?
          (action === TagAction.Backup ? $r('app.string.inspector_backup_done') : $r('app.string.verified')) :
          result.status === WriteStatus.ReaderUnavailable ? $r('app.string.nfc_unavailable') :
            result.status === WriteStatus.WrittenLedgerFailed ? $r('app.string.written_ledger_failed') : $r('app.string.operation_failed')
      }
    } catch {
      if (token === this.generation) {
        this.notice = $r('app.string.operation_failed')
        this.noticeIsError = true
      }
    } finally {
      if (token === this.generation) {
        this.busy = false
        if (action !== TagAction.Backup) this.decoded = undefined
        this.loadBackups()
        this.refresh()
      }
    }
  }

  private async cancel(): Promise<void> {
    if (!this.busy) return
    const token = ++this.generation
    await UiServices.actions?.cancelInspector(this.readerEpoch)
    if (token !== this.generation) return
    this.notice = ''
    this.busy = false
    this.decoded = undefined
    this.refresh()
    this.loadBackups()
  }

  private async loadBackups(): Promise<void> {
    const token = ++this.backupVersion
    this.loading = true
    this.backupFailed = false
    try {
      const port = UiServices.actions
      if (!port) throw new Error('Backups unavailable')
      const saved = await port.listBackups()
      if (this.backupVersion !== token) return
      this.backups = saved
    } catch {
      if (this.backupVersion !== token) return
      this.backupFailed = true
    } finally {
      if (this.backupVersion === token) this.loading = false
    }
  }

  private request(tag: UnifiedDecodedTag, action: TagAction): void {
    if (action === TagAction.Backup) {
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
    const id = this.decoded?.matchedVariantId
    return id ? this.catalog.find((v: FilamentVariant) => v.id === id) : undefined
  }

  private compare(): void {
    if (this.matched && this.decoded && !this.decoded.isReadOnlyStockSignature &&
      this.ecosystem !== Eco.SNAPMAKER_U1) this.cloneVariant(this.matched)
    else this.openCatalog()
  }

  @Builder
  shelf() {
    BackupShelf({ summaries: this.summaries, values: this.backups, loading: this.loading, failed: this.backupFailed,
      reload: () => this.loadBackups() })
  }

  @Builder
  actions() {
    if (this.decoded) {
      TagDashboard({ tag: this.decoded, settings: this.settings, variant: this.matched, locked: this.locked,
        managing: this.busy, ready: this.mediaReady && this.state === HardwareState.Ready, message: this.notice, error: this.noticeIsError,
        again: () => { if (this.busy) this.cancel(); else this.inspect() }, compare: () => this.compare(),
        action: (kind: TagAction) => { if (this.decoded) this.request(this.decoded, kind) } })
    } else {
      TapStage({ state: this.state, waiting: this.busy, locked: this.locked, saved: this.summaries.length > 0,
        compact: this.studio.inspector.left >= 480 && this.netHeight < 400,
        small: this.studio.inspector.isSmallSquare,
        stageHeight: this.studio.inspector.split ? Math.min(452, this.netHeight - 24) : Math.min(360, Math.max(260, this.netHeight * 0.5)), message: this.notice, error: this.noticeIsError,
        scan: () => this.inspect(), cancel: () => this.cancel(), choose: () => this.choose(), retry: () => this.refresh(),
        offline: () => {
          if (!this.summaries.length) this.openCatalog()
          else if (this.studio.inspector.split) this.rightScroller.scrollEdge(Edge.Bottom)
          else this.leftScroller.scrollEdge(Edge.Bottom)
        } })
    }
  }

  @Builder
  information() {
    if (this.decoded) {
      PhysicalGrid({ tag: this.decoded })
    } else {
      CapabilityCard({ ecosystem: this.ecosystem, enabledControl: !this.busy && !this.locked, choose: () => this.choose() })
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
