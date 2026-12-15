// SPDX-License-Identifier: GPL-3.0-or-later
import type { common } from '@kit.AbilityKit'
import { preferences } from '@kit.ArkData'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { util } from '@kit.ArkTS'
import { nfcController, tag } from '@kit.ConnectivityKit'
import { defaults, HardwareState, TagAction, UiServices, WriteStatus } from '../components/UiModels'
import type { AppSettings, MultiProtocolWriteOutcome as Outcome, SpoolActions, SpoolRecord,
  UnifiedDecodedTag, WriteRequest } from '../components/UiModels'
import { parseCatalogJson } from '../domain/CatalogModels'
import type { CatalogDocument, FilamentVariant, LabColor } from '../domain/CatalogModels'
import { DumpStore } from '../domain/DumpStore'
import { FilamentMatcher } from '../domain/FilamentMatcher'
import type { MatchCandidate, MatchResult, SnapQuery } from '../domain/FilamentMatcher'
import { HarmonyPreferencesSettingsStore } from '../domain/SettingsModels'
import type { AppSettings as StoredSettings, SettingsStore } from '../domain/SettingsModels'
import { HarmonyRdbSpoolLedger } from '../domain/SpoolLedgerModels'
import type { WriteProgress, SpoolLedgerRepository, SpoolRecord as StoredSpool, SpoolWithAllocations,
  TagAllocation } from '../domain/SpoolLedgerModels'
import { UidAllocator } from '../domain/UidAllocator'
import type { VariantCapacity } from '../domain/UidAllocator'
import { equal, hex } from '../nfc/Bytes'
import { PrinterEcosystem as Eco, TagChipFamily, ecosystemFromId, ecosystemMetadata } from '../nfc/PrinterEcosystem'
import { MultiProtocolWriteOutcome, UnifiedDecodedTag as Decoded } from '../nfc/MultiProtocolModels'
import type { MultiProtocolWriteConfig, FilamentWriteProfile } from '../nfc/MultiProtocolModels'
import { ProtocolAdapterBootstrap } from '../nfc/ProtocolAdapterBootstrap'
import { NfcReaderBridge } from '../nfc/io/NfcReaderBridge'
import { HarmonyMifareTagIo } from '../nfc/io/HarmonyMifareTagIo'
import { AccessBitMode as Mode, TagTargetType } from '../nfc/protocols/ams/AccessBitMode'
import { WritePhase as Phase, WriteSessionView } from './WriteSession'
import type { ActiveSessionRecord, ReaderOwner, TapPermit, WritePresentation, WriteSessionParams } from './WriteSession'
import { CuidWipeEngine } from '../nfc/protocols/ams/CuidWipeEngine'

function uiSettings(s: StoredSettings): AppSettings {
  return {
    selectedEcosystemId: ecosystemFromId(s.selectedEcosystemId), tagType: s.tagType,
    // The settings sheet exposes only these two modes. Never silently apply a legacy permanent lock.
    cuidAccessMode: s.cuidAccessMode === 'ORIGINAL_878787' ? 'ORIGINAL_878787' : 'REUSABLE_8F0787',
    hapticsEnabled: s.hapticsEnabled, soundEnabled: s.soundEnabled, confirmFullLockCuid: s.confirmFullLockCuid,
    unsupportedMifareHardware: s.unsupportedMifareHardware
  }
}

function accessMode(settings: AppSettings): Mode {
  if (settings.tagType === 'FUID' || settings.cuidAccessMode === 'ORIGINAL_878787') return Mode.BAMBU_ORIGINAL_878787
  if (settings.cuidAccessMode === 'FULL_LOCK_07878F') throw new Error('Permanent lock is not supported by this UI')
  return Mode.CUID_REUSABLE_8F0787
}

export function profile(v: FilamentVariant): FilamentWriteProfile {
  return {
    category: v.category, finish: v.finish, colorType: v.colorType,
    id: v.id, material: v.material, materialIds: v.materialIds, variantIds: v.variantIds,
    nameEn: v.nameEn, nameZh: v.nameZh, primaryRgbaHex: v.primaryRgbaHex, colorHexes: v.colorHexes,
    nozzleTempMinC: v.nozzleTempMinC, nozzleTempMaxC: v.nozzleTempMaxC, bedTempC: v.bedTempC,
    dryingTempC: v.dryingTempC ?? 0, dryingHours: v.dryingHours ?? 0, diameterMm: v.diameterMm,
    defaultWeightG: v.defaultWeightG
  }
}

function failed(detail: string): Outcome {
  return { status: WriteStatus.Error, detail: detail }
}

interface VerifiedWrite {
  record: StoredSpool
  uid: string
  weight: number
  oldUid?: string
  warning?: WriteProgress
  operationId: string
  sessionId: string
}

function sameReceipt(a: VerifiedWrite, b: VerifiedWrite): boolean {
  return a.operationId === b.operationId && a.sessionId === b.sessionId && a.uid === b.uid &&
    a.record.spoolId === b.record.spoolId && a.record.tagCount === b.record.tagCount &&
    a.record.protocolId === b.record.protocolId && a.record.variantId === b.record.variantId &&
    a.warning === b.warning && a.oldUid === b.oldUid && a.weight === b.weight
}

interface Backup {
  createdAt?: number
  profile: UnifiedDecodedTag
  rawData48?: string
  firmwareDump?: string
}

let sequence: number = 0

export class SpoolSnapTapRuntime implements SpoolActions {
  private readonly repository: SpoolLedgerRepository
  private readonly store: SettingsStore
  private readonly bridge: NfcReaderBridge
  private readonly document: CatalogDocument
  private readonly dumps: DumpStore
  private readonly allocator: UidAllocator
  private readonly matcher: FilamentMatcher = new FilamentMatcher()
  private readonly variants: Map<string, FilamentVariant> = new Map<string, FilamentVariant>()
  private cached: AppSettings = defaults()
  private backups?: preferences.Preferences
  private inspected?: Decoded
  readonly session: WriteSessionView = new WriteSessionView()
  private active?: ActiveSessionRecord
  private pending?: (info?: tag.TagInfo) => void
  private reader?: (enabled: boolean, permit: TapPermit) => void
  private readerFailure: string = ''
  private noClassic: boolean = false
  private journal?: preferences.Preferences
  private outstanding?: VerifiedWrite
  private commits: Promise<void> = Promise.resolve()
  private permit?: TapPermit
  private drained: Promise<void> = Promise.resolve()
  private resolveDrain?: () => void
  private registeredPermit?: TapPermit
  private foreground: boolean = true
  private mutating: boolean = false
  private flightPersisted: boolean = false
  private isolated: boolean = false
  private waitingEco?: Eco

