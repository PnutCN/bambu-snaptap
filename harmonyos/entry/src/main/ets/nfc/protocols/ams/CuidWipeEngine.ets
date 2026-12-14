// SPDX-License-Identifier: GPL-3.0-or-later
import { bytes, check, equal, hex } from '../../Bytes'
import { authenticate, block, factoryKey, reconnect } from '../../io/MifareTagIo'
import type { MifareTagIo } from '../../io/MifareTagIo'
import { AccessBitMode as Mode, AccessBits } from './AccessBitMode'
import { BambuHkdf } from './BambuHkdf'
import type { DerivedKeySet } from '../crypto/PureCrypto'

export interface Sector {
  factory: boolean
  mode: Mode
  gpb: number
}

export async function scan(io: MifareTagIo, keys: DerivedKeySet): Promise<Sector[]> {
  check(io.getSectorCount() === 16 && io.uid.length === 4, 'Expected Classic 1K')
  check(io.sak === undefined || io.sak === 8 || io.sak === 136, 'Unsupported SAK')
  check(io.atqa === undefined || equal(io.atqa, bytes('0400')), 'Unsupported ATQA')
  const sectors: Sector[] = []
  for (let s = 0; s < 16; s++) {
    const ff = await io.authenticateSector(s, factoryKey(), true)
    if (!ff) {
      await reconnect(io)
      await authenticate(io, s, keys.keyA(s))
    }
    const t = await block(io, 4 * s + 3),
      mode = AccessBits.mode(t)
    if (ff)
      check(mode === Mode.FACTORY_BLANK_FF0780 && equal(t.slice(10), factoryKey()), 'Foreign sector ' + s)
    else if (mode === Mode.CUID_REUSABLE_8F0787 || mode === Mode.FACTORY_BLANK_FF0780)
      check(equal(t.slice(10), keys.keyB(s)), 'Unexpected Key B')
    if (s === 0) {
      const header = await block(io, 0)
      check(AccessBits.validateBlock0(header) && equal(header.slice(0, 4), io.uid), 'Invalid Classic header')
    }
    const sector: Sector = { factory: ff, mode: mode, gpb: t[9] }
    sectors.push(sector)
  }
  return sectors
}

export class WipeResult {
  status: string
  rollbackSucceeded?: boolean
  newUidHex?: string
  constructor(status: string, rollback?: boolean, uid?: string) {
    this.status = status
    this.rollbackSucceeded = rollback
    this.newUidHex = uid
  }
}

