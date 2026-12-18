// SPDX-License-Identifier: GPL-3.0-or-later
import type { common } from '@kit.AbilityKit'
import { preferences } from '@kit.ArkData'
import { hilog } from '@kit.PerformanceAnalysisKit'
import { util } from '@kit.ArkTS'
import { deviceInfo } from '@kit.BasicServicesKit'
import { nfcController, tag } from '@kit.ConnectivityKit'
import { defaults, HardwareState, LiveInspectEventKind, ManagePhase, TagAction, UiServices,
  VariantMatchCertainty, WriteStatus } from '../components/UiModels'
import type { AppSettings, LiveInspectEvent, ManageCompletionReceipt, MultiProtocolWriteOutcome as Outcome,
  PendingSector0Recovery, PendingWipeVerification, SpoolActions, SpoolRecord,
  UnifiedDecodedTag, WriteRequest } from '../components/UiModels'
import { parseCatalogJson } from '../domain/CatalogModels'
import type { CatalogDocument, FilamentVariant, LabColor } from '../domain/CatalogModels'
import { DumpStore } from '../domain/DumpStore'
import { FilamentMatcher } from '../domain/FilamentMatcher'
import type { MatchCandidate, MatchResult, SnapQuery } from '../domain/FilamentMatcher'
import { HarmonyPreferencesSettingsStore } from '../domain/SettingsModels'
import type { AppSettings as StoredSettings, SettingsStore } from '../domain/SettingsModels'
import { HarmonyRdbSpoolLedger } from '../domain/SpoolLedgerModels'
import type { BoundWipeTarget, RetiredSector0Record, SettledWipeRecord, WriteProgress, SpoolLedgerRepository,
  SpoolRecord as StoredSpool, SpoolWithAllocations, TagAllocation } from '../domain/SpoolLedgerModels'
import { UidAllocator } from '../domain/UidAllocator'
import type { VariantCapacity } from '../domain/UidAllocator'
import { bytes, equal, hex } from '../nfc/Bytes'
import { PrinterEcosystem as Eco, TagChipFamily, ecosystemFromId, ecosystemMetadata, ecosystems } from '../nfc/PrinterEcosystem'
import { MultiProtocolWriteOutcome, UnifiedDecodedTag as Decoded } from '../nfc/MultiProtocolModels'
import type { MultiProtocolWriteConfig, FilamentWriteProfile } from '../nfc/MultiProtocolModels'
import { ProtocolAdapterBootstrap } from '../nfc/ProtocolAdapterBootstrap'
import { NfcReaderBridge } from '../nfc/io/NfcReaderBridge'
import { HarmonyMifareTagIo } from '../nfc/io/HarmonyMifareTagIo'
import { AccessBitMode as Mode, AccessBits, TagTargetType } from '../nfc/protocols/ams/AccessBitMode'
import { AmsWriteEngine, encodeReadableBlocksMask } from '../nfc/protocols/ams/AmsWriteEngine'
import { BambuTagParser } from '../nfc/protocols/ams/BambuTagParser'
import { QidiMaterialCatalog } from '../nfc/protocols/qidi/QidiMaterialCatalog'
import { isValidActiveSessionRecord, WritePhase as Phase, WriteSessionView } from './WriteSession'
import type { ActiveSessionRecord, PendingWipePhase, ReaderOwner, TapPermit, WritePresentation, WriteSessionParams } from './WriteSession'
import { CuidWipeEngine } from '../nfc/protocols/ams/CuidWipeEngine'
import type { Sector0UnlockIntent } from '../nfc/protocols/ams/CuidWipeEngine'

const SAME_TAG_COOLDOWN_MS: number = 1200

function storedSettings(s: StoredSettings): AppSettings {
  const mode = s.cuidAccessMode
  return {
    selectedEcosystemId: ecosystemFromId(s.selectedEcosystemId),
    tagType: s.tagType === 'CUID' ? 'CUID' : 'FUID',
    cuidAccessMode: mode === 'FULL_LOCK_07878F' || mode === 'ORIGINAL_878787' ? mode : 'REUSABLE_8F0787',
    hapticsEnabled: s.hapticsEnabled !== false,
    soundEnabled: s.soundEnabled !== false,
    confirmFullLockCuid: s.confirmFullLockCuid !== false,
    unsupportedMifareHardware: s.unsupportedMifareHardware === true
  }
}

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
  preUnlockIntentId?: string
  preUnlockCreatedAt?: number
  warning?: WriteProgress
  operationId: string
  sessionId: string
}

interface Sector0IntentBinding {
  intentId: string
  createdAt: number
}

interface Sector0IntentSlot {
  binding?: Sector0IntentBinding
}

interface RetiredPreUnlockTarget {
  uidHex: string
  intentId: string
  createdAt: number
}

function sameReceipt(a: VerifiedWrite, b: VerifiedWrite): boolean {
  return a.operationId === b.operationId && a.sessionId === b.sessionId && a.uid === b.uid &&
    a.record.spoolId === b.record.spoolId && a.record.tagCount === b.record.tagCount &&
    a.record.protocolId === b.record.protocolId && a.record.variantId === b.record.variantId &&
    a.record.status === b.record.status && a.record.createdAt === b.record.createdAt &&
    a.record.accessMode === b.record.accessMode &&
    a.record.tagType === b.record.tagType &&
    a.record.remainingWeightG === b.record.remainingWeightG &&
    a.record.note === b.record.note &&
    a.record.emptiedAt === b.record.emptiedAt &&
    a.warning === b.warning && a.oldUid === b.oldUid && a.weight === b.weight &&
    a.preUnlockIntentId === b.preUnlockIntentId && a.preUnlockCreatedAt === b.preUnlockCreatedAt
}

interface Backup {
  createdAt?: number
  profile: UnifiedDecodedTag
  rawData48?: string
  firmwareDump?: string
  isPartialRead?: boolean
  readableBlocksMask?: string
  readableBlockCount?: number
  completeSectorCount?: number
  readableSectorCount?: number
  aclUnknownSectors?: number[]
  hasUnknownAcl?: boolean
}

interface VerifiedReceiptRead {
  present: boolean
  raw?: string
  invalid: boolean
}

interface BoundAllocationInfo {
  spoolId: string
  side: number
  allocationCreatedAt: number
  tagType?: string
}

interface BackupKeyEntry {
  key: string
  createdAt: number
}

interface UidCatalogEntry {
  variant: FilamentVariant
  dumpIndex: number
}

interface VariantMatchInfo {
  variantId?: string
  certainty: VariantMatchCertainty
  candidateCount: number
}

interface DispatchInspectResult {
  busy: boolean
  tag?: Decoded
}

interface LiveInspectWatch {
  readonly token: number
  ecosystem: Eco
  listener: (event: LiveInspectEvent) => void
  permit?: TapPermit
  reading: boolean
  lastUid?: string
  lastSuccessAt: number
}

function modeFromString(value: string): Mode {
  if (value === Mode.CUID_REUSABLE_8F0787) return Mode.CUID_REUSABLE_8F0787
  return Mode.BAMBU_ORIGINAL_878787
}

const HEX_8_RE: RegExp = new RegExp('^[0-9A-F]{8}$')
const HEX_32_RE: RegExp = new RegExp('^[0-9A-F]{32}$')
const RECEIPT_UID_RE: RegExp = new RegExp('^(?:[0-9A-F]{8}|[0-9A-F]{14}|[0-9A-F]{16})$')
const VALID_RECEIPT_WARNINGS: string[] = ['LEAKY_WRITTEN', 'SELF_TEST_PENDING']
const VALID_RECEIPT_ACCESS_MODES: string[] = ['REUSABLE_8F0787', 'ORIGINAL_878787', 'FULL_LOCK_07878F']
const LEGACY_GENERIC_BLANK_UIDS: string[] = ['00000000', 'FFFFFFFF', '11223344', '44332211', '55667788']
const VALID_ECOSYSTEM_IDS: string[] = ecosystems.map((e: Eco): string => e)
const MIN_VALID_TIMESTAMP_MS: number = 1000000000000
const MAX_VALID_TIMESTAMP_MS: number = 9999999999999

function isValidTimestampMs(value?: number): boolean {
  if (typeof value !== 'number') return false
  return Number.isSafeInteger(value) && value >= MIN_VALID_TIMESTAMP_MS && value <= MAX_VALID_TIMESTAMP_MS
}

function isValidReceipt(raw: Object | null | undefined): boolean {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return false
  const r = raw as VerifiedWrite
  if (typeof r.operationId !== 'string' || !r.operationId ||
    typeof r.sessionId !== 'string' || !r.sessionId ||
    typeof r.uid !== 'string' || !RECEIPT_UID_RE.test(r.uid) ||
    !Number.isInteger(r.weight) || r.weight <= 0) return false
  if (r.oldUid !== undefined && (typeof r.oldUid !== 'string' || !RECEIPT_UID_RE.test(r.oldUid))) return false
  if (r.preUnlockIntentId !== undefined && (typeof r.preUnlockIntentId !== 'string' || r.preUnlockIntentId.length === 0)) return false
  if (r.preUnlockCreatedAt !== undefined && !isValidTimestampMs(r.preUnlockCreatedAt)) return false
  if (r.warning !== undefined && (typeof r.warning !== 'string' || !VALID_RECEIPT_WARNINGS.includes(r.warning))) return false
  const rec = r.record
  if (!rec || typeof rec !== 'object' || Array.isArray(rec)) return false
  if (typeof rec.spoolId !== 'string' || rec.spoolId.length === 0) return false
  if (typeof rec.protocolId !== 'string' || !VALID_ECOSYSTEM_IDS.includes(rec.protocolId)) return false
  if (typeof rec.variantId !== 'string' || rec.variantId.length === 0) return false
  if (rec.status !== 'ACTIVE') return false
  if (!Number.isInteger(rec.tagCount) || (rec.tagCount !== 1 && rec.tagCount !== 2)) return false
  if (r.operationId !== r.sessionId + '-' + rec.tagCount) return false
  if (typeof rec.accessMode !== 'string') return false
  if (rec.protocolId === Eco.AMS_COMPATIBLE) {
    if (!VALID_RECEIPT_ACCESS_MODES.includes(rec.accessMode)) return false
  } else if (rec.accessMode !== '') {
    return false
  }
  if (rec.tagType !== undefined && rec.tagType !== 'FUID' && rec.tagType !== 'CUID') return false
  if (!isValidTimestampMs(rec.createdAt)) return false
  if (rec.emptiedAt !== null) return false
  if (rec.note !== null && typeof rec.note !== 'string') return false
  if (rec.remainingWeightG !== undefined &&
    (!Number.isInteger(rec.remainingWeightG) || rec.remainingWeightG < 0 || rec.remainingWeightG > r.weight)) return false
  return true
}

interface StoredSector0Recovery {
  intentId?: string
  uidHex: string
  accessMode: string
  gpb: number
  state?: 'PreUnlockIntent' | 'RollbackFailed' | 'Retired'
  createdAt: number
  retiredAt?: number
}

function isValidStoredSector0Recovery(raw: Object | null | undefined, keyUid: string): boolean {
  if (!HEX_8_RE.test(keyUid) || !raw || typeof raw !== 'object' || Array.isArray(raw)) return false
  const rec = raw as StoredSector0Recovery
  if (rec.intentId !== undefined && (typeof rec.intentId !== 'string' || rec.intentId.length === 0)) return false
  if (typeof rec.uidHex !== 'string' || rec.uidHex !== keyUid) return false
  if (rec.accessMode !== Mode.BAMBU_ORIGINAL_878787 && rec.accessMode !== Mode.CUID_REUSABLE_8F0787) return false
  if (!Number.isInteger(rec.gpb) || rec.gpb < 0 || rec.gpb > 255) return false
  if (rec.state !== undefined && rec.state !== 'PreUnlockIntent' && rec.state !== 'RollbackFailed' &&
    rec.state !== 'Retired') return false
  if (!isValidTimestampMs(rec.createdAt)) return false
  if (rec.state === 'Retired') {
    if (!isValidTimestampMs(rec.retiredAt) || (rec.retiredAt !== undefined && rec.retiredAt < rec.createdAt)) return false
  }
  return true
}

function copyPendingSector0Recovery(rec: PendingSector0Recovery): PendingSector0Recovery {
  return {
    uidHex: rec.uidHex,
    accessMode: rec.accessMode,
    gpb: rec.gpb,
    state: rec.state,
    createdAt: rec.createdAt
  }
}

function isLegacyManualReviewWipe(p: PendingWipeVerification): boolean {
  const missingBound = p.hasLocalRecord && (
    typeof p.spoolId !== 'string' || p.spoolId.length === 0 ||
    (p.side !== 1 && p.side !== 2) ||
    !isValidTimestampMs(p.allocationCreatedAt)
  )
  return missingBound || LEGACY_GENERIC_BLANK_UIDS.includes(p.expectedUidHex) ||
    p.operationId.startsWith('legacy-wipe-')
}

function isValidPendingWipe(raw: Object | null | undefined): boolean {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return false
  const p = raw as PendingWipeVerification
  if (typeof p.operationId !== 'string' || p.operationId.length === 0) return false
  if (p.media !== 'CUID') return false
  if (typeof p.oldUidHex !== 'string' || !HEX_8_RE.test(p.oldUidHex)) return false
  if (typeof p.expectedUidHex !== 'string' || !HEX_8_RE.test(p.expectedUidHex)) return false
  if (p.expectedUidHex === p.oldUidHex) return false
  if (typeof p.expectedBlock0Hex !== 'string' || !HEX_32_RE.test(p.expectedBlock0Hex) ||
    !p.expectedBlock0Hex.startsWith(p.expectedUidHex)) return false
  try {
    if (!AccessBits.validateBlock0(bytes(p.expectedBlock0Hex))) return false
  } catch {
    return false
  }
  if (p.preUnlockIntentId !== undefined &&
    (typeof p.preUnlockIntentId !== 'string' || p.preUnlockIntentId.length === 0)) return false
  if (p.preUnlockCreatedAt !== undefined && !isValidTimestampMs(p.preUnlockCreatedAt)) return false
  if (p.hasLocalRecord !== true && p.hasLocalRecord !== false) return false
  if (p.phase !== 'AwaitingCardVerify' && p.phase !== 'CardVerifiedPendingLedger' &&
    p.phase !== 'RequiresManualReview') return false
  if (!isValidTimestampMs(p.createdAt)) return false
  const anyBound = p.spoolId !== undefined || p.side !== undefined || p.allocationCreatedAt !== undefined
  if (anyBound) {
    if (typeof p.spoolId !== 'string' || p.spoolId.length === 0) return false
    if (p.side !== 1 && p.side !== 2) return false
    if (!isValidTimestampMs(p.allocationCreatedAt)) return false
  } else if (p.hasLocalRecord) {
    const isLegacyUnbound = p.phase === 'RequiresManualReview' || p.operationId.startsWith('legacy-wipe-')
    if (!isLegacyUnbound) return false
  }
  return true
}

function copyPendingWipe(p: PendingWipeVerification): PendingWipeVerification {
  return {
    operationId: p.operationId,
    spoolId: p.spoolId,
    side: p.side,
    allocationCreatedAt: p.allocationCreatedAt,
    preUnlockIntentId: p.preUnlockIntentId,
    preUnlockCreatedAt: p.preUnlockCreatedAt,
    media: p.media,
    oldUidHex: p.oldUidHex,
    expectedUidHex: p.expectedUidHex,
    expectedBlock0Hex: p.expectedBlock0Hex,
    hasLocalRecord: p.hasLocalRecord,
    phase: p.phase,
    createdAt: p.createdAt
  }
}

let sequence: number = 0

function newUniqueToken(prefix: string): string {
  return prefix + '-' + Date.now().toString(36) + '-' + (++sequence).toString(36) + '-' +
    Math.floor(Math.random() * 0x100000000).toString(36) + '-' +
    Math.floor(Math.random() * 0x100000000).toString(36)
}

