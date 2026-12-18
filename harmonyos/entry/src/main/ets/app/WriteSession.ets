// SPDX-License-Identifier: GPL-3.0-or-later
import { ecosystems, PrinterEcosystem } from '../nfc/PrinterEcosystem'
import type { CuidAccessMode, TagType } from '../domain/SettingsModels'

export enum WritePhase {
  Idle = 'Idle',
  WaitingForTag = 'WaitingForTag',
  Preparing = 'Preparing',
  ConfirmOverwrite = 'ConfirmOverwrite',
  AwaitingSideTwo = 'AwaitingSideTwo',
  AwaitingRetapSameTag = 'AwaitingRetapSameTag',
  AwaitingRollbackRecovery = 'AwaitingRollbackRecovery',
  CommittingRf = 'CommittingRf',
  ReconcilingLedger = 'ReconcilingLedger',
  SafetyStopped = 'SafetyStopped',
  Completed = 'Completed'
}

export enum ManagePhase {
  Idle = 'Idle',
  WaitingTag = 'WaitingTag',
  CommittingRf = 'CommittingRf',
  Verifying = 'Verifying'
}

export type WritePresentation = 'none' | 'inline' | 'sheet' | 'hoverLower'
export type ReaderOwner = 'write' | 'inspect' | 'manage'

export interface TapPermit {
  readonly owner: ReaderOwner
  readonly sessionId: string
  readonly operationId: string
  readonly sideIndex: number
  readonly tapEpoch: number
}

export interface WriteSessionParams {
  readonly sourceTab: number
  readonly variantId: string
  readonly ecosystemId: PrinterEcosystem
  readonly tagType: TagType
  readonly cuidAccessMode: CuidAccessMode
  readonly dualTag: boolean
  readonly spoolWeightG: number
  readonly remainingWeightG?: number
  readonly targetSpoolId?: string
}

export interface OverwriteContext {
  uid: string
  digest: string
  expires: number
}

// Persist references only. The signed payload is re-read from the versioned offline catalog.
export interface ActiveSessionRecord {
  sessionId: string
  operationId: string
  allocationRef: string
  sideIndex: number
  totalSides: number
  params: WriteSessionParams
  catalogVersion: string
  serial: string
  phase: WritePhase
  firstUid?: string
  originalUid?: string
  targetIdentity?: string
  previousUid?: string
  resumeUids?: string[]
  overwriteSourceBlockDigests?: string[]
  overwriteContext?: OverwriteContext
  committedOperation?: string
  acknowledged?: boolean
}

const VALID_PHASES: string[] = [
  WritePhase.Idle, WritePhase.WaitingForTag, WritePhase.Preparing, WritePhase.ConfirmOverwrite,
  WritePhase.AwaitingSideTwo, WritePhase.AwaitingRetapSameTag, WritePhase.AwaitingRollbackRecovery,
  WritePhase.CommittingRf, WritePhase.ReconcilingLedger, WritePhase.SafetyStopped, WritePhase.Completed
]
const VALID_ECOSYSTEMS: string[] = ecosystems.map((e: PrinterEcosystem): string => e)
const HEX_UID_RE: RegExp = new RegExp('^(?:[0-9A-F]{8}|[0-9A-F]{14}|[0-9A-F]{16})$')
const BLOCK_DIGEST_RE: RegExp = new RegExp('^[0-9A-F]{32}$')

