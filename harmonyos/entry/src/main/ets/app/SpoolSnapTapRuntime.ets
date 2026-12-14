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
import type { ReadyPlan, VariantCapacity } from '../domain/UidAllocator'
import { equal, hex } from '../nfc/Bytes'
import { PrinterEcosystem as Eco, TagChipFamily, ecosystemFromId, ecosystemMetadata } from '../nfc/PrinterEcosystem'
import { MultiProtocolWriteOutcome, UnifiedDecodedTag as Decoded } from '../nfc/MultiProtocolModels'
import type { MultiProtocolWriteConfig, FilamentWriteProfile } from '../nfc/MultiProtocolModels'
import { ProtocolAdapterBootstrap } from '../nfc/ProtocolAdapterBootstrap'
import { NfcReaderBridge } from '../nfc/io/NfcReaderBridge'
import { HarmonyMifareTagIo } from '../nfc/io/HarmonyMifareTagIo'
import { AccessBitMode as Mode, TagTargetType } from '../nfc/protocols/ams/AccessBitMode'
import type { WriteSession } from '../nfc/protocols/ams/AmsWriteEngine'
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

interface Confirmation {
  uid: string
  digest: string
  expires: number
}

interface VerifiedWrite {
  record: StoredSpool
  uid: string
  weight: number
  oldUid?: string
  warning?: WriteProgress
}

interface ActiveSpool {
  confirmation?: Confirmation
  oldUid?: string
  remaining?: number
  firstUid?: string
  retry?: WriteSession
  tagType: string
  accessMode: string
  count: number
  spoolId: string
  variantId: string
  weight: number
  ecosystem: Eco
  serial: string
  plan?: ReadyPlan
}

