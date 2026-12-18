// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem } from '../nfc/PrinterEcosystem'
import { QidiMaterialCatalog } from '../nfc/protocols/qidi/QidiMaterialCatalog'
import type { QidiMaterial } from '../nfc/protocols/qidi/QidiMaterialCatalog'
import type { FilamentWriteProfile } from '../nfc/MultiProtocolModels'
import type { FilamentVariant, LabColor } from '../domain/CatalogModels'
import type { MatchCandidate, MatchResult, SnapQuery } from '../domain/FilamentMatcher'
import type { AppSettings as DomainSettings, SettingsStore } from '../domain/SettingsModels'
import type { VariantCapacity } from '../domain/UidAllocator'
import { ManagePhase } from '../app/WriteSession'
import type { PendingWipePhase, WritePresentation, WriteSessionView } from '../app/WriteSession'
import type { WindowLayoutMetrics } from '../theme/BreakpointSystem'

export { PrinterEcosystem, TagChipFamily } from '../nfc/PrinterEcosystem'
export { ManagePhase } from '../app/WriteSession'
export type { PendingWipePhase } from '../app/WriteSession'
export type { QidiMaterial } from '../nfc/protocols/qidi/QidiMaterialCatalog'
export type { FilamentVariant, LabColor } from '../domain/CatalogModels'
export type { MatchCandidate, MatchResult, SnapQuery } from '../domain/FilamentMatcher'
export type { VariantCapacity } from '../domain/UidAllocator'

export interface SpoolRecord {
  spoolId: string
  protocolId: PrinterEcosystem
  variantId: string
  status: string
  accessMode: string
  createdAt: number
  emptiedAt: number | null
  note: string | null
  pendingUids?: string
  writtenUids?: string[]
  category: string
  material: string
  colorHex: string
  spoolWeightG: number
  remainingWeightG?: number
  tagCount: number
  hasPendingWipe?: boolean
  hasPendingRollback?: boolean
}

export interface AppSettings extends DomainSettings {
  selectedEcosystemId: PrinterEcosystem
}

export const MODES: string[] = ['FUID · 87 87 87', 'CUID · 8F 07 87', 'CUID · 87 87 87']

export function cloneSettings(base: AppSettings, changes: Partial<AppSettings>): AppSettings {
  return {
    selectedEcosystemId: changes.selectedEcosystemId ?? base.selectedEcosystemId,
    tagType: changes.tagType ?? base.tagType,
    cuidAccessMode: changes.cuidAccessMode ?? base.cuidAccessMode,
    hapticsEnabled: changes.hapticsEnabled ?? base.hapticsEnabled,
    soundEnabled: changes.soundEnabled ?? base.soundEnabled,
    confirmFullLockCuid: changes.confirmFullLockCuid ?? base.confirmFullLockCuid,
    unsupportedMifareHardware: changes.unsupportedMifareHardware ?? base.unsupportedMifareHardware
  }
}

export function defaults(): AppSettings {
  return {
    selectedEcosystemId: PrinterEcosystem.AMS_COMPATIBLE, tagType: 'FUID', cuidAccessMode: 'REUSABLE_8F0787',
    hapticsEnabled: true, soundEnabled: true, confirmFullLockCuid: true, unsupportedMifareHardware: false
  }
}

// The runtime normalizes legacy ACLs for RF. Keep their original display and persistence
// until an explicit media choice, including when changing only feedback or ecosystem.
export async function displaySettings(current: AppSettings, store: SettingsStore): Promise<AppSettings> {
  const original = await store.getSettings()
  return cloneSettings(current, { cuidAccessMode: original.cuidAccessMode })
}

export async function persistSettings(next: AppSettings, port: SpoolActions, store: SettingsStore): Promise<void> {
  await port.saveSettings(next)
  if (next.cuidAccessMode === 'FULL_LOCK_07878F') {
    const saved = await store.getSettings()
    if (saved.cuidAccessMode !== 'FULL_LOCK_07878F' || saved.soundEnabled !== next.soundEnabled ||
      saved.hapticsEnabled !== next.hapticsEnabled || saved.selectedEcosystemId !== next.selectedEcosystemId ||
      saved.unsupportedMifareHardware !== next.unsupportedMifareHardware) {
      await store.saveSettings(next)
    }
  }
}

