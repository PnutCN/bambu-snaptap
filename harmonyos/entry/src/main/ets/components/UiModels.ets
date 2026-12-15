// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem } from '../nfc/PrinterEcosystem'
import type { FilamentVariant, LabColor } from '../domain/CatalogModels'
import type { MatchCandidate, MatchResult, SnapQuery } from '../domain/FilamentMatcher'
import type { AppSettings as DomainSettings } from '../domain/SettingsModels'
import type { VariantCapacity } from '../domain/UidAllocator'
import type { WritePresentation, WriteSessionView } from '../app/WriteSession'
import type { WindowLayoutMetrics } from '../theme/BreakpointSystem'

export { PrinterEcosystem, TagChipFamily } from '../nfc/PrinterEcosystem'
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

export function mediaLabel(settings: AppSettings): string {
  if (settings.tagType === 'FUID') {
    return MODES[0]
  }
  return settings.cuidAccessMode === 'ORIGINAL_878787' ? MODES[2] : MODES[1]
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
  signatureStatus?: string
  isReadOnlyStockSignature: boolean
  canWipeCuid?: boolean
  canRestoreCuid?: boolean
}

export enum HardwareState { Unknown, Ready, Disabled, NoHardware, NoClassic }
export enum TagAction { Backup, Wipe, Restore }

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
  record?: SpoolRecord
  backup?: string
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
  write(request: WriteRequest): Promise<MultiProtocolWriteOutcome>
  manage(action: TagAction, tag: UnifiedDecodedTag, settings: AppSettings): Promise<MultiProtocolWriteOutcome>
  ledger(): Promise<SpoolRecord[]>
}

export class UiServices {
  static hardwareChanged?: () => void
  static setStatusBarDarkContent?: (darkContent: boolean) => void
  static windowLayout?: WindowLayoutMetrics
  static onWindowLayoutChanged?: (metrics: WindowLayoutMetrics) => void
  static actions?: SpoolActions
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
}