  constructor(ledger: SpoolLedgerRepository, settings: SettingsStore, bridge: NfcReaderBridge,
    catalog: CatalogDocument, dumpStore: DumpStore) {
    this.repository = ledger
    this.store = settings
    this.bridge = bridge
    this.document = catalog
    this.dumps = dumpStore
    this.allocator = new UidAllocator(ledger)
    for (const v of catalog.variants) this.variants.set(v.id, v)
  }

  static async open(context: common.UIAbilityContext): Promise<SpoolSnapTapRuntime> {
    try {
      const resources = context.resourceManager
      const bytes = await resources.getRawFileContent('rfid/catalog.json')
      const catalog = parseCatalogJson(util.TextDecoder.create('utf-8').decodeToString(bytes))
      const dumps = new DumpStore(await resources.getRawFileContent('rfid/dumps.bin'))
      const header = dumps.readHeader()
      if (header.recordCount !== catalog.dumpCount || !catalog.upstreamCommit.startsWith(header.upstreamCommitPrefix)) {
        throw new Error('Catalog and dump versions differ')
      }
      const ledger = new HarmonyRdbSpoolLedger(context)
      await ledger.listSpools()
      const settings = new HarmonyPreferencesSettingsStore(context)
      try {
        await settings.migrateManualRecords(context)
      } catch {
        hilog.warn(0, 'SpoolRuntime', 'Unable to migrate manual records')
      }
      const runtime = new SpoolSnapTapRuntime(ledger, settings,
        new NfcReaderBridge(ProtocolAdapterBootstrap.registerAll()), catalog, dumps)
      runtime.backups = await preferences.getPreferences(context, { name: 'spool_tag_backups' })
      runtime.journal = await preferences.getPreferences(context, { name: 'spool_pending_writes' })
      await runtime.initialize()
      return runtime
    } catch (error) {
      throw new Error('Unable to open offline runtime: ' + (error as Error).message)
    }
  }

  async initialize(): Promise<void> {
    this.cached = uiSettings(await this.store.getSettings())
    let saved: string
    try {
      saved = await this.journal?.get('verified', '') as string
    } catch {
      this.isolate()
      return
    }
    if (saved) {
      try {
        const receipt = JSON.parse(saved) as VerifiedWrite
        if (!receipt?.operationId || !receipt.record?.spoolId || !receipt.uid) throw new Error('Invalid receipt')
        this.outstanding = receipt
        await this.commitVerified()
      } catch {
        if (!this.outstanding) this.isolate()
      }
    }
    if (!this.outstanding && !this.isolated) await this.recover()
  }

  private isolate(): void {
    this.isolated = true
    this.session.statusNotice = 'SafetyStopped'
    this.session.setPhase(Phase.SafetyStopped)
  }

  private project(record: ActiveSessionRecord, phase: Phase): void {
    const view = this.session
    // Keep the public projection detached even if a consumer bypasses readonly typing.
    view.params = JSON.parse(JSON.stringify(record.params)) as WriteSessionParams
    view.ownerTab = record.params.sourceTab
    view.sessionId = record.sessionId
    view.operationId = record.operationId
    view.firstUid = record.firstUid
    view.completedSides = phase === Phase.Completed ? record.totalSides : record.firstUid ? 1 : 0
    view.lastUid = phase === Phase.Completed ? record.targetIdentity : undefined
    view.overwriteUid = record.overwriteContext?.uid ?? ''
    view.setPhase(phase)
  }

  private async recover(): Promise<void> {
    const rows = await this.repository.listSpools()
    const held = rows.filter((row: SpoolWithAllocations) => row.session && !row.session.acknowledged)
    if (held.length > 1) {
      this.isolate()
      return
    }
    const row = held[0]
    const a = row?.session
    if (!a) {
      // Databases predating write_sessions may contain a torn assignment but no
      // operation evidence. It must never be silently converted into a fresh plan.
      for (const old of rows) {
        if (old.session || old.spool.status !== 'ACTIVE') continue
        const pending = old.allocations.find((t: TagAllocation) => t.state === 'IN_FLIGHT' ||
          t.state === 'TEAR_PENDING' || t.state === 'LEAKY_WRITTEN' || t.state === 'SELF_TEST_PENDING')
        if (!pending) continue
        const id = 'legacy-' + old.spool.spoolId
        const orphan: ActiveSessionRecord = {
          sessionId: id, operationId: id + '-' + pending.side, allocationRef: old.spool.spoolId,
          sideIndex: pending.side, totalSides: old.spool.tagCount, phase: Phase.SafetyStopped,
          targetIdentity: pending.uidHex, catalogVersion: '', serial: '',
          params: {
            sourceTab: 3, variantId: old.spool.variantId, ecosystemId: ecosystemFromId(old.spool.protocolId),
            tagType: old.spool.tagType === 'CUID' ? 'CUID' : 'FUID',
            cuidAccessMode: old.spool.accessMode === '878787' ? 'ORIGINAL_878787' : 'REUSABLE_8F0787',
            dualTag: old.spool.tagCount === 2, spoolWeightG: pending.weightG
          }
        }
        if (!await this.repository.saveSession(orphan)) throw new Error('Legacy assignment changed')
        this.active = orphan
        this.project(orphan, Phase.SafetyStopped)
        return
      }
      return
    }
    this.active = a
    const p = a.params
    const side = row.allocations.find((t: TagAllocation) => t.side === a.sideIndex)
    const first = row.allocations.find((t: TagAllocation) => t.side === 1 && t.state === 'WRITTEN')
    let phase = Phase.SafetyStopped
    const valid = a.sessionId.length > 0 && a.operationId === a.sessionId + '-' + a.sideIndex &&
      row.spool.status === 'ACTIVE' && a.allocationRef === row.spool.spoolId && p.variantId === row.spool.variantId &&
      p.ecosystemId === row.spool.protocolId && a.totalSides === (p.dualTag ? 2 : 1) &&
      this.variants.has(p.variantId) && a.catalogVersion === this.document.upstreamCommit &&
      (a.sideIndex === 1 || (a.sideIndex === 2 && !!first && first.uidHex === a.firstUid && a.totalSides === 2))
    // Current-side evidence always takes precedence over a verified first side.
    if (valid && side && (side.state === 'TEAR_PENDING' || side.state === 'IN_FLIGHT')) {
      if (p.ecosystemId === Eco.AMS_COMPATIBLE && a.targetIdentity === side.uidHex && a.resumeUids?.length &&
        a.resumeUids.every((uid: string) => uid === a.originalUid || uid === a.targetIdentity)) {
        phase = Phase.AwaitingRetapSameTag
      }
    } else if (valid && side?.state === 'WRITTEN' && a.sideIndex === a.totalSides &&
      a.committedOperation === a.operationId && side.uidHex === a.targetIdentity) {
      phase = Phase.Completed
      await this.repository.closeSession(a.allocationRef, a.sessionId)
      this.active = undefined
    } else if (valid && (side?.state === 'RESERVED' || (!side && p.ecosystemId !== Eco.AMS_COMPATIBLE))) {
      if (a.overwriteContext && a.overwriteContext.expires > Date.now()) phase = Phase.ConfirmOverwrite
      else if (a.sideIndex === 2 && first) {
        a.overwriteContext = undefined
        phase = Phase.AwaitingSideTwo
      } else if (a.sideIndex === 1) {
        await this.repository.closeSession(a.allocationRef, a.sessionId)
        this.active = undefined
        return
      }
    }
    a.phase = phase
    this.project(a, phase)
  }

