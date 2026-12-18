// SPDX-License-Identifier: GPL-3.0-or-later
import { HardwareState, PrinterEcosystem as Eco, TagChipFamily, TagAction, canAllocate, isProtocolVariantSupported } from './UiModels'
import type { AppSettings, FilamentVariant, SpoolRecord, UnifiedDecodedTag, VariantCapacity } from './UiModels'
import { searchText } from './CatalogData'
import { WritePhase as Phase } from '../app/WriteSession'
import type { WriteSessionView } from '../app/WriteSession'
import { ecosystemMetadata, ecosystems } from '../nfc/PrinterEcosystem'

export interface FilamentNames {
  primary: string
  secondary: string
}

export function filamentNames(v: FilamentVariant, chinese: boolean): FilamentNames {
  const preferred = (chinese ? v.nameZh : v.nameEn).trim()
  const other = (chinese ? v.nameEn : v.nameZh).trim()
  const primary = preferred || other || v.material || v.id
  return { primary: primary, secondary: other !== primary ? other : '' }
}

export type CapacityKind = 'readOnly' | 'hidden' | 'catalog' | 'unknown' | 'dual' | 'single' | 'full'
export interface CapacityView {
  kind: CapacityKind
  allocatable: boolean
  single?: number
  dual?: number
}

export function capacityPresentation(v: FilamentVariant, cap: VariantCapacity | undefined, eco: Eco): CapacityView {
  if (eco !== Eco.AMS_COMPATIBLE) {
    return { kind: ecosystemMetadata(eco).isReadOnlyOnStockFirmware ? 'readOnly' : 'hidden', allocatable: false }
  }
  if (!v.isWritable) return { kind: 'catalog', allocatable: false }
  if (!cap || !Number.isInteger(cap.maxNewDualTagSpools) || !Number.isInteger(cap.maxNewSingleTagSpools) ||
    cap.maxNewDualTagSpools < 0 || cap.maxNewSingleTagSpools < 0) return { kind: 'unknown', allocatable: false }
  const dual = cap.maxNewDualTagSpools
  const single = cap.maxNewSingleTagSpools
  return { kind: dual > 0 ? 'dual' : single > 0 ? 'single' : 'full', allocatable: dual > 0 || single > 0,
    single: single, dual: dual }
}

export interface WeightView {
  kind: 'empty' | 'unknown' | 'invalid' | 'known'
  remaining?: number
  percent?: number
}

export function weightPresentation(r: SpoolRecord): WeightView {
  if (r.status === 'EMPTY') return { kind: 'empty' }
  const net = r.spoolWeightG
  const left = r.remainingWeightG
  if (r.status !== 'ACTIVE' || left === undefined || left === null) return { kind: 'unknown' }
  if (!Number.isFinite(net) || net <= 0 || !Number.isFinite(left) || left < 0 || left > net) return { kind: 'invalid' }
  return { kind: 'known', remaining: left, percent: Math.round(left / net * 100) }
}

export interface InventoryView {
  active: number
  empty: number
  tags: number
  pending: number
  known: number
  remaining?: number
}

export function inventorySummary(records: SpoolRecord[]): InventoryView {
  const seen = new Set<string>()
  const result: InventoryView = { active: 0, empty: 0, tags: 0, pending: 0, known: 0 }
  for (const row of records) {
    if (seen.has(row.spoolId)) continue
    seen.add(row.spoolId)
    if (row.status === 'EMPTY') result.empty++
    if (row.status !== 'ACTIVE') continue
    result.active++
    if (row.pendingUids) result.pending++
    if (!row.spoolId.startsWith('manual-') && Number.isInteger(row.tagCount) && row.tagCount > 0) {
      result.tags += row.tagCount
    }
    const weight = weightPresentation(row)
    if (weight.remaining !== undefined) {
      result.known++
      result.remaining = (result.remaining ?? 0) + weight.remaining
    }
  }
  return result
}

export interface StatusContext {
  tab: number
  hardware: HardwareState
  ecosystem: Eco
  modal?: boolean
  activeSession?: boolean
  workbench?: boolean
}

export function hardwareStatus(state: HardwareState, eco: Eco): HardwareState {
  if (state === HardwareState.NoClassic && ecosystemMetadata(eco).chipFamily !== TagChipFamily.MIFARE_CLASSIC_1K) {
    return HardwareState.Ready
  }
  return state
}

export type StatusOwner = 'modal' | 'workbench' | 'resume' | 'inspector' | 'hud' | 'header' | 'none'

export function statusOwner(context: StatusContext): StatusOwner {
  if (context.modal) return 'modal'
  if (context.workbench) return 'workbench'
  if (context.activeSession) return 'resume'
  if (context.tab === 2) return 'inspector'
  if (hardwareStatus(context.hardware, context.ecosystem) === HardwareState.Ready) return 'none'
  return context.tab === 0 ? 'hud' : 'header'
}

