// SPDX-License-Identifier: GPL-3.0-or-later
import { tag } from '@kit.ConnectivityKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import { check, inRange, join } from '../Bytes'
import { HarmonySession, failure } from './HarmonySession'
import type { NtagTagIo } from './NtagTagIo'
import { fromCapabilityContainer, fromVersion, NtagChipType } from './NtagTagIo'

function openSession(info: tag.TagInfo): tag.TagSession {
  if (canIUse('SystemCapability.Communication.NFC.Tag')) {
    try {
      return info.technology.includes(tag.MIFARE_ULTRALIGHT) ? tag.getMifareUltralight(info) : tag.getNfcA(info)
    } catch (error) {
      throw failure(error as BusinessError)
    }
  }
  throw new Error('NFC unavailable')
}

export class HarmonyNtagTagIo extends HarmonySession implements NtagTagIo {
  private ultra?: tag.MifareUltralightTag
  private info: tag.TagInfo
  constructor(info: tag.TagInfo) {
    super(info, openSession(info))
    this.info = info
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      if (info.technology.includes(tag.MIFARE_ULTRALIGHT)) this.ultra = this.session as tag.MifareUltralightTag
      else check((this.session as tag.NfcATag).getSak() === 0, 'Expected Type 2 NFC-A')
    } else throw new Error('NFC unavailable')
  }
  async detectChipType(): Promise<NtagChipType> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      const cc = fromCapabilityContainer(await this.readMultiplePages(3))
      if (cc !== NtagChipType.UNKNOWN) return cc
      if (!this.ultra) {
        try {
          return fromVersion(await this.exchange(new Uint8Array([96])))
        } catch {
          try {
            await this.close()
            await this.connect()
          } catch {
            // Best-effort RF recovery after unsupported GET_VERSION on legacy Ultralight.
          }
          return NtagChipType.UNKNOWN
        }
      }
      if (!this.info.technology.includes(tag.NFC_A)) return NtagChipType.UNKNOWN
      await this.close()
      let a: tag.NfcATag
      try {
        a = tag.getNfcA(this.info)
      } catch {
        await this.connect()
        return NtagChipType.UNKNOWN
      }
      try {
        a.connect()
        return fromVersion(new Uint8Array(await a.transmit([96])))
      } catch {
        return NtagChipType.UNKNOWN
      } finally {
        try {
          a.resetConnection()
        } catch {
          // Ignore reset failure if card already halted on unsupported GET_VERSION.
        }
        await this.connect()
      }
    } else throw new Error('NFC unavailable')
  }
  async readMultiplePages(page: number): Promise<Uint8Array> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      check(inRange(page, 0, 255), 'Invalid page')
      if (!this.ultra) return this.exchange(new Uint8Array([48, page]))
      try {
        this.assertCurrent()
        const data = await this.ultra.readMultiplePages(page)
        this.assertCurrent()
        return new Uint8Array(data)
      } catch (e) {
        throw failure(e as BusinessError)
      }
    } else throw new Error('NFC unavailable')
  }
  async writeSinglePage(page: number, data: Uint8Array): Promise<void> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      check(inRange(page, 4, 225) && data.length === 4, 'Invalid NTAG write')
      if (this.guard) {
        await this.prepareMutation()
        this.guard.commitRf?.()
      }
      if (!this.ultra) {
        const ack = await this.exchange(join([new Uint8Array([162, page]), data]))
        check(ack.length === 1 && ack[0] === 10, 'NTAG write rejected')
        return
      }
      try {
        await this.ultra.writeSinglePage(page, Array.from(data))
      } catch (e) {
        throw failure(e as BusinessError)
      }
    } else throw new Error('NFC unavailable')
  }
}