export function mediaLabel(settings: AppSettings): string {
  if (settings.cuidAccessMode === 'FULL_LOCK_07878F') return 'CUID · 07 87 8F'
  if (settings.tagType === 'FUID') {
    return MODES[0]
  }
  return settings.cuidAccessMode === 'ORIGINAL_878787' ? MODES[2] : MODES[1]
}

export enum VariantMatchCertainty {
  Exact = 'Exact',
  Ambiguous = 'Ambiguous',
  Conflict = 'Conflict',
  Unmatched = 'Unmatched'
}

function variantProfile(v: FilamentVariant): FilamentWriteProfile {
  return {
    id: v.id, category: v.category, finish: v.finish, colorType: v.colorType, material: v.material,
    materialIds: v.materialIds, variantIds: v.variantIds, nameEn: v.nameEn, nameZh: v.nameZh,
    primaryRgbaHex: v.primaryRgbaHex, colorHexes: v.colorHexes, nozzleTempMinC: v.nozzleTempMinC,
    nozzleTempMaxC: v.nozzleTempMaxC, bedTempC: v.bedTempC, dryingTempC: v.dryingTempC ?? 0,
    dryingHours: v.dryingHours ?? 0, diameterMm: v.diameterMm, defaultWeightG: v.defaultWeightG
  }
}

export function qidiMappedMaterial(variant: FilamentVariant): QidiMaterial | undefined {
  return QidiMaterialCatalog.closestMaterial(variantProfile(variant))
}

export function isProtocolVariantSupported(eco: PrinterEcosystem, variant: FilamentVariant): boolean {
  if (eco === PrinterEcosystem.SNAPMAKER_U1) return false
  if (eco === PrinterEcosystem.QIDI_BOX) return qidiMappedMaterial(variant) !== undefined
  return true
}

export interface UnifiedDecodedTag {
  ecosystem: PrinterEcosystem
  uidHex: string
  techLabel: string
  materialType?: string
  detailedType?: string
  colorHexes: string[]
  minHotendC?: number
  maxHotendC?: number
  bedTempC?: number
  spoolWeightG?: number
  remainingWeightG?: number
  filamentLengthM?: number
  serialOrTrayId?: string
  materialId?: string
  variantId?: string
  productionDate?: string
  amsAccessMode?: string
  sectorModes?: string[]
  matchedVariantId?: string
  matchCertainty?: VariantMatchCertainty
  matchCandidateCount?: number
  signatureStatus?: string
  isReadOnlyStockSignature: boolean
  canWipeCuid?: boolean
  canRestoreCuid?: boolean
  needsSector0RollbackRecovery?: boolean
  readableBlocksMask?: string
  readableBlockCount?: number
  completeSectorCount?: number
  readableSectorCount?: number
  isPartialRead?: boolean
  aclUnknownSectors?: number[]
  hasUnknownAcl?: boolean
}

export enum HardwareState { Unknown, Ready, Disabled, NoHardware, NoClassic }
export enum TagAction { Backup, Wipe, Restore }

export enum LiveInspectEventKind {
  Armed = 'Armed',
  Reading = 'Reading',
  Decoded = 'Decoded',
  Error = 'Error',
  Stopped = 'Stopped'
}

export interface LiveInspectEvent {
  kind: LiveInspectEventKind
  ecosystem: PrinterEcosystem
  token?: number
  tag?: UnifiedDecodedTag
  errorCode?: string
}

export interface PendingSector0Recovery {
  uidHex: string
  accessMode: string
  gpb: number
  state?: 'PreUnlockIntent' | 'RollbackFailed'
  createdAt: number
}

export interface PendingWipeVerification {
  operationId: string
  spoolId?: string
  side?: number
  allocationCreatedAt?: number
  preUnlockIntentId?: string
  preUnlockCreatedAt?: number
  media: 'CUID'
  oldUidHex: string
  expectedUidHex: string
  expectedBlock0Hex: string
  hasLocalRecord: boolean
  phase: PendingWipePhase
  createdAt: number
}

export interface ManageCompletionReceipt {
  operationId: string
  action: TagAction
  uidHex: string
  outcome: MultiProtocolWriteOutcome
  completedAt: number
}

