// SPDX-License-Identifier: GPL-3.0-or-later
import { bytes, check, equal, hex, utf8 } from '../../Bytes'
import { authenticate, block, factoryKey, reconnect } from '../../io/MifareTagIo'
import type { MifareTagIo } from '../../io/MifareTagIo'
import { AccessBitMode as Mode, AccessBits } from './AccessBitMode'
import { BambuHkdf } from './BambuHkdf'
import { sha256 } from '../crypto/PureCrypto'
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
  detail?: string
  rollbackSucceeded?: boolean
  newUidHex?: string
  originalAccessMode?: Mode
  originalGpb?: number
  expectedBlock0Hex?: string
  oldUidHex?: string
  constructor(status: string, rollback?: boolean, uid?: string) {
    this.status = status
    this.rollbackSucceeded = rollback
    this.newUidHex = uid
  }
}

export interface Sector0UnlockIntent {
  uidHex: string
  originalAccessMode: Mode
  originalGpb: number
  alreadyUnlocked: boolean
}

export interface WipeOptions {
  targetUidHex?: string
  excludedUids?: Set<string>
  beforeSector0Unlock?: (intent: Sector0UnlockIntent) => Promise<void>
  onSector0LockReleased?: (uidHex: string) => Promise<void>
  beforeBlock0Write?: (expectedUidHex: string, expectedBlock0Hex: string) => Promise<void>
}

let blankUidSeq: number = 0
const BLANK_MFG_SUFFIX: Uint8Array = bytes('0804006263646566676869')
const RESERVED_BLANK_UIDS: string[] = ['00000000', 'FFFFFFFF', '11223344', '44332211', '55667788']

