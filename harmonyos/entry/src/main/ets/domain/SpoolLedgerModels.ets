// SPDX-License-Identifier: GPL-3.0-or-later
import { relationalStore } from '@kit.ArkData'
import type { common } from '@kit.AbilityKit'
import type { DumpEntry } from './CatalogModels'
import { DEFAULT_ECOSYSTEM_ID } from './SettingsModels'

export type SpoolStatus = 'ACTIVE' | 'EMPTY'
export type AllocationState = 'RESERVED' | 'WRITTEN' | 'RECLAIMED' | 'FAILED'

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
  spool: SpoolRecord
  allocations: TagAllocation[]
}

export interface SpoolLedgerRepository {
  listSpools(): Promise<SpoolWithAllocations[]>
  reserveSpoolAtomic(record: SpoolRecord, allocations: TagAllocation[]): Promise<boolean>
  markTagWritten(spoolId: string, side: number, nowMs?: number): Promise<boolean>
  markTagFailed(spoolId: string, side: number): Promise<boolean>
  cancelUnwrittenSpool(spoolId: string): Promise<boolean>
  markSpoolEmptyAndReclaim(spoolId: string, nowMs?: number): Promise<boolean>
  reclaimWipedCuidUid(uidHex: string, nowMs?: number): Promise<boolean>
}

export function isActiveTag(tag: TagAllocation): boolean {
  return tag.state === 'RESERVED' || tag.state === 'WRITTEN'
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

type LedgerEdit = (rows: SpoolWithAllocations[]) => SpoolWithAllocations | null

// A mutation changes at most one spool. The read, conflict check and write share a transaction.
abstract class LedgerBase implements SpoolLedgerRepository {
  abstract listSpools(): Promise<SpoolWithAllocations[]>
  protected abstract edit(change: LedgerEdit): Promise<boolean>

  reserveSpoolAtomic(record: SpoolRecord, allocations: TagAllocation[]): Promise<boolean> {
    const input: SpoolWithAllocations = { spool: record, allocations: allocations }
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
        if (row.spool.status !== 'ACTIVE') continue
        for (const tag of row.allocations) {
          if (isActiveTag(tag) && (uids.has(tag.uidHex) || trays.has(tag.trayGroupId))) return null
        }
      }
      return entry
    })
  }

  private finishTag(id: string, side: number, success: boolean, now: number): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[]) => {
      const row = rows.find((r: SpoolWithAllocations) => r.spool.spoolId === id)
      if (!row || row.spool.status !== 'ACTIVE') return null
      const tag = row.allocations.find((t: TagAllocation) => t.side === side)
      if (!tag || tag.state !== 'RESERVED') return null
      tag.state = success ? 'WRITTEN' : 'FAILED'
      tag.writtenAt = success ? now : null
      closeIfEmpty(row, now)
      return row
    })
  }

  markTagWritten(spoolId: string, side: number, nowMs: number = Date.now()): Promise<boolean> {
    return this.finishTag(spoolId, side, true, nowMs)
  }

  markTagFailed(spoolId: string, side: number): Promise<boolean> {
    return this.finishTag(spoolId, side, false, Date.now())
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

  private reclaim(id: string | null, uid: string | null, now: number): Promise<boolean> {
    return this.edit((rows: SpoolWithAllocations[]) => {
      for (const row of rows) {
        if (row.spool.status !== 'ACTIVE' || (id !== null && row.spool.spoolId !== id)) continue
        let changed = false
        for (const tag of row.allocations) {
          if (isActiveTag(tag) && (uid === null || tag.uidHex === uid)) {
            tag.state = 'RECLAIMED'
            tag.reclaimedAt = now
            changed = true
          }
        }
        if (changed) {
          closeIfEmpty(row, now)
          return row
        }
      }
      return null
    })
  }

  markSpoolEmptyAndReclaim(spoolId: string, nowMs: number = Date.now()): Promise<boolean> {
    return this.reclaim(spoolId, null, nowMs)
  }

  reclaimWipedCuidUid(uidHex: string, nowMs: number = Date.now()): Promise<boolean> {
    return this.reclaim(null, uidHex.trim().toUpperCase(), nowMs)
  }
}

export class InMemorySpoolLedger extends LedgerBase {
  private readonly rows: Map<string, SpoolWithAllocations> = new Map<string, SpoolWithAllocations>()

