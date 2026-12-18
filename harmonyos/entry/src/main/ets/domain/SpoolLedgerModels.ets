// SPDX-License-Identifier: GPL-3.0-or-later
import { relationalStore } from '@kit.ArkData'
import type { common } from '@kit.AbilityKit'
import { isValidActiveSessionRecord } from '../app/WriteSession'
import type { ActiveSessionRecord } from '../app/WriteSession'
import type { DumpEntry } from './CatalogModels'
import { DEFAULT_ECOSYSTEM_ID } from './SettingsModels'

export type SpoolStatus = 'ACTIVE' | 'EMPTY'
export type WriteProgress = 'IN_FLIGHT' | 'TEAR_PENDING' | 'LEAKY_WRITTEN' | 'SELF_TEST_PENDING'
export type AllocationState = 'RESERVED' | WriteProgress | 'WRITTEN' | 'RECLAIMED' | 'FAILED'

export interface SpoolRecord {
  spoolId: string
  protocolId: string
  variantId: string
  status: SpoolStatus
  tagCount: number
  accessMode: string
  createdAt: number
  emptiedAt: number | null
  note: string | null
  remainingWeightG?: number
  tagType?: string
}

export interface TagAllocation extends DumpEntry {
  spoolId: string
  side: number
  state: AllocationState
  isMirroredSameUid: boolean
  writtenAt: number | null
  reclaimedAt: number | null
}

export interface SpoolWithAllocations {
  session?: ActiveSessionRecord
  corruptSession?: boolean
  spool: SpoolRecord
  allocations: TagAllocation[]
}

export interface BoundWipeTarget {
  spoolId: string
  side: number
  uidHex: string
  allocationCreatedAt: number
  media: 'CUID'
}

export type BoundReclaimOutcome = 'RECLAIMED' | 'ALREADY_TERMINAL' | 'NOT_MATCHED'

export interface SettledWipeRecord {
  settlementKey: string
  spoolId?: string
  side?: number
  allocationCreatedAt?: number
  operationId?: string
  oldUidHex: string
  settledAt: number
}

export interface RetiredSector0Record {
  intentId: string
  uidHex: string
  retiredAt: number
}

export interface SpoolLedgerRepository {
  listSpools(): Promise<SpoolWithAllocations[]>
  saveSession(session: ActiveSessionRecord): Promise<boolean>
  closeSession(id: string, sessionId: string): Promise<boolean>
  reserveSpoolAtomic(record: SpoolRecord, allocations: TagAllocation[], session?: ActiveSessionRecord): Promise<boolean>
  recordProtocolTag(record: SpoolRecord, uid: string, weightG: number, session?: ActiveSessionRecord, pending?: boolean): Promise<boolean>
  markProgress(id: string, side: number, state: WriteProgress, previousUid?: string, session?: ActiveSessionRecord): Promise<boolean>
  markTagWritten(spoolId: string, side: number, nowMs?: number, previousUid?: string, session?: ActiveSessionRecord): Promise<boolean>
  markTagFailed(spoolId: string, side: number): Promise<boolean>
  releaseUnburnedInFlight(spoolId: string, side: number, session?: ActiveSessionRecord): Promise<boolean>
  cancelUnwrittenSpool(spoolId: string): Promise<boolean>
  markSpoolEmptyAndReclaim(spoolId: string, nowMs?: number): Promise<boolean>
  reclaimWipedCuidUid(uidHex: string, nowMs?: number, bound?: BoundWipeTarget): Promise<boolean>
  reclaimBoundCuidAllocation?(target: BoundWipeTarget, nowMs?: number): Promise<BoundReclaimOutcome>
  listSettledWipes?(): Promise<SettledWipeRecord[]>
  recordSettledWipe?(record: SettledWipeRecord): Promise<boolean>
  listRetiredSector0?(): Promise<RetiredSector0Record[]>
  recordRetiredSector0?(record: RetiredSector0Record): Promise<boolean>
  updateNote(spoolId: string, note: string | null): Promise<boolean>
}

// Catalog tray IDs are nonzero. A physical (non-AMS) tag has no catalog tray.
export function hasCatalogAllocation(row: SpoolWithAllocations): boolean {
  return row.allocations.some((tag: TagAllocation) => tag.trayGroupId !== 0)
}

export function isActiveTag(tag: TagAllocation): boolean {
  return tag.state !== 'RECLAIMED' && tag.state !== 'FAILED'
}

function closeIfEmpty(entry: SpoolWithAllocations, now: number): void {
  if (!entry.allocations.some(isActiveTag)) {
    entry.spool.status = 'EMPTY'
    entry.spool.emptiedAt = now
  }
}