export class SpoolSnapTapRuntime implements SpoolActions {
  private readonly repository: SpoolLedgerRepository
  private readonly store: SettingsStore
  private readonly bridge: NfcReaderBridge
  private readonly document: CatalogDocument
  private readonly dumps: DumpStore
  private readonly allocator: UidAllocator
  private readonly matcher: FilamentMatcher = new FilamentMatcher()
  private readonly variants: Map<string, FilamentVariant> = new Map<string, FilamentVariant>()
  private readonly uidCatalog: Map<string, UidCatalogEntry> = new Map<string, UidCatalogEntry>()
  private readonly sector0Recoveries: Map<string, PendingSector0Recovery> = new Map<string, PendingSector0Recovery>()
  private readonly sector0IntentIds: Map<string, string> = new Map<string, string>()
  private readonly rollbackSpoolIds: Set<string> = new Set<string>()
  private readonly generatedBlankUids: Set<string> = new Set<string>()
  private pendingWipes: PendingWipeVerification[] = []
  private cached: AppSettings = defaults()
  private backups?: preferences.Preferences
  private inspected?: Decoded
  readonly session: WriteSessionView = new WriteSessionView()
  private active?: ActiveSessionRecord
  private pendingRollback?: PendingSector0Recovery
  private recoveryJournalCorrupt: boolean = false
  private manageReceipt?: ManageCompletionReceipt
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
  private lastPermitCommitted: boolean = false
  private flightPersisted: boolean = false
  private isolated: boolean = false
  private waitingEco?: Eco
  private liveWatch?: LiveInspectWatch
  private liveSubscriptionSeq: number = 0
  private liveGeneration: number = 0
  private rfTail: Promise<void> = Promise.resolve()

  constructor(ledger: SpoolLedgerRepository, settings: SettingsStore, bridge: NfcReaderBridge,
    catalog: CatalogDocument, dumpStore: DumpStore) {
    this.repository = ledger
    this.store = settings
    this.bridge = bridge
    this.document = catalog
    this.dumps = dumpStore
    this.allocator = new UidAllocator(ledger)
    for (const v of catalog.variants) {
      this.variants.set(v.id, v)
      for (const d of v.dumps) {
        this.uidCatalog.set(d.uidHex.toUpperCase(), { variant: v, dumpIndex: d.dumpIndex })
      }
    }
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
    this.cached = storedSettings(await this.store.getSettings())
    await this.loadRecoveryJournal()
    if (this.recoveryJournalCorrupt) {
      this.isolate()
      return
    }
    const verified = await this.readVerifiedReceiptRaw()
    if (verified.invalid) {
      this.isolate()
      return
    }
    const initialRows = await this.validateAllLedgerIntegrity()
    if (!initialRows) return
    if (verified.present && verified.raw) {
      try {
        const parsed = JSON.parse(verified.raw) as Object
        if (!isValidReceipt(parsed)) throw new Error('Invalid receipt')
        this.outstanding = parsed as VerifiedWrite
        await this.commitVerified()
      } catch {
        if (this.isolated) this.outstanding = undefined
        else if (!this.outstanding) this.isolate()
      }
    }
    const recovered = !this.outstanding && !this.isolated ? await this.recover() : this.active
    if (!this.outstanding && !this.isolated) {
      await this.reconcileSettledPendingWipes()
      if (this.sector0Recoveries.size > 0) {
        try {
          await this.pruneRetiredPreUnlockIntents()
        } catch {
          // Keep recovery records intact if ledger read fails.
        }
      }
      this.pendingRollback = this.resolvePendingRollback(recovered)
      if (this.pendingRollback) {
        if (recovered?.phase !== Phase.SafetyStopped) {
          this.projectRollbackRecovery(this.pendingRollback)
        } else {
          this.session.rollbackRecoveryUid = this.pendingRollback.uidHex
        }
      }
    }
  }

  private async validateAllLedgerIntegrity(existingRows?: SpoolWithAllocations[]): Promise<SpoolWithAllocations[] | undefined> {
    const rows = existingRows ?? await this.repository.listSpools()
    for (const row of rows) {
      if (row.corruptSession === true || !this.isSessionConsistentWithRow(row)) {
        this.outstanding = undefined
        this.isolate()
        return undefined
      }
    }
    if (rows.filter((row: SpoolWithAllocations): boolean =>
      !!row.session && row.session.acknowledged !== true).length > 1) {
      this.outstanding = undefined
      this.isolate()
      return undefined
    }
    return rows
  }

  private async reconcileSettledPendingWipes(): Promise<void> {
    if (this.pendingWipes.length === 0 || !this.repository.listSettledWipes) return
    let settled: SettledWipeRecord[]
    try {
      settled = await this.repository.listSettledWipes()
    } catch {
      return
    }
    if (settled.length === 0) return
    const beforeCount = this.pendingWipes.length
    const removedUids = new Set<string>()
    const kept = this.pendingWipes.filter((p: PendingWipeVerification): boolean => {
      if (p.phase === 'RequiresManualReview' || isLegacyManualReviewWipe(p)) return true
      const matched = settled.some((s: SettledWipeRecord): boolean => {
        if (s.oldUidHex !== p.oldUidHex) return false
        if (p.hasLocalRecord) {
          return s.spoolId === p.spoolId && s.side === p.side && s.allocationCreatedAt === p.allocationCreatedAt
        }
        return !s.spoolId && s.operationId === p.operationId
      })
      if (matched) removedUids.add(p.oldUidHex)
      return !matched
    })
    if (kept.length === beforeCount) return
    const prev = this.pendingWipes.slice()
    this.pendingWipes = kept
    this.syncPendingWipeSession()
    try {
      await this.writePendingWipesAtomic(this.pendingWipes, prev)
    } catch {
      // Keep converged in-memory state even if cleanup flush fails transiently.
    }
    for (const oldUid of removedUids) {
      if (!this.pendingWipes.some((p: PendingWipeVerification): boolean => p.oldUidHex === oldUid) &&
        !this.sector0Recoveries.has(oldUid)) {
        await this.deleteWipeJournal(oldUid)
      }
    }
  }

  private async pruneRetiredPreUnlockIntents(): Promise<void> {
    if (this.sector0Recoveries.size === 0 || !this.repository.listRetiredSector0) return
    let retiredRecords: RetiredSector0Record[]
    try {
      retiredRecords = await this.repository.listRetiredSector0()
    } catch {
      return
    }
    if (retiredRecords.length === 0) return
    const retiredIds = new Set<string>(retiredRecords.map((r: RetiredSector0Record): string => r.intentId))
    const toClear: RetiredPreUnlockTarget[] = []
    for (const rec of this.sector0Recoveries.values()) {
      if (rec.state !== 'PreUnlockIntent') continue
      const intentId = this.sector0IntentIds.get(rec.uidHex)
      if (intentId && retiredIds.has(intentId)) {
        toClear.push({ uidHex: rec.uidHex, intentId: intentId, createdAt: rec.createdAt })
      }
    }
    for (const target of toClear) {
      await this.clearPreUnlockIntent(target.uidHex, target.intentId, target.createdAt)
    }
  }

  private resolvePendingRollback(recovered?: ActiveSessionRecord): PendingSector0Recovery | undefined {
    for (const rec of this.sector0Recoveries.values()) {
      if (rec.state !== 'PreUnlockIntent') return rec
    }
    for (const rec of this.sector0Recoveries.values()) {
      const resumingSameCard = recovered?.phase === Phase.AwaitingRetapSameTag &&
        recovered.originalUid === rec.uidHex
      if (!resumingSameCard) return rec
    }
    return undefined
  }

  private async putJournalAtomic(key: string, value: string,
    fallbackPrevValue?: preferences.ValueType, requireSnapshot: boolean = false,
    canOverwriteExisting?: (prev: preferences.ValueType) => boolean): Promise<void> {
    if (!this.journal) return
    let snapshotState: 'present' | 'absent' | 'unknown' = 'unknown'
    let prevVal: preferences.ValueType = ''
    try {
      const all = await this.journal.getAll() as Record<string, preferences.ValueType>
      if (Object.keys(all).includes(key)) {
        snapshotState = 'present'
        prevVal = all[key]
      } else {
        snapshotState = 'absent'
      }
    } catch (e) {
      if (requireSnapshot) throw e as Error
      snapshotState = 'unknown'
    }
    if (snapshotState === 'present' && canOverwriteExisting && !canOverwriteExisting(prevVal)) {
      throw new Error('Existing journal entry cannot be overwritten')
    }
    let putDone = false
    try {
      await this.journal.put(key, value)
      putDone = true
      await this.journal.flush()
    } catch (e) {
      if (putDone) {
        try {
          if (snapshotState === 'present') {
            await this.journal.put(key, prevVal)
          } else if (snapshotState === 'absent') {
            await this.journal.delete(key)
          } else if (fallbackPrevValue !== undefined) {
            await this.journal.put(key, fallbackPrevValue)
          }
          // When snapshotState === 'unknown' and no fallbackPrevValue is known,
          // never blindly delete the key so unreadable existing data is never erased.
        } catch {
          // Best-effort rollback of in-memory Preferences cache after flush failure.
        }
      }
      throw e as Error
    }
  }

  private async deleteJournalKeysAtomic(keysToDelete: string[],
    fallbackValues?: Map<string, preferences.ValueType>): Promise<void> {
    if (!this.journal || keysToDelete.length === 0) return
    const saved = new Map<string, preferences.ValueType>()
    let snapshotUnknown = false
    try {
      const all = await this.journal.getAll() as Record<string, preferences.ValueType>
      const existingKeys = Object.keys(all)
      for (const k of keysToDelete) {
        if (existingKeys.includes(k)) saved.set(k, all[k])
      }
    } catch {
      snapshotUnknown = true
    }
    let deletedAny = false
    try {
      for (const k of keysToDelete) {
        await this.journal.delete(k)
        deletedAny = true
      }
      await this.journal.flush()
    } catch (e) {
      if (deletedAny) {
        const restoreSource = snapshotUnknown && fallbackValues ? fallbackValues : saved
        const restoreKeys = Array.from(restoreSource.keys())
        for (const k of restoreKeys) {
          const prev = restoreSource.get(k)
          if (prev === undefined) continue
          try {
            await this.journal.put(k, prev)
          } catch {
            // Best-effort rollback of in-memory Preferences cache after flush failure.
          }
        }
      }
      throw e as Error
    }
  }

  private async readVerifiedReceiptRaw(): Promise<VerifiedReceiptRead> {
    if (!this.journal) return { present: false, invalid: false }
    try {
      const all = await this.journal.getAll() as Record<string, preferences.ValueType>
      const keys = Object.keys(all)
      if (!keys.includes('verified')) return { present: false, invalid: false }
      const raw = all['verified']
      if (typeof raw !== 'string' || raw.length === 0) return { present: true, invalid: true }
      return { present: true, raw: raw, invalid: false }
    } catch {
      return { present: true, invalid: true }
    }
  }

  private syncPendingWipeSession(): void {
    const latest = this.pendingWipes.length > 0 ? this.pendingWipes[this.pendingWipes.length - 1] : undefined
    this.session.pendingWipeUid = latest?.oldUidHex ?? ''
    this.session.pendingWipeExpectedUid = latest?.expectedUidHex ?? ''
    this.session.pendingWipeOperationId = latest?.operationId ?? ''
    this.session.pendingWipePhase = latest?.phase ?? ''
    this.session.pendingWipeCount = this.pendingWipes.length
    this.session.revision++
  }