  present(host: WritePresentation): void { this.session.presentation = host }

  resetDraft(): void {
    if (this.active || this.permit || this.outstanding || this.isolated) return
    const v = this.session
    v.params = undefined
    v.sessionId = ''
    v.operationId = ''
    v.firstUid = undefined
    v.lastUid = undefined
    v.completedSides = 0
    v.overwriteUid = ''
    v.statusNotice = ''
    v.setPhase(Phase.Idle)
  }

  bind(): void {
    UiServices.actions = this
    UiServices.match = (sample: LabColor, text: string): MatchCandidate[] =>
      this.matcher.match(this.document.variants, { primaryLab: sample, ocrText: text, topK: 6 }).candidates
    UiServices.matchQuery = (query: SnapQuery): MatchResult =>
      this.matcher.match(this.document.variants, query)
  }

  unbind(): void {
    this.inspected = undefined
    if (UiServices.actions === this) {
      UiServices.actions = undefined
      UiServices.match = undefined
      UiServices.matchQuery = undefined
    }
  }

  catalog(): FilamentVariant[] { return this.document.variants }
  settings(): AppSettings { return uiSettings(this.cached) }

  async saveSettings(settings: AppSettings): Promise<void> {
    this.cached = uiSettings(settings)
    await this.store.saveSettings(this.cached)
  }

  hardware(): HardwareState {
    try {
      if (!canIUse('SystemCapability.Communication.NFC.Core') || !canIUse('SystemCapability.Communication.NFC.Tag')) return HardwareState.NoHardware
      if (!nfcController.isNfcOpen()) return HardwareState.Disabled
      return this.noClassic || this.cached.unsupportedMifareHardware ? HardwareState.NoClassic : HardwareState.Ready
    } catch {
      return HardwareState.Unknown
    }
  }

  setReader(control: (enabled: boolean, permit: TapPermit) => void): void {
    this.reader = control
  }

  readerError(): string { return this.readerFailure }

  readerUnavailable(reason: string): void {
    this.readerFailure = reason
    if (this.pending) this.pending()
    else if (reason === 'NFC off' && this.permit && !this.mutating) this.revoke(this.permit)
    UiServices.hardwareChanged?.()
  }

