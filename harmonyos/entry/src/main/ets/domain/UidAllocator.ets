// SPDX-License-Identifier: GPL-3.0-or-later
import type { ActiveSessionRecord } from '../app/WriteSession'
import type { DumpEntry, FilamentVariant } from './CatalogModels'
import type { SpoolLedgerRepository, SpoolRecord, SpoolWithAllocations, TagAllocation, WriteProgress } from './SpoolLedgerModels'
import { hasCatalogAllocation, isActiveTag } from './SpoolLedgerModels'
import { DEFAULT_ECOSYSTEM_ID } from './SettingsModels'

export interface VariantCapacity {
  variantId: string
  totalDumps: number
  freeDumps: number
  freeNaturalPairs: number
  freeSingletons: number
  maxNewDualTagSpools: number
  maxNewSingleTagSpools: number
  preferredWeightAvailable: boolean
  activeSpoolCount: number
  isUpstreamSingleDump: boolean
  isWritable: boolean
}

export interface PlannedTag {
  side: number
  dump: DumpEntry
  isMirroredSameUid: boolean
}

export interface ReadyPlan {
  kind: 'READY'
  spoolId: string
  variant: FilamentVariant
  tags: PlannedTag[]
  isNaturalFactoryPair: boolean
  weightTierG: number
  isSampleWeightFallback: boolean
}

export interface ScarcePlan {
  kind: 'SCARCE_SINGLE_DUMP'
  variant: FilamentVariant
  onlyDump: DumpEntry
  isUpstreamOnlyOne: boolean
  canMirrorSameSpool: boolean
}

export interface ExhaustedPlan {
  kind: 'EXHAUSTED'
  variant: FilamentVariant
  activeSpools: SpoolWithAllocations[]
  oldestActiveSpool: SpoolWithAllocations | null
  isUpstreamOnlyOne: boolean
}

export type AllocationPlan = ReadyPlan | ScarcePlan | ExhaustedPlan

export interface ReservationOptions {
  session?: ActiveSessionRecord
  isCurrent?: () => boolean
  preferredWeightG?: number
  allowSameSpoolMirror?: boolean
  forceMirrorOnSingleDump?: boolean
  protocolId?: string
  tagType?: string
  note?: string
  nowMs?: number
}

function weightTier(weight: number, preferred: number): number {
  if (weight === preferred) return 0
  return weight >= 500 ? 1 : 2
}

class Pool {
  free: DumpEntry[] = []
  groups: Map<number, DumpEntry[]> = new Map<number, DumpEntry[]>()
  active: SpoolWithAllocations[] = []

  constructor(variant: FilamentVariant, rows: SpoolWithAllocations[], preferred: number) {
    const uids = new Set<string>()
    const trays = new Set<number>()
    const reclaimed = new Map<string, number>()
    for (const row of rows) {
      if (!hasCatalogAllocation(row)) continue
      const active = row.spool.status === 'ACTIVE'
      if (active && row.spool.variantId === variant.id) this.active.push(row)
      for (const tag of row.allocations) {
        if (active && isActiveTag(tag)) {
          uids.add(tag.uidHex)
          trays.add(tag.trayGroupId)
        }
        if (tag.reclaimedAt !== null) {
          reclaimed.set(tag.uidHex, Math.max(tag.reclaimedAt, reclaimed.get(tag.uidHex) ?? 0))
        }
      }
    }
    this.free = variant.dumps.filter((d: DumpEntry) => !uids.has(d.uidHex.toUpperCase()) && !trays.has(d.trayGroupId))
    this.free.sort((a: DumpEntry, b: DumpEntry) => {
      const uidA = a.uidHex.toUpperCase()
      const uidB = b.uidHex.toUpperCase()
      return weightTier(a.weightG, preferred) - weightTier(b.weightG, preferred) ||
        Number(reclaimed.has(uidA)) - Number(reclaimed.has(uidB)) ||
        (reclaimed.get(uidA) ?? 0) - (reclaimed.get(uidB) ?? 0) ||
        a.dumpIndex - b.dumpIndex || uidA.localeCompare(uidB)
    })
    for (const d of this.free) {
      const group = this.groups.get(d.trayGroupId)
      if (group) group.push(d)
      else this.groups.set(d.trayGroupId, [d])
    }
  }
}

let sequence: number = 0

export class UidAllocator {
  private readonly ledger: SpoolLedgerRepository

  constructor(ledger: SpoolLedgerRepository) {
    this.ledger = ledger
  }

  async computeCapacity(variant: FilamentVariant, preferredWeightG: number = 1000): Promise<VariantCapacity> {
    const rows = await this.ledger.listSpools()
    return this.capacityFromRows(variant, rows, preferredWeightG)
  }

  async computeAllCapacities(variants: FilamentVariant[]): Promise<Map<string, VariantCapacity>> {
    const rows = await this.ledger.listSpools()
    const result = new Map<string, VariantCapacity>()
    for (const v of variants) {
      result.set(v.id, this.capacityFromRows(v, rows, v.defaultWeightG))
    }
    return result
  }