function copyEntry(entry: SpoolWithAllocations): SpoolWithAllocations {
  return JSON.parse(JSON.stringify(entry)) as SpoolWithAllocations
}

type LedgerEdit = (rows: SpoolWithAllocations[], changed: SpoolWithAllocations[],
  settledWipes: SettledWipeRecord[]) => SpoolWithAllocations | null

function boundSettlementKey(target: BoundWipeTarget): string {
  return 'bound:' + target.spoolId + ':' + target.side + ':' + target.allocationCreatedAt + ':' +
    target.uidHex.trim().toUpperCase()
}

// Retire previous physical tag assignments in the same transaction as the new assignment.
function retirePrevious(rows: SpoolWithAllocations[], changed: SpoolWithAllocations[], id: string,
  uid: string, ams: boolean, now: number): void {
  for (const row of rows) {
    if (row.spool.spoolId === id || row.spool.status !== 'ACTIVE' || hasCatalogAllocation(row) !== ams) continue
    for (const t of row.allocations) {
      if (t.uidHex !== uid || t.state !== 'WRITTEN') continue
      t.state = 'RECLAIMED'
      t.reclaimedAt = now
      closeIfEmpty(row, now)
      if (!changed.includes(row)) changed.push(row)
    }
  }
}

abstract class LedgerBase implements SpoolLedgerRepository {
  abstract listSpools(): Promise<SpoolWithAllocations[]>
  protected abstract edit(change: LedgerEdit): Promise<boolean>