export interface WriteRequest {
  sourceTab?: number
  targetSpoolId?: string
  settings: AppSettings
  variant: FilamentVariant
  dualTagCount: number
  customWeightG: number
  remainingWeightG?: number
  tagIndex: number
  previousUid?: string
  confirmedUid?: string
}

export enum WriteStatus {
  Success = 'Success',
  LeakyCuidStopped = 'LeakyCuidStopped',
  SelfTestInconclusive = 'SelfTestInconclusive',
  ReadOnlyBlock0AbortedSafely = 'ReadOnlyBlock0AbortedSafely',
  ReadOnlyBlock0RollbackFailed = 'ReadOnlyBlock0RollbackFailed',
  WipeVerificationPending = 'WipeVerificationPending',
  UnsupportedMaterial = 'UnsupportedMaterial',
  WrittenLedgerFailed = 'WrittenLedgerFailed',
  RequiresOverwriteConfirmation = 'RequiresOverwriteConfirmation',
  ReaderUnavailable = 'ReaderUnavailable',
  Error = 'Error',
  UnsupportedChip = 'UnsupportedChipForProtocol',
  ReadOnly = 'ReadOnlyStockProtocol'
}

export interface MultiProtocolWriteOutcome {
  status: string
  detail?: string
  uidHex?: string
  expectedUidHex?: string
  record?: SpoolRecord
  backup?: string
  rollbackSucceeded?: boolean
  partialBackup?: boolean
  hasUnknownAcl?: boolean
  operationId?: string
}

// Installed once by the ability at integration. Implementations verify the tag
// again on retap, own UID reservations and persist only verified writes.
export interface SpoolActions {
  readonly session: WriteSessionView
  present(host: WritePresentation): void
  resetDraft(): void
  pauseForBackground(): void
  resumeForeground(): void
  cancelInspector(epoch: number): Promise<void>
  cancelManage(epoch: number): Promise<boolean>
  cancelTap(operationId: string, tapEpoch: number): Promise<void>
  abandonSession(sessionId: string): Promise<boolean>
  catalog(): FilamentVariant[]
  settings(): AppSettings
  saveSettings(settings: AppSettings): Promise<void>
  hardware(): HardwareState
  readerError(): string
  listBackups(): Promise<string[]>
  markEmpty(id: string): Promise<boolean>
  updateNote?(id: string, note: string | null): Promise<boolean>
  capacities?(): Promise<Map<string, VariantCapacity>>
  inspect(ecosystem: PrinterEcosystem): Promise<UnifiedDecodedTag | undefined>
  startLiveInspect(ecosystem: PrinterEcosystem, listener: (event: LiveInspectEvent) => void): number
  stopLiveInspect(token?: number, clearInspected?: boolean): void
  probeClassicHardware?(): Promise<HardwareState>
  recoverSector0Rollback?(uidHex?: string): Promise<MultiProtocolWriteOutcome>
  verifyPendingWipe?(operationId?: string): Promise<MultiProtocolWriteOutcome>
  retryPendingWipeLedger?(operationId?: string): Promise<MultiProtocolWriteOutcome>
  dismissLegacyPendingWipe?(operationId: string): Promise<boolean>
  pendingWipeVerification?(): PendingWipeVerification | undefined
  pendingWipeVerifications?(): PendingWipeVerification[]
  hasPendingWipeForSpool?(spoolId: string): boolean
  hasPendingRollbackForSpool?(spoolId: string): boolean
  consumeManageReceipt?(operationId?: string): ManageCompletionReceipt | undefined
  retryRecovery?(): Promise<boolean>
  write(request: WriteRequest): Promise<MultiProtocolWriteOutcome>
  manage(action: TagAction, tag: UnifiedDecodedTag, settings: AppSettings,
    supersedeOperationId?: string): Promise<MultiProtocolWriteOutcome>
  ledger(): Promise<SpoolRecord[]>
}

@ObservedV2
export class StudioAppearance {
  @Trace dark: boolean = false
  @Trace fontScale: number = 1
}

