// SPDX-License-Identifier: GPL-3.0-or-later
import { tag } from '@kit.ConnectivityKit'
import { check, equal, inRange, join } from '../Bytes'
import type { BusinessError } from '@kit.BasicServicesKit'
import { HarmonySession, failure } from './HarmonySession'
import { NfcVSystemInfo } from './NfcVTagIo'
import type { NfcVTagIo } from './NfcVTagIo'

function openSession(info: tag.TagInfo): tag.NfcVTag {
  if (canIUse('SystemCapability.Communication.NFC.Tag')) {
    try {
      return tag.getNfcV(info)
    } catch (error) {
      throw failure(error as BusinessError)
    }
  }
  throw new Error('NFC unavailable')
}

export class HarmonyNfcVTagIo extends HarmonySession implements NfcVTagIo {
  private flags: number = 34
  private writeFlags: number = 0
  private unaddressedRead: boolean = false
  private geometry?: NfcVSystemInfo
  constructor(info: tag.TagInfo) {
    super(info, openSession(info))
    check(this.uid.length === 8, 'Expected ISO 15693 UID')
  }
  async connect(): Promise<void> {
    await super.connect()
    this.flags = 34
    this.writeFlags = 0
    this.unaddressedRead = false
    this.geometry = undefined
  }
  private async request(cmd: number, args: Uint8Array = new Uint8Array(0), flags: number = this.flags): Promise<Uint8Array> {
    const address = flags & 32 ? this.uid : new Uint8Array(0)
    const r = await this.exchange(join([new Uint8Array([flags, cmd]), address, args]))
    check(r.length > 0 && !(r[0] & 1), 'ISO 15693 command ' + cmd + ' failed ' + r[1])
    return r.slice(1)
  }
  async getSystemInfo(): Promise<NfcVSystemInfo> {
    if (this.geometry) return this.geometry
    const modes: number[] = [34, 32, 2, 0]
    for (const mode of modes) {
      this.flags = mode
      let b: Uint8Array
      try {
        b = await this.request(43)
      } catch {
        continue
      }
      if (b.length < 9) continue
      check(equal(b.slice(1, 9), this.uid), 'Unexpected ISO 15693 UID')
      const offset = 9 + (b[0] & 1) + ((b[0] >> 1) & 1)
      if (b[0] & 4 && b.length >= offset + 2) {
        this.geometry = new NfcVSystemInfo(b[offset] + 1, (b[offset + 1] & 31) + 1)
        return this.geometry
      }
    }
    for (const mode of modes) {
      this.flags = mode
      let cc: Uint8Array
      try {
        cc = await this.request(32, new Uint8Array([0]))
      } catch {
        continue
      }
      check(cc.length >= 4 && cc[0] === 225 && cc[2] > 0, 'Missing Type 5 geometry')
      const data = cc[2] * 8
      let count = Math.floor(data / cc.length)
      const end = Math.ceil((data + 4) / cc.length)
      if (end <= 256) {
        try {
          if ((await this.request(32, new Uint8Array([end - 1]))).length === cc.length) count = end
        } catch {
          /* Some CC sizes include the CC itself. */
        }
      }
      this.geometry = new NfcVSystemInfo(count, cc.length)
      return this.geometry
    }
    throw new Error('Cannot determine ISO 15693 capacity')
  }
  async readSingleBlock(index: number): Promise<Uint8Array> {
    const g = await this.getSystemInfo()
    check(inRange(index, 0, g.blockCount - 1), 'Invalid block')
    this.writeFlags = 0
    // System info and block reads can support different modes. Once any block
    // was read without a UID the entire snapshot is unsuitable for modification.
    const modes: number[] = this.unaddressedRead ? [this.flags, 34, 32, 2, 0] : [this.flags === 32 ? 32 : 34, 34, 32, 2, 0]
    for (let i = 0; i < modes.length; i++) {
      if (modes.indexOf(modes[i]) !== i) continue
      this.flags = modes[i]
      try {
        const b = await this.request(32, new Uint8Array([index]))
        if (b.length === g.blockSize) {
          if (!(this.flags & 32)) this.unaddressedRead = true
          if (!this.unaddressedRead) this.writeFlags = this.flags
          return b
        }
      } catch {
        /* A reader may support different rates for system info and block reads. */
      }
    }
    throw new Error('Cannot read ISO 15693 block ' + index)
  }
  async writeSingleBlock(index: number, data: Uint8Array): Promise<void> {
    const g = await this.getSystemInfo()
    check(inRange(index, 0, g.blockCount - 1) && data.length === g.blockSize, 'Invalid ISO 15693 write')
    check(this.writeFlags === 34 || this.writeFlags === 32, 'Addressed read required for ISO 15693 write')
    if (this.guard) {
      await this.prepareMutation()
      this.guard.commitRf?.()
    }
    await this.request(33, join([new Uint8Array([index]), data]), this.writeFlags)
  }
}