  saveSession(session: ActiveSessionRecord): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === session.allocationRef)
      if (!row) return null
      if (row.session) {
        if (row.session.sessionId !== session.sessionId || row.session.operationId !== session.operationId) return null
      } else if (session.phase !== 'SafetyStopped' || !row.allocations.some((a: TagAllocation) =>
        a.side === session.sideIndex && a.uidHex === session.targetIdentity && a.state !== 'WRITTEN' &&
        a.state !== 'RESERVED' && isActiveTag(a))) return null
      row.session = session
      return row
    })
  }

  // Detach the workflow without ever reclaiming an uncertain assignment.
  closeSession(id: string, sessionId: string): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === id)
      if (!row || row.session?.sessionId !== sessionId) return null
      if (row.allocations.some((a: TagAllocation) => a.state === 'IN_FLIGHT' || a.state === 'TEAR_PENDING' ||
        a.state === 'LEAKY_WRITTEN' || a.state === 'SELF_TEST_PENDING')) {
        row.session.acknowledged = true
      } else {
        row.session = undefined
      }
      row.allocations = row.allocations.filter((a: TagAllocation) => a.state !== 'RESERVED')
      row.spool.tagCount = row.allocations.length
      closeIfEmpty(row, Date.now())
      return row
    })
  }

  reserveSpoolAtomic(record: SpoolRecord, allocations: TagAllocation[], session?: ActiveSessionRecord): Promise<boolean> {
    const input: SpoolWithAllocations = { spool: record, allocations: allocations, session: session }
    const entry = copyEntry(input)
    const spool = entry.spool
    spool.protocolId = spool.protocolId?.trim() || DEFAULT_ECOSYSTEM_ID
    if (!spool.spoolId || spool.status !== 'ACTIVE' || spool.tagCount !== allocations.length ||
      allocations.length < 1 || allocations.length > 2) throw new Error('Invalid spool reservation')
    const uids = new Set<string>()
    const trays = new Set<number>()
    const sides = new Set<number>()
    for (const tag of entry.allocations) {
      tag.uidHex = tag.uidHex.trim().toUpperCase()
      if (tag.spoolId !== spool.spoolId || tag.state !== 'RESERVED' ||
        !new RegExp('^[0-9A-F]{8}$').test(tag.uidHex) || !Number.isInteger(tag.trayGroupId) || tag.trayGroupId === 0 ||
        (tag.side !== 1 && tag.side !== 2) || sides.has(tag.side)) throw new Error('Invalid tag reservation')
      sides.add(tag.side)
      uids.add(tag.uidHex)
      trays.add(tag.trayGroupId)
    }
    const mirror = uids.size < allocations.length
    if (!sides.has(1) || (mirror && trays.size !== 1) ||
      entry.allocations.some((t: TagAllocation) => t.isMirroredSameUid !== mirror)) {
      throw new Error('Invalid mirrored reservation')
    }
    return this.edit((rows: SpoolWithAllocations[]) => {
      for (const row of rows) {
        if (row.spool.spoolId === spool.spoolId) return null
        if (row.spool.status !== 'ACTIVE' || !hasCatalogAllocation(row)) continue
        for (const tag of row.allocations) {
          if (isActiveTag(tag) && (uids.has(tag.uidHex) || trays.has(tag.trayGroupId))) return null
        }
      }
      return entry
    })
  }

  // Non-AMS tags keep their physical UID. There is no catalog dump or tray to reserve.
  recordProtocolTag(record: SpoolRecord, uid: string, weightG: number, session?: ActiveSessionRecord, pending?: boolean): Promise<boolean> {
    const side = record.tagCount
    if (!record.spoolId || !record.protocolId || record.protocolId === DEFAULT_ECOSYSTEM_ID ||
      (side !== 1 && !(side === 2 && record.protocolId === 'CREALITY_CFS')) ||
      !new RegExp('^(?:[0-9A-F]{8}|[0-9A-F]{14}|[0-9A-F]{16})$').test(uid) ||
      !Number.isInteger(weightG) || weightG <= 0) throw new Error('Invalid verified tag')
    const tag: TagAllocation = {
      spoolId: record.spoolId, side: side, uidHex: uid, weightG: weightG, dumpIndex: -1, trayGroupId: 0,
      state: pending ? (session?.phase === 'ConfirmOverwrite' ? 'RESERVED' : 'IN_FLIGHT') : 'WRITTEN',
      writtenAt: pending ? null : Date.now(), reclaimedAt: null, isMirroredSameUid: false
    }
    return this.edit((rows: SpoolWithAllocations[], changed: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === record.spoolId)
      if (session && row && row.session?.sessionId !== session.sessionId) return null
      if (session && pending && row) {
        const reserved = row.allocations.find((a: TagAllocation) => a.side === side)
        if (reserved) {
          if (reserved.state !== 'RESERVED' || row.session?.operationId !== session.operationId) return null
          reserved.uidHex = uid
          reserved.state = tag.state
          row.session = session
          return row
        }
      }
      if (session && !pending) {
        const current = row?.allocations.find((a: TagAllocation) => a.side === side)
        if (!row || !current || current.uidHex !== uid || current.state !== 'IN_FLIGHT' ||
          row.session?.operationId !== session.committedOperation) return null
        current.state = 'WRITTEN'
        current.writtenAt = Date.now()
        row.session = session
        retirePrevious(rows, changed, record.spoolId, uid, false, Date.now())
        return row
      }
      if (side === 1) {
        if (row) return null
        if (!pending) retirePrevious(rows, changed, record.spoolId, uid, false, Date.now())
        return copyEntry({ spool: record, allocations: [tag], session: session })
      }
      if (!row || row.spool.status !== 'ACTIVE' || row.spool.protocolId !== record.protocolId ||
        row.spool.variantId !== record.variantId || row.allocations.length !== 1 ||
        row.allocations[0].uidHex === uid || row.allocations[0].weightG !== weightG) return null
      if (!pending) retirePrevious(rows, changed, record.spoolId, uid, false, Date.now())
      row.session = session
      row.allocations.push(tag)
      row.spool.tagCount = side
      return row
    })
  }

  private transition(id: string, side: number, state: AllocationState, now: number,
    previousUid?: string, session?: ActiveSessionRecord): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[], changed: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === id)
      if (!row || row.spool.status !== 'ACTIVE') return null
      const tag = row.allocations.find((t: TagAllocation) => t.side === side)
      if (!tag) return null
      if (state === 'FAILED' && tag.state !== 'RESERVED') return null
      if (tag.state === 'RESERVED') {
        if (state !== 'IN_FLIGHT' && state !== 'WRITTEN' && state !== 'FAILED') return null
      } else if (tag.state !== 'IN_FLIGHT' && tag.state !== 'TEAR_PENDING') return null
      if (session) {
        if (row.session?.sessionId !== session.sessionId || row.session.sideIndex !== side ||
          row.session.operationId !== session.sessionId + '-' + side ||
          tag.uidHex !== session.targetIdentity) return null
        row.session = session
        if (state === 'LEAKY_WRITTEN' || state === 'SELF_TEST_PENDING') {
          row.allocations = row.allocations.filter((a: TagAllocation) => a.state !== 'RESERVED')
          row.spool.tagCount = row.allocations.length
        }
      }
      tag.state = state
      if (state === 'WRITTEN' || state === 'LEAKY_WRITTEN' || state === 'SELF_TEST_PENDING') {
        tag.writtenAt = now
        if (previousUid && previousUid !== tag.uidHex) retirePrevious(rows, changed, id, previousUid, true, now)
      }
      closeIfEmpty(row, now)
      return row
    })
  }

  markProgress(id: string, side: number, state: WriteProgress, previousUid?: string, session?: ActiveSessionRecord): Promise<boolean> {
    return this.transition(id, side, state, Date.now(), previousUid, session)
  }

  markTagWritten(spoolId: string, side: number, nowMs: number = Date.now(), previousUid?: string, session?: ActiveSessionRecord): Promise<boolean> {
    if (typeof nowMs !== 'number' || !Number.isSafeInteger(nowMs) || nowMs <= 0 || nowMs > 9999999999999) {
      return Promise.resolve(false)
    }
    return this.transition(spoolId, side, 'WRITTEN', nowMs, previousUid, session)
  }

  markTagFailed(spoolId: string, side: number): Promise<boolean> {
    return this.transition(spoolId, side, 'FAILED', Date.now())
  }

  // Strictly for verified read-only Block 0 aborts where the target UID was proven never burned.
  releaseUnburnedInFlight(spoolId: string, side: number, session?: ActiveSessionRecord): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === spoolId)
      if (!row || row.spool.status !== 'ACTIVE') return null
      const tag = row.allocations.find((t: TagAllocation) => t.side === side)
      if (!tag || tag.state !== 'IN_FLIGHT') return null
      if (session && row.session?.sessionId !== session.sessionId) return null
      if (session) row.session = session
      tag.state = session?.resumeUids?.length ? 'TEAR_PENDING' : 'RESERVED'
      return row
    })
  }

  cancelUnwrittenSpool(spoolId: string): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === spoolId)
      if (!row || !row.allocations.some((t: TagAllocation) => t.state === 'RESERVED')) return null
      row.allocations = row.allocations.filter((t: TagAllocation) => t.state !== 'RESERVED')
      row.spool.tagCount = row.allocations.length
      closeIfEmpty(row, Date.now())
      return row
    })
  }

  private reclaim(id: string | null, uid: string | null, now: number, bound?: BoundWipeTarget): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[], _changed: SpoolWithAllocations[], settledWipes: SettledWipeRecord[]) => {
      for (const row of rows) {
        if (row.spool.status !== 'ACTIVE' || (id !== null && row.spool.spoolId !== id)) continue
        if (uid !== null && row.spool.protocolId !== DEFAULT_ECOSYSTEM_ID) continue
        if (bound) {
          if (row.spool.spoolId !== bound.spoolId || row.spool.createdAt !== bound.allocationCreatedAt ||
            row.spool.tagType !== 'CUID') continue
        } else if (uid !== null && row.spool.tagType === 'FUID') {
          continue
        }
        // Manual retirement may never free an uncertain UID.
        if (id !== null && !bound && row.allocations.some((t: TagAllocation) => isActiveTag(t) && t.state !== 'WRITTEN')) return null
        let changed = false
        for (const tag of row.allocations) {
          if (bound) {
            if (tag.side === bound.side && tag.uidHex === bound.uidHex &&
              (tag.state === 'WRITTEN' || tag.state === 'LEAKY_WRITTEN' || tag.state === 'SELF_TEST_PENDING')) {
              tag.state = 'RECLAIMED'
              tag.reclaimedAt = now
              changed = true
            }
          } else if (isActiveTag(tag) && (uid === null || tag.uidHex === uid)) {
            tag.state = 'RECLAIMED'
            tag.reclaimedAt = now
            changed = true
          }
        }
        if (changed) {
          closeIfEmpty(row, now)
          if (bound) {
            settledWipes.push({
              settlementKey: boundSettlementKey(bound),
              spoolId: bound.spoolId,
              side: bound.side,
              allocationCreatedAt: bound.allocationCreatedAt,
              oldUidHex: bound.uidHex.trim().toUpperCase(),
              settledAt: now
            })
          }
          return row
        }
      }
      return null
    })
  }

  markSpoolEmptyAndReclaim(spoolId: string, nowMs: number = Date.now()): Promise<boolean> {
    return this.reclaim(spoolId, null, nowMs)
  }

  reclaimWipedCuidUid(uidHex: string, nowMs: number = Date.now(), bound?: BoundWipeTarget): Promise<boolean> {
    return this.reclaim(bound ? bound.spoolId : null, uidHex.trim().toUpperCase(), nowMs, bound)
  }

  async reclaimBoundCuidAllocation(target: BoundWipeTarget, nowMs: number = Date.now()): Promise<BoundReclaimOutcome> {
    const uid = target.uidHex.trim().toUpperCase()
    let outcome: BoundReclaimOutcome = 'ALREADY_TERMINAL'
    const committed = await this.edit((rows: SpoolWithAllocations[], _changed: SpoolWithAllocations[],
      settledWipes: SettledWipeRecord[]) => {
      const row = rows.find((r: SpoolWithAllocations): boolean =>
        r.spool.spoolId === target.spoolId && r.spool.createdAt === target.allocationCreatedAt)
      if (!row) {
        outcome = 'ALREADY_TERMINAL'
        return null
      }
      if (row.spool.protocolId !== DEFAULT_ECOSYSTEM_ID || row.spool.tagType !== 'CUID') {
        outcome = 'NOT_MATCHED'
        return null
      }
      const tag = row.allocations.find((t: TagAllocation): boolean => t.side === target.side && t.uidHex === uid)
      if (!tag) {
        outcome = 'NOT_MATCHED'
        return null
      }
      if (row.spool.status === 'EMPTY' || tag.state === 'RECLAIMED' || tag.state === 'FAILED') {
        outcome = 'ALREADY_TERMINAL'
        return null
      }
      if (tag.state !== 'WRITTEN' && tag.state !== 'LEAKY_WRITTEN' && tag.state !== 'SELF_TEST_PENDING') {
        outcome = 'NOT_MATCHED'
        return null
      }
      tag.state = 'RECLAIMED'
      tag.reclaimedAt = nowMs
      closeIfEmpty(row, nowMs)
      settledWipes.push({
        settlementKey: boundSettlementKey(target),
        spoolId: target.spoolId,
        side: target.side,
        allocationCreatedAt: target.allocationCreatedAt,
        oldUidHex: uid,
        settledAt: nowMs
      })
      outcome = 'RECLAIMED'
      return row
    })
    return committed ? 'RECLAIMED' : outcome
  }

  updateNote(spoolId: string, note: string | null): Promise<boolean> {
    const clean = note !== null && note.trim().length > 0 ? note.trim() : null
    return this.edit((rows: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === spoolId)
      if (!row) return null
      row.spool.note = clean
      return row
    })
  }
}

