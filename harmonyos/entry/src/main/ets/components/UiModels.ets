// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem } from '../nfc/PrinterEcosystem'
import type { FilamentVariant, LabColor } from '../domain/CatalogModels'
import type { MatchCandidate } from '../domain/FilamentMatcher'
import type { AppSettings as DomainSettings } from '../domain/SettingsModels'

export { PrinterEcosystem, TagChipFamily } from '../nfc/PrinterEcosystem'
export type { FilamentVariant, LabColor } from '../domain/CatalogModels'
export type { MatchCandidate } from '../domain/FilamentMatcher'

export interface SpoolRecord {
  spoolId: string
  protocolId: PrinterEcosystem
  variantId: string
  status: string
  accessMode: string
  createdAt: number
  emptiedAt: number | null
  note: string | null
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
  isReadOnlyStockSignature: boolean
  canWipeCuid?: boolean
  canRestoreCuid?: boolean
}

export enum HardwareState { Unknown, Ready, Disabled, NoHardware, NoClassic }
export enum TagAction { Backup, Wipe, Restore }

export interface WriteRequest {
  settings: AppSettings
  variant: FilamentVariant
  dualTagCount: number
  customWeightG: number
  remainingWeightG?: number
  tagIndex: number
  previousUid?: string
}

export enum WriteStatus {
  Success = 'Success',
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
  catalog(): FilamentVariant[]
  settings(): AppSettings
  saveSettings(settings: AppSettings): Promise<void>
  hardware(): HardwareState
  inspect(ecosystem: PrinterEcosystem): Promise<UnifiedDecodedTag | undefined>
  write(request: WriteRequest): Promise<MultiProtocolWriteOutcome>
  manage(action: TagAction, tag: UnifiedDecodedTag, settings: AppSettings): Promise<MultiProtocolWriteOutcome>
  cancel(): void
  ledger(): Promise<SpoolRecord[]>
}

export class UiServices {
  static actions?: SpoolActions
  static match?: (sample: LabColor, text: string) => MatchCandidate[]
}