  onTagDiscovered(info: tag.TagInfo, permit?: TapPermit): void {
    if (!this.pending || !this.permit || (permit && permit !== this.permit) || !this.current(this.permit)) return
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      if (info.technology.includes(tag.MIFARE_CLASSIC)) {
        this.noClassic = false
        UiServices.hardwareChanged?.()
      } else if (info.technology.includes(tag.NFC_A)) {
        try {
          const a = tag.getNfcA(info)
          const sak = a.getSak() & 255
          const atqa = a.getAtqa()
          if ((sak === 8 || sak === 136) && atqa.length === 2 && atqa[0] === 4 && atqa[1] === 0) {
            this.noClassic = true
            if (!this.cached.unsupportedMifareHardware) {
              this.cached = uiSettings({
                selectedEcosystemId: this.cached.selectedEcosystemId,
                tagType: this.cached.tagType,
                cuidAccessMode: this.cached.cuidAccessMode,
                hapticsEnabled: this.cached.hapticsEnabled,
                soundEnabled: this.cached.soundEnabled,
                confirmFullLockCuid: this.cached.confirmFullLockCuid,
                unsupportedMifareHardware: true
              })
              void this.store.saveSettings(this.cached).catch(() => {})
            }
            if (!this.waitingEco || ecosystemMetadata(this.waitingEco).chipFamily === TagChipFamily.MIFARE_CLASSIC_1K) {
              this.readerUnavailable('NoClassic')
              return
            }
            UiServices.hardwareChanged?.()
          }
        } catch {
          this.readerUnavailable('NFC-A metadata unavailable')
          return
        }
      }
      this.pending(info)
    } else this.readerUnavailable('NFC unavailable')
  }

  private acquire(owner: ReaderOwner, record?: ActiveSessionRecord): TapPermit | undefined {
    if (this.permit || !this.foreground || this.isolated || (owner !== 'write' &&
      (this.active || this.outstanding || this.session.isActive))) return undefined
    const permit: TapPermit = {
      owner: owner, sessionId: record?.sessionId ?? '', sideIndex: record?.sideIndex ?? 0,
      operationId: record?.operationId ?? owner + '-' + (++sequence), tapEpoch: ++this.session.tapEpoch
    }
    this.permit = permit
    this.drained = new Promise<void>((resolve) => { this.resolveDrain = resolve })
    this.session.readerOwner = owner
    if (record) this.project(record, Phase.WaitingForTag)
    else this.session.setPhase(this.session.phase)
    return permit
  }

  private current(token: TapPermit): boolean {
    if (token !== this.permit) return false
    if (this.mutating) return true
    return this.foreground && token.tapEpoch === this.session.tapEpoch &&
      (token.owner !== 'write' || (this.active?.sessionId === token.sessionId &&
        this.active.operationId === token.operationId && this.active.sideIndex === token.sideIndex))
  }

  private waitForTag(token: TapPermit, ecosystem: Eco): Promise<tag.TagInfo | undefined> {
    this.readerFailure = ''
    const hardware = this.hardware()
    if (hardware !== HardwareState.Ready && hardware !== HardwareState.NoClassic) {
      this.readerUnavailable('NFC unavailable')
      return Promise.resolve(undefined)
    }
    this.waitingEco = ecosystem
    return new Promise<tag.TagInfo | undefined>((resolve) => {
      const timeout = setTimeout(() => {
        if (this.current(token) && this.pending) this.readerUnavailable('Timeout')
      }, 30000)
      this.pending = (info?: tag.TagInfo): void => {
        if (this.permit !== token) return
        clearTimeout(timeout)
        this.pending = undefined
        this.waitingEco = undefined
        if (info && token.owner === 'write') this.session.setPhase(Phase.Preparing)
        resolve(info)
      }
      try {
        this.registeredPermit = token
        this.reader?.(true, token)
      } catch {
        this.readerUnavailable('Registration failed')
      }
    })
  }

  private unregister(token: TapPermit): void {
    if (this.registeredPermit !== token) return
    this.registeredPermit = undefined
    this.reader?.(false, token)
  }

  private finishReader(token: TapPermit): void {
    if (token !== this.permit) return
    this.unregister(token)
    this.permit = undefined
    this.mutating = false
    this.flightPersisted = false
    this.session.readerOwner = undefined
    this.session.setPhase(this.session.phase)
    this.resolveDrain?.()
    this.resolveDrain = undefined
  }

  private revoke(token: TapPermit): Promise<void> {
    if (token !== this.permit || this.mutating || token.tapEpoch !== this.session.tapEpoch) return this.drained
    this.session.tapEpoch++
    this.pending?.()
    this.unregister(token)
    return this.drained
  }

  cancelTap(operationId: string, tapEpoch: number): Promise<void> {
    const t = this.permit
    if (t?.owner !== 'write' || t.operationId !== operationId || t.tapEpoch !== tapEpoch ||
      (this.session.phase !== Phase.WaitingForTag && this.session.phase !== Phase.Preparing)) return Promise.resolve()
    return this.revoke(t)
  }

  cancelInspector(epoch: number): Promise<void> {
    const t = this.permit
    return t && t.owner !== 'write' && t.tapEpoch === epoch ? this.revoke(t) : Promise.resolve()
  }

  pauseForBackground(): void {
    if (!this.foreground) return
    this.foreground = false
    const t = this.permit
    if (t && !this.mutating) this.revoke(t)
    else {
      this.session.tapEpoch++
      if (t) this.unregister(t)
    }
  }

  resumeForeground(): void { this.foreground = true }

  async abandonSession(sessionId: string): Promise<boolean> {
    if (this.permit || this.outstanding || this.isolated || !this.active || this.active.sessionId !== sessionId) return false
    const active = this.active
    const token = this.acquire('write', active)
    if (!token) return false
    this.session.setPhase(Phase.ReconcilingLedger)
    try {
      if (!await this.release(active, true)) return false
      this.active = undefined
      if (active.phase === Phase.SafetyStopped) await this.recover()
      return true
    } catch {
      return false
    } finally {
      if (this.active) this.project(this.active, this.active.phase)
      this.finishReader(token)
      if (!this.active) this.resetDraft()
    }
  }

  private async release(active: ActiveSessionRecord, explicit: boolean = false): Promise<boolean> {
    if (!active.allocationRef) return true
    const rows = await this.repository.listSpools()
    const row = rows.find((r: SpoolWithAllocations) => r.session?.sessionId === active.sessionId)
    if (!row) return true
    if (!explicit && row.allocations.some((t: TagAllocation) => t.state !== 'RESERVED')) return false
    return this.repository.closeSession(active.allocationRef, active.sessionId)
  }

  private async decode(d: Decoded): Promise<UnifiedDecodedTag> {
    let cuid = false
    let knownCuid = false
    if (d.ecosystem === Eco.AMS_COMPATIBLE && !d.amsLocked) {
      const rows = await this.repository.listSpools()
      const row = rows.find((r: SpoolWithAllocations) => r.spool.protocolId === Eco.AMS_COMPATIBLE &&
        r.allocations.some((a: TagAllocation) => a.uidHex === d.uidHex && a.state !== 'RECLAIMED' && a.state !== 'RESERVED' && a.state !== 'FAILED'))
      try {
        knownCuid = row?.spool.tagType === 'CUID' || (await this.journal?.get('wipe-' + d.uidHex, false)) === true
      } catch (error) {
        knownCuid = false
      }
      cuid = (row?.spool.tagType ?? this.cached.tagType) === 'CUID'
    }
    let matchedVariantId: string | undefined = undefined
    const rawMatId = d.extraFields.get('materialId')
    const rawVarId = d.extraFields.get('variantId')
    if (rawMatId || rawVarId) {
      const hit = this.document.variants.find((v: FilamentVariant) =>
        (rawVarId && v.variantIds.includes(rawVarId)) ||
        (rawMatId && v.materialIds.includes(rawMatId) &&
          (d.colorHexes.length === 0 || v.primaryRgbaHex.slice(0, 6).toUpperCase() === d.colorHexes[0].replace('#', '').slice(0, 6).toUpperCase())))
      if (hit) matchedVariantId = hit.id
    }
    const modeLabel = d.amsAccessMode === Mode.BAMBU_ORIGINAL_878787 ? '878787' :
      d.amsAccessMode === Mode.CUID_REUSABLE_8F0787 ? '8F0787' :
        d.amsAccessMode === Mode.FACTORY_BLANK_FF0780 ? 'FF0780' :
          d.amsAccessMode === Mode.CUID_FULL_LOCK_07878F ? '07878F' : undefined
    return {
      ecosystem: d.ecosystem, uidHex: d.uidHex, techLabel: d.techLabel, materialType: d.materialType,
      detailedType: d.detailedType, colorHexes: d.colorHexes, minHotendC: d.minHotendC,
      maxHotendC: d.maxHotendC, bedTempC: d.bedTempC, spoolWeightG: d.spoolWeightG,
      remainingWeightG: d.remainingWeightG, filamentLengthM: d.filamentLengthM, serialOrTrayId: d.serialOrTrayId,
      materialId: rawMatId, variantId: rawVarId, productionDate: d.extraFields.get('productionDate'),
      amsAccessMode: modeLabel, sectorModes: d.sectorModes, matchedVariantId: matchedVariantId,
      isReadOnlyStockSignature: d.isReadOnlyStockSignature,
      signatureStatus: d.signatureStatus,
      canWipeCuid: cuid && (d.partialWipe === true || (knownCuid && d.factoryKeys === true) ||
        d.amsAccessMode === Mode.CUID_REUSABLE_8F0787 || d.amsAccessMode === Mode.BAMBU_ORIGINAL_878787),
      canRestoreCuid: cuid && !d.factoryKeys && d.amsAccessMode === Mode.FACTORY_BLANK_FF0780
    }
  }

  async listBackups(): Promise<string[]> {
    if (!this.backups) return []
    try {
      const snapshots = await this.backups.getAll() as Record<string, preferences.ValueType>
      const values: string[] = []
      for (const key of Object.keys(snapshots)) {
        const value = snapshots[key]
        if (typeof value === 'string') values.push(value)
      }
      return values
    } catch (error) {
      throw new Error('Unable to read local backups')
    }
  }

  async markEmpty(id: string): Promise<boolean> {
    if (this.permit || this.active || this.isolated || this.outstanding?.record.spoolId === id) return false
    return this.allocator.markSpoolEmptyAndReclaim(id)
  }

  async updateNote(id: string, note: string | null): Promise<boolean> {
    if (this.permit || this.session.isActive) return false
    return this.repository.updateNote(id, note)
  }

  async capacities(): Promise<Map<string, VariantCapacity>> {
    return this.allocator.computeAllCapacities(this.document.variants)
  }

  async inspect(ecosystem: Eco): Promise<UnifiedDecodedTag | undefined> {
    const token = this.acquire('inspect')
    if (!token) return undefined
    this.inspected = undefined
    try {
      const info = await this.waitForTag(token, ecosystem)
      if (!info || !this.current(token)) return undefined
      const d = await this.bridge.dispatch(info, ecosystem)
      if (!this.current(token) || !(d instanceof Decoded)) return undefined
      const result = await this.decode(d)
      if (!this.current(token)) return undefined
      this.inspected = d
      return result
    } finally {
      this.finishReader(token)
    }
  }

  async manage(action: TagAction, target: UnifiedDecodedTag, settings: AppSettings): Promise<Outcome> {
    const d = this.inspected
    if (this.permit || !d || target.uidHex !== d.uidHex || target.ecosystem !== d.ecosystem ||
      settings.selectedEcosystemId !== d.ecosystem) return failed('Inspect this tag first')
    const token = this.acquire('manage')
    if (!token) return failed('Busy')
    settings = uiSettings(settings)
    try {
      if (action === TagAction.Backup) {
        const backup: Backup = {
          createdAt: Date.now(), profile: await this.decode(d), rawData48: d.rawData48 ? hex(d.rawData48) : undefined,
          firmwareDump: d.firmwareDump ? hex(d.firmwareDump) : undefined
        }
        const snapshot = JSON.stringify(backup)
        if (this.backups) {
          await this.backups.put(d.ecosystem + '-' + d.uidHex, snapshot)
          await this.backups.flush()
        }
        return { status: WriteStatus.Success, uidHex: d.uidHex, backup: snapshot }
      }
      if (d.ecosystem !== Eco.AMS_COMPATIBLE || settings.tagType !== 'CUID' ||
        !(action === TagAction.Wipe ? target.canWipeCuid : target.canRestoreCuid)) return failed('CUID required')
      const info = await this.waitForTag(token, d.ecosystem)
      if (!this.current(token)) return failed('Cancelled')
      if (!info && this.readerFailure) return { status: WriteStatus.ReaderUnavailable, detail: this.readerFailure }
      if (canIUse('SystemCapability.Communication.NFC.Tag')) {
        if (!info || hex(new Uint8Array(info.uid)) !== d.uidHex ||
          !info.technology.includes(tag.MIFARE_CLASSIC)) return failed('Retap the inspected tag')
      } else return failed('NFC unavailable')
      const current = await this.bridge.dispatch(info, d.ecosystem)
      if (!this.current(token) || !(current instanceof Decoded) || !current.rawData48 || !d.rawData48 ||
        current.factoryKeys !== d.factoryKeys || current.partialWipe !== d.partialWipe ||
        !equal(current.rawData48, d.rawData48) || current.amsAccessMode !== d.amsAccessMode) {
        return failed('Inspected tag changed')
      }
      const allowed = await this.decode(current)
      if (!this.current(token) || !(action === TagAction.Wipe ? allowed.canWipeCuid : allowed.canRestoreCuid)) {
        return failed('Action unavailable')
      }
      this.inspected = undefined
      const io = new HarmonyMifareTagIo(info)
      io.guard = {
        isCurrent: () => this.current(token),
        commitRf: () => {
          if (!this.current(token)) throw new Error('Cancelled')
          this.mutating = true
        }
      }
      if (action === TagAction.Restore) {
        await CuidWipeEngine.restoreUnlockedRecoveryTag(io, accessMode(settings))
        return { status: WriteStatus.Success, uidHex: d.uidHex }
      }
      // Remember ownership across interrupted erases, even when every sector is already unlocked.
      if (this.journal) {
        await this.journal.put('wipe-' + d.uidHex, true)
        await this.journal.flush()
      }
      if (!this.current(token)) return failed('Cancelled')
      const result = await CuidWipeEngine.wipeToBlank(io)
      if (result.status === WriteStatus.Success) {
        try {
          await this.allocator.reclaimWipedCuidUid(d.uidHex)
          if (this.journal) {
            await this.journal.delete('wipe-' + d.uidHex)
            await this.journal.flush()
          }
        } catch {
          return { status: WriteStatus.WrittenLedgerFailed, uidHex: result.newUidHex }
        }
      } else if (result.status === 'ReadOnlyBlock0AbortedSafely' && this.journal) {
        try {
          await this.journal.delete('wipe-' + d.uidHex)
          await this.journal.flush()
        } catch {
          // Ignore journal cleanup error after safe FUID read-only abort.
        }
      }
      return { status: result.status, uidHex: result.newUidHex }
    } catch (e) {
      return failed((e as Error).message)
    } finally {
      this.finishReader(token)
    }
  }

  private spool(a: ActiveSessionRecord): StoredSpool {
    const p = a.params
    return {
      spoolId: a.allocationRef, protocolId: p.ecosystemId, variantId: p.variantId, status: 'ACTIVE',
      tagCount: a.sideIndex, accessMode: p.ecosystemId === Eco.AMS_COMPATIBLE ? p.cuidAccessMode : '',
      createdAt: Date.now(), emptiedAt: null, note: null, remainingWeightG: p.remainingWeightG
    }
  }

  private newSession(q: WriteRequest): ActiveSessionRecord {
    const now = Date.now()
    const id = 'tag-' + now.toString(36) + '-' + (++sequence).toString(36)
    const params: WriteSessionParams = {
      sourceTab: q.sourceTab ?? 0, variantId: q.variant.id, ecosystemId: q.settings.selectedEcosystemId,
      tagType: q.settings.tagType, cuidAccessMode: q.settings.cuidAccessMode, dualTag: q.dualTagCount === 2,
      spoolWeightG: q.customWeightG, remainingWeightG: q.remainingWeightG, targetSpoolId: q.targetSpoolId
    }
    return {
      sessionId: id, operationId: id + '-1', allocationRef: params.ecosystemId === Eco.AMS_COMPATIBLE ? '' : id,
      params: params, sideIndex: 1, totalSides: q.dualTagCount, phase: Phase.Idle,
      catalogVersion: this.document.upstreamCommit, serial: (((now + sequence) % 999999) + 1).toString()
    }
  }

  private matches(a: ActiveSessionRecord, q: WriteRequest): boolean {
    const p = a.params
    return p.variantId === q.variant.id && p.sourceTab === (q.sourceTab ?? 0) &&
      p.ecosystemId === q.settings.selectedEcosystemId && p.tagType === q.settings.tagType &&
      p.cuidAccessMode === q.settings.cuidAccessMode && p.spoolWeightG === q.customWeightG &&
      p.remainingWeightG === q.remainingWeightG && p.targetSpoolId === q.targetSpoolId &&
      a.sideIndex === q.tagIndex && a.totalSides === q.dualTagCount && a.firstUid === q.previousUid
  }

  // The same queue owns persistence, replay and deletion. A queued stale read is a no-op.
  private commitVerified(receipt?: VerifiedWrite): Promise<void> {
    const entry = receipt ?? this.outstanding
    if (!entry) return this.commits
    const run = this.commits.then(async (): Promise<void> => {
      if (entry !== this.outstanding) return
      if (receipt && this.journal) {
        const prior = await this.journal.get('verified', '') as string
        if (prior && !sameReceipt(JSON.parse(prior) as VerifiedWrite, entry)) throw new Error('Receipt conflict')
        await this.journal.put('verified', JSON.stringify(entry))
        await this.journal.flush()
      }
      await this.applyReceipt(entry)
    })
    this.commits = run.catch(() => {})
    return run
  }

  private async applyReceipt(entry: VerifiedWrite): Promise<void> {
    const s = entry.record
    const side = s.tagCount
    const rows = await this.repository.listSpools()
    const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === s.spoolId)
    const a = row?.session
    const tagRow = row?.allocations.find((t: TagAllocation) => t.side === side)
    if (!a || !tagRow || a.sessionId !== entry.sessionId || a.allocationRef !== s.spoolId ||
      a.params.ecosystemId !== s.protocolId || a.params.variantId !== s.variantId ||
      a.params.spoolWeightG !== entry.weight || tagRow.uidHex !== entry.uid ||
      entry.operationId !== a.sessionId + '-' + side ||
      (entry.warning && entry.warning !== 'LEAKY_WRITTEN' && entry.warning !== 'SELF_TEST_PENDING')) {
      this.isolate()
      throw new Error('Receipt mismatch')
    }
    this.active = a
    this.project(a, Phase.ReconcilingLedger)
    if (a.committedOperation !== entry.operationId) {
      if (a.operationId !== entry.operationId || side !== a.sideIndex || a.targetIdentity !== entry.uid ||
        a.previousUid !== entry.oldUid || tagRow.state !== 'IN_FLIGHT') {
        this.isolate()
        throw new Error('Unexpected assignment')
      }
      a.committedOperation = entry.operationId
      a.resumeUids = undefined
      a.overwriteContext = undefined
      a.previousUid = undefined
      if (entry.warning) a.phase = Phase.SafetyStopped
      else if (side < a.totalSides) {
        a.firstUid = entry.uid
        a.sideIndex = 2
        a.operationId = a.sessionId + '-2'
        a.phase = Phase.AwaitingSideTwo
      } else {
        a.phase = Phase.Completed
      }
      let saved: boolean
      if (s.protocolId !== Eco.AMS_COMPATIBLE) {
        saved = await this.repository.recordProtocolTag(s, entry.uid, entry.weight, a)
      } else if (entry.warning) {
        saved = await this.allocator.markProgress(s.spoolId, side, entry.warning, entry.oldUid, a)
      } else {
        saved = await this.allocator.markTagWritten(s.spoolId, side, s.createdAt, entry.oldUid, a)
      }
      if (!saved) throw new Error('Ledger mismatch')
    } else if (tagRow.state !== (entry.warning ?? 'WRITTEN') || tagRow.writtenAt === null) {
      this.isolate()
      throw new Error('Missing verified assignment')
    }
    // The next side is durable before removing the only external receipt.
    if (this.journal) {
      try {
        const raw = await this.journal.get('verified', '') as string
        if (raw) {
          if (!sameReceipt(JSON.parse(raw) as VerifiedWrite, entry)) {
            this.isolate()
            throw new Error('Journal changed')
          }
          await this.journal.delete('verified')
        }
        await this.journal.flush()
      } catch (error) {
        throw new Error('Journal cleanup failed')
      }
    }
    if (a.phase === Phase.Completed && !await this.repository.closeSession(a.allocationRef, a.sessionId)) {
      throw new Error('Session cleanup failed')
    }
    this.outstanding = undefined
    this.active = a.phase === Phase.Completed ? undefined : a
    this.project(a, a.phase)
    this.session.statusNotice = entry.warning ?? 'Success'
    this.session.revision++
  }

  private async persistFlight(a: ActiveSessionRecord, token: TapPermit): Promise<void> {
    if (!this.current(token)) throw new Error('Cancelled')
    if (this.mutating || this.flightPersisted) return
    const pending = JSON.parse(JSON.stringify(a)) as ActiveSessionRecord
    // The allocation is IN_FLIGHT on disk, but the execution permit remains revocable.
    pending.phase = Phase.Preparing
    const ok = a.params.ecosystemId === Eco.AMS_COMPATIBLE ?
      await this.allocator.markProgress(a.allocationRef, a.sideIndex, 'IN_FLIGHT', undefined, pending) :
      await this.repository.recordProtocolTag(this.spool(a), a.targetIdentity ?? '', a.params.spoolWeightG, pending, true)
    if (!ok) throw new Error('Cannot persist write')
    this.flightPersisted = true
    if (!this.current(token)) throw new Error('Cancelled')
  }

  private async dispatchWrite(a: ActiveSessionRecord, token: TapPermit, v: FilamentVariant,
    settings: AppSettings, confirmedUid?: string): Promise<Outcome> {
    const p = a.params
    const eco = p.ecosystemId
    const side = a.sideIndex
    const confirmation = a.overwriteContext
    if (confirmation && confirmation.expires < Date.now()) {
      a.overwriteContext = undefined
      a.phase = a.firstUid ? Phase.AwaitingSideTwo : Phase.Idle
      return failed('Confirmation expired')
    }
    if (confirmedUid && confirmation?.uid !== confirmedUid) return failed('Confirm this tag first')
    const info = await this.waitForTag(token, eco)
    if (!this.current(token)) return failed('Cancelled')
    if (!info) return { status: WriteStatus.ReaderUnavailable, detail: this.readerFailure }
    let uid: string
    if (canIUse('SystemCapability.Communication.NFC.Tag')) uid = hex(new Uint8Array(info.uid))
    else return failed('NFC unavailable')
    if (uid === a.firstUid || (a.resumeUids && !a.resumeUids.includes(uid))) return failed('Wrong tag')
    if (confirmation && (confirmation.uid !== uid || confirmation.expires < Date.now())) {
      return failed('Confirmation expired or tag changed')
    }
    const confirmed = !!confirmedUid && confirmedUid === uid
    const config: MultiProtocolWriteConfig = {
      isCurrent: () => this.current(token),
      beforeWrite: () => this.persistFlight(a, token),
      commitRf: () => {
        if (this.mutating) return
        if (!this.current(token) || !this.flightPersisted ||
          (confirmed && confirmation && confirmation.expires < Date.now())) throw new Error('Cancelled')
        this.mutating = true
        a.phase = Phase.CommittingRf
        this.session.setPhase(Phase.CommittingRf)
      },
      allowOverwriteNonBlank: confirmed, expectedDigest: confirmed ? confirmation?.digest : undefined,
      ecosystem: eco, variant: profile(v), customWeightG: p.spoolWeightG, dualTagCount: a.totalSides,
      remainingWeightG: p.remainingWeightG, serialNumber: a.serial
    }
    if (!a.resumeUids) {
      a.originalUid = uid
      a.previousUid = confirmed ? uid : undefined
    }
    a.targetIdentity = uid
    if (eco === Eco.AMS_COMPATIBLE) {
      if (!a.allocationRef) {
        const allocation = await this.allocator.planAndReserveSpool(v, a.totalSides, accessMode(settings), {
          preferredWeightG: p.spoolWeightG, protocolId: eco, tagType: p.tagType,
          session: a, isCurrent: config.isCurrent
        })
        if (!this.current(token)) return failed('Cancelled')
        if (allocation.kind !== 'READY') throw new Error(allocation.kind)
      }
      const rows = await this.repository.listSpools()
      if (!this.current(token)) return failed('Cancelled')
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === a.allocationRef)
      const entry = row?.allocations.find((t: TagAllocation) => t.side === side)
      if (!entry || row?.session?.operationId !== token.operationId ||
        (entry.state !== 'RESERVED' && !a.resumeUids)) return failed('Missing assignment')
      const dump = this.dumps.readDump(entry.dumpIndex)
      if (dump.uidHex !== entry.uidHex) return failed('Catalog UID mismatch')
      a.targetIdentity = entry.uidHex
      config.amsSession = {
        isCurrent: config.isCurrent, beforeWrite: config.beforeWrite,
        allowOverwriteUsedCuid: confirmed, expectedDigest: config.expectedDigest,
        resumeUidHex: a.resumeUids?.[0], resumeUidCandidates: a.resumeUids,
        data48: dump.rawBytes768, accessMode: accessMode(settings),
        tagType: p.tagType === 'FUID' ? TagTargetType.FUID : TagTargetType.CUID
      }
    }
    if (!this.current(token)) return failed('Cancelled')
    const result = await this.bridge.dispatch(info, eco, config)
    if (!this.current(token) || !(result instanceof MultiProtocolWriteOutcome)) return failed('Cancelled')
    if (result.status === WriteStatus.RequiresOverwriteConfirmation && result.digest && !this.mutating) {
      a.overwriteContext = { uid: uid, digest: result.digest, expires: Date.now() + 60000 }
      a.phase = Phase.ConfirmOverwrite
      const saved = eco === Eco.AMS_COMPATIBLE ? await this.repository.saveSession(a) :
        await this.repository.recordProtocolTag(this.spool(a), uid, p.spoolWeightG, a, true)
      if (!this.current(token)) return failed('Cancelled')
      if (!saved) throw new Error('Confirmation not saved')
      return { status: result.status, uidHex: uid }
    }
    // A fully programmed FUID can verify on retap without another write command.
    const verifiedRetap = this.flightPersisted && !!a.resumeUids && result.ams?.recoveredFromTear &&
      result.ams.phase === 'Completed' && result.uidHex === a.targetIdentity && result.status === WriteStatus.Success
    if (!this.mutating && !verifiedRetap) {
      return { status: result.status === WriteStatus.Success ? WriteStatus.Error : result.status, detail: result.detail }
    }
    a.overwriteContext = undefined
    if (result.ams?.uidUnchangedReadOnlyBlock0 && !a.resumeUids) {
      const previous = JSON.parse(JSON.stringify(a)) as ActiveSessionRecord
      previous.phase = a.firstUid ? Phase.AwaitingSideTwo : Phase.Idle
      if (await this.repository.releaseUnburnedInFlight(a.allocationRef, side, previous)) a.phase = previous.phase
    } else if (result.ams?.updatedSession) {
      const retry = result.ams.updatedSession
      a.resumeUids = retry.resumeUidCandidates ?? (retry.resumeUidHex ? [retry.resumeUidHex] : [])
      if (a.resumeUids.length) {
        a.phase = Phase.AwaitingRetapSameTag
        if (!await this.allocator.markProgress(a.allocationRef, side, 'TEAR_PENDING', undefined, a)) {
          a.phase = Phase.SafetyStopped
        }
      }
    }
    const warning: WriteProgress | undefined = result.status === WriteStatus.LeakyCuidStopped ? 'LEAKY_WRITTEN' :
      result.status === WriteStatus.SelfTestInconclusive ? 'SELF_TEST_PENDING' : undefined
    if ((!warning && result.status !== WriteStatus.Success) || !result.uidHex || result.uidHex !== a.targetIdentity) {
      return { status: result.status === WriteStatus.Success ? WriteStatus.Error : result.status, detail: result.detail }
    }
    const receipt: VerifiedWrite = {
      record: this.spool(a), uid: result.uidHex, weight: p.spoolWeightG, oldUid: a.previousUid,
      warning: warning, sessionId: a.sessionId, operationId: a.operationId
    }
    this.outstanding = receipt
    this.session.setPhase(Phase.ReconcilingLedger)
    try {
      await this.commitVerified(receipt)
    } catch {
      return { status: WriteStatus.WrittenLedgerFailed, uidHex: result.uidHex }
    }
    const outcome: Outcome = { status: result.status, uidHex: result.uidHex }
    try {
      outcome.record = (await this.ledger()).find((r: SpoolRecord) => r.spoolId === a.allocationRef)
    } catch {
      hilog.warn(0, 'SpoolRuntime', 'Ledger refresh failed')
    }
    return outcome
  }

  async write(request: WriteRequest): Promise<Outcome> {
    if (this.permit || !this.foreground || this.isolated || this.session.phase === Phase.SafetyStopped) return failed('Busy')
    if (this.outstanding) {
      const replay = this.acquire('write', this.active)
      if (!replay) return failed('Busy')
      this.session.setPhase(Phase.ReconcilingLedger)
      try {
        await this.commitVerified()
        return failed('Previous write reconciled')
      } catch {
        return { status: WriteStatus.WrittenLedgerFailed }
      } finally {
        this.finishReader(replay)
      }
    }
    const eco = request.settings.selectedEcosystemId
    if (eco === Eco.SNAPMAKER_U1) return { status: WriteStatus.ReadOnly }
    const v = this.variants.get(request.variant.id)
    const count = request.dualTagCount
    if (!v || ![0, 1, 2, 3].includes(request.sourceTab ?? 0) || !(count === 1 || (count === 2 && ecosystemMetadata(eco).supportsDualTag)) ||
      !Number.isInteger(request.customWeightG) || request.customWeightG <= 0) return failed('Invalid request')
    const a = this.active ?? this.newSession(request)
    if (!this.matches(a, request)) return failed('Write session changed')
    if (request.settings.cuidAccessMode === 'FULL_LOCK_07878F') return failed('Unsupported access mode')
    const settings = uiSettings(request.settings)
    const token = this.acquire('write', a)
    if (!token) return failed('Busy')
    this.active = a
    this.session.statusNotice = ''
    try {
      const outcome = await this.dispatchWrite(a, token, v, settings, request.confirmedUid)
      this.session.statusNotice = outcome.status === WriteStatus.ReaderUnavailable ?
        outcome.detail ?? outcome.status : outcome.status
      return outcome
    } catch (e) {
      this.session.statusNotice = WriteStatus.Error
      return failed((e as Error).message)
    } finally {
      try {
        if (!this.outstanding && this.active === a) {
          // An interrupted persistence may have succeeded. Never infer that a missing
          // receipt or a revoked handle means the allocation is free.
          if (a.phase === Phase.CommittingRf || (this.flightPersisted && !this.mutating)) {
            a.phase = Phase.SafetyStopped
            a.overwriteContext = undefined
          }
          if (a.phase === Phase.Idle) {
            if (!await this.release(a)) throw new Error('Release failed')
            this.active = undefined
          }
          this.project(a, a.phase)
        }
      } catch {
        a.phase = Phase.SafetyStopped
        this.project(a, Phase.SafetyStopped)
      } finally {
        this.finishReader(token)
      }
    }
  }

  async ledger(): Promise<SpoolRecord[]> {
    if (this.outstanding && !this.isolated) {
      try {
        await this.commitVerified()
      } catch {
        // Keep outstanding receipt for next retry while still returning current RDB rows.
      }
    }
    const records: SpoolRecord[] = []
    for (const row of await this.repository.listSpools()) {
      const verified = row.allocations.filter((a: TagAllocation) => a.state === 'WRITTEN')
      const pending = row.allocations.filter((a: TagAllocation) => a.state === 'IN_FLIGHT' ||
        a.state === 'TEAR_PENDING' || a.state === 'LEAKY_WRITTEN' || a.state === 'SELF_TEST_PENDING')
      if (!row.allocations.length) continue
      if (!verified.length && !pending.length && row.spool.status !== 'EMPTY') continue
      const s = row.spool
      const v = this.variants.get(s.variantId)
      const record: SpoolRecord = {
        spoolId: s.spoolId, protocolId: ecosystemFromId(s.protocolId), variantId: s.variantId,
        status: s.status, accessMode: s.accessMode, createdAt: s.createdAt, emptiedAt: s.emptiedAt, note: s.note,
        category: v?.category ?? '', material: v?.material ?? s.variantId, colorHex: v?.primaryRgbaHex ?? '808080FF',
        writtenUids: verified.map((t: TagAllocation) => t.uidHex),
        pendingUids: pending.map((t: TagAllocation) => t.state + ' …' + t.uidHex.slice(-4)).join(', '),
        spoolWeightG: (verified[0] ?? row.allocations[0]).weightG, remainingWeightG: s.remainingWeightG, tagCount: verified.length
      }
      records.push(record)
    }
    return records.reverse()
  }
}
