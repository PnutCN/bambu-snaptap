// SPDX-License-Identifier: GPL-3.0-or-later
import { tag } from '@kit.ConnectivityKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import { check, inRange } from '../Bytes'
import { HarmonySession, failure } from './HarmonySession'
import type { MifareTagIo } from './MifareTagIo'

function openSession(info: tag.TagInfo): tag.MifareClassicTag {
  if (canIUse('SystemCapability.Communication.NFC.Tag')) {
    try {
      return tag.getMifareClassic(info)
    } catch (error) {
      throw failure(error as BusinessError)
    }
  }
  throw new Error('NFC unavailable')
}

export class HarmonyMifareTagIo extends HarmonySession implements MifareTagIo {
  readonly sak?: number
  readonly atqa?: Uint8Array
  private classic: tag.MifareClassicTag
  constructor(info: tag.TagInfo) {
    super(info, openSession(info))
    this.classic = this.session as tag.MifareClassicTag
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      if (info.technology.includes(tag.NFC_A)) {
        const a = tag.getNfcA(info)
        this.sak = a.getSak() & 255
        this.atqa = new Uint8Array(a.getAtqa())
      }
    } else throw new Error('NFC unavailable')
  }
  getSectorCount(): number {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      try {
        return this.classic.getSectorCount()
      } catch (e) {
        throw failure(e as BusinessError)
      }
    } else throw new Error('NFC unavailable')
  }
  async authenticateSector(sector: number, key6: Uint8Array, isKeyA: boolean): Promise<boolean> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      check(inRange(sector, 0, 15) && key6.length === 6, 'Invalid Classic authentication arguments')
      try {
        this.assertCurrent()
        await this.classic.authenticateSector(sector, Array.from(key6), isKeyA)
        this.assertCurrent()
        return true
      } catch (e) {
        const err = e as BusinessError
        if (err.code === 3100204) return false
        throw failure(err)
      }
    } else throw new Error('NFC unavailable')
  }
  async readSingleBlock(block: number): Promise<Uint8Array> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      check(inRange(block, 0, 63), 'Invalid block')
      try {
        this.assertCurrent()
        const data = await this.classic.readSingleBlock(block)
        this.assertCurrent()
        return new Uint8Array(data)
      } catch (e) {
        throw failure(e as BusinessError)
      }
    } else throw new Error('NFC unavailable')
  }
  async writeSingleBlock(block: number, data16: Uint8Array): Promise<void> {
    if (canIUse('SystemCapability.Communication.NFC.Tag')) {
      check(inRange(block, 0, 63) && data16.length === 16, 'Invalid Classic write')
      if (this.guard) {
        await this.prepareMutation()
        this.guard.commitRf?.()
      }
      try {
        await this.classic.writeSingleBlock(block, Array.from(data16))
      } catch (e) {
        throw failure(e as BusinessError)
      }
    } else throw new Error('NFC unavailable')
  }
}
