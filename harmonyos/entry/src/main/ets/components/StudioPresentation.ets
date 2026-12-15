// SPDX-License-Identifier: GPL-3.0-or-later
import { HardwareState, PrinterEcosystem as Eco, TagChipFamily } from './UiModels'
import type { FilamentVariant, SpoolRecord, VariantCapacity } from './UiModels'
import { ecosystemMetadata } from '../nfc/PrinterEcosystem'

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
  const hex = raw.trim().replace(/^#/, '')
  if (!/^[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$/.test(hex)) return undefined
  const alpha = hex.length === 8 ? parseInt(hex.slice(6), 16) :
    Number.isFinite(fallbackAlpha) ? Math.min(255, Math.max(0, Math.round(fallbackAlpha))) : 255
  const rgb = hex.slice(0, 6)
  const css = 'rgba(' + parseInt(rgb.slice(0, 2), 16) + ',' + parseInt(rgb.slice(2, 4), 16) + ',' +
    parseInt(rgb.slice(4, 6), 16) + ',' + alpha / 255 + ')'
  return { css: css, argb: '#' + alpha.toString(16).padStart(2, '0') + rgb, translucent: alpha < 255 }
}
