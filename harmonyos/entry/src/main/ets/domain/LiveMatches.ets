// SPDX-License-Identifier: GPL-3.0-or-later
import { MatchReasonKind } from './FilamentMatcher'
import type { MatchCandidate } from './FilamentMatcher'
import type { PrinterEcosystem } from '../nfc/PrinterEcosystem'

export interface FrameTicket {
  id: number
  capture: boolean
  ocr: boolean
}

// One outstanding read, one coalesced shutter intent. Invalidating a ticket never releases
// the in-flight slot until its PixelMap has been released.
export class FrameClock {
  private serial: number = 0
  private current: number = 0
  private lastFrame: number = -Infinity
  private lastOcr: number = -Infinity
  private requested: boolean = false

  invalidate(): void {
    this.serial++
    this.requested = false
    this.lastFrame = -Infinity
    this.lastOcr = -Infinity
  }

  begin(now: number, capture: boolean): FrameTicket | undefined {
    if (this.current) {
      if (capture) this.requested = true
      return undefined
    }
    if (!capture && now - this.lastFrame < 220) return undefined
    this.lastFrame = now
    this.current = ++this.serial
    const ocr = capture || now - this.lastOcr >= 660
    if (ocr) this.lastOcr = now
    return { id: this.current, ocr: ocr, capture: capture }
  }

  valid(ticket: FrameTicket): boolean {
    return this.current === ticket.id && this.serial === ticket.id && !this.requested
  }

  finish(ticket: FrameTicket): boolean {
    if (this.current !== ticket.id) return false
    this.current = 0
    const next = this.requested
    this.requested = false
    return next
  }
}

@ObservedV2
export class LiveRow {
  readonly id: string
  @Trace match: MatchCandidate

  constructor(match: MatchCandidate) {
    this.id = match.variant.id
    this.match = match
  }

  differs(next: MatchCandidate): boolean {
    const old = this.match
    return old.reasonKind !== next.reasonKind || Math.abs(old.scorePercent - next.scorePercent) >= 2 ||
      (old.deltaE === null) !== (next.deltaE === null) || Math.abs((old.deltaE ?? 0) - (next.deltaE ?? 0)) >= 0.5
  }
}

export interface BoundMatch {
  variantId: string
  snapshotVersion: number
  ecosystemId: PrinterEcosystem
}

@ObservedV2
export class LiveMatches {
  @Trace rows: LiveRow[] = []
  private version: number = 0
  private published: number = -Infinity
  private proposed: string = ''
  private repeats: number = 0
  private press?: BoundMatch
  scrolling: boolean = false
  focused: boolean = false

  clear(): void {
    this.rows = []
    this.published = -Infinity
    this.proposed = ''
    this.repeats = 0
    this.press = undefined
    this.scrolling = false
    this.focused = false
    this.version++
  }

  bind(id: string, ecosystem: PrinterEcosystem): void {
    this.press = { variantId: id, snapshotVersion: this.version, ecosystemId: ecosystem }
  }

  cancelPress(): void { this.press = undefined }

  take(id: string, ecosystem: PrinterEcosystem): MatchCandidate | undefined {
    const binding = this.press
    this.press = undefined
    if (binding && (binding.variantId !== id || binding.ecosystemId !== ecosystem ||
      binding.snapshotVersion !== this.version)) return undefined
    return this.rows.find((row: LiveRow) => row.id === id)?.match
  }

  publish(matches: MatchCandidate[], now: number, force: boolean = false): boolean {
    if (this.press || this.scrolling || this.focused) {
      this.repeats = 0
      return false
    }
    const next = matches.map((m: MatchCandidate) => m.variant.id).join('|')
    const order = this.rows.map((row: LiveRow) => row.id).join('|')
    this.repeats = this.proposed === next ? this.repeats + 1 : 1
    this.proposed = next
    const exact = matches.length > 0 && matches[0].reasonKind === MatchReasonKind.EXACT_CODE &&
      (this.rows.length === 0 || this.rows[0].id !== matches[0].variant.id ||
       this.rows[0].match.reasonKind !== MatchReasonKind.EXACT_CODE)
    if (!force && !exact && now - this.published < 520) return false
    const existing = new Map<string, LiveRow>()
    for (const row of this.rows) existing.set(row.id, row)
    const changed = matches.some((m: MatchCandidate) => !existing.has(m.variant.id) || !!existing.get(m.variant.id)?.differs(m))
    const swap = force || exact || !this.rows.length || (this.repeats >= 2 && (changed || matches.length < this.rows.length))
    if (!swap && next !== order) return false
    if (!changed && next === order && !force) return false
    const rows = matches.map((m: MatchCandidate) => {
      const old = existing.get(m.variant.id)
      if (!old) return new LiveRow(m)
      if (old.differs(m)) old.match = m
      return old
    })
    if (next !== order) this.rows = rows
    this.version++
    this.published = now
    return true
  }
}