  private async loadRecoveryJournal(preserveInMemoryRecoveries: boolean = false): Promise<void> {
    const savedRecoveries: PendingSector0Recovery[] = preserveInMemoryRecoveries ?
      Array.from(this.sector0Recoveries.values()).map(copyPendingSector0Recovery) : []
    const savedIntentIds = new Map<string, string>()
    if (preserveInMemoryRecoveries) {
      for (const uid of this.sector0IntentIds.keys()) {
        const id = this.sector0IntentIds.get(uid)
        if (id) savedIntentIds.set(uid, id)
      }
    }
    this.recoveryJournalCorrupt = false
    this.sector0Recoveries.clear()
    this.sector0IntentIds.clear()
    this.pendingRollback = undefined
    this.pendingWipes = []
    if (!this.journal) {
      for (const memRec of savedRecoveries) {
        this.sector0Recoveries.set(memRec.uidHex, memRec)
        const id = savedIntentIds.get(memRec.uidHex)
        if (id) this.sector0IntentIds.set(memRec.uidHex, id)
      }
      this.pendingRollback = this.resolvePendingRollback(this.active)
      this.syncPendingWipeSession()
      return
    }
    try {
      const all = await this.journal.getAll() as Record<string, preferences.ValueType>
      const keys = Object.keys(all)
      let hadLegacyWipe = false
      let upgradedPendingWipes = false
      const retiredSector0Keys: string[] = []
      for (const key of keys) {
        const raw = all[key]
        if (key.startsWith('sector0-recovery-')) {
          const suffix = key.slice('sector0-recovery-'.length)
          if (typeof raw !== 'string') {
            this.recoveryJournalCorrupt = true
            continue
          }
          try {
            const parsed = JSON.parse(raw) as Object
            if (!isValidStoredSector0Recovery(parsed, suffix)) {
              this.recoveryJournalCorrupt = true
              continue
            }
            const storedRec = parsed as StoredSector0Recovery
            if (storedRec.state === 'Retired') {
              retiredSector0Keys.push(key)
              continue
            }
            const recState: 'PreUnlockIntent' | 'RollbackFailed' | undefined =
              storedRec.state === 'PreUnlockIntent' ? 'PreUnlockIntent' :
                storedRec.state === 'RollbackFailed' ? 'RollbackFailed' : undefined
            const rec = copyPendingSector0Recovery({
              uidHex: storedRec.uidHex,
              accessMode: storedRec.accessMode,
              gpb: storedRec.gpb,
              state: recState,
              createdAt: storedRec.createdAt
            })
            this.sector0Recoveries.set(rec.uidHex, rec)
            if (storedRec.intentId) this.sector0IntentIds.set(rec.uidHex, storedRec.intentId)
          } catch {
            this.recoveryJournalCorrupt = true
          }
        } else if (key === 'pending-wipes') {
          if (typeof raw !== 'string') {
            this.recoveryJournalCorrupt = true
            continue
          }
          try {
            const parsed = JSON.parse(raw) as Object
            if (!Array.isArray(parsed)) {
              this.recoveryJournalCorrupt = true
              continue
            }
            const items = parsed as Object[]
            const seenOps = new Set<string>()
            for (const item of items) {
              if (!isValidPendingWipe(item)) {
                this.recoveryJournalCorrupt = true
                break
              }
              const pw = copyPendingWipe(item as PendingWipeVerification)
              if (seenOps.has(pw.operationId)) {
                this.recoveryJournalCorrupt = true
                break
              }
              if (isLegacyManualReviewWipe(pw) && pw.phase !== 'RequiresManualReview') {
                pw.phase = 'RequiresManualReview'
                upgradedPendingWipes = true
              }
              seenOps.add(pw.operationId)
              this.pendingWipes.push(pw)
              this.generatedBlankUids.add(pw.expectedUidHex)
            }
          } catch {
            this.recoveryJournalCorrupt = true
          }
        } else if (key === 'wipe-verify') {
          if (typeof raw !== 'string') {
            this.recoveryJournalCorrupt = true
            continue
          }
          try {
            const parsed = JSON.parse(raw) as Object
            if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
              this.recoveryJournalCorrupt = true
              continue
            }
            const legacy = parsed as PendingWipeVerification
            const legacyCreatedAt = legacy.createdAt === undefined ? Date.now() : legacy.createdAt
            const migrated: PendingWipeVerification = {
              operationId: typeof legacy.operationId === 'string' && legacy.operationId ?
                legacy.operationId : 'legacy-wipe-' + String(legacy.oldUidHex ?? ''),
              spoolId: legacy.spoolId,
              side: legacy.side,
              allocationCreatedAt: legacy.allocationCreatedAt,
              media: 'CUID',
              oldUidHex: legacy.oldUidHex,
              expectedUidHex: legacy.expectedUidHex,
              expectedBlock0Hex: legacy.expectedBlock0Hex,
              hasLocalRecord: legacy.hasLocalRecord === true,
              // Legacy single-entry wipe-verify records lack non-generic per-operation proof
              // and/or bound allocation identity; quarantine to manual review so auto-reclaim
              // can never touch a newer allocation or match an unrelated legacy blank card.
              phase: 'RequiresManualReview',
              createdAt: legacyCreatedAt
            }
            if (!isValidPendingWipe(migrated)) {
              this.recoveryJournalCorrupt = true
              continue
            }
            if (!this.pendingWipes.some((p: PendingWipeVerification): boolean => p.operationId === migrated.operationId)) {
              this.pendingWipes.push(migrated)
              this.generatedBlankUids.add(migrated.expectedUidHex)
            }
            hadLegacyWipe = true
          } catch {
            this.recoveryJournalCorrupt = true
          }
        }
      }
      if ((hadLegacyWipe || upgradedPendingWipes) && !this.recoveryJournalCorrupt) {
        try {
          await this.putJournalAtomic('pending-wipes', JSON.stringify(this.pendingWipes))
          if (hadLegacyWipe) {
            await this.deleteJournalKeysAtomic(['wipe-verify'])
          }
        } catch {
          // Leave legacy key intact if migration flush fails.
        }
      }
      if (retiredSector0Keys.length > 0 && !this.recoveryJournalCorrupt) {
        try {
          await this.deleteJournalKeysAtomic(retiredSector0Keys)
        } catch {
          // Non-blocking retired tombstone remains harmless until storage allows cleanup.
        }
      }
    } catch {
      this.recoveryJournalCorrupt = true
    }
    if (preserveInMemoryRecoveries) {
      for (const memRec of savedRecoveries) {
        const diskRec = this.sector0Recoveries.get(memRec.uidHex)
        if (!diskRec || (diskRec.state === 'PreUnlockIntent' && memRec.state !== 'PreUnlockIntent')) {
          this.sector0Recoveries.set(memRec.uidHex, memRec)
          const savedId = savedIntentIds.get(memRec.uidHex)
          if (savedId) this.sector0IntentIds.set(memRec.uidHex, savedId)
          const storedMem: StoredSector0Recovery = {
            intentId: savedId,
            uidHex: memRec.uidHex,
            accessMode: memRec.accessMode,
            gpb: memRec.gpb,
            state: memRec.state,
            createdAt: memRec.createdAt
          }
          try {
            await this.putJournalAtomic('sector0-recovery-' + memRec.uidHex, JSON.stringify(storedMem))
          } catch {
            // Preserve unpersisted in-memory recovery even if Preferences remains unavailable.
          }
        }
      }
    }
    this.pendingRollback = this.resolvePendingRollback(this.active)
    this.syncPendingWipeSession()
  }

  private async savePreUnlockSector0Intent(intent: Sector0UnlockIntent,
    allowResumeSameCard: boolean = false): Promise<Sector0IntentBinding> {
    const existing = this.sector0Recoveries.get(intent.uidHex)
    const reuseExisting = (intent.alreadyUnlocked || allowResumeSameCard) && existing?.state === 'PreUnlockIntent'
    const intentId = (reuseExisting ? this.sector0IntentIds.get(intent.uidHex) : undefined) ??
      newUniqueToken('s0-' + intent.uidHex)
    const rec: PendingSector0Recovery = {
      uidHex: intent.uidHex,
      accessMode: reuseExisting && existing ? existing.accessMode : intent.originalAccessMode,
      gpb: reuseExisting && existing ? existing.gpb : intent.originalGpb,
      state: existing?.state === 'RollbackFailed' ? 'RollbackFailed' : 'PreUnlockIntent',
      createdAt: reuseExisting && existing ? existing.createdAt : Date.now()
    }
    const stored: StoredSector0Recovery = {
      intentId: intentId,
      uidHex: rec.uidHex,
      accessMode: rec.accessMode,
      gpb: rec.gpb,
      state: rec.state,
      createdAt: rec.createdAt
    }
    await this.putJournalAtomic(
      'sector0-recovery-' + rec.uidHex,
      JSON.stringify(stored),
      undefined,
      true,
      (prev: preferences.ValueType): boolean => {
        if (typeof prev !== 'string') return false
        try {
          const parsed = JSON.parse(prev) as StoredSector0Recovery
          if (parsed.state === 'Retired') return true
          if (reuseExisting && parsed.state === 'PreUnlockIntent' && parsed.intentId === intentId) return true
          return false
        } catch {
          return false
        }
      }
    )
    this.sector0Recoveries.set(rec.uidHex, rec)
    this.sector0IntentIds.set(rec.uidHex, intentId)
    return { intentId: intentId, createdAt: rec.createdAt }
  }

  private async deletePreUnlockKey(uidHex: string, expectedIntentId: string, fallbackCreatedAt?: number): Promise<void> {
    if (!this.journal || !expectedIntentId) return
    const key = 'sector0-recovery-' + uidHex
    let existingPreUnlock: StoredSector0Recovery | undefined = undefined
    let parsedCreatedAt: number | undefined = undefined
    let readMatched = false
    let readFailed = false
    try {
      const all = await this.journal.getAll() as Record<string, preferences.ValueType>
      if (!Object.keys(all).includes(key)) return
      const raw = all[key]
      if (typeof raw !== 'string') return
      const parsed = JSON.parse(raw) as StoredSector0Recovery
      if (parsed.state !== 'PreUnlockIntent' && parsed.state !== 'Retired') return
      // Strictly bind to expectedIntentId: never delete, tombstone, or retire a different operation's intent.
      if (parsed.intentId !== expectedIntentId) return
      readMatched = true
      if (isValidTimestampMs(parsed.createdAt)) parsedCreatedAt = parsed.createdAt
      if (parsed.state === 'PreUnlockIntent') existingPreUnlock = parsed
    } catch {
      readFailed = true
    }
    if (!readFailed) {
      if (!readMatched) return
      try {
        await this.deleteJournalKeysAtomic([key])
        return
      } catch {
        // Fall through to durable Retired tombstone + SQLite exact-intentId record when delete fails.
      }
    }
    const now = Date.now()
    let retiredAt = now
    if (existingPreUnlock && existingPreUnlock.createdAt > retiredAt) retiredAt = existingPreUnlock.createdAt
    if (parsedCreatedAt !== undefined && parsedCreatedAt > retiredAt) retiredAt = parsedCreatedAt
    if (fallbackCreatedAt !== undefined && fallbackCreatedAt > retiredAt) retiredAt = fallbackCreatedAt
    if (existingPreUnlock) {
      const retired: StoredSector0Recovery = {
        intentId: expectedIntentId,
        uidHex: existingPreUnlock.uidHex,
        accessMode: existingPreUnlock.accessMode,
        gpb: existingPreUnlock.gpb,
        state: 'Retired',
        createdAt: existingPreUnlock.createdAt,
        retiredAt: retiredAt
      }
      try {
        await this.putJournalAtomic(key, JSON.stringify(retired))
      } catch {
        // Best-effort Preferences tombstone; SQLite retired_sector0 acts as secondary convergence store.
      }
    }
    if (this.repository.recordRetiredSector0) {
      try {
        await this.repository.recordRetiredSector0({
          intentId: expectedIntentId,
          uidHex: existingPreUnlock?.uidHex ?? uidHex,
          retiredAt: retiredAt
        })
      } catch {
        // Best-effort secondary convergence record.
      }
    }
  }

  private async clearPreUnlockIntent(uidHex: string, expectedIntentId?: string, fallbackCreatedAt?: number): Promise<void> {
    if (!expectedIntentId) return
    const existing = this.sector0Recoveries.get(uidHex)
    const currentIntentId = this.sector0IntentIds.get(uidHex)
    let createdAt = fallbackCreatedAt
    if (existing && currentIntentId === expectedIntentId) {
      if (existing.state !== 'PreUnlockIntent') return
      if (createdAt === undefined) createdAt = existing.createdAt
      this.sector0Recoveries.delete(uidHex)
      this.sector0IntentIds.delete(uidHex)
      if (this.pendingRollback?.uidHex === uidHex) {
        this.pendingRollback = this.resolvePendingRollback(this.active)
        this.session.rollbackRecoveryUid = this.pendingRollback?.uidHex ?? ''
      }
    }
    await this.deletePreUnlockKey(uidHex, expectedIntentId, createdAt)
  }

  private async saveSector0Recovery(rec: PendingSector0Recovery): Promise<void> {
    const upgraded: PendingSector0Recovery = {
      uidHex: rec.uidHex,
      accessMode: rec.accessMode,
      gpb: rec.gpb,
      state: rec.state ?? 'RollbackFailed',
      createdAt: rec.createdAt
    }
    const stored: StoredSector0Recovery = {
      intentId: this.sector0IntentIds.get(upgraded.uidHex),
      uidHex: upgraded.uidHex,
      accessMode: upgraded.accessMode,
      gpb: upgraded.gpb,
      state: upgraded.state,
      createdAt: upgraded.createdAt
    }
    this.sector0Recoveries.set(upgraded.uidHex, upgraded)
    this.pendingRollback = upgraded
    await this.putJournalAtomic('sector0-recovery-' + upgraded.uidHex, JSON.stringify(stored))
  }

  private async clearSector0Recovery(uidHex: string): Promise<void> {
    this.sector0Recoveries.delete(uidHex)
    this.sector0IntentIds.delete(uidHex)
    if (this.journal) {
      try {
        await this.journal.delete('sector0-recovery-' + uidHex)
        await this.journal.flush()
      } catch {
        // Ignore journal cleanup error after verified Sector 0 restore.
      }
    }
    if (!this.pendingWipes.some((p: PendingWipeVerification): boolean => p.oldUidHex === uidHex)) {
      await this.deleteWipeJournal(uidHex)
    }
    if (this.pendingRollback?.uidHex === uidHex) {
      this.pendingRollback = this.resolvePendingRollback(this.active)
      this.session.rollbackRecoveryUid = this.pendingRollback?.uidHex ?? ''
      if (!this.pendingRollback && !this.recoveryJournalCorrupt && !this.outstanding) {
        this.isolated = false
      }
      if (this.session.phase === Phase.AwaitingRollbackRecovery) {
        if (this.pendingRollback) {
          this.projectRollbackRecovery(this.pendingRollback)
        } else if (this.active) {
          this.session.statusNotice = ''
          this.project(this.active, this.active.phase)
        } else {
          this.session.statusNotice = WriteStatus.Success
          this.session.setPhase(Phase.Idle)
        }
      } else if (!this.pendingRollback) {
        if (!this.active && !this.isolated && this.session.phase === Phase.SafetyStopped) {
          this.session.statusNotice = WriteStatus.Success
          this.session.setPhase(Phase.Idle)
        } else {
          this.session.statusNotice = ''
        }
      }
    } else if (!this.pendingRollback && this.session.statusNotice === WriteStatus.ReadOnlyBlock0RollbackFailed) {
      this.session.statusNotice = ''
    }
  }

  private projectRollbackRecovery(rec: PendingSector0Recovery): void {
    this.session.rollbackRecoveryUid = rec.uidHex
    this.session.statusNotice = WriteStatus.ReadOnlyBlock0RollbackFailed
    this.session.setPhase(Phase.AwaitingRollbackRecovery)
  }

  private async writePendingWipesAtomic(next: PendingWipeVerification[],
    prev?: PendingWipeVerification[]): Promise<void> {
    if (!this.journal) return
    if (next.length === 0) {
      let fallback: Map<string, preferences.ValueType> | undefined = undefined
      if (prev && prev.length > 0) {
        fallback = new Map<string, preferences.ValueType>()
        fallback.set('pending-wipes', JSON.stringify(prev))
      }
      await this.deleteJournalKeysAtomic(['pending-wipes', 'wipe-verify'], fallback)
    } else {
      const fallbackPrev = prev !== undefined ? JSON.stringify(prev) : undefined
      await this.putJournalAtomic('pending-wipes', JSON.stringify(next), fallbackPrev)
    }
  }

  private async upsertPendingWipe(pending: PendingWipeVerification): Promise<void> {
    const copy = copyPendingWipe(pending)
    const prev = this.pendingWipes.slice()
    const next = this.pendingWipes.slice()
    const idx = next.findIndex((p: PendingWipeVerification): boolean => p.operationId === copy.operationId)
    if (idx >= 0) next[idx] = copy
    else next.push(copy)
    await this.writePendingWipesAtomic(next, prev)
    this.pendingWipes = next
    this.generatedBlankUids.add(copy.expectedUidHex)
    this.syncPendingWipeSession()
  }

  private isSupersededPendingWipe(existing: PendingWipeVerification, settled: PendingWipeVerification,
    supersedeOperationId?: string): boolean {
    if (existing.operationId === settled.operationId) return true
    if (existing.phase !== 'AwaitingCardVerify') return false
    if (existing.oldUidHex !== settled.oldUidHex) return false
    if (settled.hasLocalRecord && existing.hasLocalRecord) {
      return existing.spoolId === settled.spoolId &&
        existing.side === settled.side &&
        existing.allocationCreatedAt === settled.allocationCreatedAt
    }
    return !!supersedeOperationId && !settled.hasLocalRecord && !existing.hasLocalRecord &&
      existing.operationId === supersedeOperationId
  }

  private async removeSettledPendingWipes(settled: PendingWipeVerification,
    supersedeOperationId?: string): Promise<void> {
    const prev = this.pendingWipes.slice()
    this.pendingWipes = this.pendingWipes.filter((p: PendingWipeVerification): boolean =>
      !this.isSupersededPendingWipe(p, settled, supersedeOperationId))
    this.syncPendingWipeSession()
    try {
      await this.writePendingWipesAtomic(this.pendingWipes, prev)
    } catch {
      // Best-effort cleanup after verified settlement.
    }
  }

  async dismissLegacyPendingWipe(operationId: string): Promise<boolean> {
    if (this.permit || this.isolated) return false
    if (!await this.validateAllLedgerIntegrity()) return false
    if (this.permit || this.isolated) return false
    const target = this.pendingWipes.find((p: PendingWipeVerification): boolean =>
      p.operationId === operationId && p.phase === 'RequiresManualReview')
    if (!target) return false
    const prev = this.pendingWipes.slice()
    const next = this.pendingWipes.filter((p: PendingWipeVerification): boolean => p.operationId !== operationId)
    try {
      await this.writePendingWipesAtomic(next, prev)
    } catch {
      this.pendingWipes = prev
      this.syncPendingWipeSession()
      return false
    }
    this.pendingWipes = next
    this.syncPendingWipeSession()
    return true
  }

  private isSessionConsistentWithRow(row: SpoolWithAllocations): boolean {
    const a = row.session
    if (!a) return true
    if (!isValidActiveSessionRecord(a, row.spool.spoolId)) return false
    if (row.allocations.length === 0) return false
    if (row.spool.tagCount !== row.allocations.length) return false
    if (a.params.variantId !== row.spool.variantId) return false
    if (a.params.ecosystemId !== row.spool.protocolId) return false
    if (row.spool.tagType !== undefined && a.params.tagType !== row.spool.tagType) return false
    if (row.spool.tagCount > a.totalSides) return false
    if (row.allocations.some((t: TagAllocation): boolean => t.side < 1 || t.side > a.totalSides)) return false
    const isAms = a.params.ecosystemId === Eco.AMS_COMPATIBLE
    if (isAms) {
      if (row.allocations.some((t: TagAllocation): boolean =>
        !Number.isInteger(t.weightG) || t.weightG <= 0 || t.trayGroupId === 0)) return false
      if (a.acknowledged !== true && a.phase !== Phase.SafetyStopped && a.totalSides !== row.spool.tagCount) {
        return false
      }
    } else {
      if (row.allocations.some((t: TagAllocation): boolean => t.weightG !== a.params.spoolWeightG)) return false
    }
    const side = row.allocations.find((t: TagAllocation): boolean => t.side === a.sideIndex)
    if (a.sideIndex === 1 && !side) return false
    if (a.sideIndex === 2) {
      if (!a.firstUid) return false
      const first = row.allocations.find((t: TagAllocation): boolean => t.side === 1)
      if (!first || first.uidHex !== a.firstUid || first.state !== 'WRITTEN') return false
      if (isAms || a.phase !== Phase.AwaitingSideTwo) {
        if (!side || row.spool.tagCount !== 2) return false
      }
    } else if (isAms && !side) {
      return false
    }
    if (a.targetIdentity && side && a.phase !== Phase.AwaitingSideTwo && side.state !== 'RESERVED' &&
      side.uidHex !== a.targetIdentity) return false
    return true
  }

  private isolate(): void {
    this.isolated = true
    this.suspendLiveReader('NFC unavailable')
    this.session.statusNotice = 'SafetyStopped'
    this.session.setPhase(Phase.SafetyStopped)
  }

  private project(record: ActiveSessionRecord, phase: Phase): void {
    if (!record.params) {
      this.isolate()
      return
    }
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

  private async recover(): Promise<ActiveSessionRecord | undefined> {
    const rows = await this.repository.listSpools()
    if (rows.some((row: SpoolWithAllocations) => row.corruptSession === true)) {
      this.isolate()
      return undefined
    }
    for (const r of rows) {
      if (!this.isSessionConsistentWithRow(r)) {
        this.isolate()
        return undefined
      }
    }
    const held = rows.filter((row: SpoolWithAllocations) => row.session && row.session.acknowledged !== true)
    if (held.length > 1) {
      this.isolate()
      return undefined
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
        return orphan
      }
      return undefined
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
        return undefined
      }
    }
    a.phase = phase
    this.project(a, phase)
    return this.active
  }

  async retryRecovery(): Promise<boolean> {
    if (this.permit || this.outstanding) return false
    try {
      await this.loadRecoveryJournal(true)
      if (this.recoveryJournalCorrupt) {
        this.isolate()
        return false
      }
      const verified = await this.readVerifiedReceiptRaw()
      if (verified.invalid) {
        this.isolate()
        return false
      }
      const initialRows = await this.validateAllLedgerIntegrity()
      if (!initialRows) return false
      if (verified.present && verified.raw) {
        let parsed: Object
        try {
          parsed = JSON.parse(verified.raw) as Object
          if (!isValidReceipt(parsed)) throw new Error('Invalid receipt')
        } catch {
          this.isolate()
          return false
        }
        this.outstanding = parsed as VerifiedWrite
        try {
          await this.commitVerified()
        } catch {
          this.outstanding = undefined
          this.isolate()
          return false
        }
      }
      const rows = await this.validateAllLedgerIntegrity()
      if (!rows) return false
      this.isolated = false
      this.active = undefined
      const recovered = await this.recover()
      if (!this.outstanding && !this.isolated) {
        await this.reconcileSettledPendingWipes()
        if (this.sector0Recoveries.size > 0) {
          await this.pruneRetiredPreUnlockIntents()
        }
        this.pendingRollback = this.resolvePendingRollback(recovered)
        if (this.pendingRollback) {
          if (recovered?.phase !== Phase.SafetyStopped) {
            this.projectRollbackRecovery(this.pendingRollback)
          } else {
            this.session.rollbackRecoveryUid = this.pendingRollback.uidHex
          }
        } else if (!recovered) {
          this.resetDraft()
        }
      }
      return !this.isolated
    } catch {
      this.isolate()
      return false
    }
  }

  present(host: WritePresentation): void { this.session.presentation = host }

  resetDraft(): void {
    if (this.active || this.permit || this.outstanding || this.isolated || this.pendingRollback ||
      this.sector0Recoveries.size > 0) return
    const v = this.session
    v.params = undefined
    v.sessionId = ''
    v.operationId = ''
    v.firstUid = undefined
    v.lastUid = undefined
    v.completedSides = 0
    v.overwriteUid = ''
    v.rollbackRecoveryUid = ''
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
    this.clearLiveWatch(true)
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
    this.cached = storedSettings(settings)
    await this.store.saveSettings(this.cached)
    if (this.liveWatch) this.syncLiveReader()
  }

  hardware(): HardwareState {
    try {
      if (!canIUse('SystemCapability.Communication.NFC.Core') || !canIUse('SystemCapability.Communication.NFC.Tag')) {
        return HardwareState.NoHardware
      }
      if (deviceInfo.sdkApiVersion >= 26 && typeof nfcController.isNfcSupported === 'function' &&
        !nfcController.isNfcSupported()) {
        return HardwareState.NoHardware
      }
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

  onNfcEnabled(): void {
    this.readerFailure = ''
    if (this.liveWatch) this.syncLiveReader()
  }

  private isHardwareReadyFor(eco: Eco): boolean {
    const hw = this.hardware()
    return hw === HardwareState.Ready || (hw === HardwareState.NoClassic &&
      ecosystemMetadata(eco).chipFamily !== TagChipFamily.MIFARE_CLASSIC_1K)
  }

  private canArmLiveReader(watch: LiveInspectWatch): boolean {
    const rollbackReachable = this.session.phase === Phase.AwaitingRollbackRecovery ||
      (!!this.pendingRollback && !this.recoveryJournalCorrupt)
    const blockedBySession = this.session.isActive && !rollbackReachable
    const blockedByActive = !!this.active && !rollbackReachable
    const blockedByIso = this.isolated && !rollbackReachable
    return this.foreground && !blockedByIso && !this.permit && !blockedByActive &&
      !this.outstanding && !blockedBySession && this.isHardwareReadyFor(watch.ecosystem)
  }

  private runRf<T>(isCurrent: () => boolean, work: () => Promise<T>): Promise<T | undefined> {
    const next = this.rfTail.then(async (): Promise<T | undefined> => {
      if (!isCurrent()) return undefined
      return await work()
    })
    this.rfTail = next.then((): void => {}, (): void => {})
    return next
  }

  private emitLive(watch: LiveInspectWatch, kind: LiveInspectEventKind,
    tagData?: UnifiedDecodedTag, errorCode?: string): void {
    if (this.liveWatch !== watch) return
    const event: LiveInspectEvent = {
      kind: kind, ecosystem: watch.ecosystem, token: watch.token, tag: tagData, errorCode: errorCode
    }
    try {
      watch.listener(event)
    } catch {
      // Never allow a UI listener exception to corrupt reader arbitration.
    }
  }

  private unregisterLive(watch?: LiveInspectWatch): void {
    const target = watch ?? this.liveWatch
    if (!target?.permit) return
    const permit = target.permit
    target.permit = undefined
    this.unregister(permit)
  }

  private suspendLiveReader(reason?: string): void {
    const watch = this.liveWatch
    if (!watch) return
    const wasArmed = !!watch.permit || watch.reading
    this.liveGeneration++
    watch.reading = false
    this.unregisterLive(watch)
    if (wasArmed) this.emitLive(watch, LiveInspectEventKind.Stopped, undefined, reason)
  }

  private syncLiveReader(emitIfBlocked: boolean = false): boolean {
    const watch = this.liveWatch
    if (!watch) return false
    if (!this.canArmLiveReader(watch)) {
      const hw = this.hardware()
      const reason = !this.foreground ? 'Background' :
        this.permit ? 'Preempted' :
          hw === HardwareState.NoClassic ? 'NoClassic' :
            hw === HardwareState.Disabled ? 'NFC off' : 'NFC unavailable'
      if (watch.permit || watch.reading) this.suspendLiveReader(reason)
      else if (emitIfBlocked) this.emitLive(watch, LiveInspectEventKind.Stopped, undefined, reason)
      return false
    }
    if (watch.permit && this.registeredPermit === watch.permit) return true
    const permit: TapPermit = {
      owner: 'inspect', sessionId: '', sideIndex: 0,
      operationId: 'live-' + (++sequence), tapEpoch: this.session.tapEpoch
    }
    watch.permit = permit
    this.readerFailure = ''
    try {
      this.registeredPermit = permit
      this.reader?.(true, permit)
    } catch {
      if (watch.permit === permit) watch.permit = undefined
      if (this.registeredPermit === permit) this.registeredPermit = undefined
      this.readerFailure = 'Registration failed'
      this.emitLive(watch, LiveInspectEventKind.Stopped, undefined, 'Registration failed')
      return false
    }
    if (watch.permit !== permit || this.registeredPermit !== permit) return false
    this.emitLive(watch, LiveInspectEventKind.Armed)
    return true
  }

  startLiveInspect(ecosystem: Eco, listener: (event: LiveInspectEvent) => void): number {
    const existing = this.liveWatch
    if (existing && existing.ecosystem === ecosystem && existing.listener === listener) {
      if (!existing.permit || this.registeredPermit !== existing.permit) this.syncLiveReader(true)
      return existing.token
    }
    if (existing) {
      this.liveGeneration++
      existing.reading = false
      this.unregisterLive(existing)
      if (existing.ecosystem !== ecosystem) this.inspected = undefined
    }
    const token = ++this.liveSubscriptionSeq
    const watch: LiveInspectWatch = {
      token: token, ecosystem: ecosystem, listener: listener, reading: false, lastSuccessAt: 0
    }
    this.liveWatch = watch
    this.syncLiveReader(true)
    return token
  }

  private clearLiveWatch(clearInspected: boolean): void {
    const watch = this.liveWatch
    this.liveWatch = undefined
    this.liveGeneration++
    if (watch) {
      watch.reading = false
      this.unregisterLive(watch)
    }
    if (clearInspected) this.inspected = undefined
  }

  stopLiveInspect(token?: number, clearInspected: boolean = false): void {
    if (token === undefined || !Number.isInteger(token) || token <= 0) return
    if (!this.liveWatch || this.liveWatch.token !== token) return
    this.clearLiveWatch(clearInspected)
  }

  private detectClassicCapability(info: tag.TagInfo, ecosystem?: Eco): 'ok' | 'noClassic' | 'metaError' {
    if (info.technology.includes(tag.MIFARE_CLASSIC)) {
      this.noClassic = false
      if (this.cached.unsupportedMifareHardware) {
        this.cached = storedSettings({
          selectedEcosystemId: this.cached.selectedEcosystemId,
          tagType: this.cached.tagType,
          cuidAccessMode: this.cached.cuidAccessMode,
          hapticsEnabled: this.cached.hapticsEnabled,
          soundEnabled: this.cached.soundEnabled,
          confirmFullLockCuid: this.cached.confirmFullLockCuid,
          unsupportedMifareHardware: false
        })
        void this.store.saveSettings(this.cached).catch(() => {})
      }
      UiServices.hardwareChanged?.()
      return 'ok'
    }
    if (info.technology.includes(tag.NFC_A)) {
      try {
        const a = tag.getNfcA(info)
        const sak = a.getSak() & 255
        const atqa = a.getAtqa()
        if ((sak === 8 || sak === 136) && atqa.length === 2 && atqa[0] === 4 && atqa[1] === 0) {
          this.noClassic = true
          if (!this.cached.unsupportedMifareHardware) {
            this.cached = storedSettings({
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
          UiServices.hardwareChanged?.()
          if (!ecosystem || ecosystemMetadata(ecosystem).chipFamily === TagChipFamily.MIFARE_CLASSIC_1K) {
            return 'noClassic'
          }
        }
      } catch {
        return 'metaError'
      }
    }
    return 'ok'
  }

  private handleLiveTag(watch: LiveInspectWatch, info: tag.TagInfo, uidHex: string): void {
    const gen = ++this.liveGeneration
    const isCurrent = (): boolean => {
      const blockedByIso = this.isolated && !(!!this.pendingRollback && !this.recoveryJournalCorrupt)
      return this.liveWatch === watch && this.liveGeneration === gen &&
        this.foreground && !blockedByIso && !this.permit
    }
    watch.reading = true
    this.emitLive(watch, LiveInspectEventKind.Reading)
    void this.runRf(isCurrent, async (): Promise<void> => {
      try {
        const res = await this.dispatchInspect(info, watch.ecosystem, isCurrent)
        if (!isCurrent()) return
        if (res.busy) {
          this.emitLive(watch, LiveInspectEventKind.Error, undefined, 'Busy')
          return
        }
        const d = res.tag
        if (!(d instanceof Decoded)) {
          watch.lastUid = undefined
          watch.lastSuccessAt = 0
          this.emitLive(watch, LiveInspectEventKind.Error, undefined, 'WrongChip')
          return
        }
        const result = await this.decode(d)
        if (!isCurrent()) return
        this.inspected = d
        watch.lastUid = uidHex
        watch.lastSuccessAt = Date.now()
        this.emitLive(watch, LiveInspectEventKind.Decoded, result)
      } catch {
        if (!isCurrent()) return
        watch.lastUid = undefined
        watch.lastSuccessAt = 0
        this.emitLive(watch, LiveInspectEventKind.Error, undefined, 'IoError')
      } finally {
        if (this.liveWatch === watch && this.liveGeneration === gen) {
          watch.reading = false
        }
      }
    }).catch(() => {
      if (this.liveWatch === watch && this.liveGeneration === gen) watch.reading = false
    })
  }

  readerUnavailable(reason: string): void {
    this.readerFailure = reason
    if (this.pending) this.pending()
    else if (reason === 'NFC off' && this.permit && !this.mutating) this.revoke(this.permit)
    else if (!this.permit && this.liveWatch) {
      const watch = this.liveWatch
      if (reason === 'Reader dispatch failed' || reason === 'Reader dispatch empty') {
        watch.lastUid = undefined
        watch.lastSuccessAt = 0
        this.emitLive(watch, LiveInspectEventKind.Error, undefined, reason)
      } else {
        const wasArmed = !!watch.permit || watch.reading
        this.liveGeneration++
        watch.reading = false
        if (reason === 'NFC off') {
          this.unregisterLive(watch)
        } else {
          const permit = watch.permit
          watch.permit = undefined
          if (permit && this.registeredPermit === permit) this.registeredPermit = undefined
        }
        if (wasArmed) this.emitLive(watch, LiveInspectEventKind.Stopped, undefined, reason)
      }
    }
    UiServices.hardwareChanged?.()
  }

  onTagDiscovered(info: tag.TagInfo, permit?: TapPermit): void {
    if (this.pending && this.permit) {
      if ((permit && permit !== this.permit) || !this.current(this.permit)) return
      if (!canIUse('SystemCapability.Communication.NFC.Tag')) {
        this.readerUnavailable('NFC unavailable')
        return
      }
      const cap = this.detectClassicCapability(info, this.waitingEco)
      if (cap === 'noClassic') {
        this.readerUnavailable('NoClassic')
        return
      }
      if (cap === 'metaError') {
        this.readerUnavailable('NFC-A metadata unavailable')
        return
      }
      this.pending(info)
      return
    }
    const watch = this.liveWatch
    const blockedByIso = this.isolated && !(!!this.pendingRollback && !this.recoveryJournalCorrupt)
    if (this.permit || !watch || !watch.permit || !this.foreground || blockedByIso ||
      (permit && permit !== watch.permit)) return
    if (!canIUse('SystemCapability.Communication.NFC.Tag')) {
      this.readerUnavailable('NFC unavailable')
      return
    }
    if (watch.reading) return
    const cap = this.detectClassicCapability(info, watch.ecosystem)
    if (cap === 'noClassic') {
      watch.lastUid = undefined
      watch.lastSuccessAt = 0
      this.liveGeneration++
      this.unregisterLive(watch)
      this.readerFailure = 'NoClassic'
      this.emitLive(watch, LiveInspectEventKind.Error, undefined, 'NoClassic')
      return
    }
    if (cap === 'metaError') {
      watch.lastUid = undefined
      watch.lastSuccessAt = 0
      this.emitLive(watch, LiveInspectEventKind.Error, undefined, 'IoError')
      return
    }
    const uidHex = hex(new Uint8Array(info.uid))
    const now = Date.now()
    if (watch.lastUid === uidHex && now - watch.lastSuccessAt < SAME_TAG_COOLDOWN_MS) return
    this.handleLiveTag(watch, info, uidHex)
  }

  private acquire(owner: ReaderOwner, record?: ActiveSessionRecord, allowRollbackRecovery: boolean = false): TapPermit | undefined {
    const allowingRollback = allowRollbackRecovery && (this.session.phase === Phase.AwaitingRollbackRecovery ||
      (!!this.pendingRollback && !this.recoveryJournalCorrupt))
    const blockedByIso = this.isolated && !allowingRollback
    if (this.permit || !this.foreground || blockedByIso || (owner !== 'write' &&
      ((this.active && !allowingRollback) || this.outstanding || (this.session.isActive && !allowingRollback)))) return undefined
    this.suspendLiveReader('Preempted')
    const permit: TapPermit = {
      owner: owner, sessionId: record?.sessionId ?? '', sideIndex: record?.sideIndex ?? 0,
      operationId: record?.operationId ?? owner + '-' + (++sequence), tapEpoch: ++this.session.tapEpoch
    }
    this.permit = permit
    this.lastPermitCommitted = false
    this.drained = new Promise<void>((resolve) => { this.resolveDrain = resolve })
    this.session.readerOwner = owner
    if (owner === 'manage') this.session.manageOperationId = permit.operationId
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
    this.session.manageOperationId = ''
    this.session.setManagePhase(ManagePhase.Idle)
    this.resolveDrain?.()
    this.resolveDrain = undefined
    if (this.liveWatch) this.syncLiveReader()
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

  async cancelManage(epoch: number): Promise<boolean> {
    const t = this.permit
    if (!t || t.owner === 'write' || t.tapEpoch !== epoch) return false
    if (this.mutating || this.lastPermitCommitted) return false
    await this.revoke(t)
    return !this.lastPermitCommitted
  }

  consumeManageReceipt(operationId?: string): ManageCompletionReceipt | undefined {
    if (!this.manageReceipt) return undefined
    if (operationId !== undefined && this.manageReceipt.operationId !== operationId) return undefined
    const receipt = this.manageReceipt
    this.manageReceipt = undefined
    return receipt
  }

  pendingWipeVerification(): PendingWipeVerification | undefined {
    if (this.pendingWipes.length === 0) return undefined
    return copyPendingWipe(this.pendingWipes[this.pendingWipes.length - 1])
  }

  pendingWipeVerifications(): PendingWipeVerification[] {
    return this.pendingWipes.map((p: PendingWipeVerification): PendingWipeVerification => copyPendingWipe(p))
  }

  hasPendingWipeForSpool(spoolId: string): boolean {
    return this.pendingWipes.some((p: PendingWipeVerification): boolean => p.spoolId === spoolId)
  }

  hasPendingRollbackForSpool(spoolId: string): boolean {
    return this.rollbackSpoolIds.has(spoolId)
  }

  pauseForBackground(): void {
    if (!this.foreground) return
    this.foreground = false
    this.suspendLiveReader('Background')
    const t = this.permit
    if (t && !this.mutating) this.revoke(t)
    else {
      this.session.tapEpoch++
      if (t) this.unregister(t)
    }
  }

  resumeForeground(): void {
    this.foreground = true
    if (this.liveWatch) this.syncLiveReader()
  }

  async abandonSession(sessionId: string): Promise<boolean> {
    if (this.permit || this.outstanding || this.isolated || !!this.pendingRollback ||
      this.sector0Recoveries.size > 0 || !this.active || this.active.sessionId !== sessionId) return false
    const checkedRows = await this.validateAllLedgerIntegrity()
    if (!checkedRows) return false
    if (this.permit || this.outstanding || this.isolated || !!this.pendingRollback ||
      this.sector0Recoveries.size > 0 || !this.active || this.active.sessionId !== sessionId) return false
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
      if (!this.isolated && this.active) this.project(this.active, this.active.phase)
      this.finishReader(token)
      if (!this.isolated && !this.active) this.resetDraft()
    }
  }

  private async release(active: ActiveSessionRecord, explicit: boolean = false): Promise<boolean> {
    const rows = await this.validateAllLedgerIntegrity()
    if (!rows) return false
    if (!active.allocationRef) return true
    const rowById = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === active.allocationRef)
    if (rowById && (rowById.corruptSession === true || !this.isSessionConsistentWithRow(rowById))) {
      this.isolate()
      return false
    }
    const row = rows.find((r: SpoolWithAllocations) => r.session?.sessionId === active.sessionId)
    if (!row) return true
    if (!explicit && row.allocations.some((t: TagAllocation) => t.state !== 'RESERVED')) return false
    return this.repository.closeSession(active.allocationRef, active.sessionId)
  }

  private normalizeRgb6(raw?: string): string {
    if (!raw) return ''
    const clean = raw.trim().replace(/^#/, '').toUpperCase()
    return clean.length >= 6 ? clean.slice(0, 6) : ''
  }

  private resolveVariantMatch(d: Decoded): VariantMatchInfo {
    const rawMatId = d.extraFields.get('materialId')
    const rawVarId = d.extraFields.get('variantId')
    const tagRgb6 = d.colorHexes.length > 0 ? this.normalizeRgb6(d.colorHexes[0]) : ''
    const catEntry = d.ecosystem === Eco.AMS_COMPATIBLE ? this.uidCatalog.get(d.uidHex.toUpperCase()) : undefined
    if (catEntry) {
      if (!rawVarId && !rawMatId && !tagRgb6) {
        return { certainty: VariantMatchCertainty.Unmatched, candidateCount: 0 }
      }
      const dump = this.dumps.readDump(catEntry.dumpIndex)
      const dumpDecoded = BambuTagParser.decode(dump.rawBytes768)
      const dumpRgb6 = dumpDecoded.allColorsHex.length > 0 ? this.normalizeRgb6(dumpDecoded.allColorsHex[0]) : ''
      const v = catEntry.variant
      const varOk = !rawVarId || rawVarId === dumpDecoded.variantId || v.variantIds.includes(rawVarId)
      const matOk = !rawMatId || rawMatId === dumpDecoded.materialId || v.materialIds.includes(rawMatId)
      const colorOk = !tagRgb6 || tagRgb6 === dumpRgb6 ||
        this.normalizeRgb6(v.primaryRgbaHex) === tagRgb6 ||
        v.colorHexes.some((c: string): boolean => this.normalizeRgb6(c) === tagRgb6)
      if (varOk && matOk && colorOk) {
        return { variantId: v.id, certainty: VariantMatchCertainty.Exact, candidateCount: 1 }
      }
      return { certainty: VariantMatchCertainty.Conflict, candidateCount: 0 }
    }
    if (!rawVarId && !rawMatId) {
      return { certainty: VariantMatchCertainty.Unmatched, candidateCount: 0 }
    }
    let candidates: FilamentVariant[] = this.document.variants
    if (rawVarId) {
      const byVar = candidates.filter((v: FilamentVariant): boolean => v.variantIds.includes(rawVarId))
      if (byVar.length === 0) {
        const hasMat = !!rawMatId && this.document.variants.some((v: FilamentVariant): boolean => v.materialIds.includes(rawMatId))
        return { certainty: hasMat ? VariantMatchCertainty.Conflict : VariantMatchCertainty.Unmatched, candidateCount: 0 }
      }
      candidates = byVar
    }
    if (rawMatId) {
      const byMat = candidates.filter((v: FilamentVariant): boolean => v.materialIds.includes(rawMatId))
      if (byMat.length === 0) {
        return {
          certainty: rawVarId ? VariantMatchCertainty.Conflict : VariantMatchCertainty.Unmatched,
          candidateCount: 0
        }
      }
      candidates = byMat
    }
    if (tagRgb6) {
      const byColor = candidates.filter((v: FilamentVariant): boolean =>
        this.normalizeRgb6(v.primaryRgbaHex) === tagRgb6 ||
        v.colorHexes.some((c: string): boolean => this.normalizeRgb6(c) === tagRgb6))
      if (byColor.length === 1) {
        return { variantId: byColor[0].id, certainty: VariantMatchCertainty.Exact, candidateCount: 1 }
      }
      if (byColor.length > 1) {
        return { certainty: VariantMatchCertainty.Ambiguous, candidateCount: byColor.length }
      }
      return { certainty: VariantMatchCertainty.Conflict, candidateCount: candidates.length }
    }
    if (candidates.length === 1) {
      return { variantId: candidates[0].id, certainty: VariantMatchCertainty.Exact, candidateCount: 1 }
    }
    if (candidates.length > 1) {
      return { certainty: VariantMatchCertainty.Ambiguous, candidateCount: candidates.length }
    }
    return { certainty: VariantMatchCertainty.Unmatched, candidateCount: 0 }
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
    const rollbackRec = d.ecosystem === Eco.AMS_COMPATIBLE ? this.sector0Recoveries.get(d.uidHex) : undefined
    const needsFactoryRollbackRecovery = !!rollbackRec && rollbackRec.state === 'PreUnlockIntent' &&
      d.factoryKeys === true && d.partialWipe === true && d.amsAccessMode === Mode.FACTORY_BLANK_FF0780 && knownCuid
    const needsSector0RollbackRecovery = (!!rollbackRec && !d.factoryKeys &&
      d.amsAccessMode === Mode.FACTORY_BLANK_FF0780) || needsFactoryRollbackRecovery
    const rawMatId = d.extraFields.get('materialId')
    const rawVarId = d.extraFields.get('variantId')
    const matchInfo = this.resolveVariantMatch(d)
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
      amsAccessMode: modeLabel, sectorModes: d.sectorModes, matchedVariantId: matchInfo.variantId,
      matchCertainty: matchInfo.certainty, matchCandidateCount: matchInfo.candidateCount,
      isReadOnlyStockSignature: d.isReadOnlyStockSignature,
      signatureStatus: d.signatureStatus,
      needsSector0RollbackRecovery: needsSector0RollbackRecovery ? true : undefined,
      readableBlocksMask: d.readableBlocksMask,
      readableBlockCount: d.readableBlockCount,
      completeSectorCount: d.completeSectorCount,
      readableSectorCount: d.readableSectorCount,
      isPartialRead: d.isPartialRead,
      aclUnknownSectors: d.aclUnknownSectors,
      hasUnknownAcl: d.hasUnknownAcl,
      canWipeCuid: !needsSector0RollbackRecovery && !this.pendingRollback && cuid && (d.partialWipe === true ||
        (knownCuid && d.factoryKeys === true) ||
        (!d.factoryKeys && d.amsAccessMode === Mode.FACTORY_BLANK_FF0780) ||
        d.amsAccessMode === Mode.CUID_REUSABLE_8F0787 || d.amsAccessMode === Mode.BAMBU_ORIGINAL_878787),
      canRestoreCuid: (cuid && !d.factoryKeys && d.amsAccessMode === Mode.FACTORY_BLANK_FF0780) ||
        needsSector0RollbackRecovery
    }
  }

  private async findActiveAmsAllocation(uidHex: string): Promise<BoundAllocationInfo | undefined> {
    const target = uidHex.trim().toUpperCase()
    const rows = await this.repository.listSpools()
    for (const row of rows) {
      if (row.spool.status !== 'ACTIVE' || row.spool.protocolId !== Eco.AMS_COMPATIBLE) continue
      const tagRow = row.allocations.find((t: TagAllocation): boolean => t.uidHex === target &&
        t.state !== 'RECLAIMED' && t.state !== 'FAILED')
      if (tagRow) {
        return {
          spoolId: row.spool.spoolId,
          side: tagRow.side,
          allocationCreatedAt: row.spool.createdAt,
          tagType: row.spool.tagType
        }
      }
    }
    return undefined
  }

  private async buildExcludedBlankUids(oldUidHex: string): Promise<Set<string>> {
    const excluded = new Set<string>()
    excluded.add(oldUidHex.trim().toUpperCase())
    for (const uid of this.uidCatalog.keys()) excluded.add(uid)
    for (const uid of this.generatedBlankUids.values()) excluded.add(uid)
    for (const pw of this.pendingWipes) {
      excluded.add(pw.oldUidHex)
      excluded.add(pw.expectedUidHex)
    }
    for (const uid of this.sector0Recoveries.keys()) excluded.add(uid)
    try {
      for (const row of await this.repository.listSpools()) {
        for (const t of row.allocations) excluded.add(t.uidHex)
      }
    } catch {
      // Keep catalog + runtime exclusions even if ledger read fails.
    }
    return excluded
  }

  private async isKnownCuid(uidHex: string): Promise<boolean> {
    const rows = await this.repository.listSpools()
    const row = rows.find((r: SpoolWithAllocations) => r.spool.protocolId === Eco.AMS_COMPATIBLE &&
      r.allocations.some((a: TagAllocation) => a.uidHex === uidHex && a.state !== 'RECLAIMED' &&
        a.state !== 'RESERVED' && a.state !== 'FAILED'))
    if (row?.spool.tagType === 'CUID') return true
    if (this.pendingWipes.some((p: PendingWipeVerification): boolean => p.oldUidHex === uidHex)) return true
    try {
      return (await this.journal?.get('wipe-' + uidHex, false)) === true
    } catch {
      return false
    }
  }

  private async inspectBlankRecoveryCuid(info: tag.TagInfo, isCurrent?: () => boolean): Promise<Decoded | undefined> {
    const io = new HarmonyMifareTagIo(info)
    if (isCurrent) io.guard = { isCurrent: isCurrent }
    const modes: (Mode | undefined)[] = []
    const factory: boolean[] = []
    const readableBlocks: boolean[] = []
    const aclUnknownSectors: number[] = []
    const raw = await AmsWriteEngine.inspect(io, modes, factory, readableBlocks, aclUnknownSectors)
    if (factory.length !== 16 || !factory.every((v: boolean) => v) ||
      !modes.every((m: Mode | undefined) => m === Mode.FACTORY_BLANK_FF0780) ||
      !raw.subarray(16).every((b: number) => b === 0)) {
      return undefined
    }
    const r = new Decoded(Eco.AMS_COMPATIBLE, io.uid)
    r.partialWipe = false
    r.factoryKeys = true
    r.amsAccessMode = Mode.FACTORY_BLANK_FF0780
    r.amsLocked = false
    r.readableBlocksMask = encodeReadableBlocksMask(readableBlocks)
    r.readableBlockCount = 48
    r.completeSectorCount = 16
    r.readableSectorCount = 16
    r.isPartialRead = false
    r.hasUnknownAcl = false
    r.sectorModes = modes.map((): string => 'FF0780')
    r.rawData48 = raw
    return r
  }

  private async dispatchInspect(info: tag.TagInfo, ecosystem: Eco,
    isCurrent?: () => boolean): Promise<DispatchInspectResult> {
    const checked = await this.bridge.dispatchChecked(info, ecosystem, undefined, isCurrent)
    if (checked.busy) return { busy: true }
    if (checked.result instanceof Decoded) return { busy: false, tag: checked.result }
    if (ecosystem === Eco.AMS_COMPATIBLE && canIUse('SystemCapability.Communication.NFC.Tag') &&
      info.technology.includes(tag.MIFARE_CLASSIC)) {
      const uidHex = hex(new Uint8Array(info.uid))
      if (await this.isKnownCuid(uidHex)) {
        if (isCurrent && !isCurrent()) return { busy: false }
        return { busy: false, tag: await this.inspectBlankRecoveryCuid(info, isCurrent) }
      }
    }
    return { busy: false }
  }

  private async pruneBackups(maxCount: number): Promise<void> {
    if (!this.backups) return
    const all = await this.backups.getAll() as Record<string, preferences.ValueType>
    const keys = Object.keys(all)
    if (keys.length <= maxCount) return
    const entries: BackupKeyEntry[] = keys.map((k: string): BackupKeyEntry => {
      const raw = all[k]
      if (typeof raw === 'string') {
        try {
          const parsed = JSON.parse(raw) as Backup
          if (typeof parsed.createdAt === 'number' && Number.isFinite(parsed.createdAt)) {
            return { key: k, createdAt: parsed.createdAt }
          }
        } catch {
          // Treat unreadable entries as oldest.
        }
      }
      return { key: k, createdAt: 0 }
    })
    entries.sort((a: BackupKeyEntry, b: BackupKeyEntry) => a.createdAt - b.createdAt)
    const excess = entries.length - maxCount
    for (let i = 0; i < excess; i++) {
      await this.backups.delete(entries[i].key)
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

  private rowPendingWipes(row: SpoolWithAllocations): PendingWipeVerification[] {
    return this.pendingWipes.filter((p: PendingWipeVerification): boolean => {
      if (p.spoolId) return p.spoolId === row.spool.spoolId
      return row.spool.status === 'ACTIVE' && row.spool.protocolId === Eco.AMS_COMPATIBLE &&
        row.allocations.some((t: TagAllocation): boolean => t.uidHex === p.oldUidHex &&
          t.state !== 'RECLAIMED' && t.state !== 'FAILED')
    })
  }

  private rowHasPendingRollback(row: SpoolWithAllocations): boolean {
    return row.spool.status === 'ACTIVE' && row.spool.protocolId === Eco.AMS_COMPATIBLE &&
      row.allocations.some((t: TagAllocation): boolean => t.state !== 'RECLAIMED' && t.state !== 'FAILED' &&
        this.sector0Recoveries.has(t.uidHex))
  }

  async markEmpty(id: string): Promise<boolean> {
    if (this.permit || this.active || this.isolated || this.outstanding?.record.spoolId === id) return false
    if (this.hasPendingWipeForSpool(id)) return false
    const rows = await this.validateAllLedgerIntegrity()
    if (!rows) return false
    const target = rows.find((r: SpoolWithAllocations): boolean => r.spool.spoolId === id)
    if (!target) return false
    if (this.rowPendingWipes(target).length > 0 || this.rowHasPendingRollback(target)) return false
    return this.allocator.markSpoolEmptyAndReclaim(id)
  }

  async updateNote(id: string, note: string | null): Promise<boolean> {
    if (this.permit || this.session.isActive) return false
    return this.repository.updateNote(id, note)
  }

  async capacities(): Promise<Map<string, VariantCapacity>> {
    return this.allocator.computeAllCapacities(this.document.variants)
  }

  async probeClassicHardware(): Promise<HardwareState> {
    if (this.hardware() !== HardwareState.NoClassic) return this.hardware()
    const token = this.acquire('inspect', undefined, true)
    if (!token) return this.hardware()
    try {
      const wasNoClassic = this.noClassic || this.cached.unsupportedMifareHardware
      const info = await this.waitForTag(token, Eco.AMS_COMPATIBLE)
      if (info && wasNoClassic && !this.noClassic && !this.cached.unsupportedMifareHardware) {
        try {
          await this.store.saveSettings(this.cached)
        } catch {
          // Keep cleared in-memory capability even if preference flush fails.
        }
      }
      return this.hardware()
    } finally {
      this.finishReader(token)
    }
  }

  async inspect(ecosystem: Eco): Promise<UnifiedDecodedTag | undefined> {
    const token = this.acquire('inspect', undefined, true)
    if (!token) return undefined
    this.inspected = undefined
    try {
      const info = await this.waitForTag(token, ecosystem)
      if (!info || !this.current(token)) return undefined
      const res = await this.runRf((): boolean => this.current(token),
        () => this.dispatchInspect(info, ecosystem, (): boolean => this.current(token)))
      const d = res?.tag
      if (!this.current(token) || !(d instanceof Decoded)) return undefined
      const result = await this.decode(d)
      if (!this.current(token)) return undefined
      this.inspected = d
      return result
    } finally {
      this.finishReader(token)
    }
  }

  private async deleteWipeJournal(uidHex: string): Promise<void> {
    if (!this.journal) return
    try {
      await this.journal.delete('wipe-' + uidHex)
      await this.journal.flush()
    } catch {
      // Best-effort cleanup of auxiliary wipe ownership marker.
    }
  }

  async recoverSector0Rollback(uidHex?: string): Promise<Outcome> {
    const rec = uidHex ? this.sector0Recoveries.get(uidHex.trim().toUpperCase()) : this.pendingRollback
    if (!rec) return failed('No rollback recovery pending')
    const token = this.acquire('manage', undefined, true)
    if (!token) return failed('Busy')
    this.session.setManagePhase(ManagePhase.WaitingTag)
    try {
      const info = await this.waitForTag(token, Eco.AMS_COMPATIBLE)
      if (!this.current(token)) return failed('Cancelled')
      if (!info && this.readerFailure) return { status: WriteStatus.ReaderUnavailable, detail: this.readerFailure }
      if (canIUse('SystemCapability.Communication.NFC.Tag')) {
        if (!info || hex(new Uint8Array(info.uid)) !== rec.uidHex ||
          !info.technology.includes(tag.MIFARE_CLASSIC)) return failed('Retap the original tag')
      } else return failed('NFC unavailable')
      const expectedMode = modeFromString(rec.accessMode)
      const outcome = await this.runRf((): boolean => this.current(token), async (): Promise<Outcome> => {
        const res = await this.dispatchInspect(info, Eco.AMS_COMPATIBLE, (): boolean => this.current(token))
        if (!this.current(token) || res.busy) return failed('Cancelled')
        const current = res.tag
        if (!(current instanceof Decoded) || current.uidHex !== rec.uidHex) {
          return failed('Tag does not match pending rollback recovery')
        }
        let hasWipeOrigin = false
        try {
          hasWipeOrigin = (await this.journal?.get('wipe-' + rec.uidHex, false)) === true
        } catch {
          hasWipeOrigin = false
        }
        const canFactoryRestore = current.factoryKeys === true &&
          current.amsAccessMode === Mode.FACTORY_BLANK_FF0780 &&
          current.partialWipe === true && rec.state === 'PreUnlockIntent' && hasWipeOrigin
        if (current.factoryKeys && !canFactoryRestore) {
          return failed('Tag does not match pending rollback recovery')
        }
        if (!current.factoryKeys && current.amsAccessMode === expectedMode) {
          this.session.setManagePhase(ManagePhase.Verifying)
          await this.clearSector0Recovery(rec.uidHex)
          return { status: WriteStatus.Success, uidHex: rec.uidHex }
        }
        if (current.amsAccessMode !== Mode.FACTORY_BLANK_FF0780) {
          return failed('Sector 0 access mode mismatch')
        }
        const io = new HarmonyMifareTagIo(info)
        io.guard = {
          isCurrent: () => this.current(token),
          commitRf: () => {
            if (!this.current(token)) throw new Error('Cancelled')
            this.mutating = true
            this.lastPermitCommitted = true
            this.session.setManagePhase(ManagePhase.CommittingRf)
          }
        }
        await CuidWipeEngine.restoreUnlockedRecoveryTag(io, expectedMode, rec.gpb, canFactoryRestore)
        this.session.setManagePhase(ManagePhase.Verifying)
        await this.clearSector0Recovery(rec.uidHex)
        this.inspected = undefined
        return { status: WriteStatus.Success, uidHex: rec.uidHex }
      })
      const finalOutcome = outcome ?? failed('Cancelled')
      finalOutcome.operationId = token.operationId
      if (this.lastPermitCommitted) {
        this.manageReceipt = {
          operationId: token.operationId, action: TagAction.Restore, uidHex: rec.uidHex,
          outcome: finalOutcome, completedAt: Date.now()
        }
      }
      return finalOutcome
    } catch (e) {
      const errOutcome = failed((e as Error).message)
      errOutcome.operationId = token.operationId
      if (this.lastPermitCommitted) {
        this.manageReceipt = {
          operationId: token.operationId, action: TagAction.Restore, uidHex: rec.uidHex,
          outcome: errOutcome, completedAt: Date.now()
        }
      }
      return errOutcome
    } finally {
      this.finishReader(token)
    }
  }

  private async markPendingWipeLedgerRetry(pending: PendingWipeVerification): Promise<void> {
    const retryPending: PendingWipeVerification = copyPendingWipe(pending)
    retryPending.phase = 'CardVerifiedPendingLedger'
    try {
      await this.upsertPendingWipe(retryPending)
    } catch {
      const idx = this.pendingWipes.findIndex((p: PendingWipeVerification): boolean =>
        p.operationId === retryPending.operationId)
      if (idx >= 0) this.pendingWipes[idx] = retryPending
      else this.pendingWipes.push(retryPending)
      this.syncPendingWipeSession()
    }
  }

  private async recordSettledWipeBestEffort(pending: PendingWipeVerification,
    supersedeOperationId?: string): Promise<void> {
    if (!this.repository.recordSettledWipe) return
    const now = Date.now()
    if (pending.hasLocalRecord && pending.spoolId && pending.side && pending.allocationCreatedAt) {
      try {
        await this.repository.recordSettledWipe({
          settlementKey: 'bound:' + pending.spoolId + ':' + pending.side + ':' +
            pending.allocationCreatedAt + ':' + pending.oldUidHex,
          spoolId: pending.spoolId,
          side: pending.side,
          allocationCreatedAt: pending.allocationCreatedAt,
          operationId: pending.operationId,
          oldUidHex: pending.oldUidHex,
          settledAt: now
        })
      } catch {
        // Best-effort durable convergence marker for post-settlement cleanup retries.
      }
      return
    }
    // Foreign card settlement: record strictly pending.operationId (plus an explicitly named
    // supersedeOperationId if the caller targeted a known pending foreign operation), never
    // inferring ownership from oldUidHex or wall-clock heuristics.
    const opIds = new Set<string>()
    opIds.add(pending.operationId)
    if (supersedeOperationId) {
      for (const existing of this.pendingWipes) {
        if (this.isSupersededPendingWipe(existing, pending, supersedeOperationId)) opIds.add(existing.operationId)
      }
    }
    for (const opId of opIds) {
      try {
        await this.repository.recordSettledWipe({
          settlementKey: 'op:' + opId,
          operationId: opId,
          oldUidHex: pending.oldUidHex,
          settledAt: now
        })
      } catch {
        // Best-effort durable convergence marker.
      }
    }
  }

  private async cleanupSettledWipe(pending: PendingWipeVerification,
    supersedeOperationId?: string): Promise<void> {
    if (pending.preUnlockIntentId) {
      await this.clearPreUnlockIntent(pending.oldUidHex, pending.preUnlockIntentId,
        pending.preUnlockCreatedAt ?? pending.createdAt)
    }
    await this.removeSettledPendingWipes(pending, supersedeOperationId)
    if (!this.pendingWipes.some((p: PendingWipeVerification): boolean => p.oldUidHex === pending.oldUidHex) &&
      !this.sector0Recoveries.has(pending.oldUidHex)) {
      await this.deleteWipeJournal(pending.oldUidHex)
    }
    this.inspected = undefined
  }

  private async settleVerifiedPendingWipe(pending: PendingWipeVerification,
    supersedeOperationId?: string): Promise<Outcome> {
    if (!await this.validateAllLedgerIntegrity()) return failed('Busy')
    if (pending.phase === 'RequiresManualReview' || isLegacyManualReviewWipe(pending)) {
      return {
        status: WriteStatus.Error,
        uidHex: pending.oldUidHex,
        operationId: pending.operationId,
        detail: 'Legacy wipe requires manual review'
      }
    }
    if (!pending.hasLocalRecord) {
      await this.recordSettledWipeBestEffort(pending, supersedeOperationId)
      await this.cleanupSettledWipe(pending, supersedeOperationId)
      return { status: WriteStatus.Success, uidHex: pending.expectedUidHex }
    }
    const hasBoundIdentity = !!pending.spoolId && (pending.side === 1 || pending.side === 2) &&
      isValidTimestampMs(pending.allocationCreatedAt)
    if (!hasBoundIdentity || !pending.spoolId || !pending.side || !pending.allocationCreatedAt) {
      return {
        status: WriteStatus.Error,
        uidHex: pending.oldUidHex,
        operationId: pending.operationId,
        detail: 'Legacy wipe requires manual review'
      }
    }
    const bound: BoundWipeTarget = {
      spoolId: pending.spoolId,
      side: pending.side,
      uidHex: pending.oldUidHex,
      allocationCreatedAt: pending.allocationCreatedAt,
      media: 'CUID'
    }
    try {
      const rows = await this.repository.listSpools()
      const row = rows.find((r: SpoolWithAllocations): boolean =>
        r.spool.spoolId === bound.spoolId && r.spool.createdAt === bound.allocationCreatedAt)
      const tagRow = row?.allocations.find((t: TagAllocation): boolean =>
        t.side === bound.side && t.uidHex === bound.uidHex)
      // If the bound original CUID allocation is already terminal, resolve idempotently
      // without touching any other spool or newer allocation holding the same UID.
      if (!row || !tagRow || row.spool.status === 'EMPTY' ||
        tagRow.state === 'RECLAIMED' || tagRow.state === 'FAILED') {
        await this.recordSettledWipeBestEffort(pending, supersedeOperationId)
        await this.cleanupSettledWipe(pending, supersedeOperationId)
        return { status: WriteStatus.Success, uidHex: pending.expectedUidHex }
      }
      if (row.spool.protocolId !== Eco.AMS_COMPATIBLE || row.spool.tagType !== 'CUID' ||
        (tagRow.state !== 'WRITTEN' && tagRow.state !== 'LEAKY_WRITTEN' && tagRow.state !== 'SELF_TEST_PENDING')) {
        await this.recordSettledWipeBestEffort(pending, supersedeOperationId)
        await this.cleanupSettledWipe(pending, supersedeOperationId)
        return { status: WriteStatus.Success, uidHex: pending.expectedUidHex }
      }
      const reclaimed = await this.repository.reclaimWipedCuidUid(bound.uidHex, Date.now(), bound)
      if (!reclaimed) {
        hilog.warn(0, 'SpoolRuntime', 'wipe_reclaim_skipped_ledger_state')
        await this.markPendingWipeLedgerRetry(pending)
        return {
          status: WriteStatus.WrittenLedgerFailed, uidHex: pending.expectedUidHex,
          detail: 'Wiped UID could not be reclaimed in ledger'
        }
      }
      await this.cleanupSettledWipe(pending, supersedeOperationId)
      return { status: WriteStatus.Success, uidHex: pending.expectedUidHex }
    } catch {
      await this.markPendingWipeLedgerRetry(pending)
      return { status: WriteStatus.WrittenLedgerFailed, uidHex: pending.expectedUidHex }
    }
  }

  async retryPendingWipeLedger(operationId?: string): Promise<Outcome> {
    if (this.permit || this.isolated) return failed('Busy')
    if (!await this.validateAllLedgerIntegrity()) return failed('Busy')
    if (this.permit || this.isolated) return failed('Busy')
    if (operationId) {
      const manual = this.pendingWipes.find((p: PendingWipeVerification): boolean =>
        p.operationId === operationId && (p.phase === 'RequiresManualReview' || isLegacyManualReviewWipe(p)))
      if (manual) {
        return {
          status: WriteStatus.Error,
          uidHex: manual.oldUidHex,
          operationId: manual.operationId,
          detail: 'Legacy wipe requires manual review'
        }
      }
    }
    const target = operationId ?
      this.pendingWipes.find((p: PendingWipeVerification): boolean =>
        p.operationId === operationId && p.phase === 'CardVerifiedPendingLedger' && !isLegacyManualReviewWipe(p)) :
      this.pendingWipes.find((p: PendingWipeVerification): boolean =>
        p.phase === 'CardVerifiedPendingLedger' && !isLegacyManualReviewWipe(p))
    if (!target) {
      const onlyManual = this.pendingWipes.find((p: PendingWipeVerification): boolean =>
        p.phase === 'RequiresManualReview' || isLegacyManualReviewWipe(p))
      if (onlyManual && this.pendingWipes.every((p: PendingWipeVerification): boolean =>
        p.phase === 'RequiresManualReview' || isLegacyManualReviewWipe(p))) {
        return {
          status: WriteStatus.Error,
          uidHex: onlyManual.oldUidHex,
          operationId: onlyManual.operationId,
          detail: 'Legacy wipe requires manual review'
        }
      }
      return failed('No verified wipe awaiting ledger retry')
    }
    return this.settleVerifiedPendingWipe(target)
  }

  async verifyPendingWipe(operationId?: string): Promise<Outcome> {
    if (this.isolated) return failed('Busy')
    if (this.pendingWipes.length === 0) return failed('No pending wipe verification')
    const explicit = operationId ?
      this.pendingWipes.find((p: PendingWipeVerification): boolean => p.operationId === operationId) : undefined
    if (operationId && !explicit) return failed('No pending wipe verification')
    if (explicit && (explicit.phase === 'RequiresManualReview' || isLegacyManualReviewWipe(explicit))) {
      if (!await this.validateAllLedgerIntegrity()) return failed('Busy')
      return {
        status: WriteStatus.Error,
        uidHex: explicit.oldUidHex,
        operationId: explicit.operationId,
        detail: 'Legacy wipe requires manual review'
      }
    }
    const actionable = this.pendingWipes.filter((p: PendingWipeVerification): boolean =>
      p.phase !== 'RequiresManualReview' && !isLegacyManualReviewWipe(p))
    if (!explicit && actionable.length === 0) {
      if (!await this.validateAllLedgerIntegrity()) return failed('Busy')
      const latestManual = this.pendingWipes[this.pendingWipes.length - 1]
      return {
        status: WriteStatus.Error,
        uidHex: latestManual.oldUidHex,
        operationId: latestManual.operationId,
        detail: 'Legacy wipe requires manual review'
      }
    }
    const primary = explicit ?? actionable[actionable.length - 1]
    if (primary.phase === 'CardVerifiedPendingLedger') {
      if (this.permit || this.isolated) return failed('Busy')
      if (!await this.validateAllLedgerIntegrity()) return failed('Busy')
      if (this.permit || this.isolated) return failed('Busy')
      return this.settleVerifiedPendingWipe(primary)
    }
    const candidates: PendingWipeVerification[] = explicit ? [explicit] :
      actionable.filter((p: PendingWipeVerification): boolean => p.phase === 'AwaitingCardVerify')
    if (candidates.length === 0) return failed('No pending wipe verification')
    const token = this.acquire('manage', undefined, true)
    if (!token) return failed('Busy')
    this.session.setManagePhase(ManagePhase.WaitingTag)
    try {
      const info = await this.waitForTag(token, Eco.AMS_COMPATIBLE)
      if (!this.current(token)) return failed('Cancelled')
      if (!info && this.readerFailure) return { status: WriteStatus.ReaderUnavailable, detail: this.readerFailure }
      if (!await this.validateAllLedgerIntegrity()) return failed('Busy')
      if (!this.current(token)) return failed('Cancelled')
      if (canIUse('SystemCapability.Communication.NFC.Tag')) {
        if (!info || !info.technology.includes(tag.MIFARE_CLASSIC)) return failed('Retap the wiped tag')
      } else return failed('NFC unavailable')
      this.session.setManagePhase(ManagePhase.Verifying)
      const tappedUid = hex(new Uint8Array(info.uid))
      const matched = candidates.find((p: PendingWipeVerification): boolean => p.expectedUidHex === tappedUid)
      const target = matched ?? candidates.find((p: PendingWipeVerification): boolean => p.oldUidHex === tappedUid) ??
        candidates[candidates.length - 1]
      const io = new HarmonyMifareTagIo(info)
      io.guard = { isCurrent: () => this.current(token) }
      const verified = await this.runRf((): boolean => this.current(token),
        () => CuidWipeEngine.verifyWipedBlank(io, target.expectedBlock0Hex, target.oldUidHex))
      if (!this.current(token) || !verified) return failed('Cancelled')
      if (verified === 'StillOldUid') {
        return {
          status: WriteStatus.WipeVerificationPending, uidHex: target.oldUidHex,
          expectedUidHex: target.expectedUidHex, detail: 'Tag still reports old UID'
        }
      }
      if (verified === 'Mismatch') {
        return {
          status: WriteStatus.WipeVerificationPending, uidHex: target.oldUidHex,
          expectedUidHex: target.expectedUidHex, detail: 'Tapped tag does not match wiped header'
        }
      }
      return await this.settleVerifiedPendingWipe(target)
    } catch (e) {
      return failed((e as Error).message)
    } finally {
      this.finishReader(token)
    }
  }

  async manage(action: TagAction, target: UnifiedDecodedTag, settings: AppSettings,
    supersedeOperationId?: string): Promise<Outcome> {
    const d = this.inspected
    if (this.permit || !d || target.uidHex !== d.uidHex || target.ecosystem !== d.ecosystem ||
      settings.selectedEcosystemId !== d.ecosystem) return failed('Inspect this tag first')
    const rollbackRec = action === TagAction.Restore ? this.sector0Recoveries.get(d.uidHex) : undefined
    const isRollbackRestore = !!rollbackRec && target.needsSector0RollbackRecovery === true && target.canRestoreCuid === true
    if (action === TagAction.Wipe && (!!this.pendingRollback || this.sector0Recoveries.size > 0)) return failed('Busy')
    const token = this.acquire('manage', undefined, isRollbackRestore)
    if (!token) return failed('Busy')
    settings = uiSettings(settings)
    if (action !== TagAction.Backup) this.session.setManagePhase(ManagePhase.WaitingTag)
    try {
      if (action === TagAction.Backup) {
        const createdAt = Date.now()
        const backup: Backup = {
          createdAt: createdAt, profile: await this.decode(d), rawData48: d.rawData48 ? hex(d.rawData48) : undefined,
          firmwareDump: d.firmwareDump ? hex(d.firmwareDump) : undefined,
          isPartialRead: d.isPartialRead === true ? true : undefined,
          readableBlocksMask: d.readableBlocksMask,
          readableBlockCount: d.readableBlockCount,
          completeSectorCount: d.completeSectorCount,
          readableSectorCount: d.readableSectorCount,
          aclUnknownSectors: d.aclUnknownSectors,
          hasUnknownAcl: d.hasUnknownAcl === true ? true : undefined
        }
        const snapshot = JSON.stringify(backup)
        if (this.backups) {
          const key = d.ecosystem + '-' + d.uidHex + '-' + createdAt + '-' + (++sequence)
          await this.backups.put(key, snapshot)
          await this.pruneBackups(50)
          await this.backups.flush()
        }
        return {
          status: WriteStatus.Success, uidHex: d.uidHex, backup: snapshot,
          partialBackup: d.isPartialRead === true ? true : undefined,
          hasUnknownAcl: d.hasUnknownAcl === true ? true : undefined
        }
      }
      if (d.ecosystem !== Eco.AMS_COMPATIBLE ||
        (!isRollbackRestore && settings.tagType !== 'CUID') ||
        !(action === TagAction.Wipe ? target.canWipeCuid : target.canRestoreCuid)) return failed('CUID required')
      const info = await this.waitForTag(token, d.ecosystem)
      if (!this.current(token)) return failed('Cancelled')
      if (!info && this.readerFailure) return { status: WriteStatus.ReaderUnavailable, detail: this.readerFailure }
      if (canIUse('SystemCapability.Communication.NFC.Tag')) {
        if (!info || hex(new Uint8Array(info.uid)) !== d.uidHex ||
          !info.technology.includes(tag.MIFARE_CLASSIC)) return failed('Retap the inspected tag')
      } else return failed('NFC unavailable')
      const outcome = await this.runRf((): boolean => this.current(token), async (): Promise<Outcome> => {
        const res = await this.dispatchInspect(info, d.ecosystem, (): boolean => this.current(token))
        const current = res.tag
        if (!this.current(token) || res.busy || !(current instanceof Decoded) || !current.rawData48 || !d.rawData48 ||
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
            this.lastPermitCommitted = true
            this.session.setManagePhase(ManagePhase.CommittingRf)
          }
        }
        if (action === TagAction.Restore) {
          const restoreMode = rollbackRec ? modeFromString(rollbackRec.accessMode) : accessMode(settings)
          let hasWipeOrigin = false
          try {
            hasWipeOrigin = (await this.journal?.get('wipe-' + d.uidHex, false)) === true
          } catch {
            hasWipeOrigin = false
          }
          const allowFactoryKeyRestore = isRollbackRestore && rollbackRec?.state === 'PreUnlockIntent' &&
            current.factoryKeys === true && current.partialWipe === true && hasWipeOrigin
          await CuidWipeEngine.restoreUnlockedRecoveryTag(io, restoreMode, rollbackRec?.gpb, allowFactoryKeyRestore)
          this.session.setManagePhase(ManagePhase.Verifying)
          if (rollbackRec) await this.clearSector0Recovery(d.uidHex)
          return { status: WriteStatus.Success, uidHex: d.uidHex }
        }
        if (action === TagAction.Wipe && !await this.validateAllLedgerIntegrity()) {
          return failed('Busy')
        }
        const boundAlloc = await this.findActiveAmsAllocation(d.uidHex)
        const hasLocalCuid = !!boundAlloc && boundAlloc.tagType === 'CUID'
        const excludedBlankUids = await this.buildExcludedBlankUids(d.uidHex)
        const wipeOpId = newUniqueToken('wipe')
        // Remember ownership across interrupted erases, even when every sector is already unlocked.
        if (this.journal) {
          await this.journal.put('wipe-' + d.uidHex, true)
          await this.journal.flush()
        }
        if (!this.current(token)) return failed('Cancelled')
        const wipeUnlockSlot: Sector0IntentSlot = {}
        const result = await CuidWipeEngine.wipeToBlank(io, {
          excludedUids: excludedBlankUids,
          beforeSector0Unlock: async (intent: Sector0UnlockIntent): Promise<void> => {
            wipeUnlockSlot.binding = await this.savePreUnlockSector0Intent(intent)
          },
          onSector0LockReleased: async (uidHex: string): Promise<void> => {
            if (wipeUnlockSlot.binding) {
              await this.clearPreUnlockIntent(uidHex, wipeUnlockSlot.binding.intentId, wipeUnlockSlot.binding.createdAt)
            }
          },
          beforeBlock0Write: async (expectedUidHex: string, expectedBlock0Hex: string): Promise<void> => {
            if (wipeUnlockSlot.binding) {
              await this.clearPreUnlockIntent(d.uidHex, wipeUnlockSlot.binding.intentId, wipeUnlockSlot.binding.createdAt)
            }
            const pendingRec: PendingWipeVerification = {
              operationId: wipeOpId,
              spoolId: hasLocalCuid ? boundAlloc?.spoolId : undefined,
              side: hasLocalCuid ? boundAlloc?.side : undefined,
              allocationCreatedAt: hasLocalCuid ? boundAlloc?.allocationCreatedAt : undefined,
              preUnlockIntentId: wipeUnlockSlot.binding?.intentId,
              preUnlockCreatedAt: wipeUnlockSlot.binding?.createdAt,
              media: 'CUID',
              oldUidHex: d.uidHex,
              expectedUidHex: expectedUidHex,
              expectedBlock0Hex: expectedBlock0Hex,
              hasLocalRecord: hasLocalCuid,
              phase: 'AwaitingCardVerify',
              createdAt: Date.now()
            }
            await this.upsertPendingWipe(pendingRec)
          }
        })
        this.session.setManagePhase(ManagePhase.Verifying)
        const existingPending = this.pendingWipes.find((p: PendingWipeVerification): boolean => p.operationId === wipeOpId)
        if (result.status === WriteStatus.Success) {
          const settledRec: PendingWipeVerification = existingPending ?? {
            operationId: wipeOpId,
            spoolId: hasLocalCuid ? boundAlloc?.spoolId : undefined,
            side: hasLocalCuid ? boundAlloc?.side : undefined,
            allocationCreatedAt: hasLocalCuid ? boundAlloc?.allocationCreatedAt : undefined,
            preUnlockIntentId: wipeUnlockSlot.binding?.intentId,
            preUnlockCreatedAt: wipeUnlockSlot.binding?.createdAt,
            media: 'CUID',
            oldUidHex: d.uidHex,
            expectedUidHex: result.newUidHex ?? '',
            expectedBlock0Hex: result.expectedBlock0Hex ?? '',
            hasLocalRecord: hasLocalCuid,
            phase: 'CardVerifiedPendingLedger',
            createdAt: Date.now()
          }
          return await this.settleVerifiedPendingWipe(settledRec, supersedeOperationId)
        }
        if (result.status === WriteStatus.WipeVerificationPending) {
          if (!existingPending) {
            const pendingRec: PendingWipeVerification = {
              operationId: wipeOpId,
              spoolId: hasLocalCuid ? boundAlloc?.spoolId : undefined,
              side: hasLocalCuid ? boundAlloc?.side : undefined,
              allocationCreatedAt: hasLocalCuid ? boundAlloc?.allocationCreatedAt : undefined,
              preUnlockIntentId: wipeUnlockSlot.binding?.intentId,
              preUnlockCreatedAt: wipeUnlockSlot.binding?.createdAt,
              media: 'CUID',
              oldUidHex: d.uidHex,
              expectedUidHex: result.newUidHex ?? '',
              expectedBlock0Hex: result.expectedBlock0Hex ?? '',
              hasLocalRecord: hasLocalCuid,
              phase: 'AwaitingCardVerify',
              createdAt: Date.now()
            }
            await this.upsertPendingWipe(pendingRec)
          }
          return {
            status: WriteStatus.WipeVerificationPending,
            uidHex: d.uidHex,
            expectedUidHex: result.newUidHex,
            detail: 'Retap tag to verify UID switch'
          }
        }
        if (result.status === 'ReadOnlyBlock0AbortedSafely') {
          if (!this.pendingWipes.some((p: PendingWipeVerification): boolean => p.oldUidHex === d.uidHex) &&
            !this.sector0Recoveries.has(d.uidHex)) {
            await this.deleteWipeJournal(d.uidHex)
          }
        } else if (result.status === WriteStatus.ReadOnlyBlock0RollbackFailed) {
          if (!this.pendingWipes.some((p: PendingWipeVerification): boolean => p.oldUidHex === d.uidHex)) {
            await this.deleteWipeJournal(d.uidHex)
          }
          const rec: PendingSector0Recovery = {
            uidHex: d.uidHex,
            accessMode: result.originalAccessMode ?? Mode.BAMBU_ORIGINAL_878787,
            gpb: result.originalGpb ?? 105,
            state: 'RollbackFailed',
            createdAt: Date.now()
          }
          try {
            await this.saveSector0Recovery(rec)
            this.projectRollbackRecovery(rec)
          } catch {
            this.session.rollbackRecoveryUid = rec.uidHex
            this.isolate()
          }
        } else if (result.status === WriteStatus.Error && !this.mutating) {
          if (!this.pendingWipes.some((p: PendingWipeVerification): boolean => p.oldUidHex === d.uidHex) &&
            !this.sector0Recoveries.has(d.uidHex)) {
            await this.deleteWipeJournal(d.uidHex)
          }
        }
        return {
          status: result.status,
          detail: result.detail,
          uidHex: result.newUidHex,
          rollbackSucceeded: result.rollbackSucceeded
        }
      })
      const finalOutcome = outcome ?? failed('Cancelled')
      finalOutcome.operationId = token.operationId
      if (this.lastPermitCommitted) {
        this.manageReceipt = {
          operationId: token.operationId, action: action, uidHex: d.uidHex,
          outcome: finalOutcome, completedAt: Date.now()
        }
      }
      return finalOutcome
    } catch (e) {
      if (action === TagAction.Wipe) {
        const preUnlock = this.sector0Recoveries.get(d.uidHex)
        if (preUnlock && !this.pendingRollback) {
          this.pendingRollback = preUnlock
          this.projectRollbackRecovery(preUnlock)
        }
      }
      const errOutcome = failed((e as Error).message)
      errOutcome.operationId = token.operationId
      if (this.lastPermitCommitted) {
        this.manageReceipt = {
          operationId: token.operationId, action: action, uidHex: d.uidHex,
          outcome: errOutcome, completedAt: Date.now()
        }
      }
      return errOutcome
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
      if (!isValidReceipt(entry)) {
        this.outstanding = undefined
        this.isolate()
        throw new Error('Invalid receipt')
      }
      if (!await this.validateAllLedgerIntegrity()) {
        throw new Error('Corrupt ledger session')
      }
      if (receipt && this.journal) {
        const prior = await this.readVerifiedReceiptRaw()
        if (prior.invalid) {
          this.outstanding = undefined
          this.isolate()
          throw new Error('Corrupt prior receipt')
        }
        if (prior.present && prior.raw) {
          let parsedPrior: Object
          try {
            parsedPrior = JSON.parse(prior.raw) as Object
          } catch {
            this.outstanding = undefined
            this.isolate()
            throw new Error('Corrupt prior receipt')
          }
          if (!isValidReceipt(parsedPrior) || !sameReceipt(parsedPrior as VerifiedWrite, entry)) {
            this.outstanding = undefined
            this.isolate()
            throw new Error('Receipt conflict')
          }
        }
        await this.putJournalAtomic('verified', JSON.stringify(entry))
      } else if (!receipt && this.journal) {
        const stored = await this.readVerifiedReceiptRaw()
        if (stored.invalid || !stored.present || !stored.raw) {
          this.outstanding = undefined
          this.isolate()
          throw new Error('Corrupt or missing persisted receipt')
        }
        let parsedStored: Object
        try {
          parsedStored = JSON.parse(stored.raw) as Object
        } catch {
          this.outstanding = undefined
          this.isolate()
          throw new Error('Corrupt persisted receipt')
        }
        if (!isValidReceipt(parsedStored) || !sameReceipt(parsedStored as VerifiedWrite, entry)) {
          this.outstanding = undefined
          this.isolate()
          throw new Error('Mismatched persisted receipt')
        }
      }
      await this.applyReceipt(entry)
    })
    this.commits = run.catch(() => {})
    return run
  }

  private async applyReceipt(entry: VerifiedWrite): Promise<void> {
    if (!isValidReceipt(entry)) {
      this.outstanding = undefined
      this.isolate()
      throw new Error('Invalid receipt')
    }
    const s = entry.record
    const side = s.tagCount
    const rows = await this.validateAllLedgerIntegrity()
    if (!rows) {
      throw new Error('Corrupt ledger session')
    }
    const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === s.spoolId)
    const a = row?.session
    const tagRow = row?.allocations.find((t: TagAllocation) => t.side === side)
    const expectedAccessMode = s.protocolId === Eco.AMS_COMPATIBLE ? (a?.params.cuidAccessMode ?? '') : ''
    const tagTypeMismatch = s.tagType !== undefined &&
      ((row?.spool.tagType !== undefined && s.tagType !== row.spool.tagType) ||
        (a !== undefined && s.tagType !== a.params.tagType))
    if (!row || !a || !tagRow || row.corruptSession === true || row.spool.status !== 'ACTIVE' ||
      !this.isSessionConsistentWithRow(row) || tagTypeMismatch ||
      a.sessionId !== entry.sessionId || a.allocationRef !== s.spoolId ||
      a.params.ecosystemId !== s.protocolId || a.params.variantId !== s.variantId ||
      s.accessMode !== expectedAccessMode ||
      s.remainingWeightG !== a.params.remainingWeightG ||
      a.params.spoolWeightG !== entry.weight || tagRow.uidHex !== entry.uid ||
      entry.operationId !== a.sessionId + '-' + side) {
      this.outstanding = undefined
      this.isolate()
      throw new Error('Receipt mismatch')
    }
    this.active = a
    this.project(a, Phase.ReconcilingLedger)
    if (a.committedOperation !== entry.operationId) {
      if (a.operationId !== entry.operationId || side !== a.sideIndex || a.targetIdentity !== entry.uid ||
        a.previousUid !== entry.oldUid || tagRow.state !== 'IN_FLIGHT') {
        this.outstanding = undefined
        this.isolate()
        throw new Error('Unexpected assignment')
      }
      a.committedOperation = entry.operationId
      a.resumeUids = undefined
      a.overwriteSourceBlockDigests = undefined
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
      this.outstanding = undefined
      this.isolate()
      throw new Error('Missing verified assignment')
    }
    // The next side is durable before removing the only external receipt.
    if (this.journal) {
      try {
        const stored = await this.readVerifiedReceiptRaw()
        if (stored.invalid) {
          this.outstanding = undefined
          this.isolate()
          throw new Error('Journal invalid')
        }
        if (stored.present && stored.raw) {
          let parsedStored: Object
          try {
            parsedStored = JSON.parse(stored.raw) as Object
          } catch {
            this.outstanding = undefined
            this.isolate()
            throw new Error('Journal invalid')
          }
          if (!isValidReceipt(parsedStored) || !sameReceipt(parsedStored as VerifiedWrite, entry)) {
            this.outstanding = undefined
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
    if (entry.oldUid && entry.preUnlockIntentId) {
      await this.clearPreUnlockIntent(entry.oldUid, entry.preUnlockIntentId, entry.preUnlockCreatedAt)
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

  private async persistFlight(a: ActiveSessionRecord, token: TapPermit, sourceBlockDigests?: string[]): Promise<void> {
    if (!this.current(token)) throw new Error('Cancelled')
    if (sourceBlockDigests && sourceBlockDigests.length === 48) {
      a.overwriteSourceBlockDigests = sourceBlockDigests.slice()
    }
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
    if (!await this.validateAllLedgerIntegrity()) return failed('Busy')
    if (!this.current(token)) return failed('Cancelled')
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
      beforeWrite: (sourceDigests?: string[]) => this.persistFlight(a, token, sourceDigests),
      commitRf: () => {
        if (this.mutating) return
        if (!this.current(token) || !this.flightPersisted ||
          (confirmed && confirmation && confirmation.expires < Date.now())) throw new Error('Cancelled')
        this.mutating = true
        this.lastPermitCommitted = true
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
    const writeUnlockSlot: Sector0IntentSlot = {}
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
        beforeSector0Unlock: async (intent: Sector0UnlockIntent): Promise<void> => {
          const resumingSameCard = !!a.resumeUids && (a.originalUid ?? uid) === intent.uidHex
          writeUnlockSlot.binding = await this.savePreUnlockSector0Intent(intent, resumingSameCard)
        },
        onSector0LockReleased: async (uidHex: string): Promise<void> => {
          if (writeUnlockSlot.binding) {
            await this.clearPreUnlockIntent(uidHex, writeUnlockSlot.binding.intentId, writeUnlockSlot.binding.createdAt)
          }
        },
        allowOverwriteUsedCuid: confirmed, expectedDigest: config.expectedDigest,
        resumeUidHex: a.resumeUids?.[0], resumeUidCandidates: a.resumeUids,
        overwriteSourceBlockDigests: a.overwriteSourceBlockDigests,
        data48: dump.rawBytes768, accessMode: accessMode(settings),
        tagType: p.tagType === 'FUID' ? TagTargetType.FUID : TagTargetType.CUID
      }
    }
    if (!this.current(token)) return failed('Cancelled')
    const dispatched = await this.runRf((): boolean => this.current(token),
      () => this.bridge.dispatchChecked(info, eco, config))
    const result = dispatched && !dispatched.busy ? dispatched.result : undefined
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
    // A fully programmed FUID/CUID tear-resume can verify, hit a verification RF drop,
    // or finish an inconclusive self-test without issuing another RF write command.
    const verifiedRetap = this.flightPersisted && !!a.resumeUids && result.ams?.recoveredFromTear &&
      result.ams.phase === 'Completed' && result.uidHex === a.targetIdentity &&
      (result.status === WriteStatus.Success || result.status === WriteStatus.SelfTestInconclusive ||
        result.status === WriteStatus.LeakyCuidStopped)
    const tearRetry = this.flightPersisted && !!a.resumeUids && !!result.ams?.updatedSession
    const rollbackFailed = result.status === WriteStatus.ReadOnlyBlock0RollbackFailed
    const unburnedAbort = this.flightPersisted && result.ams?.uidUnchangedReadOnlyBlock0 === true
    if (!this.mutating && !verifiedRetap && !tearRetry && !unburnedAbort && !rollbackFailed) {
      const priorPreUnlock = a.resumeUids ? this.sector0Recoveries.get(a.originalUid ?? uid) : undefined
      if (priorPreUnlock && this.flightPersisted) {
        a.phase = Phase.SafetyStopped
        a.resumeUids = undefined
        a.overwriteSourceBlockDigests = undefined
        try {
          await this.repository.saveSession(a)
        } catch {
          // Keep SafetyStopped and durable recovery in memory/disk even if RDB saveSession fails.
        }
        this.pendingRollback = priorPreUnlock
        this.session.rollbackRecoveryUid = priorPreUnlock.uidHex
        this.isolate()
      }
      return {
        status: result.status === WriteStatus.Success ? WriteStatus.Error : result.status,
        detail: result.detail,
        rollbackSucceeded: result.ams?.rollbackSucceeded
      }
    }
    a.overwriteContext = undefined
    if (rollbackFailed || result.ams?.uidUnchangedReadOnlyBlock0) {
      const rollbackUid = a.originalUid ?? uid
      if (rollbackFailed) {
        const rec: PendingSector0Recovery = {
          uidHex: rollbackUid,
          accessMode: result.ams?.originalAccessMode ?? Mode.BAMBU_ORIGINAL_878787,
          gpb: result.ams?.originalGpb ?? 105,
          state: 'RollbackFailed',
          createdAt: Date.now()
        }
        try {
          await this.saveSector0Recovery(rec)
        } catch {
          // Do NOT release the IN_FLIGHT allocation when recovery persistence fails!
          // Clear resumeUids and persist SafetyStopped so tear-resume cannot restart into AwaitingRetapSameTag.
          a.phase = Phase.SafetyStopped
          a.resumeUids = undefined
          a.overwriteSourceBlockDigests = undefined
          try {
            await this.repository.saveSession(a)
          } catch {
            // Keep SafetyStopped in memory and isolated even if RDB saveSession also fails.
          }
          this.session.rollbackRecoveryUid = rec.uidHex
          this.isolate()
          return {
            status: WriteStatus.ReadOnlyBlock0RollbackFailed,
            uidHex: rollbackUid,
            detail: 'Rollback failed and recovery journal could not be saved',
            rollbackSucceeded: false
          }
        }
      }
      // Only release the target catalog allocation when proven never written to any card.
      const targetNeverWritten = result.ams?.uidUnchangedReadOnlyBlock0 === true &&
        (!a.resumeUids || (a.resumeUids.length === 1 && a.resumeUids[0] === a.originalUid &&
          a.originalUid !== a.targetIdentity))
      if (targetNeverWritten) {
        const previous = JSON.parse(JSON.stringify(a)) as ActiveSessionRecord
        previous.phase = a.firstUid ? Phase.AwaitingSideTwo : Phase.Idle
        previous.resumeUids = undefined
        previous.overwriteSourceBlockDigests = undefined
        let released = false
        try {
          released = await this.repository.releaseUnburnedInFlight(a.allocationRef, side, previous)
        } catch {
          released = false
        }
        if (released) {
          a.phase = previous.phase
          a.resumeUids = undefined
          a.overwriteSourceBlockDigests = undefined
          this.flightPersisted = false
        } else {
          a.phase = Phase.SafetyStopped
        }
      } else {
        a.phase = Phase.SafetyStopped
      }
      if (rollbackFailed) {
        this.session.rollbackRecoveryUid = rollbackUid
        return {
          status: WriteStatus.ReadOnlyBlock0RollbackFailed,
          uidHex: rollbackUid,
          detail: result.detail,
          rollbackSucceeded: false
        }
      }
    } else if (result.ams?.updatedSession) {
      const retry = result.ams.updatedSession
      a.resumeUids = retry.resumeUidCandidates ?? (retry.resumeUidHex ? [retry.resumeUidHex] : [])
      a.overwriteSourceBlockDigests = retry.overwriteSourceBlockDigests
      if (a.resumeUids.length) {
        a.phase = Phase.AwaitingRetapSameTag
        if (await this.allocator.markProgress(a.allocationRef, side, 'TEAR_PENDING', undefined, a)) {
          this.flightPersisted = false
        } else {
          a.phase = Phase.SafetyStopped
        }
      }
    }
    const warning: WriteProgress | undefined = result.status === WriteStatus.LeakyCuidStopped ? 'LEAKY_WRITTEN' :
      result.status === WriteStatus.SelfTestInconclusive ? 'SELF_TEST_PENDING' : undefined
    if ((!warning && result.status !== WriteStatus.Success) || !result.uidHex || result.uidHex !== a.targetIdentity) {
      return {
        status: result.status === WriteStatus.Success ? WriteStatus.Error : result.status,
        detail: result.detail,
        rollbackSucceeded: result.ams?.rollbackSucceeded
      }
    }
    let receiptIntentId = writeUnlockSlot.binding?.intentId
    let receiptIntentCreatedAt = writeUnlockSlot.binding?.createdAt
    if (!receiptIntentId && a.previousUid && a.resumeUids) {
      const resumedId = this.sector0IntentIds.get(a.previousUid)
      const resumedRec = this.sector0Recoveries.get(a.previousUid)
      if (resumedId && resumedRec?.state === 'PreUnlockIntent') {
        receiptIntentId = resumedId
        receiptIntentCreatedAt = resumedRec.createdAt
      }
    }
    const receipt: VerifiedWrite = {
      record: this.spool(a), uid: result.uidHex, weight: p.spoolWeightG, oldUid: a.previousUid,
      preUnlockIntentId: receiptIntentId, preUnlockCreatedAt: receiptIntentCreatedAt,
      warning: warning, sessionId: a.sessionId, operationId: a.operationId
    }
    this.outstanding = receipt
    this.session.setPhase(Phase.ReconcilingLedger)
    try {
      await this.commitVerified(receipt)
      this.flightPersisted = false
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
    if (this.permit || !this.foreground || this.isolated || this.session.phase === Phase.SafetyStopped ||
      this.session.phase === Phase.AwaitingRollbackRecovery || !!this.pendingRollback) return failed('Busy')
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
    if (eco === Eco.QIDI_BOX && !QidiMaterialCatalog.closestMaterial(profile(v))) {
      return { status: WriteStatus.UnsupportedMaterial, detail: 'Unsupported QIDI material' }
    }
    const a = this.active ?? this.newSession(request)
    if (!this.matches(a, request)) return failed('Write session changed')
    if (eco === Eco.AMS_COMPATIBLE && request.settings.cuidAccessMode === 'FULL_LOCK_07878F') {
      return failed('Unsupported access mode')
    }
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
          if (this.isolated) {
            a.phase = Phase.SafetyStopped
            this.project(a, Phase.SafetyStopped)
          } else {
            if (a.phase === Phase.Idle) {
              if (!await this.release(a)) throw new Error('Release failed')
              this.active = undefined
            }
            if (a.phase === Phase.SafetyStopped && !this.currentPendingRollback()) {
              const promoted = this.resolvePendingRollback(a)
              if (promoted) this.pendingRollback = promoted
            }
            const rollback = this.currentPendingRollback()
            if (rollback && a.phase !== Phase.SafetyStopped) {
              this.projectRollbackRecovery(rollback)
            } else {
              this.project(a, a.phase)
              if (rollback) this.session.rollbackRecoveryUid = rollback.uidHex
            }
          }
        }
      } catch {
        a.phase = Phase.SafetyStopped
        this.project(a, Phase.SafetyStopped)
        const rollback = this.currentPendingRollback()
        if (rollback) this.session.rollbackRecoveryUid = rollback.uidHex
      } finally {
        this.finishReader(token)
      }
    }
  }

  private currentPendingRollback(): PendingSector0Recovery | undefined {
    return this.pendingRollback
  }

  async ledger(): Promise<SpoolRecord[]> {
    const checkedRows = await this.validateAllLedgerIntegrity()
    if (checkedRows && this.outstanding && !this.isolated) {
      try {
        await this.commitVerified()
      } catch {
        // Keep outstanding receipt for next retry while still returning current RDB rows.
      }
    }
    this.rollbackSpoolIds.clear()
    const records: SpoolRecord[] = []
    for (const row of await this.repository.listSpools()) {
      const verified = row.allocations.filter((a: TagAllocation) => a.state === 'WRITTEN')
      const pending = row.allocations.filter((a: TagAllocation) => a.state === 'IN_FLIGHT' ||
        a.state === 'TEAR_PENDING' || a.state === 'LEAKY_WRITTEN' || a.state === 'SELF_TEST_PENDING')
      if (!row.allocations.length) continue
      if (!verified.length && !pending.length && row.spool.status !== 'EMPTY') continue
      const s = row.spool
      const v = this.variants.get(s.variantId)
      const pendingLabels: string[] = pending.map((t: TagAllocation): string => t.state + ' …' + t.uidHex.slice(-4))
      const rowWipes = this.rowPendingWipes(row)
      for (const pw of rowWipes) {
        const wipeLabel = pw.phase === 'CardVerifiedPendingLedger' ? 'WIPE_LEDGER' :
          pw.phase === 'RequiresManualReview' ? 'WIPE_REVIEW' : 'WIPE_PENDING'
        pendingLabels.push(wipeLabel + ' …' + pw.oldUidHex.slice(-4))
      }
      const hasRollback = this.rowHasPendingRollback(row)
      if (hasRollback) {
        this.rollbackSpoolIds.add(s.spoolId)
        for (const t of row.allocations) {
          if (t.state !== 'RECLAIMED' && t.state !== 'FAILED' && this.sector0Recoveries.has(t.uidHex)) {
            pendingLabels.push('ROLLBACK_PENDING …' + t.uidHex.slice(-4))
          }
        }
      }
      const record: SpoolRecord = {
        spoolId: s.spoolId, protocolId: ecosystemFromId(s.protocolId), variantId: s.variantId,
        status: s.status, accessMode: s.accessMode, createdAt: s.createdAt, emptiedAt: s.emptiedAt, note: s.note,
        category: v?.category ?? '', material: v?.material ?? s.variantId, colorHex: v?.primaryRgbaHex ?? '808080FF',
        writtenUids: verified.map((t: TagAllocation) => t.uidHex),
        pendingUids: pendingLabels.join(', '),
        spoolWeightG: (verified[0] ?? row.allocations[0]).weightG, remainingWeightG: s.remainingWeightG, tagCount: verified.length
      }
      if (rowWipes.length > 0) record.hasPendingWipe = true
      if (hasRollback) record.hasPendingRollback = true
      records.push(record)
    }
    return records.reverse()
  }
}