export class InMemorySpoolLedger extends LedgerBase {
  private readonly rows: Map<string, SpoolWithAllocations> = new Map<string, SpoolWithAllocations>()
  private readonly settledWipes: Map<string, SettledWipeRecord> = new Map<string, SettledWipeRecord>()
  private readonly retiredSector0: Map<string, RetiredSector0Record> = new Map<string, RetiredSector0Record>()

  async listSpools(): Promise<SpoolWithAllocations[]> {
    return Array.from(this.rows.values()).map(copyEntry).sort((a: SpoolWithAllocations, b: SpoolWithAllocations) =>
      a.spool.createdAt - b.spool.createdAt)
  }

  async listSettledWipes(): Promise<SettledWipeRecord[]> {
    return Array.from(this.settledWipes.values()).map((r: SettledWipeRecord): SettledWipeRecord => ({
      settlementKey: r.settlementKey, spoolId: r.spoolId, side: r.side,
      allocationCreatedAt: r.allocationCreatedAt, operationId: r.operationId,
      oldUidHex: r.oldUidHex, settledAt: r.settledAt
    }))
  }

  async recordSettledWipe(record: SettledWipeRecord): Promise<boolean> {
    this.settledWipes.set(record.settlementKey, {
      settlementKey: record.settlementKey, spoolId: record.spoolId, side: record.side,
      allocationCreatedAt: record.allocationCreatedAt, operationId: record.operationId,
      oldUidHex: record.oldUidHex.trim().toUpperCase(),
      settledAt: record.settledAt
    })
    return true
  }

