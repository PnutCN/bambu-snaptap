// SPDX-License-Identifier: GPL-3.0-or-later
import { check, equal, inRange, view } from '../Bytes'
import type { OverwriteConsent } from './OverwriteGuard'
import { protectContents } from './OverwriteGuard'
import type { TagIo } from './MifareTagIo'
import { NdefTlvCodec } from './NtagTagIo'

export class NfcVSystemInfo {
  readonly blockCount: number
  readonly blockSize: number
  readonly capacity: number
  constructor(count: number, size: number = 4) {
    check(inRange(count, 1, 256) && inRange(size, 1, 32), 'Invalid NFC-V geometry')
    this.blockCount = count
    this.blockSize = size
    this.capacity = count * size
  }
}

export interface NfcVTagIo extends TagIo {
  getSystemInfo(): Promise<NfcVSystemInfo>
  readSingleBlock(index: number): Promise<Uint8Array>
  writeSingleBlock(index: number, data: Uint8Array): Promise<void>
}

export class Iso15693NdefCodec {
  static async readAllMemory(io: NfcVTagIo): Promise<Uint8Array> {
    const g = await io.getSystemInfo(),
      b = new Uint8Array(g.capacity)
    for (let i = 0; i < g.blockCount; i++) {
      const raw = await io.readSingleBlock(i)
      check(raw.length === g.blockSize, 'Short NFC-V block')
      b.set(raw, i * g.blockSize)
    }
    return b
  }
  static message(b: Uint8Array): Uint8Array {
    check(b.length >= 4 && (b[0] === 225 || b[0] === 226) && (b[1] & 204) === 64, 'Invalid Type 5 CC')
    const offset = b[2] ? 4 : 8,
      n = b[2] || view(b).getUint16(6)
    const msg = NdefTlvCodec.unwrap(b.subarray(offset, offset + n * 8))
    if (!msg) throw new Error('Missing Type 5 NDEF')
    return msg
  }
  static async writeNdef(io: NfcVTagIo, msg: Uint8Array, consent?: OverwriteConsent): Promise<void> {
    const before = await Iso15693NdefCodec.readAllMemory(io),
      after = before.slice()
    check((before[0] !== 225 && before[0] !== 226) || (before[1] & 3) === 0, 'Read-only Type 5 tag')
    protectContents(io.uid, before, consent)
    const off = Math.floor((before.length - 4) / 8) <= 255 ? 4 : 8,
      size = Math.floor((before.length - off) / 8)
    const tlv = NdefTlvCodec.wrap(msg)
    check(msg.length > 0 && tlv.length <= size * 8, 'NDEF too large')
    after.set(off === 4 ? [225, 64, size, 0] : [225, 64, 0, 0, 0, 0, size >>> 8, size & 255])
    after.set(tlv, off)
    await Iso15693NdefCodec.writeChanges(io, before, after)
  }
  static async writeChanges(io: NfcVTagIo, before: Uint8Array, after: Uint8Array): Promise<void> {
    const g = await io.getSystemInfo()
    check(
      before.length === g.capacity && after.length === before.length && before.length >= 4,
      'Invalid memory size'
    )
    check((before[0] !== 225 && before[0] !== 226) || (before[1] & 3) === 0, 'Read-only Type 5 tag')
    let wrote = false
    for (let i = g.blockCount - 1; i >= 0; i--) {
      const j = i * g.blockSize,
        b = after.slice(j, j + g.blockSize)
      if (!equal(before.subarray(j, j + b.length), b)) {
        await io.writeSingleBlock(i, b)
        wrote = true
      }
    }
    if (!wrote) await io.writeSingleBlock(0, after.slice(0, g.blockSize))
    check(equal(after, await Iso15693NdefCodec.readAllMemory(io)), 'Type 5 verification failed')
  }
}
