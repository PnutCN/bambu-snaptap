// SPDX-License-Identifier: GPL-3.0-or-later
import { tag } from '@kit.ConnectivityKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import { PrinterEcosystem, TagChipFamily, ecosystemMetadata } from '../PrinterEcosystem'
import type { ProtocolAdapterRegistry, MultiProtocolWriteConfig } from '../MultiProtocolModels'
import { ProtocolTag, MultiProtocolWriteOutcome, UnifiedDecodedTag } from '../MultiProtocolModels'
import { ProtocolAdapterBootstrap } from '../ProtocolAdapterBootstrap'
import { HarmonyMifareTagIo } from './HarmonyMifareTagIo'
import { HarmonyNtagTagIo } from './HarmonyNtagTagIo'
import { HarmonyNfcVTagIo } from './HarmonyNfcVTagIo'
import { failure } from './HarmonySession'

function isType2NfcA(info: tag.TagInfo): boolean {
  try {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) return (tag.getNfcA(info).getSak() & 255) === 0
    return false
  } catch {
    return false
  }
}

export type DispatchResult = UnifiedDecodedTag | MultiProtocolWriteOutcome | undefined
export class NfcReaderBridge {
  private registry: ProtocolAdapterRegistry
  private busy: boolean = false
  constructor(registry: ProtocolAdapterRegistry = ProtocolAdapterBootstrap.registerAll()) {
    this.registry = registry
  }
  async dispatch(
    info: tag.TagInfo,
    active: PrinterEcosystem = PrinterEcosystem.AMS_COMPATIBLE,
    config?: MultiProtocolWriteConfig
  ): Promise<DispatchResult> {
    if (this.busy) return undefined
    this.busy = true
    try {
      if (config && config.ecosystem !== active)
        return new MultiProtocolWriteOutcome('Error', undefined, 'Active protocol changed')
      if (canIUse('SystemCapability.Communication.NFC.Tag')) {
        const target = new ProtocolTag(),
          family = ecosystemMetadata(active).chipFamily,
          tech = info.technology
        if (family === TagChipFamily.MIFARE_CLASSIC_1K && tech.includes(tag.MIFARE_CLASSIC)) {
          const io = new HarmonyMifareTagIo(info)
          io.guard = config
          target.classic = io
        } else if (
          family === TagChipFamily.NTAG_21X &&
          !tech.includes(tag.MIFARE_CLASSIC) &&
          (tech.includes(tag.MIFARE_ULTRALIGHT) || (tech.includes(tag.NFC_A) && isType2NfcA(info)))
        ) {
          const io = new HarmonyNtagTagIo(info)
          io.guard = config
          target.ntag = io
        } else if (family === TagChipFamily.ISO_15693_NFCV && tech.includes(tag.NFC_V)) {
          const io = new HarmonyNfcVTagIo(info)
          io.guard = config
          target.nfcV = io
        }
        if (config) return await this.registry.write(target, config)
        return await this.registry.inspect(active, target)
      } else return undefined
    } catch (e) {
      const err = failure(e as BusinessError)
      if (config) return new MultiProtocolWriteOutcome('Error', undefined, err.message)
      throw err
    } finally {
      this.busy = false
    }
  }
}