  async listRetiredSector0(): Promise<RetiredSector0Record[]> {
    return Array.from(this.retiredSector0.values()).map((r: RetiredSector0Record): RetiredSector0Record => ({
      intentId: r.intentId, uidHex: r.uidHex, retiredAt: r.retiredAt
    }))
  }

  async recordRetiredSector0(record: RetiredSector0Record): Promise<boolean> {
    const uid = record.uidHex.trim().toUpperCase()
    this.retiredSector0.set(record.intentId, {
      intentId: record.intentId, uidHex: uid, retiredAt: record.retiredAt
    })
    return true
  }

  protected async edit(change: LedgerEdit): Promise<boolean> {
    const changed: SpoolWithAllocations[] = []
    const settled: SettledWipeRecord[] = []
    const row = change(Array.from(this.rows.values()).map(copyEntry), changed, settled)
    if (!row) return false
    for (const other of changed) this.rows.set(other.spool.spoolId, other)
    if (row.allocations.length === 0) this.rows.delete(row.spool.spoolId)
    else this.rows.set(row.spool.spoolId, copyEntry(row))
    for (const sw of settled) this.settledWipes.set(sw.settlementKey, sw)
    return true
  }
}

const SCHEMA: string[] = [
  "CREATE TABLE IF NOT EXISTS spool_records (spoolId TEXT PRIMARY KEY, protocolId TEXT NOT NULL DEFAULT 'AMS_COMPATIBLE', " +
    "variantId TEXT NOT NULL, status TEXT NOT NULL, tagCount INTEGER NOT NULL, accessMode TEXT NOT NULL, " +
    "createdAt INTEGER NOT NULL, emptiedAt INTEGER, note TEXT)",
  'CREATE TABLE IF NOT EXISTS tag_allocations (spoolId TEXT NOT NULL REFERENCES spool_records(spoolId) ON DELETE CASCADE, ' +
    'side INTEGER NOT NULL, dumpIndex INTEGER NOT NULL, uidHex TEXT NOT NULL, trayGroupId INTEGER NOT NULL, ' +
    'weightG INTEGER NOT NULL, state TEXT NOT NULL, isMirroredSameUid INTEGER NOT NULL, writtenAt INTEGER, ' +
    'reclaimedAt INTEGER, PRIMARY KEY (spoolId, side))',
  'CREATE TABLE IF NOT EXISTS spool_details (spoolId TEXT PRIMARY KEY REFERENCES spool_records(spoolId) ' +
    'ON DELETE CASCADE, remainingWeightG INTEGER, tagType TEXT)',
  // Additive migration: existing spools remain readable with a NULL session.
  'CREATE TABLE IF NOT EXISTS write_sessions (spoolId TEXT PRIMARY KEY REFERENCES spool_records(spoolId) ' +
    'ON DELETE CASCADE, payload TEXT NOT NULL)',
  // Additive convergence tables without foreign-key coupling so both local and foreign cards settle cleanly.
  'CREATE TABLE IF NOT EXISTS settled_wipes (settlementKey TEXT PRIMARY KEY, spoolId TEXT, side INTEGER, ' +
    'allocationCreatedAt INTEGER, operationId TEXT, oldUidHex TEXT NOT NULL, settledAt INTEGER NOT NULL)',
  'CREATE TABLE IF NOT EXISTS retired_sector0 (intentId TEXT PRIMARY KEY, uidHex TEXT NOT NULL, ' +
    'retiredAt INTEGER NOT NULL)',
  'CREATE INDEX IF NOT EXISTS uid_state ON tag_allocations(uidHex, state)',
  'CREATE INDEX IF NOT EXISTS tray_state ON tag_allocations(trayGroupId, state)'
]