export class UiServices {
  static readonly appearance: StudioAppearance = new StudioAppearance()
  static hardwareChanged?: () => void
  static setStatusBarDarkContent?: (darkContent: boolean) => void
  static windowLayout?: WindowLayoutMetrics
  static onWindowLayoutChanged?: (metrics: WindowLayoutMetrics) => void
  static actions?: SpoolActions
  static reopenRuntime?: () => Promise<boolean>
  static match?: (sample: LabColor, text: string) => MatchCandidate[]
  static matchQuery?: (query: SnapQuery) => MatchResult
}

// Draft values survive presentation changes. Runtime.write copies the primitive values on submit.
@ObservedV2
export class WriteDraft {
  @Trace weight: number = 1000
  @Trace remaining: number = 1000
  @Trace count: number = 1
  @Trace saving: boolean = false
  @Trace targetSpoolId?: string
  @Trace manualFailed: boolean = false
  @Trace mediaOpen: boolean = false
  @Trace mediaUnknown: boolean = false
  @Trace settingsFailed: boolean = false
  @Trace endingFailed: boolean = false
}

export interface WriteIntents {
  startWrite: () => void
  confirmOverwrite: (uid: string) => void
  cancelTap: () => void
  abandonSession: () => void
  saveManual: () => void
  updateDraft: (weight: number, remaining: number, count: number) => void
  chooseEcosystem: () => void
  openSettings: () => void
  updateSettings: (settings: AppSettings) => void
  closest: (variant: FilamentVariant) => void
  refresh: () => void
  close: () => void
}

export function writeDraftFor(variant: FilamentVariant, eco: PrinterEcosystem, record?: SpoolRecord): WriteDraft {
  const draft = new WriteDraft()
  draft.weight = record?.spoolWeightG ?? variant.defaultWeightG
  draft.remaining = record?.status === 'EMPTY' ? draft.weight : (record?.remainingWeightG ?? draft.weight)
  draft.count = eco === PrinterEcosystem.AMS_COMPATIBLE || eco === PrinterEcosystem.CREALITY_CFS ? 2 : 1
  draft.targetSpoolId = record?.spoolId
  return draft
}

export function writeSettingsFor(settings: AppSettings, record?: SpoolRecord): AppSettings {
  return cloneSettings(settings, { selectedEcosystemId: record?.protocolId ?? settings.selectedEcosystemId })
}

export function canAllocate(eco: PrinterEcosystem, variant: FilamentVariant, count: number,
  cap: VariantCapacity | undefined, continuing: boolean): boolean {
  if (continuing) return true
  if (eco === PrinterEcosystem.SNAPMAKER_U1) return false
  if (eco !== PrinterEcosystem.AMS_COMPATIBLE) return true
  if (!variant.isWritable) return false
  if (!cap) return variant.dumps.length >= count
  return (count === 2 ? cap.maxNewDualTagSpools : cap.maxNewSingleTagSpools) > 0
}

interface BackupHeader {
  createdAt?: number
  profile: UnifiedDecodedTag
  isPartialRead?: boolean
  readableBlockCount?: number
  completeSectorCount?: number
  readableSectorCount?: number
  readableBlocksMask?: string
  aclUnknownSectors?: number[]
  hasUnknownAcl?: boolean
}

export interface BackupSummary {
  time: number
  ecosystem: PrinterEcosystem
  suffix: string
  index: number
  isPartialRead?: boolean
  readableBlockCount?: number
  completeSectorCount?: number
  readableSectorCount?: number
  hasUnknownAcl?: boolean
}