const factory = Mode.FACTORY_BLANK_FF0780
export class CuidWipeEngine {
  static buildBlankBlock0(uid4: Uint8Array): Uint8Array {
    check(uid4.length === 4, 'Expected 4-byte UID')
    const out = new Uint8Array(16)
    out.set(uid4, 0)
    out[4] = (uid4[0] ^ uid4[1] ^ uid4[2] ^ uid4[3]) & 0xff
    out.set(BLANK_MFG_SUFFIX, 5)
    check(AccessBits.validateBlock0(out), 'Invalid blank Block 0')
    return out
  }
  static generateUniqueBlankUid(excludedUids?: Set<string>, salt: string = ''): Uint8Array {
    for (let attempt = 0; attempt < 1024; attempt++) {
      const seed = Date.now().toString(16) + ':' + (++blankUidSeq).toString(16) + ':' +
        Math.random().toString(16) + ':' + Math.random().toString(16) + ':' + attempt + ':' + salt
      const digest = sha256(utf8(seed))
      const uid4 = digest.slice(0, 4)
      const uidHex = hex(uid4)
      if (RESERVED_BLANK_UIDS.includes(uidHex)) continue
      if (excludedUids && excludedUids.has(uidHex)) continue
      return uid4
    }
    throw new Error('Unable to generate unique blank UID')
  }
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
    mode: Mode = Mode.BAMBU_ORIGINAL_878787,
    expectedGpb?: number,
    allowFactoryKeyRestore: boolean = false
  ): Promise<void> {
    try {
      await io.connect()
      const keys = BambuHkdf.deriveKeys(io.uid)
      const states = await scan(io, keys)
      const factorySector0WithDerivedRest = allowFactoryKeyRestore &&
        states[0].factory && states[0].mode === factory &&
        states.slice(1).some((s: Sector): boolean => !s.factory)
      check(
        (!states[0].factory && states[0].mode === factory) || factorySector0WithDerivedRest,
        'No recovery needed'
      )
      const gpb = expectedGpb ?? states[0].gpb
      if (factorySector0WithDerivedRest) {
        check(mode === Mode.BAMBU_ORIGINAL_878787 || mode === Mode.CUID_REUSABLE_8F0787, 'Invalid restore mode')
        await authenticate(io, 0, factoryKey())
        check(AccessBits.mode(await block(io, 3)) === factory, 'Sector 0 already protected')
        await io.writeSingleBlock(3, AccessBits.trailer(keys.keyA(0), mode, keys.keyB(0), gpb))
        await reconnect(io)
        await authenticate(io, 0, keys.keyA(0))
        const t = await block(io, 3)
        check(AccessBits.mode(t) === mode && t[9] === gpb, 'Restore verification failed')
      } else {
        await CuidWipeEngine.restore(io, keys, mode, gpb)
      }
    } finally {
      await io.close()
    }
  }
  static async verifyWipedBlank(
    io: MifareTagIo,
    expectedBlock0Hex: string,
    oldUidHex?: string
  ): Promise<'Verified' | 'StillOldUid' | 'Mismatch'> {
    try {
      await io.connect()
      if (io.getSectorCount() !== 16 || io.uid.length !== 4) return 'Mismatch'
      const physicalUid = hex(io.uid)
      if (oldUidHex && physicalUid === oldUidHex) return 'StillOldUid'
      if (physicalUid !== expectedBlock0Hex.slice(0, 8)) return 'Mismatch'
      for (let s = 0; s < 16; s++) {
        if (!(await io.authenticateSector(s, factoryKey(), true))) return 'Mismatch'
        const trailer = await block(io, s * 4 + 3)
        if (AccessBits.mode(trailer) !== factory || !equal(trailer.slice(10), factoryKey())) return 'Mismatch'
        if (s === 0) {
          const header = await block(io, 0)
          if (hex(header) !== expectedBlock0Hex) return 'Mismatch'
        }
        for (let j = s === 0 ? 1 : 0; j < 3; j++) {
          if (!(await block(io, s * 4 + j)).every((v: number) => v === 0)) return 'Mismatch'
        }
      }
      return 'Verified'
    } catch {
      return 'Mismatch'
    } finally {
      await io.close()
    }
  }
  static async unlockAllSectorsSafely(
    io: MifareTagIo,
    keys: DerivedKeySet,
    states: Sector[],
    beforeSector0Unlock?: (intent: Sector0UnlockIntent) => Promise<void>,
    onSector0LockReleased?: (uidHex: string) => Promise<void>
  ): Promise<WipeResult> {
    check(
      states.length === 16 && !states.some((s: Sector) => s.mode === Mode.CUID_FULL_LOCK_07878F),
      'Permanent lock'
    )
    const uidHex = hex(io.uid)
    const blank = AccessBits.trailer(factoryKey(), factory, factoryKey())
    for (let s = 0; s < 16; s++) {
      const state = states[s],
        orig = state.mode
      if (s !== 0 && state.factory) continue
      const a = state.factory ? factoryKey() : keys.keyA(s),
        b = keys.keyB(s)
      await authenticate(io, s, a)
      const header = s === 0 ? await block(io, 0) : new Uint8Array(0)
      if (s === 0 && !state.factory && beforeSector0Unlock) {
        const restoreMode = orig === factory ? Mode.BAMBU_ORIGINAL_878787 : orig
        try {
          await beforeSector0Unlock({
            uidHex: uidHex,
            originalAccessMode: restoreMode,
            originalGpb: state.gpb,
            alreadyUnlocked: orig === factory
          })
        } catch (e) {
          const aborted = new WipeResult('PreUnlockPersistenceFailed')
          aborted.detail = (e as Error).message
          return aborted
        }
      }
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
          const origRestoreMode = orig === factory ? Mode.BAMBU_ORIGINAL_878787 : orig
          let restored = state.factory
          if (!state.factory) {
            try {
              await reconnect(io)
              await CuidWipeEngine.restore(io, keys, origRestoreMode, state.gpb)
              restored = true
            } catch {
              restored = false
            }
          }
          if (restored) {
            if (!state.factory && onSector0LockReleased) {
              try {
                await onSector0LockReleased(uidHex)
              } catch {
                // Best-effort cleanup of pre-unlock intent after verified Sector 0 restore.
              }
            }
            return new WipeResult('ReadOnlyBlock0AbortedSafely', true)
          }
          const failed = new WipeResult('ReadOnlyBlock0RollbackFailed', false)
          failed.originalAccessMode = origRestoreMode
          failed.originalGpb = state.gpb
          return failed
        }
      }
      if (!state.factory) {
        await authenticate(io, s, a)
        await io.writeSingleBlock(4 * s + 3, blank)
        await authenticate(io, s, factoryKey())
        check(equal((await block(io, 4 * s + 3)).slice(6), blank.slice(6)), 'Factory ACL verification failed')
        if (s === 0 && onSector0LockReleased) {
          try {
            await onSector0LockReleased(uidHex)
          } catch {
            // Best-effort cleanup once Sector 0 has moved to factory keys.
          }
        }
      }
    }
    return new WipeResult('Unlocked')
  }
  static async wipeToBlank(io: MifareTagIo, options?: WipeOptions): Promise<WipeResult> {
    try {
      await io.connect()
      const keys = BambuHkdf.deriveKeys(io.uid),
        states = await scan(io, keys)
      const oldUid = hex(io.uid)
      const result = await CuidWipeEngine.unlockAllSectorsSafely(
        io, keys, states, options?.beforeSector0Unlock, options?.onSector0LockReleased)
      if (result.status !== 'Unlocked') {
        if (result.status === 'PreUnlockPersistenceFailed') {
          const aborted = new WipeResult('Error')
          aborted.detail = result.detail || 'Sector 0 recovery journal unavailable'
          return aborted
        }
        return result
      }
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
      const excluded = new Set<string>(options?.excludedUids ? Array.from(options.excludedUids) : [])
      excluded.add(oldUid)
      const targetUidBytes = options?.targetUidHex ? bytes(options.targetUidHex) :
        CuidWipeEngine.generateUniqueBlankUid(excluded, oldUid)
      const target = CuidWipeEngine.buildBlankBlock0(targetUidBytes)
      const targetUid = hex(targetUidBytes)
      const targetHex = hex(target)
      check(targetUid !== oldUid, 'Blank UID must differ from original UID')
      if (options?.beforeBlock0Write) {
        await options.beforeBlock0Write(targetUid, targetHex)
      }
      await authenticate(io, 0, factoryKey())
      await io.writeSingleBlock(0, target)
      try {
        await authenticate(io, 0, factoryKey())
        // TagInfo.uid is the original discovery snapshot. Read the actual manufacturer block.
        const header = await block(io, 0)
        const uid = hex(header.slice(0, 4))
        if (uid === oldUid || !equal(header, target)) return new WipeResult('Error')
        const ok = new WipeResult('Success', undefined, uid)
        ok.expectedBlock0Hex = targetHex
        ok.oldUidHex = oldUid
        return ok
      } catch {
        // Real CUID chips may switch Crypto1 to the new UID immediately after Block 0 ACK,
        // OR RF may have dropped without committing Block 0. Never assume UID switched
        // without verifying on a fresh discovery retap.
        const pending = new WipeResult('WipeVerificationPending', undefined, targetUid)
        pending.expectedBlock0Hex = targetHex
        pending.oldUidHex = oldUid
        return pending
      }
    } finally {
      await io.close()
    }
  }
}