const READ_LEDGER: string = 'SELECT s.spoolId, s.protocolId, s.variantId, s.status, s.tagCount, s.accessMode, ' +
  's.createdAt, s.emptiedAt, s.note, a.side, a.dumpIndex, a.uidHex, a.trayGroupId, a.weightG, a.state, ' +
  'a.isMirroredSameUid, a.writtenAt, a.reclaimedAt, d.remainingWeightG, d.tagType, w.payload FROM spool_records s ' +
  'LEFT JOIN write_sessions w ON s.spoolId = w.spoolId ' +
  'LEFT JOIN spool_details d ON s.spoolId = d.spoolId LEFT JOIN tag_allocations a ' +
  'ON s.spoolId = a.spoolId ORDER BY s.createdAt, s.spoolId, a.side'

async function loadLedger(db: relationalStore.RdbStore): Promise<SpoolWithAllocations[]> {
  try {
    const cursor = await db.querySql(READ_LEDGER)
    const rows: SpoolWithAllocations[] = []
    try {
      let current: SpoolWithAllocations | null = null
      while (cursor.goToNextRow()) {
        const id = cursor.getString(0)
        if (!current || current.spool.spoolId !== id) {
          const spool: SpoolRecord = {
            spoolId: id, protocolId: cursor.getString(1), variantId: cursor.getString(2),
            status: cursor.getString(3) as SpoolStatus, tagCount: cursor.getLong(4), accessMode: cursor.getString(5),
            createdAt: cursor.getLong(6), emptiedAt: cursor.isColumnNull(7) ? null : cursor.getLong(7),
            note: cursor.isColumnNull(8) ? null : cursor.getString(8)
          }
          if (!cursor.isColumnNull(18)) spool.remainingWeightG = cursor.getLong(18)
          if (!cursor.isColumnNull(19)) spool.tagType = cursor.getString(19)
          current = { spool: spool, allocations: [] }
          if (!cursor.isColumnNull(20)) {
            try {
              const parsed = JSON.parse(cursor.getString(20)) as Object
              if (isValidActiveSessionRecord(parsed, id)) {
                const candidate = parsed as ActiveSessionRecord
                const tagTypeOk = spool.tagType === undefined || candidate.params.tagType === spool.tagType
                if (candidate.params.variantId === spool.variantId &&
                  candidate.params.ecosystemId === spool.protocolId &&
                  tagTypeOk) {
                  current.session = candidate
                } else {
                  current.corruptSession = true
                }
              } else {
                current.corruptSession = true
              }
            } catch {
              current.corruptSession = true
            }
          }
          rows.push(current)
        }
        if (!cursor.isColumnNull(9)) {
          const tag: TagAllocation = {
            spoolId: id, side: cursor.getLong(9), dumpIndex: cursor.getLong(10), uidHex: cursor.getString(11),
            trayGroupId: cursor.getLong(12), weightG: cursor.getLong(13), state: cursor.getString(14) as AllocationState,
            isMirroredSameUid: cursor.getLong(15) === 1, writtenAt: cursor.isColumnNull(16) ? null : cursor.getLong(16),
            reclaimedAt: cursor.isColumnNull(17) ? null : cursor.getLong(17)
          }
          current.allocations.push(tag)
        }
      }
      for (const r of rows) {
        if (r.session && r.allocations.length === 0) {
          r.session = undefined
          r.corruptSession = true
        }
      }
      return rows
    } finally {
      cursor.close()
    }
  } catch (error) {
    throw new Error('Ledger read failed: ' + (error as Error).message)
  }
}