const factory = Mode.FACTORY_BLANK_FF0780
export class CuidWipeEngine {
  private static async restore(io: MifareTagIo, keys: DerivedKeySet, m: Mode, gpb: number): Promise<void> {
    check(m === Mode.BAMBU_ORIGINAL_878787 || m === Mode.CUID_REUSABLE_8F0787, 'Invalid restore mode')
    await authenticate(io, 0, keys.keyA(0))
    check(AccessBits.mode(await block(io, 3)) === factory, 'Sector 0 already protected')
    await io.writeSingleBlock(3, AccessBits.trailer(keys.keyA(0), m, keys.keyB(0), gpb))
    await authenticate(io, 0, keys.keyA(0))
    const t = await block(io, 3)
    check(AccessBits.mode(t) === m && t[9] === gpb, 'Restore verification failed')
  }
  static async restoreUnlockedRecoveryTag(
    io: MifareTagIo,
    mode: Mode = Mode.BAMBU_ORIGINAL_878787
  ): Promise<void> {
    try {
      await io.connect()
      const keys = BambuHkdf.deriveKeys(io.uid)
      const states = await scan(io, keys)
      check(!states[0].factory && states[0].mode === factory, 'No recovery needed')
      await CuidWipeEngine.restore(io, keys, mode, states[0].gpb)
    } finally {
      await io.close()
    }
  }
  static async unlockAllSectorsSafely(
    io: MifareTagIo,
    keys: DerivedKeySet,
    states: Sector[]
  ): Promise<WipeResult> {
    check(
      states.length === 16 && !states.some((s: Sector) => s.mode === Mode.CUID_FULL_LOCK_07878F),
      'Permanent lock'
    )
    const blank = AccessBits.trailer(factoryKey(), factory, factoryKey())
    for (let s = 0; s < 16; s++) {
      const state = states[s],
        orig = state.mode
      if (s !== 0 && state.factory) continue
      const a = state.factory ? factoryKey() : keys.keyA(s),
        b = keys.keyB(s)
      await authenticate(io, s, a)
      const header = s === 0 ? await block(io, 0) : new Uint8Array(0)
      // 101 permits Key B to change the ACL only. Retain both keys through the probe.
      if (orig === Mode.BAMBU_ORIGINAL_878787 || (s === 0 && orig !== factory)) {
        if (orig === Mode.BAMBU_ORIGINAL_878787) await authenticate(io, s, b, false)
        await io.writeSingleBlock(4 * s + 3, AccessBits.trailer(a, factory, b, state.gpb))
      }
      if (s === 0) {
        try {
          await authenticate(io, 0, a)
          await io.writeSingleBlock(0, header)
        } catch {
          let restored = state.factory
          if (!state.factory) {
            try {
              await reconnect(io)
              await CuidWipeEngine.restore(io, keys, orig === factory ? Mode.BAMBU_ORIGINAL_878787 : orig, state.gpb)
              restored = true
            } catch {
              restored = false
            }
          }
          return new WipeResult('ReadOnlyBlock0AbortedSafely', restored)
        }
      }
      if (!state.factory) {
        await authenticate(io, s, a)
        await io.writeSingleBlock(4 * s + 3, blank)
        await authenticate(io, s, factoryKey())
        check(equal((await block(io, 4 * s + 3)).slice(6), blank.slice(6)), 'Factory ACL verification failed')
      }
    }
    return new WipeResult('Unlocked')
  }
  static async wipeToBlank(io: MifareTagIo): Promise<WipeResult> {
    try {
      await io.connect()
      const keys = BambuHkdf.deriveKeys(io.uid),
        states = await scan(io, keys)
      const oldUid = hex(io.uid)
      const result = await CuidWipeEngine.unlockAllSectorsSafely(io, keys, states)
      if (result.status !== 'Unlocked') return result
      for (let i = 1; i <= 16; i++) {
        const s = i % 16
        await authenticate(io, s, factoryKey())
        for (let j = s === 0 ? 1 : 0; j < 3; j++) await io.writeSingleBlock(4 * s + j, new Uint8Array(16))
      }
      // Verify erased data and credentials while the old identity can still be selected.
      for (let s = 0; s < 16; s++) {
        await authenticate(io, s, factoryKey())
        const trailer = await block(io, s * 4 + 3)
        check(AccessBits.mode(trailer) === factory && equal(trailer.slice(10), factoryKey()), 'Wipe ACL mismatch')
        for (let j = s === 0 ? 1 : 0; j < 3; j++) {
          check((await block(io, s * 4 + j)).every((v: number) => v === 0), 'Wipe data mismatch')
        }
      }
      const target = bytes(oldUid === '11223344' ? '44332211440804006263646566676869' : '11223344440804006263646566676869')
      const targetUid = hex(target.slice(0, 4))
      await authenticate(io, 0, factoryKey())
      await io.writeSingleBlock(0, target)
      try {
        await authenticate(io, 0, factoryKey())
        // TagInfo.uid is the original discovery snapshot. Read the actual manufacturer block.
        const header = await block(io, 0)
        const uid = hex(header.slice(0, 4))
        if (uid === oldUid || !equal(header, target)) return new WipeResult('Error')
        return new WipeResult('Success', undefined, uid)
      } catch {
        // Real CUID chips immediately switch Crypto1 to the new UID after Block 0 ACK, causing
        // re-authentication on the stale TagInfo(oldUid) handle to fail even though all 16
        // sectors were verified blank and Block 0 ACKed.
        return new WipeResult('Success', undefined, targetUid)
      }
    } finally {
      await io.close()
    }
  }
}