// Keep serialized data out of list keys, captions and accessibility labels.
export function recentBackups(values: string[]): BackupSummary[] {
  const rows: BackupSummary[] = []
  values.forEach((value: string, index: number) => {
    try {
      const data = JSON.parse(value) as BackupHeader
      const id = data.profile.uidHex
      if (typeof id !== 'string' || !/^[a-fA-F0-9]{8,32}$/.test(id)) return
      if (!Number.isFinite(data.createdAt) || !data.createdAt || data.createdAt <= 0 || data.createdAt > 8640000000000000 ||
        typeof data.profile.ecosystem !== 'string' || !data.profile.ecosystem.trim()) return
      const partial = data.isPartialRead === true || data.profile.isPartialRead === true
      const blocks = typeof data.readableBlockCount === 'number' ? data.readableBlockCount : data.profile.readableBlockCount
      const completeSectors = typeof data.completeSectorCount === 'number' ? data.completeSectorCount :
        (typeof data.readableSectorCount === 'number' ? data.readableSectorCount :
          data.profile.completeSectorCount ?? data.profile.readableSectorCount)
      const unknownAcl = data.hasUnknownAcl === true || data.profile.hasUnknownAcl === true
      const entry: BackupSummary = {
        index: index, time: data.createdAt, ecosystem: data.profile.ecosystem, suffix: id.slice(-4)
      }
      if (partial) {
        entry.isPartialRead = true
        entry.readableSectorCount = completeSectors
        if (typeof blocks === 'number') entry.readableBlockCount = blocks
        if (typeof completeSectors === 'number') entry.completeSectorCount = completeSectors
      }
      if (unknownAcl) {
        entry.hasUnknownAcl = true
      }
      rows.push(entry)
    } catch {
      // A malformed snapshot must never become the fallback summary.
    }
  })
  return rows.sort((a: BackupSummary, b: BackupSummary) => b.time - a.time)
}

@ObservedV2
export class NoteDraft {
  @Trace text: string = ''
  @Trace saving: boolean = false
  @Trace failed: boolean = false
}

@ObservedV2
export class LedgerNotes {
  @Trace drafts: Map<string, NoteDraft> = new Map<string, NoteDraft>()

  open(record: SpoolRecord): void {
    if (this.drafts.has(record.spoolId)) return
    const draft = new NoteDraft()
    draft.text = record.note ?? ''
    this.drafts.set(record.spoolId, draft)
  }

  cancel(id: string): void {
    if (!this.drafts.get(id)?.saving) this.drafts.delete(id)
  }

  async save(record: SpoolRecord, persist: (record: SpoolRecord, note: string) => Promise<boolean>): Promise<void> {
    const draft = this.drafts.get(record.spoolId)
    if (!draft || draft.saving) return
    const text = draft.text
    draft.saving = true
    draft.failed = false
    try {
      const ok = await persist(record, text)
      if (ok && this.drafts.get(record.spoolId) === draft && draft.text === text) this.drafts.delete(record.spoolId)
      draft.failed = !ok
    } catch {
      draft.failed = true
    } finally {
      draft.saving = false
    }
  }
}

// LazyForEach keys are identities only. Cards read the current projection from the owning tab.
export class StudioDataSource implements IDataSource {
  private ids: string[] = []
  private listeners: DataChangeListener[] = []

  totalCount(): number { return this.ids.length }
  getData(index: number): string { return this.ids[index] }

  registerDataChangeListener(listener: DataChangeListener): void {
    if (!this.listeners.includes(listener)) this.listeners.push(listener)
  }

  unregisterDataChangeListener(listener: DataChangeListener): void {
    const index = this.listeners.indexOf(listener)
    if (index >= 0) this.listeners.splice(index, 1)
  }

  reload(ids: string[]): void {
    this.ids = ids
    for (const listener of this.listeners.slice()) listener.onDataReloaded()
  }
}

@ObservedV2
export class CatalogFilters {
  @Trace query: string = ''
  @Trace category: string = ''
  @Trace material: string = ''
  @Trace available: boolean = false
  @Trace expanded: boolean = false
  anchor: string = ''

  clear(): void {
    this.query = ''
    this.category = ''
    this.material = ''
    this.available = false
    this.expanded = false
    this.anchor = ''
  }
}

@ObservedV2
export class LedgerBrowse {
  @Trace selected: string = ''
  @Trace detail: boolean = false
  @Trace query: string = ''
  @Trace empty: boolean = false
  @Trace protocolId: string = ''
  @Trace filtering: boolean = false
  anchor: string = ''

  resetFilters(): void {
    this.query = ''
    this.protocolId = ''
    this.filtering = false
    this.anchor = ''
  }

  showNew(id: string): void {
    this.resetFilters()
    this.empty = false
    this.selected = id
    this.detail = true
  }
}

@ObservedV2
export class SettingsRoute {
  @Trace notice: boolean = false
  @Trace license: boolean = false
  @Trace document: number = -1

  back(): boolean {
    if (this.document !== -1) this.document = -1
    else if (this.notice) this.notice = false
    else return false
    return true
  }
}
