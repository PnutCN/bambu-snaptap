// SPDX-License-Identifier: GPL-3.0-or-later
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

export const ecosystems: PrinterEcosystem[] = [
  PrinterEcosystem.AMS_COMPATIBLE,
  PrinterEcosystem.CREALITY_CFS,
  PrinterEcosystem.ANYCUBIC_ACE,
  PrinterEcosystem.QIDI_BOX,
  PrinterEcosystem.ELEGOO,
  PrinterEcosystem.SNAPMAKER_U1,
  PrinterEcosystem.OPEN_PRINT_TAG,
  PrinterEcosystem.OPEN_TAG_3D,
  PrinterEcosystem.OPEN_SPOOL,
  PrinterEcosystem.TIGER_TAG
]

export function ecosystemFromId(id?: string): PrinterEcosystem {
  return ecosystems.find((e: PrinterEcosystem) => e === id) ?? PrinterEcosystem.AMS_COMPATIBLE
}

export interface EcosystemMetadata {
  id: PrinterEcosystem
  chipFamily: TagChipFamily
  supportsFreeWrite: boolean
  supportsDualTag: boolean
  requiresUidChange: boolean
  supportsRemainingWeight: boolean
  isReadOnlyOnStockFirmware: boolean
  isOpenStandard: boolean
}

export function ecosystemMetadata(id: PrinterEcosystem): EcosystemMetadata {
  const ams = id === PrinterEcosystem.AMS_COMPATIBLE,
    cfs = id === PrinterEcosystem.CREALITY_CFS,
    u1 = id === PrinterEcosystem.SNAPMAKER_U1,
    opt = id === PrinterEcosystem.OPEN_PRINT_TAG
  const classic = ams || cfs || u1 || id === PrinterEcosystem.QIDI_BOX
  const info: EcosystemMetadata = {
    id: id,
    chipFamily: classic
      ? TagChipFamily.MIFARE_CLASSIC_1K
      : opt
        ? TagChipFamily.ISO_15693_NFCV
        : TagChipFamily.NTAG_21X,
    supportsFreeWrite: !ams && !u1,
    supportsDualTag: ams || cfs,
    requiresUidChange: ams,
    supportsRemainingWeight: opt,
    isReadOnlyOnStockFirmware: u1,
    isOpenStandard:
      opt ||
      id === PrinterEcosystem.OPEN_TAG_3D ||
      id === PrinterEcosystem.OPEN_SPOOL ||
      id === PrinterEcosystem.TIGER_TAG
  }
  return info
}