  async listSpools(): Promise<SpoolWithAllocations[]> {
    return Array.from(this.rows.values()).map(copyEntry).sort((a: SpoolWithAllocations, b: SpoolWithAllocations) =>
      a.spool.createdAt - b.spool.createdAt)
  }

  protected async edit(change: LedgerEdit): Promise<boolean> {
    const row = change(Array.from(this.rows.values()))
    if (!row) return false
    if (row.allocations.length === 0) this.rows.delete(row.spool.spoolId)
    else this.rows.set(row.spool.spoolId, row)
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
  'CREATE INDEX IF NOT EXISTS uid_state ON tag_allocations(uidHex, state)',
  'CREATE INDEX IF NOT EXISTS tray_state ON tag_allocations(trayGroupId, state)'
]

const READ_LEDGER: string = 'SELECT s.spoolId, s.protocolId, s.variantId, s.status, s.tagCount, s.accessMode, ' +
  's.createdAt, s.emptiedAt, s.note, a.side, a.dumpIndex, a.uidHex, a.trayGroupId, a.weightG, a.state, ' +
  'a.isMirroredSameUid, a.writtenAt, a.reclaimedAt FROM spool_records s JOIN tag_allocations a ' +
  'ON s.spoolId = a.spoolId ORDER BY s.createdAt, s.spoolId, a.side'

async function loadLedger(db: relationalStore.RdbStore): Promise<SpoolWithAllocations[]> {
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
        current = { spool: spool, allocations: [] }
        rows.push(current)
      }
      const tag: TagAllocation = {
        spoolId: id, side: cursor.getLong(9), dumpIndex: cursor.getLong(10), uidHex: cursor.getString(11),
        trayGroupId: cursor.getLong(12), weightG: cursor.getLong(13), state: cursor.getString(14) as AllocationState,
        isMirroredSameUid: cursor.getLong(15) === 1, writtenAt: cursor.isColumnNull(16) ? null : cursor.getLong(16),
        reclaimedAt: cursor.isColumnNull(17) ? null : cursor.getLong(17)
      }
      current.allocations.push(tag)
    }
    return rows
  } finally {
    cursor.close()
  }
}

async function saveEntry(db: relationalStore.RdbStore, row: SpoolWithAllocations): Promise<void> {
  const s = row.spool
  await db.executeSql('DELETE FROM tag_allocations WHERE spoolId = ?', [s.spoolId])
  if (!row.allocations.length) {
    await db.executeSql('DELETE FROM spool_records WHERE spoolId = ?', [s.spoolId])
    return
  }
  await db.executeSql('INSERT OR REPLACE INTO spool_records (spoolId, protocolId, variantId, status, tagCount, ' +
    'accessMode, createdAt, emptiedAt, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)',
    [s.spoolId, s.protocolId, s.variantId, s.status, s.tagCount, s.accessMode, s.createdAt, s.emptiedAt, s.note])
  for (const t of row.allocations) {
    await db.executeSql('INSERT INTO tag_allocations (spoolId, side, dumpIndex, uidHex, trayGroupId, weightG, state, ' +
      'isMirroredSameUid, writtenAt, reclaimedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)',
      [s.spoolId, t.side, t.dumpIndex, t.uidHex, t.trayGroupId, t.weightG, t.state,
        t.isMirroredSameUid ? 1 : 0, t.writtenAt, t.reclaimedAt])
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
  private readonly store: Promise<relationalStore.RdbStore>

  constructor(context: common.Context) {
    super()
    this.store = serialized(async (): Promise<relationalStore.RdbStore> => {
      const config: relationalStore.StoreConfig = {
        name: 'spool_ledger.db', securityLevel: relationalStore.SecurityLevel.S1
      }
      const db = await relationalStore.getRdbStore(context, config)
      for (const sql of SCHEMA) await db.executeSql(sql)
      return db
    })
  }

  listSpools(): Promise<SpoolWithAllocations[]> {
    return serialized(async (): Promise<SpoolWithAllocations[]> => loadLedger(await this.store))
  }

  protected edit(change: LedgerEdit): Promise<boolean> {
    return serialized(async (): Promise<boolean> => {
      const db = await this.store
      db.beginTransaction()
      try {
        const row = change(await loadLedger(db))
        if (row) await saveEntry(db, row)
        db.commit()
        return row !== null
      } catch (error) {
        db.rollBack()
        throw error as Error
      }
    })
  }
}