export interface FilamentColor {
  css: string
  argb: string
  translucent: boolean
}

export function filamentColor(raw: string, fallbackAlpha: number = 255): FilamentColor | undefined {
  if (typeof raw !== 'string') return undefined
  const hex = raw.trim().replace(/^#/, '')
  if (!/^[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$/.test(hex)) return undefined
  const alpha = hex.length === 8 ? parseInt(hex.slice(6), 16) :
    Number.isFinite(fallbackAlpha) ? Math.min(255, Math.max(0, Math.round(fallbackAlpha))) : 255
  const rgb = hex.slice(0, 6)
  const css = 'rgba(' + parseInt(rgb.slice(0, 2), 16) + ',' + parseInt(rgb.slice(2, 4), 16) + ',' +
    parseInt(rgb.slice(4, 6), 16) + ',' + alpha / 255 + ')'
  return { css: css, argb: '#' + alpha.toString(16).padStart(2, '0') + rgb, translucent: alpha < 255 }
}

export function availableInCatalog(v: FilamentVariant, caps: Map<string, VariantCapacity>): boolean {
  return caps.size ? capacityPresentation(v, caps.get(v.id), Eco.AMS_COMPATIBLE).allocatable : v.isWritable
}

export function closestAvailable(v: FilamentVariant, target: FilamentVariant | undefined,
  cap: VariantCapacity | undefined): boolean {
  return !!target && target.id !== v.id && v.closestWritableVariantId === target.id &&
    capacityPresentation(target, cap, Eco.AMS_COMPATIBLE).allocatable
}

export function adjustedRemaining(weight: number, remaining: number, next: number): number {
  return remaining === weight ? next : Math.max(0, Math.min(remaining, next))
}

export type WriteBlock = 'none' | 'settings' | 'legacy' | 'hardware' | 'readOnly' | 'material' | 'catalog' | 'capacity' | 'single' | 'full'

export function writeBlock(settings: AppSettings, hardware: HardwareState, variant: FilamentVariant,
  cap: VariantCapacity | undefined, count: number, continuing: boolean): WriteBlock {
  const eco = settings.selectedEcosystemId
  if (ecosystemMetadata(eco).isReadOnlyOnStockFirmware) return 'readOnly'
  if (!continuing && !isProtocolVariantSupported(eco, variant)) return 'material'
  if (hardwareStatus(hardware, eco) !== HardwareState.Ready) return 'hardware'
  if (continuing) return 'none'
  if (eco !== Eco.AMS_COMPATIBLE) return 'none'
  if (settings.cuidAccessMode === 'FULL_LOCK_07878F') return 'legacy'
  const view = capacityPresentation(variant, cap, eco)
  if (view.kind === 'catalog') return 'catalog'
  if (view.kind === 'unknown') return 'capacity'
  if (canAllocate(eco, variant, count, cap, false)) return 'none'
  return count === 2 && view.single ? 'single' : 'full'
}

export function confirmationKey(session: WriteSessionView, variantId: string, target: string = ''): string {
  return [session.sessionId, session.operationId, String(session.tapEpoch), session.phase,
    String(session.completedSides), session.overwriteUid, variantId, target].join('|')
}

export function canSubmitPhase(phase: Phase, overwrite: string, confirmed?: string): boolean {
  if (phase === Phase.ConfirmOverwrite) return !!overwrite && confirmed === overwrite
  return !confirmed && (phase === Phase.Idle || phase === Phase.AwaitingSideTwo || phase === Phase.AwaitingRetapSameTag)
}

export function allowManagement(tag: UnifiedDecodedTag, settings: AppSettings, action: TagAction): boolean {
  if (action === TagAction.Backup) return true
  if (tag.ecosystem !== Eco.AMS_COMPATIBLE || settings.selectedEcosystemId !== tag.ecosystem ||
    tag.isReadOnlyStockSignature) return false
  if (action === TagAction.Restore && tag.needsSector0RollbackRecovery === true && tag.canRestoreCuid === true) {
    return true
  }
  return settings.cuidAccessMode !== 'FULL_LOCK_07878F' && settings.tagType === 'CUID' &&
    (action === TagAction.Wipe ? tag.canWipeCuid === true : tag.canRestoreCuid === true)
}

export function sectorGridAvailable(tag: UnifiedDecodedTag): boolean {
  return tag.techLabel === TagChipFamily.MIFARE_CLASSIC_1K && tag.sectorModes?.length === 16 &&
    tag.sectorModes.every((mode: string) => typeof mode === 'string')
}

export function sectorKind(raw: string): string {
  const code = raw.replace(/\s/g, '').toUpperCase()
  return ['878787', '8F0787', 'FF0780', '07878F', 'LOCKED'].includes(code) ? code : 'UNKNOWN'
}

const VALID_MANUAL_ECOSYSTEMS: string[] = ecosystems.map((e: Eco): string => e)

export interface ParsedManualRows {
  records: SpoolRecord[]
  preservedRaw: string[]
}

export function isValidManualSpoolRecord(raw: Object | null | undefined): boolean {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return false
  const r = raw as SpoolRecord
  if (typeof r.spoolId !== 'string' || !r.spoolId.startsWith('manual-') || r.spoolId.length <= 'manual-'.length) return false
  if (typeof r.protocolId !== 'string' || !VALID_MANUAL_ECOSYSTEMS.includes(r.protocolId)) return false
  if (typeof r.variantId !== 'string') return false
  if (typeof r.material !== 'string') return false
  if (typeof r.colorHex !== 'string') return false
  if (typeof r.createdAt !== 'number' || !Number.isFinite(r.createdAt) || r.createdAt < 0) return false
  if (typeof r.spoolWeightG !== 'number' || !Number.isFinite(r.spoolWeightG) || r.spoolWeightG < 0) return false
  if (r.status !== 'ACTIVE' && r.status !== 'EMPTY') return false
  if (r.category !== undefined && typeof r.category !== 'string') return false
  if (r.accessMode !== undefined && typeof r.accessMode !== 'string') return false
  if (r.emptiedAt !== undefined && r.emptiedAt !== null &&
    (typeof r.emptiedAt !== 'number' || !Number.isFinite(r.emptiedAt) || r.emptiedAt < 0)) return false
  if (r.note !== undefined && r.note !== null && typeof r.note !== 'string') return false
  if (r.pendingUids !== undefined && r.pendingUids !== '') return false
  if (r.writtenUids !== undefined &&
    (!Array.isArray(r.writtenUids) || !r.writtenUids.every((u: string): boolean => typeof u === 'string'))) return false
  if (r.remainingWeightG !== undefined &&
    (typeof r.remainingWeightG !== 'number' || !Number.isFinite(r.remainingWeightG) || r.remainingWeightG < 0)) return false
  if (r.tagCount !== undefined &&
    (typeof r.tagCount !== 'number' || !Number.isInteger(r.tagCount) || r.tagCount < 0)) return false
  return true
}

export function parseManualSpoolRows(rows: string[], catalog: FilamentVariant[]): ParsedManualRows {
  const records: SpoolRecord[] = []
  const preservedRaw: string[] = []
  const seen = new Set<string>()
  for (const s of rows) {
    try {
      const parsedObj = JSON.parse(s) as Object | null
      if (!isValidManualSpoolRecord(parsedObj)) {
        preservedRaw.push(s)
        continue
      }
      const r = parsedObj as SpoolRecord
      if (seen.has(r.spoolId)) {
        preservedRaw.push(s)
        continue
      }
      if (!r.category) r.category = catalog.find((v: FilamentVariant) => v.id === r.variantId)?.category ?? ''
      if (r.accessMode === undefined) r.accessMode = ''
      if (r.emptiedAt === undefined) r.emptiedAt = null
      if (r.note === undefined) r.note = null
      if (r.tagCount === undefined) r.tagCount = 0
      seen.add(r.spoolId)
      records.push(r)
    } catch {
      preservedRaw.push(s)
    }
  }
  return { records: records, preservedRaw: preservedRaw }
}

export function matchesSpool(r: SpoolRecord, variant: FilamentVariant | undefined, protocolName: string, query: string): boolean {
  const q = query.trim().toLowerCase()
  if (!q) return true
  const writtenUids = Array.isArray(r.writtenUids) ?
    r.writtenUids.filter((u: string): boolean => typeof u === 'string').join(' ') : ''
  return [
    typeof r.category === 'string' ? r.category : '',
    typeof r.material === 'string' ? r.material : '',
    typeof r.variantId === 'string' ? r.variantId : '',
    typeof r.protocolId === 'string' ? r.protocolId : '',
    protocolName,
    typeof r.note === 'string' ? r.note : '',
    writtenUids,
    variant ? searchText(variant) : ''
  ].join(' ').toLowerCase().includes(q)
}

export function formattedGrams(value: number): string {
  return String(value).replace(/\B(?=(\d{3})+(?!\d))/g, ' ') + ' g'
}

export interface PendingTag {
  state: string
  suffix: string
}

export function pendingTags(raw: string): PendingTag[] {
  if (typeof raw !== 'string' || !raw.trim()) return []
  return raw.split(',').map((part: string): PendingTag => {
    const fields = part.trim().split(' …')
    return { state: fields[0], suffix: /^[0-9a-fA-F]{4}$/.test(fields[1] ?? '') ? fields[1] : '' }
  })
}
