// SPDX-License-Identifier: GPL-3.0-or-later
import type { PrinterEcosystem } from '../nfc/PrinterEcosystem'
import type { CuidAccessMode, TagType } from '../domain/SettingsModels'

export enum WritePhase {
  Idle = 'Idle',
  WaitingForTag = 'WaitingForTag',
  Preparing = 'Preparing',
  ConfirmOverwrite = 'ConfirmOverwrite',
  AwaitingSideTwo = 'AwaitingSideTwo',
  AwaitingRetapSameTag = 'AwaitingRetapSameTag',
  CommittingRf = 'CommittingRf',
  ReconcilingLedger = 'ReconcilingLedger',
  SafetyStopped = 'SafetyStopped',
  Completed = 'Completed'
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
  overwriteContext?: OverwriteContext
  committedOperation?: string
  acknowledged?: boolean
}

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
    this.isLocked = this.isActive || this.readerOwner !== undefined
    this.canEdit = !this.isLocked
    this.canSwitchSelection = this.canEdit
    this.canLeaveTab = !this.readerOwner && phase !== WritePhase.CommittingRf && phase !== WritePhase.ReconcilingLedger
    this.canDismissHost = this.canLeaveTab
    this.canStartTap = this.canLeaveTab && phase !== WritePhase.SafetyStopped
  }
}

// A catalog preview has no session. Only a held session may open a sheet on collapse.
export function catalogPresentation(split: boolean, hover: boolean, held: boolean, modal: boolean): WritePresentation {
  if (split && !hover) return 'inline'
  if (!held && !modal) return 'none'
  return hover ? 'hoverLower' : 'sheet'
}