interface Backup {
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
  private active?: ActiveSpool
  private pending?: (info?: tag.TagInfo) => void
  private reader?: (enabled: boolean) => void
  private readerFailure: string = ''
  private noClassic: boolean = false
  private journal?: preferences.Preferences
  private outstanding?: VerifiedWrite
  private busy: boolean = false
  private generation: number = 0
  private tapCancelToken: number = 0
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
    await runtime.initialize()
    runtime.backups = await preferences.getPreferences(context, { name: 'spool_tag_backups' })
    runtime.journal = await preferences.getPreferences(context, { name: 'spool_pending_writes' })
    const pending = await runtime.journal.get('verified', '') as string
    if (pending) {
      try {
        runtime.outstanding = JSON.parse(pending) as VerifiedWrite
        try {
          await runtime.commitVerified(runtime.outstanding)
        } catch {
          hilog.warn(0, 'SpoolRuntime', 'Verified tag still awaiting ledger storage')
        }
      } catch {
        hilog.warn(0, 'SpoolRuntime', 'Corrupt verified write journal ignored')
        try {
          await runtime.journal.delete('verified')
          await runtime.journal.flush()
        } catch {
          // Best-effort cleanup of malformed journal entry.
        }
      }
    }
    return runtime
  }

  async initialize(): Promise<void> {
    this.cached = uiSettings(await this.store.getSettings())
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

  setReader(control: (enabled: boolean) => void): void {
    this.reader = control
  }

  readerError(): string { return this.readerFailure }

  readerUnavailable(reason: string): void {
    this.readerFailure = reason
    if (this.pending) this.pending()
    UiServices.hardwareChanged?.()
  }

  onTagDiscovered(info: tag.TagInfo): void {
    if (!this.pending) return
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
  }

  private waitForTag(ecosystem?: Eco): Promise<tag.TagInfo | undefined> {
    this.readerFailure = ''
    this.waitingEco = ecosystem
    const hardware = this.hardware()
    if (hardware !== HardwareState.Ready && hardware !== HardwareState.NoClassic) {
      this.waitingEco = undefined
      this.readerUnavailable('NFC unavailable')
      return Promise.resolve(undefined)
    }
    return new Promise<tag.TagInfo | undefined>((resolve) => {
      const timeout = setTimeout(() => this.readerUnavailable('Timeout'), 30000)
      this.pending = (info?: tag.TagInfo): void => {
        clearTimeout(timeout)
        this.pending = undefined
        this.waitingEco = undefined
        resolve(info)
      }
      this.reader?.(true)
    })
  }

  private finishReader(): void {
    this.reader?.(false)
    this.busy = false
  }

  // Dropping the sheet releases only the unwritten side. Never race a verified write with cleanup.
  private async releaseWrite(): Promise<void> {
    const active = this.active
    this.active = undefined
    if (!active?.plan) return
    try {
      await this.allocator.cancelUnwrittenSpool(active.spoolId)
    } catch {
      // Do not turn a completed RF write into a retryable error if cleanup fails.
      hilog.warn(0, 'SpoolRuntime', 'Unable to release unwritten reservation')
    }
  }

  cancel(): void {
    this.generation++
    this.tapCancelToken++
    const deliver = this.pending
    this.pending = undefined
    if (deliver) deliver()
    if (!this.busy) {
      this.releaseWrite()
    }
  }

  // Cancel only the active NFC tap wait without discarding Side 2 or tear-recovery state.
  cancelTap(): void {
    this.tapCancelToken++
    const deliver = this.pending
    this.pending = undefined
    if (deliver) deliver()
  }

  private async decode(d: Decoded): Promise<UnifiedDecodedTag> {
    let cuid = false
    let knownCuid = false
    if (d.ecosystem === Eco.AMS_COMPATIBLE && !d.amsLocked) {
      const rows = await this.repository.listSpools()
      const row = rows.find((r: SpoolWithAllocations) => r.spool.protocolId === Eco.AMS_COMPATIBLE &&
        r.allocations.some((a: TagAllocation) => a.uidHex === d.uidHex && a.state !== 'RECLAIMED' && a.state !== 'RESERVED' && a.state !== 'FAILED'))
      knownCuid = row?.spool.tagType === 'CUID' || (await this.journal?.get('wipe-' + d.uidHex, false)) === true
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
    const snapshots = await this.backups.getAll() as Record<string, preferences.ValueType>
    const values: string[] = []
    for (const key of Object.keys(snapshots)) {
      const value = snapshots[key]
      if (typeof value === 'string') values.push(value)
    }
    return values
  }

  async markEmpty(id: string): Promise<boolean> {
    if (this.busy || this.active?.spoolId === id || this.outstanding?.record.spoolId === id) return false
    return this.allocator.markSpoolEmptyAndReclaim(id)
  }

  async updateNote(id: string, note: string | null): Promise<boolean> {
    return this.repository.updateNote(id, note)
  }

  async capacities(): Promise<Map<string, VariantCapacity>> {
    return this.allocator.computeAllCapacities(this.document.variants)
  }

  async inspect(ecosystem: Eco): Promise<UnifiedDecodedTag | undefined> {
    if (this.busy) return undefined
    this.busy = true
    this.inspected = undefined
    const token = this.generation
    try {
      const info = await this.waitForTag(ecosystem)
      if (!info || token !== this.generation) return undefined
      const d = await this.bridge.dispatch(info, ecosystem)
      if (!(d instanceof Decoded)) return undefined
      const result = await this.decode(d)
      if (token !== this.generation) return undefined
      this.inspected = d
      return result
    } finally {
      this.finishReader()
    }
  }

  async manage(action: TagAction, target: UnifiedDecodedTag, settings: AppSettings): Promise<Outcome> {
    const d = this.inspected
    if (this.busy || !d || target.uidHex !== d.uidHex || target.ecosystem !== d.ecosystem ||
      settings.selectedEcosystemId !== d.ecosystem) return failed('Inspect this tag first')
    this.busy = true
    const token = this.generation
    try {
      if (action === TagAction.Backup) {
        const backup: Backup = {
          profile: await this.decode(d), rawData48: d.rawData48 ? hex(d.rawData48) : undefined,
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
      const info = await this.waitForTag(d.ecosystem)
      if (!info && this.readerFailure) return { status: WriteStatus.ReaderUnavailable, detail: this.readerFailure }
      if (!info || hex(new Uint8Array(info.uid)) !== d.uidHex ||
        !info.technology.includes(tag.MIFARE_CLASSIC)) return failed('Retap the inspected tag')
      const current = await this.bridge.dispatch(info, d.ecosystem)
      if (!(current instanceof Decoded) || !current.rawData48 || !d.rawData48 ||
        current.factoryKeys !== d.factoryKeys || current.partialWipe !== d.partialWipe ||
        !equal(current.rawData48, d.rawData48) || current.amsAccessMode !== d.amsAccessMode) {
        return failed('Inspected tag changed')
      }
      const allowed = await this.decode(current)
      if (token !== this.generation || !(action === TagAction.Wipe ? allowed.canWipeCuid : allowed.canRestoreCuid)) {
        return failed('Action unavailable')
      }
      this.inspected = undefined
      const io = new HarmonyMifareTagIo(info)
      if (action === TagAction.Restore) {
        await CuidWipeEngine.restoreUnlockedRecoveryTag(io, accessMode(settings))
        return { status: WriteStatus.Success, uidHex: d.uidHex }
      }
      // Remember ownership across interrupted erases, even when every sector is already unlocked.
      if (this.journal) {
        await this.journal.put('wipe-' + d.uidHex, true)
        await this.journal.flush()
      }
      if (token !== this.generation) return failed('Cancelled')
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
      this.finishReader()
    }
  }

  private async beginWrite(request: WriteRequest, v: FilamentVariant): Promise<ActiveSpool> {
    const eco = request.settings.selectedEcosystemId
    const now = Date.now()
    const active: ActiveSpool = {
      spoolId: 'tag-' + now.toString(36) + '-' + (++sequence).toString(36),
      remaining: request.remainingWeightG, variantId: v.id, ecosystem: eco, weight: request.customWeightG, count: request.dualTagCount,
      tagType: request.settings.tagType, accessMode: request.settings.cuidAccessMode,
      serial: (((now + sequence) % 999999) + 1).toString()
    }
    if (eco === Eco.AMS_COMPATIBLE) {
      const allocation = await this.allocator.planAndReserveSpool(v, active.count, accessMode(request.settings), {
        preferredWeightG: active.weight, protocolId: eco, tagType: active.tagType
      })
      if (allocation.kind !== 'READY') throw new Error(allocation.kind)
      active.plan = allocation
      active.spoolId = allocation.spoolId
    }
    return active
  }

  // Persist the receipt outside RDB so storage failures can be retried without another RF write.
  private async commitVerified(entry: VerifiedWrite): Promise<void> {
    const s = entry.record
    const side = s.tagCount
    const rows = await this.repository.listSpools()
    const exists = rows.some((r: SpoolWithAllocations) => r.spool.spoolId === s.spoolId &&
      r.allocations.some((a: TagAllocation) => a.side === side && a.uidHex === entry.uid && a.writtenAt !== null))
    if (!exists) {
      let saved: boolean
      if (s.protocolId !== Eco.AMS_COMPATIBLE) {
        saved = await this.repository.recordProtocolTag(s, entry.uid, entry.weight)
      } else if (entry.warning) {
        saved = await this.allocator.markProgress(s.spoolId, side, entry.warning, entry.oldUid)
      } else {
        saved = await this.allocator.markTagWritten(s.spoolId, side, s.createdAt, entry.oldUid)
      }
      if (!saved) throw new Error('Ledger mismatch')
    }
    if (this.journal) {
      await this.journal.delete('verified')
      await this.journal.flush()
    }
    this.outstanding = undefined
  }

  private async recordVerified(active: ActiveSpool, side: number, uid: string,
    physicalUid: string, warning?: WriteProgress): Promise<void> {
    if (uid !== (active.plan?.tags[side - 1].dump.uidHex ?? physicalUid)) throw new Error('UID mismatch')
    const record: StoredSpool = {
      spoolId: active.spoolId, protocolId: active.ecosystem, variantId: active.variantId, status: 'ACTIVE',
      tagCount: side, accessMode: active.ecosystem === Eco.AMS_COMPATIBLE ? active.accessMode : '',
      createdAt: Date.now(), emptiedAt: null, note: null,
      remainingWeightG: active.remaining
    }
    const receipt: VerifiedWrite = {
      record: record, uid: uid, weight: active.weight, oldUid: active.oldUid, warning: warning
    }
    this.outstanding = receipt
    if (this.journal) {
      await this.journal.put('verified', JSON.stringify(receipt))
      await this.journal.flush()
    }
    await this.commitVerified(receipt)
    active.retry = undefined
    active.oldUid = undefined
    if (!warning && side < active.count) active.firstUid = uid
    else await this.releaseWrite()
  }

  async write(request: WriteRequest): Promise<Outcome> {
    const eco = request.settings.selectedEcosystemId
    if (eco === Eco.SNAPMAKER_U1) return { status: WriteStatus.ReadOnly }
    if (this.busy) return failed('Busy')
    // Retry any pending verified receipt before rejecting; never issue a second RF write.
    if (this.outstanding) {
      try {
        await this.commitVerified(this.outstanding)
      } catch {
        return { status: WriteStatus.WrittenLedgerFailed }
      }
    }
    const v = this.variants.get(request.variant.id)
    const side = request.tagIndex
    const count = request.dualTagCount
    if (!v || (side !== 1 && side !== 2) || side > count ||
      !(count === 1 || (count === 2 && ecosystemMetadata(eco).supportsDualTag))) return failed('Invalid request')
    if (this.active?.confirmation && this.active.confirmation.expires < Date.now()) {
      this.active.confirmation = undefined
      if (!this.active.firstUid && !this.active.retry) {
        await this.releaseWrite()
      }
    }
    const previous = this.active
    if (request.confirmedUid && previous?.confirmation?.uid !== request.confirmedUid) return failed('Confirm this tag first')
    if (side === 2 && !previous?.firstUid) return failed('No first tag')
    if (previous && (previous.ecosystem !== eco || previous.firstUid !== request.previousUid ||
      previous.variantId !== v.id || previous.weight !== request.customWeightG || previous.count !== count ||
      previous.remaining !== request.remainingWeightG ||
      previous.tagType !== request.settings.tagType || previous.accessMode !== request.settings.cuidAccessMode ||
      side !== (previous.firstUid ? 2 : 1))) return failed('Write session changed')
    this.busy = true
    const token = this.generation
    const tapToken = this.tapCancelToken
    try {
      const info = await this.waitForTag(eco)
      if (!info && this.readerFailure) return { status: WriteStatus.ReaderUnavailable, detail: this.readerFailure }
      if (!info || token !== this.generation || tapToken !== this.tapCancelToken) return failed('Cancelled')
      const physicalUid = hex(new Uint8Array(info.uid))
      if (physicalUid === previous?.firstUid) return failed('Use a different tag')
      if (previous?.retry) {
        const candidates = previous.retry.resumeUidCandidates
        const uidMatches = candidates && candidates.length > 0
          ? candidates.includes(physicalUid)
          : physicalUid === previous.retry.resumeUidHex
        if (!uidMatches) return failed('Retap the same tag')
      }
      const confirmation = previous?.confirmation
      if (request.confirmedUid && (!confirmation || confirmation.uid !== physicalUid ||
        confirmation.expires < Date.now())) {
        if (previous && confirmation && confirmation.expires < Date.now()) {
          previous.confirmation = undefined
        }
        return failed('Confirmation expired or tag changed')
      }
      const confirmed = request.confirmedUid === physicalUid && confirmation !== undefined
      const active = previous ?? await this.beginWrite(request, v)
      this.active = active
      active.confirmation = undefined
      const config: MultiProtocolWriteConfig = {
        isCurrent: () => token === this.generation,
        allowOverwriteNonBlank: confirmed, expectedDigest: confirmed ? confirmation?.digest : undefined,
        ecosystem: eco, variant: profile(v), customWeightG: active.weight, dualTagCount: count,
        remainingWeightG: request.remainingWeightG, serialNumber: active.serial
      }
      if (active.plan) {
        const entry = active.plan.tags[side - 1].dump
        const dump = this.dumps.readDump(entry.dumpIndex)
        if (dump.uidHex !== entry.uidHex) return failed('Catalog UID mismatch')
        config.amsSession = active.retry ?? {
          allowOverwriteUsedCuid: confirmed, expectedDigest: config.expectedDigest,
          data48: dump.rawBytes768, accessMode: accessMode(request.settings),
          tagType: active.tagType === 'FUID' ? TagTargetType.FUID : TagTargetType.CUID
        }
        config.amsSession.beforeWrite = async (): Promise<void> => {
          if (token !== this.generation || !await this.allocator.markProgress(active.spoolId, side, 'IN_FLIGHT') ||
            token !== this.generation) throw new Error('Cannot start write')
          if (confirmed) active.oldUid = physicalUid
        }
      }
      if (token !== this.generation) return failed('Cancelled')
      // The registered AMS adapter runs AmsWriteEngine, including its readback verification.
      const result = await this.bridge.dispatch(info, eco, config)
      if (!(result instanceof MultiProtocolWriteOutcome)) return failed('Reader unavailable')
      if (result.status === WriteStatus.RequiresOverwriteConfirmation && result.digest) {
        active.confirmation = { uid: physicalUid, digest: result.digest, expires: Date.now() + 60000 }
        return { status: result.status, uidHex: physicalUid }
      }
      if (result.ams?.uidUnchangedReadOnlyBlock0 && active.plan) {
        await this.allocator.releaseUnburnedInFlight(active.spoolId, side)
      }
      if (result.ams?.updatedSession) {
        active.retry = result.ams.updatedSession
        await this.allocator.markProgress(active.spoolId, side, 'TEAR_PENDING')
      }
      const warning: WriteProgress | undefined = result.status === WriteStatus.LeakyCuidStopped ? 'LEAKY_WRITTEN' :
        result.status === WriteStatus.SelfTestInconclusive ? 'SELF_TEST_PENDING' : undefined
      if ((!warning && result.status !== WriteStatus.Success) || !result.uidHex) {
        return { status: result.status, detail: result.detail }
      }
      try {
        await this.recordVerified(active, side, result.uidHex, physicalUid, warning)
      } catch {
        await this.releaseWrite()
        return { status: warning ? result.status : WriteStatus.WrittenLedgerFailed, uidHex: result.uidHex }
      }
      if (warning) return { status: result.status, uidHex: result.uidHex }
      const outcome: Outcome = { status: WriteStatus.Success, uidHex: result.uidHex }
      try {
        outcome.record = (await this.ledger()).find((r: SpoolRecord) => r.spoolId === active.spoolId)
      } catch {
        hilog.warn(0, 'SpoolRuntime', 'Verified write saved, ledger refresh failed')
      }
      return outcome
    } catch (e) {
      return failed((e as Error).message)
    } finally {
      this.finishReader()
      if (token !== this.generation || (!this.active?.firstUid && !this.active?.retry && !this.active?.confirmation)) await this.releaseWrite()
    }
  }

  async ledger(): Promise<SpoolRecord[]> {
    if (this.outstanding) {
      try {
        await this.commitVerified(this.outstanding)
      } catch {
        // Keep outstanding receipt for next retry while still returning current RDB rows.
      }
    }
    const records: SpoolRecord[] = []
    for (const row of await this.repository.listSpools()) {
      const verified = row.allocations.filter((a: TagAllocation) => a.state === 'WRITTEN')
      const pending = row.allocations.filter((a: TagAllocation) => a.state === 'IN_FLIGHT' ||
        a.state === 'TEAR_PENDING' || a.state === 'LEAKY_WRITTEN' || a.state === 'SELF_TEST_PENDING')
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
