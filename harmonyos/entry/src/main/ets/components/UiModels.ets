// SPDX-License-Identifier: GPL-3.0-or-later
// UI boundary. Persist stable protocol IDs, never translated labels or ordinals.
export enum PrinterEcosystem {
  AMS_COMPATIBLE = 'AMS_COMPATIBLE',
  CREALITY_CFS = 'CREALITY_CFS',
  ANYCUBIC_ACE = 'ANYCUBIC_ACE',
  QIDI_BOX = 'QIDI_BOX',
  ELEGOO = 'ELEGOO',
  SNAPMAKER_U1 = 'SNAPMAKER_U1',
  OPEN_PRINT_TAG = 'OPEN_PRINT_TAG',
  OPEN_TAG_3D = 'OPEN_TAG_3D',
  OPEN_SPOOL = 'OPEN_SPOOL',
  TIGER_TAG = 'TIGER_TAG'
}

export enum TagChipFamily {
  MIFARE_CLASSIC_1K = 'MIFARE_CLASSIC_1K',
  NTAG_21X = 'NTAG_21X',
  ISO_15693_NFCV = 'ISO_15693_NFCV'
}

export interface LabColor {
  l: number
  a: number
  b: number
}

export interface FilamentVariant {
  id: string
  category: string
  material: string
  nameEn: string
  nameZh: string
  materialIds: string[]
  variantIds: string[]
  aliases: string[]
  filamentCode: string | null
  finish: string
  primaryRgbaHex: string
  colorHexes: string[]
  labColors: LabColor[]
  defaultWeightG: number
  isWritable: boolean
  nozzleTempMinC: number
  nozzleTempMaxC: number
  bedTempC: number
  diameterMm: number
  dryingTempC: number | null
  dryingHours: number | null
}

export interface MatchCandidate {
  variant: FilamentVariant
  deltaE: number | null
  score: number
  scorePercent: number
  mode: string
  reasonKind: string
  reasonBadge: string
}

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

export interface AppSettings {
  selectedEcosystemId: PrinterEcosystem
  tagType: string
  cuidAccessMode: string
  hapticsEnabled: boolean
  soundEnabled: boolean
  confirmFullLockCuid: boolean
  unsupportedMifareHardware: boolean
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
}

// Installed once by the ability at integration. Implementations verify the tag
// again on retap, own UID reservations and persist only verified writes.
export interface SpoolActions {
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