async function saveEntry(db: relationalStore.RdbStore, row: SpoolWithAllocations): Promise<void> {
  try {
    const s = row.spool
    if (!row.corruptSession || row.session) {
      await db.executeSql('DELETE FROM write_sessions WHERE spoolId = ?', [s.spoolId])
    }
    await db.executeSql('DELETE FROM spool_details WHERE spoolId = ?', [s.spoolId])
    await db.executeSql('DELETE FROM tag_allocations WHERE spoolId = ?', [s.spoolId])
    if (!row.allocations.length) {
      await db.executeSql('DELETE FROM spool_records WHERE spoolId = ?', [s.spoolId])
      return
    }
    await db.executeSql('INSERT INTO spool_records (spoolId, protocolId, variantId, status, tagCount, ' +
      'accessMode, createdAt, emptiedAt, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ' +
      'ON CONFLICT(spoolId) DO UPDATE SET protocolId=excluded.protocolId, variantId=excluded.variantId, ' +
      'status=excluded.status, tagCount=excluded.tagCount, accessMode=excluded.accessMode, ' +
      'createdAt=excluded.createdAt, emptiedAt=excluded.emptiedAt, note=excluded.note',
      [s.spoolId, s.protocolId, s.variantId, s.status, s.tagCount, s.accessMode, s.createdAt, s.emptiedAt, s.note])
    if (row.session) {
      await db.executeSql('INSERT INTO write_sessions (spoolId, payload) VALUES (?, ?)',
        [s.spoolId, JSON.stringify(row.session)])
    }
    if (s.remainingWeightG !== undefined || s.tagType !== undefined) {
      await db.executeSql('INSERT INTO spool_details (spoolId, remainingWeightG, tagType) VALUES (?, ?, ?)',
        [s.spoolId, s.remainingWeightG ?? null, s.tagType ?? null])
    }
    for (const t of row.allocations) {
      await db.executeSql('INSERT INTO tag_allocations (spoolId, side, dumpIndex, uidHex, trayGroupId, weightG, state, ' +
        'isMirroredSameUid, writtenAt, reclaimedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
        [s.spoolId, t.side, t.dumpIndex, t.uidHex, t.trayGroupId, t.weightG, t.state,
          t.isMirroredSameUid ? 1 : 0, t.writtenAt, t.reclaimedAt])
    }
  } catch (error) {
    throw new Error('Ledger persistence failed: ' + (error as Error).message)
  }
}

async function saveSettledWipe(db: relationalStore.RdbStore, sw: SettledWipeRecord): Promise<void> {
  await db.executeSql(
    'INSERT OR REPLACE INTO settled_wipes (settlementKey, spoolId, side, allocationCreatedAt, operationId, oldUidHex, settledAt) ' +
      'VALUES (?, ?, ?, ?, ?, ?, ?)',
    [sw.settlementKey, sw.spoolId ?? null, sw.side ?? null, sw.allocationCreatedAt ?? null,
      sw.operationId ?? null, sw.oldUidHex.trim().toUpperCase(), sw.settledAt]
  )
}

