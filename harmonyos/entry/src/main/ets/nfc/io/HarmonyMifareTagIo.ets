// SPDX-License-Identifier: GPL-3.0-or-later
import { tag } from '@kit.ConnectivityKit'
import type { BusinessError } from '@kit.BasicServicesKit'
import { check, inRange } from '../Bytes'
import { HarmonySession, failure } from './HarmonySession'
import type { MifareTagIo } from './MifareTagIo'

export class HarmonyMifareTagIo extends HarmonySession implements MifareTagIo {
  readonly sak?: number
  readonly atqa?: Uint8Array
  private classic: tag.MifareClassicTag
  constructor(info: tag.TagInfo) {
    super(info, tag.getMifareClassic(info))
    this.classic = this.session as tag.MifareClassicTag
    if (info.technology.includes(tag.NFC_A)) {
      const a = tag.getNfcA(info)
      this.sak = a.getSak() & 255
      this.atqa = new Uint8Array(a.getAtqa())
    }
  }
  getSectorCount(): number {
    try {
      return this.classic.getSectorCount()
    } catch (e) {
      throw failure(e as BusinessError)
    }
  }
  async authenticateSector(sector: number, key6: Uint8Array, isKeyA: boolean): Promise<boolean> {
    check(inRange(sector, 0, 15) && key6.length === 6, 'Invalid Classic authentication arguments')
    try {
      await this.classic.authenticateSector(sector, Array.from(key6), isKeyA)
      return true
    } catch (e) {
      const err = e as BusinessError
      if (err.code === 3100204) return false
      throw failure(err)
    }
  }
  async readSingleBlock(block: number): Promise<Uint8Array> {
    check(inRange(block, 0, 63), 'Invalid block')
    try {
      return new Uint8Array(await this.classic.readSingleBlock(block))
    } catch (e) {
      throw failure(e as BusinessError)
    }
  }
  async writeSingleBlock(block: number, data16: Uint8Array): Promise<void> {
    check(inRange(block, 0, 63) && data16.length === 16, 'Invalid Classic write')
    try {
      await this.classic.writeSingleBlock(block, Array.from(data16))
    } catch (e) {
      throw failure(e as BusinessError)
    }
  }
}
