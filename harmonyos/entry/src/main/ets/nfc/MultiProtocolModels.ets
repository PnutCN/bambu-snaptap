// SPDX-License-Identifier: GPL-3.0-or-later
import { PrinterEcosystem, TagChipFamily, ecosystemMetadata } from './PrinterEcosystem'
import type { MifareTagIo } from './io/MifareTagIo'
import type { NtagTagIo } from './io/NtagTagIo'
import type { NfcVTagIo } from './io/NfcVTagIo'
import type { AccessBitMode } from './protocols/ams/AccessBitMode'
import type { WriteSession, AmsWriteOutcome } from './protocols/ams/AmsWriteEngine'
import type { OverwriteConsent } from './io/OverwriteGuard'
import { OverwriteRequired } from './io/OverwriteGuard'
import { UnsupportedChipError } from './io/NtagTagIo'
import { check, hex } from './Bytes'

export interface FilamentWriteProfile {
  id: string
  category: string
  finish: string
  colorType: string
  material: string
  materialIds: string[]
  variantIds: string[]
  nameEn: string
  nameZh: string
  primaryRgbaHex: string
  colorHexes: string[]
  nozzleTempMinC: number
  nozzleTempMaxC: number
  bedTempC: number
  dryingTempC: number
  dryingHours: number
  diameterMm: number
  defaultWeightG: number
}

export class UnifiedDecodedTag {
  ecosystem: PrinterEcosystem
  uidHex: string
  techLabel: string
  materialType?: string
  detailedType?: string
  brandName?: string
  colorHexes: string[] = []
  minHotendC?: number
  maxHotendC?: number
  bedTempC?: number
  spoolWeightG?: number
  remainingWeightG?: number
  diameterMm?: number
  filamentLengthM?: number
  serialOrTrayId?: string
  extraFields: Map<string, string> = new Map<string, string>()
  isReadOnlyStockSignature: boolean = false
  amsAccessMode?: AccessBitMode
  amsLocked?: boolean
  sectorModes?: string[]
  partialWipe?: boolean
  factoryKeys?: boolean
  signatureStatus?: string
  rawData48?: Uint8Array
  firmwareDump?: Uint8Array
  readableBlocksMask?: string
  readableBlockCount?: number
  completeSectorCount?: number
  readableSectorCount?: number
  isPartialRead?: boolean
  aclUnknownSectors?: number[]
  hasUnknownAcl?: boolean
  constructor(ecosystem: PrinterEcosystem, uid: Uint8Array) {
    this.ecosystem = ecosystem
    this.uidHex = hex(uid)
    this.techLabel = ecosystemMetadata(ecosystem).chipFamily
  }
}

export interface MultiProtocolWriteConfig extends OverwriteConsent {
  ecosystem: PrinterEcosystem
  variant: FilamentWriteProfile
  customWeightG?: number
  remainingWeightG?: number
  serialNumber?: string
  dualTagCount?: number
  encrypted?: boolean
  amsSession?: WriteSession
}

export class MultiProtocolWriteOutcome {
  status: string
  uidHex?: string
  detail?: string
  digest?: string
  ams?: AmsWriteOutcome
  constructor(status: string, uidHex?: string, detail?: string, ams?: AmsWriteOutcome) {
    this.status = status
    this.uidHex = uidHex
    this.detail = detail
    this.ams = ams
  }
}

export class ProtocolTag {
  classic?: MifareTagIo
  ntag?: NtagTagIo
  nfcV?: NfcVTagIo
  matches(family: TagChipFamily): boolean {
    if (family === TagChipFamily.MIFARE_CLASSIC_1K) return this.classic?.getSectorCount() === 16
    if (family === TagChipFamily.NTAG_21X) return this.ntag !== undefined
    return this.nfcV !== undefined
  }
}

export interface ProtocolAdapter {
  readonly ecosystem: PrinterEcosystem
  inspect(tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined>
  write(tag: ProtocolTag, config: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome>
}

export class ProtocolAdapterRegistry {
  static get defaultRegistry(): ProtocolAdapterRegistry {
    return defaultRegistry
  }
  private adapters: Map<PrinterEcosystem, ProtocolAdapter> = new Map<PrinterEcosystem, ProtocolAdapter>()
  register(adapter: ProtocolAdapter): void {
    check(!this.adapters.has(adapter.ecosystem), 'Duplicate protocol ' + adapter.ecosystem)
    this.adapters.set(adapter.ecosystem, adapter)
  }
  get(id: PrinterEcosystem): ProtocolAdapter | undefined {
    return this.adapters.get(id)
  }
  isRegistered(id: PrinterEcosystem): boolean {
    return this.adapters.has(id)
  }
  async inspect(id: PrinterEcosystem, tag: ProtocolTag): Promise<UnifiedDecodedTag | undefined> {
    const adapter = this.get(id)
    if (!adapter || !tag.matches(ecosystemMetadata(id).chipFamily)) return undefined
    const result = await adapter.inspect(tag)
    return result?.ecosystem === id ? result : undefined
  }
  async write(tag: ProtocolTag, c: MultiProtocolWriteConfig): Promise<MultiProtocolWriteOutcome> {
    try {
      const meta = ecosystemMetadata(c.ecosystem),
        adapter = this.get(c.ecosystem)
      if (meta.isReadOnlyOnStockFirmware) return new MultiProtocolWriteOutcome('ReadOnlyStockProtocol')
      if (!tag.matches(meta.chipFamily)) return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol')
      if (!adapter) throw new Error('Unregistered protocol')
      const weight = c.customWeightG ?? c.variant.defaultWeightG,
        count = c.dualTagCount ?? 1
      check(count === 1 || (count === 2 && meta.supportsDualTag), 'Invalid dual tag count')
      check(Number.isInteger(weight) && weight > 0, 'Invalid weight')
      check(
        c.remainingWeightG === undefined ||
          (meta.supportsRemainingWeight &&
            Number.isInteger(c.remainingWeightG) &&
            c.remainingWeightG >= 0 &&
            c.remainingWeightG <= weight),
        'Invalid remaining weight'
      )
      return await adapter.write(tag, c)
    } catch (e) {
      if (e instanceof OverwriteRequired) {
        const result = new MultiProtocolWriteOutcome('RequiresOverwriteConfirmation', e.uid)
        result.digest = e.digest
        return result
      }
      if (e instanceof UnsupportedChipError) {
        return new MultiProtocolWriteOutcome('UnsupportedChipForProtocol', undefined, e.message)
      }
      return new MultiProtocolWriteOutcome('Error', undefined, (e as Error).message)
    }
  }
}

export const defaultRegistry: ProtocolAdapterRegistry = new ProtocolAdapterRegistry()
