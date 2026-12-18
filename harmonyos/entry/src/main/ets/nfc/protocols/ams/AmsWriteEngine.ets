// SPDX-License-Identifier: GPL-3.0-or-later
import { bytes, check, equal, hex } from '../../Bytes'
import type { MifareTagIo } from '../../io/MifareTagIo'
import { authenticate, block, factoryKey, reconnect } from '../../io/MifareTagIo'
import { AccessBits, AccessBitMode as Mode, TagTargetType } from './AccessBitMode'
import { BambuHkdf } from './BambuHkdf'
import { CuidWipeEngine, scan } from './CuidWipeEngine'
import type { Sector, Sector0UnlockIntent } from './CuidWipeEngine'
import { sha256 } from '../crypto/PureCrypto'
import type { DerivedKeySet } from '../crypto/PureCrypto'

export interface WriteSession {
  data48: Uint8Array
  tagType: TagTargetType
  accessMode?: Mode
  allowOverwriteUsedCuid?: boolean
  expectedDigest?: string
  beforeWrite?: (sourceBlockDigests?: string[]) => Promise<void>
  beforeSector0Unlock?: (intent: Sector0UnlockIntent) => Promise<void>
  onSector0LockReleased?: (uidHex: string) => Promise<void>
  isCurrent?: () => boolean
  resumeUidHex?: string
  resumeUidCandidates?: string[]
  overwriteSourceBlockDigests?: string[]
}

export function blockDigests(data768: Uint8Array): string[] {
  const out: string[] = []
  for (let i = 0; i < 48; i++) {
    out.push(hex(sha256(data768.subarray(i * 16, i * 16 + 16))).slice(0, 32))
  }
  return out
}

export function encodeReadableBlocksMask(flags: boolean[]): string {
  const mask = new Uint8Array(6)
  for (let i = 0; i < 48 && i < flags.length; i++) {
    if (flags[i]) mask[i >> 3] |= 1 << (i & 7)
  }
  return hex(mask)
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
  originalAccessMode?: Mode
  originalGpb?: number
  phase: string = 'Precheck'
  completedUnits: number = 0
  updatedSession?: WriteSession
  digest?: string
  uidUnchangedReadOnlyBlock0: boolean = false
}

interface SelfTestOutcome {
  result: CuidBlock0SelfTestResult
  needsRetapAfterUidChange: boolean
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
  mode: Mode,
  uidChanged: boolean
): Promise<SelfTestOutcome> {
  let reconnected = false
  try {
    for (let i = 0; i < 2; i++) {
      if (!(await io.authenticateSector(0, i === 0 ? keys.keyA(0) : keys.keyB(0), i === 0))) {
        if (i === 1 && mode === Mode.CUID_REUSABLE_8F0787) {
          reconnected = true
          await reconnect(io)
          break
        }
        return {
          result: CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR,
          needsRetapAfterUidChange: uidChanged && reconnected
        }
      }
      try {
        await io.writeSingleBlock(0, header)
        return {
          result: CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING,
          needsRetapAfterUidChange: false
        }
      } catch {
        reconnected = true
        await reconnect(io)
      }
    }
    await authenticate(io, 0, keys.keyA(0))
    check(equal(header, await block(io, 0)), 'Lost tag')
    return {
      result: CuidBlock0SelfTestResult.PASSED_AMS_SAFE,
      needsRetapAfterUidChange: false
    }
  } catch {
    return {
      result: CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR,
      needsRetapAfterUidChange: uidChanged && reconnected
    }
  }
}

function matchesResumeUid(session: WriteSession, physicalUid: string): boolean {
  if (session.resumeUidCandidates && session.resumeUidCandidates.length > 0) {
    return session.resumeUidCandidates.includes(physicalUid)
  }
  return !session.resumeUidHex || session.resumeUidHex === physicalUid
}

