// SPDX-License-Identifier: GPL-3.0-or-later
import { check, equal, hex } from '../../Bytes'
import type { MifareTagIo } from '../../io/MifareTagIo'
import { authenticate, block, factoryKey, reconnect } from '../../io/MifareTagIo'
import { AccessBits, AccessBitMode as Mode, TagTargetType } from './AccessBitMode'
import { BambuHkdf } from './BambuHkdf'
import { CuidWipeEngine, scan } from './CuidWipeEngine'
import type { Sector } from './CuidWipeEngine'
import type { DerivedKeySet } from '../crypto/PureCrypto'

export interface WriteSession {
  data48: Uint8Array
  tagType: TagTargetType
  accessMode?: Mode
  allowOverwriteUsedCuid?: boolean
  resumeUidHex?: string
}

export enum CuidBlock0SelfTestResult {
  NOT_APPLICABLE = 'NOT_APPLICABLE',
  PASSED_AMS_SAFE = 'PASSED_AMS_SAFE',
  FAILED_LEAKY_CUID_WARNING = 'FAILED_LEAKY_CUID_WARNING',
  INCONCLUSIVE_RF_ERROR = 'INCONCLUSIVE_RF_ERROR'
}

export class AmsWriteOutcome {
  status: string = 'Error'
  detail: string = ''
  uidHex: string = ''
  accessMode: Mode = Mode.BAMBU_ORIGINAL_878787
  selfTest: CuidBlock0SelfTestResult = CuidBlock0SelfTestResult.NOT_APPLICABLE
  recoveredFromTear: boolean = false
  rollbackSucceeded?: boolean
  phase: string = 'Precheck'
  completedUnits: number = 0
  updatedSession?: WriteSession
}

async function readSector(io: MifareTagIo, s: number): Promise<Uint8Array> {
  const data = new Uint8Array(48)
  for (let j = 0; j < 3; j++) data.set(await block(io, 4 * s + j), 16 * j)
  return data
}

async function selfTest(
  io: MifareTagIo,
  header: Uint8Array,
  keys: DerivedKeySet,
  mode: Mode
): Promise<CuidBlock0SelfTestResult> {
  try {
    for (let i = 0; i < 2; i++) {
      if (!(await io.authenticateSector(0, i === 0 ? keys.keyA(0) : keys.keyB(0), i === 0))) {
        if (i === 1 && mode === Mode.CUID_REUSABLE_8F0787) {
          await reconnect(io)
          break
        }
        return CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR
      }
      try {
        await io.writeSingleBlock(0, header)
        return CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING
      } catch {
        await reconnect(io)
      }
    }
    await authenticate(io, 0, keys.keyA(0))
    check(equal(header, await block(io, 0)), 'Lost tag')
    return CuidBlock0SelfTestResult.PASSED_AMS_SAFE
  } catch {
    return CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR
  }
}