async function loadSettledWipes(db: relationalStore.RdbStore): Promise<SettledWipeRecord[]> {
  const cursor = await db.querySql(
    'SELECT settlementKey, spoolId, side, allocationCreatedAt, operationId, oldUidHex, settledAt FROM settled_wipes'
  )
  const out: SettledWipeRecord[] = []
  try {
    while (cursor.goToNextRow()) {
      const rec: SettledWipeRecord = {
        settlementKey: cursor.getString(0),
        oldUidHex: cursor.getString(5),
        settledAt: cursor.getLong(6)
      }
      if (!cursor.isColumnNull(1)) rec.spoolId = cursor.getString(1)
      if (!cursor.isColumnNull(2)) rec.side = cursor.getLong(2)
      if (!cursor.isColumnNull(3)) rec.allocationCreatedAt = cursor.getLong(3)
      if (!cursor.isColumnNull(4)) rec.operationId = cursor.getString(4)
      out.push(rec)
    }
    return out
  } finally {
    cursor.close()
  }
}

async function loadRetiredSector0(db: relationalStore.RdbStore): Promise<RetiredSector0Record[]> {
  const cursor = await db.querySql('SELECT intentId, uidHex, retiredAt FROM retired_sector0')
  const out: RetiredSector0Record[] = []
  try {
    while (cursor.goToNextRow()) {
      out.push({
        intentId: cursor.getString(0),
        uidHex: cursor.getString(1),
        retiredAt: cursor.getLong(2)
      })
    }
    return out
  } finally {
    cursor.close()
  }
}

// API 12 RdbStore transactions are connection-scoped. Serialize reads too, across all wrappers.
let queue: Promise<void> = Promise.resolve()

function serialized<T>(work: () => Promise<T>): Promise<T> {
  const result = queue.then(work)
  queue = result.then(() => {}, () => {})
  return result
}

export class HarmonyRdbSpoolLedger extends LedgerBase {
  private readonly context: common.Context
  private store?: Promise<relationalStore.RdbStore>
  private storeGen: number = 0

  constructor(context: common.Context) {
    super()
    this.context = context
  }

  private openStore(): Promise<relationalStore.RdbStore> {
    if (!this.store) {
      const gen = ++this.storeGen
      this.store = Promise.resolve().then(async (): Promise<relationalStore.RdbStore> => {
        try {
          const config: relationalStore.StoreConfig = {
            name: 'spool_ledger.db', securityLevel: relationalStore.SecurityLevel.S1
          }
          const db = await relationalStore.getRdbStore(this.context, config)
          for (const sql of SCHEMA) await db.executeSql(sql)
          return db
        } catch (error) {
          if (this.storeGen === gen) this.store = undefined
          throw error as Error
        }
      })
    }
    return this.store
  }

  listSpools(): Promise<SpoolWithAllocations[]> {
    return serialized(async (): Promise<SpoolWithAllocations[]> => loadLedger(await this.openStore()))
  }

  listSettledWipes(): Promise<SettledWipeRecord[]> {
    return serialized(async (): Promise<SettledWipeRecord[]> => loadSettledWipes(await this.openStore()))
  }

  recordSettledWipe(record: SettledWipeRecord): Promise<boolean> {
    return serialized(async (): Promise<boolean> => {
      const db = await this.openStore()
      await saveSettledWipe(db, record)
      return true
    })
  }

  listRetiredSector0(): Promise<RetiredSector0Record[]> {
    return serialized(async (): Promise<RetiredSector0Record[]> => loadRetiredSector0(await this.openStore()))
  }

  recordRetiredSector0(record: RetiredSector0Record): Promise<boolean> {
    return serialized(async (): Promise<boolean> => {
      const db = await this.openStore()
      await db.executeSql(
        'INSERT OR REPLACE INTO retired_sector0 (intentId, uidHex, retiredAt) VALUES (?, ?, ?)',
        [record.intentId, record.uidHex.trim().toUpperCase(), record.retiredAt]
      )
      return true
    })
  }

  protected edit(change: LedgerEdit): Promise<boolean> {
    return serialized(async (): Promise<boolean> => {
      const db = await this.openStore()
      db.beginTransaction()
      try {
        const changed: SpoolWithAllocations[] = []
        const settledWipes: SettledWipeRecord[] = []
        const row = change(await loadLedger(db), changed, settledWipes)
        if (row) {
          for (const other of changed) await saveEntry(db, other)
          await saveEntry(db, row)
          for (const sw of settledWipes) await saveSettledWipe(db, sw)
        }
        db.commit()
        return row !== null
      } catch (error) {
        try {
          db.rollBack()
        } catch {
          // Preserve the original SQL failure when rollback itself fails.
        }
        throw error as Error
      }
    })
  }
}