export class AmsWriteEngine {
  static async inspect(
    io: MifareTagIo,
    modes?: (Mode | undefined)[],
    factory?: boolean[],
    readableBlocks?: boolean[],
    aclUnknownSectors?: number[]
  ): Promise<Uint8Array> {
    try {
      await io.connect()
      check(io.getSectorCount() === 16 && io.uid.length === 4, 'Expected Classic 1K')
      check(io.sak === undefined || io.sak === 8 || io.sak === 136, 'Unsupported SAK')
      check(io.atqa === undefined || equal(io.atqa, bytes('0400')), 'Unsupported ATQA')
      const keys = BambuHkdf.deriveKeys(io.uid),
        data = new Uint8Array(768)
      let readableCount = 0
      let derivedCount = 0
      let block0Readable = false
      for (let s = 0; s < 16; s++) {
        let ff = false
        let derived = false
        try {
          ff = await io.authenticateSector(s, factoryKey(), true)
          if (!ff) {
            await reconnect(io)
            derived = await io.authenticateSector(s, keys.keyA(s), true)
          }
        } catch (e) {
          const err = e as Error
          if (err.message === 'Cancelled') throw err
          await reconnect(io)
          modes?.push(undefined)
          factory?.push(false)
          readableBlocks?.push(false, false, false)
          continue
        }
        if (!ff && !derived) {
          modes?.push(undefined)
          factory?.push(false)
          readableBlocks?.push(false, false, false)
          if (s < 15) await reconnect(io)
          continue
        }
        const activeKey = ff ? factoryKey() : keys.keyA(s)
        let mode: Mode | undefined = undefined
        let aclUnknown = false
        let trailerReadOk = false
        try {
          const t = await block(io, 4 * s + 3)
          trailerReadOk = true
          const decoded = AccessBits.decode(t[6], t[7], t[8])
          const parsedMode = decoded.validChecksum ? decoded.knownMode : undefined
          if (ff && (parsedMode !== Mode.FACTORY_BLANK_FF0780 || !equal(t.slice(10), factoryKey()))) {
            modes?.push(undefined)
            factory?.push(false)
            readableBlocks?.push(false, false, false)
            continue
          }
          if (derived && parsedMode === undefined) {
            aclUnknown = true
          } else if (derived && (parsedMode === Mode.CUID_REUSABLE_8F0787 || parsedMode === Mode.FACTORY_BLANK_FF0780) &&
            !equal(t.slice(10), keys.keyB(s))) {
            aclUnknown = true
          } else {
            mode = parsedMode
          }
        } catch (e) {
          const err = e as Error
          if (err.message === 'Cancelled') throw err
          if (ff) {
            modes?.push(undefined)
            factory?.push(false)
            readableBlocks?.push(false, false, false)
            if (s < 15) await reconnect(io)
            continue
          }
          aclUnknown = true
          try {
            await reconnect(io)
            await io.authenticateSector(s, activeKey, true)
          } catch (re) {
            const reErr = re as Error
            if (reErr.message === 'Cancelled') throw reErr
          }
        }
        let sectorBlocksRead = 0
        for (let j = 0; j < 3; j++) {
          try {
            const blk = await block(io, 4 * s + j)
            data.set(blk, s * 48 + j * 16)
            readableBlocks?.push(true)
            sectorBlocksRead++
            if (s === 0 && j === 0) block0Readable = true
          } catch (e) {
            const err = e as Error
            if (err.message === 'Cancelled') throw err
            readableBlocks?.push(false)
            if (j < 2) {
              try {
                await reconnect(io)
                await io.authenticateSector(s, activeKey, true)
              } catch (re) {
                const reErr = re as Error
                if (reErr.message === 'Cancelled') throw reErr
              }
            }
          }
        }
        if (sectorBlocksRead === 0 && !trailerReadOk) {
          modes?.push(undefined)
          factory?.push(false)
          if (s < 15) await reconnect(io)
          continue
        }
        modes?.push(mode)
        factory?.push(ff)
        if (aclUnknown) aclUnknownSectors?.push(s)
        if (sectorBlocksRead > 0) {
          readableCount++
          if (derived) derivedCount++
        }
        if (sectorBlocksRead < 3 && s < 15) {
          try {
            await reconnect(io)
          } catch (re) {
            const reErr = re as Error
            if (reErr.message === 'Cancelled') throw reErr
          }
        }
      }
      check(readableCount > 0 && (derivedCount > 0 || readableCount === 16), 'Foreign Classic tag')
      if (block0Readable) {
        check(equal(data.slice(0, 4), io.uid) && AccessBits.validateBlock0(data.slice(0, 16)), 'UID mismatch')
      } else {
        check(derivedCount > 0, 'Unreadable sector 0')
        data.set(io.uid, 0)
      }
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
    let block0Uncertain = false
    let activeSourceDigests: string[] | undefined = session.overwriteSourceBlockDigests
    try {
      check(data.length === 768 && AccessBits.validateBlock0(header), 'Invalid Block 0 or Data48 size')
      const keys = BambuHkdf.deriveKeys(data.slice(0, 4)),
        trailers: Uint8Array[] = []
      for (let s = 0; s < 16; s++) trailers.push(AccessBits.trailer(keys.keyA(s), mode, keys.keyB(s)))
      await io.connect()
      const resuming = session.resumeUidHex !== undefined ||
        (session.resumeUidCandidates !== undefined && session.resumeUidCandidates.length > 0)
      check(matchesResumeUid(session, oldUid), 'Different tag on resume')
      const current = BambuHkdf.deriveKeys(io.uid)
      let states = await scan(io, current)
      const used = states.filter((s: Sector) => !s.factory)
      result.recoveredFromTear = resuming
      // Read all 47 user blocks before any mutation, including the unlock probe.
      const before = new Uint8Array(768)
      for (let s = 0; s < 16; s++) {
        await authenticate(io, s, states[s].factory ? factoryKey() : current.keyA(s))
        const raw = await readSector(io, s)
        before.set(raw, s * 48)
        if (!states[s].factory) continue
        for (let j = s === 0 ? 1 : 0; j < 3; j++) {
          const idx = 3 * s + j
          const offset = 48 * s + 16 * j
          const b = raw.subarray(j * 16, j * 16 + 16)
          const matchesSource = resuming && !!activeSourceDigests && activeSourceDigests.length === 48 &&
            hex(sha256(b)).slice(0, 32) === activeSourceDigests[idx]
          check(b.every((v: number) => v === 0) ||
            (resuming && (equal(b, data.subarray(offset, offset + 16)) || matchesSource)),
            'Non-blank factory data. Inspect the tag first.')
        }
      }
      const digest = hex(sha256(before))
      check(!session.expectedDigest || digest === session.expectedDigest, 'Tag changed since confirmation')
      let started = false
      if (used.length) {
        const same = resuming && matchesResumeUid(session, oldUid) && oldUid === result.uidHex &&
          used.every((s: Sector) => s.mode === mode && s.gpb === 105) && equal(before, data)
        if (!same) {
          check(!states.some((s: Sector) => s.mode === Mode.CUID_FULL_LOCK_07878F), 'Permanent lock')
          const expectedDigests = activeSourceDigests
          const resumingMidUnlock = resuming && session.tagType === TagTargetType.CUID &&
            !!expectedDigests && expectedDigests.length === 48 && oldUid !== result.uidHex &&
            blockDigests(before).every((d: string, idx: number): boolean =>
              idx === 0 || d === expectedDigests[idx])
          if (!resumingMidUnlock) {
            check(
              !resuming && !(used.length < 16 && oldUid === result.uidHex),
              'Tear resume data mismatch'
            )
            if (session.tagType !== TagTargetType.CUID) throw new Error('Inspect the used tag in CUID mode')
            if (!session.allowOverwriteUsedCuid) {
              result.digest = digest
              result.status = 'RequiresOverwriteConfirmation'
              return result
            }
            activeSourceDigests = blockDigests(before)
          }
          // Unlocking already mutates access bits, before the first payload block.
          // Persist the confirmed original block digests alongside IN_FLIGHT so a tear
          // anywhere during unlock or data overwrite resumes cleanly even across restarts.
          if (session.beforeWrite) {
            await session.beforeWrite(activeSourceDigests)
            check(!session.isCurrent || session.isCurrent(), 'Cancelled')
            started = true
          }
          result.phase = 'UnlockingSectors'
          const unlock = await CuidWipeEngine.unlockAllSectorsSafely(
            io, current, states, session.beforeSector0Unlock, session.onSector0LockReleased)
          if (unlock.status !== 'Unlocked') {
            if (unlock.status === 'PreUnlockPersistenceFailed') {
              result.status = 'Error'
              result.detail = unlock.detail || 'Sector 0 recovery journal unavailable'
              result.phase = 'Precheck'
              result.uidUnchangedReadOnlyBlock0 = !resuming
              return result
            }
            result.status = unlock.status
            result.rollbackSucceeded = unlock.rollbackSucceeded
            result.originalAccessMode = unlock.originalAccessMode
            result.originalGpb = unlock.originalGpb
            if (unlock.status === 'ReadOnlyBlock0AbortedSafely' || unlock.status === 'ReadOnlyBlock0RollbackFailed') {
              result.uidUnchangedReadOnlyBlock0 = true
            }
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
      if (!started && session.beforeWrite) {
        await session.beforeWrite(activeSourceDigests)
        check(!session.isCurrent || session.isCurrent(), 'Cancelled')
        started = true
      }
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
          throw new Error('Data mismatch before UID ' + s)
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
            const observed = await block(io, 0)
            if (!equal(header, observed)) {
              if (!equal(observed, before.slice(0, 16))) throw new Error('Uncertain Block 0')
              result.detail = 'Read-only Block 0'
              result.uidUnchangedReadOnlyBlock0 = true
              return result
            }
          } catch {
            /* Card lifted or UID switched immediately; allow resuming with either old or target UID. */
            block0Uncertain = oldUid !== result.uidHex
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
          throw new Error('Block 0 readback mismatch')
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
          throw new Error('Readback mismatch ' + s)
        }
        if (mode === Mode.CUID_REUSABLE_8F0787) {
          if (!equal(t.slice(10), keys.keyB(s))) {
            throw new Error('Key B mismatch ' + s)
          }
        } else await authenticate(io, s, keys.keyB(s), false)
        result.completedUnits++
      }
      if (session.tagType === TagTargetType.CUID) {
        const st = await selfTest(io, header, keys, mode, oldUid !== result.uidHex)
        result.selfTest = st.result
        if (st.needsRetapAfterUidChange) {
          result.status = 'PendingReTapFinish'
          result.detail = 'Retap to finish CUID self-test'
          result.updatedSession = {
            data48: data,
            tagType: session.tagType,
            accessMode: mode,
            resumeUidHex: result.uidHex
          }
          return result
        }
      }
      if (result.selfTest === CuidBlock0SelfTestResult.FAILED_LEAKY_CUID_WARNING) result.status = 'LeakyCuidStopped'
      else if (result.selfTest === CuidBlock0SelfTestResult.INCONCLUSIVE_RF_ERROR) result.status = 'SelfTestInconclusive'
      else result.status = 'Success'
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
          resumeUidHex: uidWritten ? result.uidHex : oldUid,
          resumeUidCandidates: block0Uncertain ? [oldUid, result.uidHex] : undefined,
          overwriteSourceBlockDigests: uidWritten ? undefined : activeSourceDigests
        }
        result.updatedSession = next
      }
    } finally {
      try {
        await io.close()
      } catch {
        // Closing the connection cannot undo an already verified write or erase the recovery session.
        result.detail = 'NFC close failed'
      }
    }
    return result
  }
}