export class AmsWriteEngine {
  static async inspect(io: MifareTagIo, modes?: (Mode | undefined)[]): Promise<Uint8Array> {
    try {
      await io.connect()
      const keys = BambuHkdf.deriveKeys(io.uid),
        data = new Uint8Array(768)
      check(io.getSectorCount() === 16, 'Expected Classic 1K')
      for (let s = 0; s < 16; s++) {
        await authenticate(io, s, keys.keyA(s))
        data.set(await readSector(io, s), s * 48)
        if (modes) {
          const t = await block(io, 4 * s + 3)
          modes.push(AccessBits.decode(t[6], t[7], t[8]).knownMode)
        }
      }
      check(equal(data.slice(0, 4), io.uid) && AccessBits.validateBlock0(data.slice(0, 16)), 'UID mismatch')
      return data
    } finally {
      await io.close()
    }
  }
  static async executeWrite(io: MifareTagIo, session: WriteSession): Promise<AmsWriteOutcome> {
    const result = new AmsWriteOutcome()
    const data = session.data48.slice(),
      header = data.slice(0, 16)
    const mode =
      session.tagType === TagTargetType.FUID
        ? Mode.BAMBU_ORIGINAL_878787
        : !session.accessMode || session.accessMode === Mode.FACTORY_BLANK_FF0780
          ? Mode.CUID_REUSABLE_8F0787
          : session.accessMode
    result.accessMode = mode
    const oldUid = hex(io.uid)
    result.uidHex = hex(data.slice(0, 4))
    let uidWritten = false
    try {
      check(data.length === 768 && AccessBits.validateBlock0(header), 'Invalid Block 0 or Data48 size')
      const keys = BambuHkdf.deriveKeys(data.slice(0, 4)),
        trailers: Uint8Array[] = []
      for (let s = 0; s < 16; s++) trailers.push(AccessBits.trailer(keys.keyA(s), mode, keys.keyB(s)))
      await io.connect()
      check(!session.resumeUidHex || session.resumeUidHex === oldUid, 'Different tag on resume')
      const current = BambuHkdf.deriveKeys(io.uid)
      let states = await scan(io, current)
      const used = states.filter((s: Sector) => !s.factory)
      result.recoveredFromTear = session.resumeUidHex !== undefined
      if (used.length) {
        let same = oldUid === result.uidHex && used.every((s: Sector) => s.mode === mode && s.gpb === 105)
        for (let s = 0; s < 16 && same; s++) {
          if (states[s].factory) continue
          await authenticate(io, s, keys.keyA(s))
          same = equal(await readSector(io, s), data.slice(s * 48, s * 48 + 48))
        }
        if (!same) {
          check(!states.some((s: Sector) => s.mode === Mode.CUID_FULL_LOCK_07878F), 'Permanent lock')
          check(
            !session.resumeUidHex && !(used.length < 16 && oldUid === result.uidHex),
            'Tear resume data mismatch'
          )
          if (!session.allowOverwriteUsedCuid || session.tagType !== TagTargetType.CUID) {
            result.status = 'RequiresOverwriteConfirmation'
            return result
          }
          const unlock = await CuidWipeEngine.unlockAllSectorsSafely(io, current, states)
          if (unlock.status !== 'Unlocked') {
            result.status = unlock.status
            result.rollbackSucceeded = unlock.rollbackSucceeded
            return result
          }
          states = await scan(io, current)
          check(
            states.every((s: Sector) => s.factory),
            'Incomplete unlock'
          )
        } else result.recoveredFromTear = true
      }
      await authenticate(io, 0, states[0].factory ? factoryKey() : keys.keyA(0))
      uidWritten = equal(header, await block(io, 0))
      result.phase = 'WritingData'
      for (let i = 1; i <= 16; i++) {
        const s = i % 16
        if (!states[s].factory) continue
        await authenticate(io, s, factoryKey())
        for (let j = s === 0 ? 1 : 0; j < 3; j++) {
          const start = 48 * s + 16 * j
          await io.writeSingleBlock(s * 4 + j, data.slice(start, start + 16))
          result.completedUnits++
        }
        // A torn data write must not consume the one-time UID programming opportunity.
        const written = await readSector(io, s),
          skip = s === 0 ? 16 : 0
        if (!equal(written.subarray(skip), data.subarray(48 * s + skip, 48 * s + 48))) {
          result.detail = 'Data mismatch before UID ' + s
          return result
        }
      }
      if (!uidWritten) {
        result.phase = 'WritingBlock0'
        await authenticate(io, 0, factoryKey())
        try {
          await io.writeSingleBlock(0, header)
        } catch {
          try {
            await io.close()
            await io.connect()
            await authenticate(io, 0, factoryKey())
            if (!equal(header, await block(io, 0))) {
              result.detail = 'Read-only Block 0'
              return result
            }
          } catch {
            /* Re-select with the target UID on the next tap. */
          }
          uidWritten = true
          throw new Error('Retap after UID change')
        }
        uidWritten = true
      }
      result.phase = 'LockingTrailers'
      result.completedUnits = 0
      if (states[0].factory) {
        await authenticate(io, 0, factoryKey())
        if (!equal(await block(io, 0), header)) {
          result.detail = 'Block 0 readback mismatch'
          return result
        }
      }
      for (let i = 1; i <= 16; i++) {
        const s = i % 16
        if (!states[s].factory) continue
        await authenticate(io, s, factoryKey())
        await io.writeSingleBlock(s * 4 + 3, trailers[s])
        result.completedUnits++
      }
      result.phase = 'Verifying'
      result.completedUnits = 0
      for (let s = 0; s < 16; s++) {
        await authenticate(io, s, keys.keyA(s))
        const raw = await readSector(io, s),
          t = await block(io, 4 * s + 3)
        if (!equal(raw, data.slice(s * 48, s * 48 + 48)) || AccessBits.mode(t) !== mode || t[9] !== 105) {
          result.detail = 'Readback mismatch ' + s
          return result
        }
        if (mode === Mode.CUID_REUSABLE_8F0787) {
          if (!equal(t.slice(10), keys.keyB(s))) {
            result.detail = 'Key B mismatch ' + s
            return result
          }
        } else await authenticate(io, s, keys.keyB(s), false)
        result.completedUnits++
      }
      if (session.tagType === TagTargetType.CUID) result.selfTest = await selfTest(io, header, keys, mode)
      result.status = 'Success'
      result.phase = 'Completed'
    } catch (e) {
      result.detail = (e as Error).message
      if (result.phase !== 'Precheck') {
        result.status =
          uidWritten &&
          (result.phase === 'WritingBlock0' ||
            (result.phase === 'LockingTrailers' && result.completedUnits === 0))
            ? 'PendingReTapFinish'
            : 'TearInterrupted'
        const next: WriteSession = {
          data48: data,
          tagType: session.tagType,
          accessMode: mode,
          resumeUidHex: uidWritten ? result.uidHex : oldUid
        }
        result.updatedSession = next
      }
    } finally {
      await io.close()
    }
    return result
  }
}