  private capacityFromRows(variant: FilamentVariant, rows: SpoolWithAllocations[], preferredWeightG: number): VariantCapacity {
    const pool = new Pool(variant, rows, preferredWeightG)
    const pairs = Array.from(pool.groups.values()).filter((group: DumpEntry[]) => group.length >= 2).length
    const singles = pool.groups.size - pairs
    return {
      variantId: variant.id, totalDumps: variant.dumps.length, freeDumps: pool.free.length,
      freeNaturalPairs: pairs, freeSingletons: singles, maxNewDualTagSpools: pairs + Math.floor(singles / 2),
      maxNewSingleTagSpools: pool.groups.size, activeSpoolCount: pool.active.length,
      preferredWeightAvailable: pool.free.some((d: DumpEntry) => d.weightG >= preferredWeightG),
      isUpstreamSingleDump: variant.dumps.length === 1, isWritable: variant.dumps.length > 0
    }
  }

  async planAndReserveSpool(variant: FilamentVariant, tagCount: number, accessMode: string = '878787',
    options: ReservationOptions = {}): Promise<AllocationPlan> {
    const preferred = options.preferredWeightG ?? 1000
    const now = options.nowMs ?? Date.now()
    const single = variant.dumps.length === 1
    // A competing reservation may win between the snapshot and the atomic insert. Re-plan against fresh rows.
    while (true) {
      const rows = await this.ledger.listSpools()
      if (options.isCurrent && !options.isCurrent()) throw new Error('Cancelled')
      const pool = new Pool(variant, rows, preferred)
      if (!pool.free.length) {
        const exhausted: ExhaustedPlan = {
          kind: 'EXHAUSTED', variant: variant, activeSpools: pool.active,
          oldestActiveSpool: pool.active[0] ?? null, isUpstreamOnlyOne: single
        }
        return exhausted
      }
      let selected: DumpEntry[]
      let mirrored = false
      const groups = Array.from(pool.groups.values())
      const pair = groups.find((g: DumpEntry[]) => g.length >= 2)
      if (tagCount <= 1) {
        const singleton = groups.find((g: DumpEntry[]) => g.length === 1)
        selected = [singleton ? singleton[0] : pool.free[0]]
      } else if (pair) {
        selected = pair.slice(0, 2)
      } else if (groups.length >= 2) {
        selected = [groups[0][0], groups[1][0]]
      } else if (options.allowSameSpoolMirror && options.forceMirrorOnSingleDump) {
        selected = [pool.free[0], pool.free[0]]
        mirrored = true
      } else {
        const scarce: ScarcePlan = {
          kind: 'SCARCE_SINGLE_DUMP', variant: variant, onlyDump: pool.free[0], isUpstreamOnlyOne: single,
          canMirrorSameSpool: options.allowSameSpoolMirror ?? false
        }
        return scarce
      }
      const id = now.toString(36) + '-' + (++sequence).toString(36)
      if (options.session) options.session.allocationRef = id
      const spool: SpoolRecord = {
        spoolId: id, protocolId: options.protocolId?.trim() || DEFAULT_ECOSYSTEM_ID, variantId: variant.id,
        status: 'ACTIVE', tagCount: selected.length, accessMode: accessMode, createdAt: now,
        emptiedAt: null, note: options.note ?? null, tagType: options.tagType
      }
      const tags: PlannedTag[] = []
      const allocations: TagAllocation[] = []
      for (const d of selected) {
        const side = tags.length + 1
        const tag: PlannedTag = { side: side, dump: d, isMirroredSameUid: mirrored }
        tags.push(tag)
        const allocation: TagAllocation = {
          spoolId: id, side: side, uidHex: d.uidHex.toUpperCase(), trayGroupId: d.trayGroupId, weightG: d.weightG,
          dumpIndex: d.dumpIndex, state: 'RESERVED', writtenAt: null, reclaimedAt: null, isMirroredSameUid: mirrored
        }
        allocations.push(allocation)
      }
      if (!(await this.ledger.reserveSpoolAtomic(spool, allocations, options.session))) continue
      const weight = selected.reduce((min: number, d: DumpEntry) => Math.min(min, d.weightG), selected[0].weightG)
      const ready: ReadyPlan = {
        kind: 'READY', spoolId: id, variant: variant, tags: tags, isNaturalFactoryPair: tagCount > 1 && pair !== undefined,
        weightTierG: weight, isSampleWeightFallback: weight < preferred
      }
      return ready
    }
  }

  markProgress(id: string, side: number, state: WriteProgress, previousUid?: string, session?: ActiveSessionRecord): Promise<boolean> {
    return this.ledger.markProgress(id, side, state, previousUid, session)
  }

  markTagWritten(id: string, side: number, nowMs: number = Date.now(), previousUid?: string, session?: ActiveSessionRecord): Promise<boolean> {
    return this.ledger.markTagWritten(id, side, nowMs, previousUid, session)
  }

  markTagFailed(id: string, side: number): Promise<boolean> {
    return this.ledger.markTagFailed(id, side)
  }

  releaseUnburnedInFlight(id: string, side: number): Promise<boolean> {
    return this.ledger.releaseUnburnedInFlight(id, side)
  }

  cancelUnwrittenSpool(id: string): Promise<boolean> {
    return this.ledger.cancelUnwrittenSpool(id)
  }

  markSpoolEmptyAndReclaim(id: string, nowMs: number = Date.now()): Promise<boolean> {
    return this.ledger.markSpoolEmptyAndReclaim(id, nowMs)
  }

  reclaimWipedCuidUid(uid: string, nowMs: number = Date.now()): Promise<boolean> {
    return this.ledger.reclaimWipedCuidUid(uid, nowMs)
  }
}