export function isValidActiveSessionRecord(raw: Object | null | undefined, expectedSpoolId?: string): boolean {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return false
  const a = raw as ActiveSessionRecord
  if (typeof a.sessionId !== 'string' || a.sessionId.length === 0) return false
  if (typeof a.allocationRef !== 'string' || a.allocationRef.length === 0) return false
  if (expectedSpoolId && a.allocationRef !== expectedSpoolId) return false
  if (!Number.isInteger(a.sideIndex) || (a.sideIndex !== 1 && a.sideIndex !== 2)) return false
  if (!Number.isInteger(a.totalSides) || (a.totalSides !== 1 && a.totalSides !== 2) || a.sideIndex > a.totalSides) return false
  if (typeof a.operationId !== 'string' || a.operationId !== a.sessionId + '-' + a.sideIndex) return false
  if (typeof a.catalogVersion !== 'string' || typeof a.serial !== 'string') return false
  if (typeof a.phase !== 'string' || !VALID_PHASES.includes(a.phase)) return false
  if (a.acknowledged !== undefined && a.acknowledged !== true && a.acknowledged !== false) return false
  const p = a.params
  if (!p || typeof p !== 'object' || Array.isArray(p)) return false
  if (!Number.isInteger(p.sourceTab) || p.sourceTab < 0 || p.sourceTab > 3) return false
  if (typeof p.variantId !== 'string' || p.variantId.length === 0) return false
  if (typeof p.ecosystemId !== 'string' || !VALID_ECOSYSTEMS.includes(p.ecosystemId)) return false
  if (p.tagType !== 'FUID' && p.tagType !== 'CUID') return false
  if (p.cuidAccessMode !== 'REUSABLE_8F0787' && p.cuidAccessMode !== 'ORIGINAL_878787' &&
    p.cuidAccessMode !== 'FULL_LOCK_07878F') return false
  if (p.dualTag !== true && p.dualTag !== false) return false
  if (a.totalSides !== (p.dualTag ? 2 : 1)) return false
  if (!Number.isInteger(p.spoolWeightG) || p.spoolWeightG <= 0) return false
  if (p.remainingWeightG !== undefined && (!Number.isInteger(p.remainingWeightG) ||
    p.remainingWeightG < 0 || p.remainingWeightG > p.spoolWeightG)) return false
  if (p.targetSpoolId !== undefined && typeof p.targetSpoolId !== 'string') return false
  if (a.firstUid !== undefined && (typeof a.firstUid !== 'string' || !HEX_UID_RE.test(a.firstUid))) return false
  if (a.originalUid !== undefined && (typeof a.originalUid !== 'string' || !HEX_UID_RE.test(a.originalUid))) return false
  if (a.targetIdentity !== undefined && (typeof a.targetIdentity !== 'string' || !HEX_UID_RE.test(a.targetIdentity))) return false
  if (a.previousUid !== undefined && (typeof a.previousUid !== 'string' || !HEX_UID_RE.test(a.previousUid))) return false
  if (a.committedOperation !== undefined && typeof a.committedOperation !== 'string') return false
  if (a.resumeUids !== undefined) {
    if (!Array.isArray(a.resumeUids) || !a.resumeUids.every((u: string): boolean => typeof u === 'string' && HEX_UID_RE.test(u))) {
      return false
    }
  }
  if (a.overwriteSourceBlockDigests !== undefined) {
    if (!Array.isArray(a.overwriteSourceBlockDigests) || a.overwriteSourceBlockDigests.length !== 48 ||
      !a.overwriteSourceBlockDigests.every((d: string): boolean => typeof d === 'string' && BLOCK_DIGEST_RE.test(d))) {
      return false
    }
  }
  if (a.overwriteContext !== undefined) {
    const oc = a.overwriteContext
    if (!oc || typeof oc !== 'object' || Array.isArray(oc) ||
      typeof oc.uid !== 'string' || !HEX_UID_RE.test(oc.uid) ||
      typeof oc.digest !== 'string' || oc.digest.length === 0 ||
      typeof oc.expires !== 'number' || !Number.isSafeInteger(oc.expires) ||
      oc.expires < 1000000000000 || oc.expires > 9999999999999) {
      return false
    }
  }
  return true
}

export type PendingWipePhase = 'AwaitingCardVerify' | 'CardVerifiedPendingLedger' | 'RequiresManualReview'

// The runtime is the sole publisher. No driver handles or protocol buffers escape to ArkUI.
@ObservedV2
export class WriteSessionView {
  @Trace phase: WritePhase = WritePhase.Idle
  @Trace presentation: WritePresentation = 'none'
  @Trace sessionId: string = ''
  @Trace operationId: string = ''
  @Trace tapEpoch: number = 0
  @Trace ownerTab: number = 0
  @Trace params?: WriteSessionParams
  @Trace statusNotice: string = ''
  @Trace completedSides: number = 0
  @Trace firstUid?: string
  @Trace lastUid?: string
  @Trace overwriteUid: string = ''
  @Trace rollbackRecoveryUid: string = ''
  @Trace pendingWipeUid: string = ''
  @Trace pendingWipeExpectedUid: string = ''
  @Trace pendingWipeOperationId: string = ''
  @Trace pendingWipePhase: string = ''
  @Trace pendingWipeCount: number = 0
  @Trace manageOperationId: string = ''
  @Trace managePhase: ManagePhase = ManagePhase.Idle
  @Trace canEdit: boolean = true
  @Trace canSwitchSelection: boolean = true
  @Trace canLeaveTab: boolean = true
  @Trace canStartTap: boolean = true
  @Trace canDismissHost: boolean = true
  @Trace isActive: boolean = false
  @Trace isLocked: boolean = false
  @Trace readerOwner?: ReaderOwner
  @Trace revision: number = 0

  setPhase(phase: WritePhase): void {
    this.phase = phase
    this.isActive = phase !== WritePhase.Idle && phase !== WritePhase.Completed
    const manageCommitting = this.managePhase === ManagePhase.CommittingRf || this.managePhase === ManagePhase.Verifying
    this.isLocked = this.isActive || this.readerOwner !== undefined || manageCommitting
    this.canEdit = !this.isLocked
    this.canSwitchSelection = this.canEdit
    this.canLeaveTab = !this.readerOwner && !manageCommitting &&
      phase !== WritePhase.CommittingRf && phase !== WritePhase.ReconcilingLedger
    this.canDismissHost = this.canLeaveTab
    this.canStartTap = this.canLeaveTab && phase !== WritePhase.SafetyStopped &&
      phase !== WritePhase.AwaitingRollbackRecovery
  }

  setManagePhase(phase: ManagePhase): void {
    this.managePhase = phase
    this.setPhase(this.phase)
  }
}

// A catalog preview has no session. Only a held session may open a sheet on collapse.
export function catalogPresentation(split: boolean, hover: boolean, held: boolean, modal: boolean): WritePresentation {
  if (split && !hover) return 'inline'
  if (!held && !modal) return 'none'
  return hover ? 'hoverLower' : 'sheet'
}
