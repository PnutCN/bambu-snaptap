// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { AppSettings, BackupSummary, FilamentVariant, HardwareState as State, ManagePhase, PendingWipeVerification,
  PrinterEcosystem as Eco, TagAction, StudioAppearance, UiServices, UnifiedDecodedTag, VariantMatchCertainty } from './UiModels'
import { allowManagement, formattedGrams, sectorGridAvailable, sectorKind } from './StudioPresentation'
import { WaitingPulse, FactRow, formatSpoolTime, StatusPill, StatusTone } from './Shared'
import { hardwareLabel } from './NfcHardwareGuardBanner'
import { capability, chipLabel, protocol, protocols, Protocol } from './Ecosystems'
import { FilamentVisual } from './SwatchView'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { SpoolHero } from './SpoolHero'

@ComponentV2
struct TapIllustration {
  @Param archive: boolean = false
  @Param waiting: boolean = false
  @Local private appearance: StudioAppearance = UiServices.appearance
  private ctx: CanvasRenderingContext2D = new CanvasRenderingContext2D(new RenderingContextSettings(true))

  @Monitor('appearance.dark', 'archive')
  draw(): void {
    const c = this.ctx
    if (!c.width) return
    const ink = this.appearance.dark ? '#90DAC4' : '#203E36'
    const jade = this.appearance.dark ? '#63E4BA' : '#006A50'
    c.clearRect(0, 0, 168, 132)
    if (this.archive) return
    c.save()
    c.translate(119, 63)
    c.rotate(0.23)
    c.fillStyle = ink
    c.beginPath()
    c.moveTo(-16, -49)
    c.lineTo(16, -49)
    c.quadraticCurveTo(27, -49, 27, -38)
    c.lineTo(27, 38)
    c.quadraticCurveTo(27, 49, 16, 49)
    c.lineTo(-16, 49)
    c.quadraticCurveTo(-27, 49, -27, 38)
    c.lineTo(-27, -38)
    c.quadraticCurveTo(-27, -49, -16, -49)
    c.fill()
    c.fillStyle = this.appearance.dark ? '#213631' : '#EAF0ED'
    for (let i = 0; i < 2; i++) {
      c.beginPath()
      c.arc(-16, -38 + 13 * i, 4.5, 0, Math.PI * 2)
      c.fill()
    }
    c.restore()
    c.lineWidth = 3
    c.strokeStyle = jade
    for (const radius of [16, 26]) {
      c.beginPath()
      c.arc(62, 62, radius, -1.17, -0.26)
      c.stroke()
    }
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Canvas(this.ctx).width(168).height(132).onReady(() => this.draw())
      if (this.archive) {
        Stack() {
          StudioGlyph({ icon: Glyph.Nfc, diameter: 42, tint: D.brandText })
        }.width(72).height(88).backgroundColor(D.card).borderRadius(20)
          .shadow(ShadowStyle.OUTER_DEFAULT_SM).rotate({ angle: 12 }).position({ x: 76, y: 12 })
      }
      FilamentVisual({ mode: 'hero', colorsHex: ['#10A57C'], visualWidth: 106, visualHeight: 85 })
        .position({ x: 0, y: 44 })
      if (!this.archive) {
        Stack().width(12).height(12).borderRadius(6).backgroundColor(D.brand).border({ color: D.card, width: 2, radius: 6 }).position({ x: 56, y: 56 })
        if (this.waiting) {
          WaitingPulse().position({ x: 54, y: 54 })
        }
      }
    }.width(168).height(132).accessibilityLevel('no')
  }
}

@ComponentV2
struct PendingWipeList {
  @Require @Param items: PendingWipeVerification[]
  @Param hardwareReady: boolean = true
  @Event verify: (operationId: string) => void = () => {}
  @Event retryLedger: (operationId: string) => void = () => {}
  @Event dismissLegacy: (operationId: string) => void = () => {}

  build() {
    if (this.items.length > 0) {
      Column({ space: 8 }) {
        if (this.items.length > 1) {
          StatusPill({ text: $r('app.string.inspector_wipe_pending_count', this.items.length), tone: StatusTone.Warning })
        }
        ForEach(this.items, (item: PendingWipeVerification) => {
          Column({ space: 6 }) {
            Text(item.phase === 'RequiresManualReview' ?
              $r('app.string.inspector_wipe_legacy_review_banner', (item.oldUidHex ?? '').slice(-4)) :
              item.phase === 'CardVerifiedPendingLedger' ?
                $r('app.string.inspector_wipe_ledger_retry_banner', (item.oldUidHex ?? '').slice(-4)) :
                $r('app.string.inspector_wipe_verify_banner', (item.oldUidHex ?? '').slice(-4)))
              .fontSize(D.body).fontColor(D.warningText).textAlign(TextAlign.Center)
              .width('100%').padding(10).backgroundColor(D.warningTint).borderRadius(14)
            if (item.phase === 'RequiresManualReview') {
              Button($r('app.string.inspector_wipe_legacy_dismiss_action')).width('100%').height(48)
                .fontColor(D.ink).backgroundColor(D.neutralTint)
                .onClick(() => this.dismissLegacy(item.operationId))
            } else if (item.phase === 'CardVerifiedPendingLedger') {
              Button($r('app.string.inspector_wipe_ledger_retry_action')).width('100%').height(48)
                .fontColor(D.brandOn).backgroundColor(D.brand)
                .onClick(() => this.retryLedger(item.operationId))
            } else {
              Button($r('app.string.inspector_wipe_verify_action')).width('100%').height(48)
                .fontColor(this.hardwareReady ? D.brandOn : D.disabledInk)
                .backgroundColor(this.hardwareReady ? D.brand : D.disabledFill)
                .enabled(this.hardwareReady)
                .onClick(() => this.verify(item.operationId))
            }
          }.width('100%')
        }, (item: PendingWipeVerification) => [item.operationId || item.oldUidHex, item.oldUidHex, item.phase].join('-'))
      }.width('100%').alignItems(HorizontalAlign.Center)
    }
  }
}

@ComponentV2
export struct TapStage {
  @Require @Param state: State
  @Param listening: boolean = false
  @Param reading: boolean = false
  @Param managing: boolean = false
  @Param managePhase: ManagePhase = ManagePhase.Idle
  @Param cancelingManage: boolean = false
  @Param probingClassic: boolean = false
  @Param canProbeClassic: boolean = true
  @Param locked: boolean = false
  @Param saved: boolean = false
  @Param compact: boolean = false
  @Param small: boolean = false
  @Param stageHeight: number = 320
  @Param message: ResourceStr = ''
  @Param error: boolean = false
  @Param pendingWipes: PendingWipeVerification[] = []
  @Param pendingRollbackUid: string = ''
  @Event cancelManage: () => void = () => {}
  @Event retryListen: () => void = () => {}
  @Event probeClassic: () => void = () => {}
  @Event verifyPendingWipe: (operationId: string) => void = () => {}
  @Event retryPendingWipeLedger: (operationId: string) => void = () => {}
  @Event dismissLegacyPendingWipe: (operationId: string) => void = () => {}
  @Event recoverRollback: () => void = () => {}
  @Event choose: () => void = () => {}
  @Event offline: () => void = () => {}
  @Event retry: () => void = () => {}

  @Computed
  get liveActive(): boolean {
    return this.state === State.Ready && (this.listening || this.reading)
  }

  @Computed
  get manageCommitting(): boolean {
    return this.managePhase === ManagePhase.CommittingRf || this.managePhase === ManagePhase.Verifying
  }

  @Computed
  get ledgerOnlyPendingWipes(): PendingWipeVerification[] {
    return this.pendingWipes.filter((item: PendingWipeVerification) =>
      item.phase === 'CardVerifiedPendingLedger' || item.phase === 'RequiresManualReview')
  }

  private nonReadyLabel(): Resource {
    if (this.state === State.NoClassic) return $r('app.string.studio_other')
    if (this.state === State.Disabled) return $r('app.string.inspector_change')
    if (this.state === State.NoHardware) return this.saved ? $r('app.string.view_backups') : $r('app.string.inspector_catalog')
    return $r('app.string.studio_retry')
  }

  private actNonReady(): void {
    if (this.state === State.NoClassic) this.choose()
    else if (this.state === State.NoHardware) this.offline()
    else this.retry()
  }

  @Builder
  controls() {
    Column({ space: 8 }) {
      if (this.state !== State.Ready && !this.managing) {
        Text(hardwareLabel(this.state)).fontSize(D.title).fontWeight(FontWeight.Bold).fontColor(D.ink)
          .textAlign(TextAlign.Center)
        if (!this.compact && !this.small) {
          Text(this.state === State.NoHardware ? $r('app.string.no_hardware') :
            this.state === State.Disabled ? $r('app.string.nfc_off') : this.state === State.NoClassic ?
              $r('app.string.no_classic') : $r('app.string.inspector_stage_hint'))
            .fontSize(D.body).fontColor(D.muted).textAlign(TextAlign.Center)
        }
        if (this.pendingRollbackUid) {
          Text($r('app.string.write_rollback_recovery_hint', this.pendingRollbackUid.slice(-4)))
            .fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.dangerText).textAlign(TextAlign.Center)
            .width('100%').padding(12).backgroundColor(D.dangerTint).borderRadius(D.cardRadius)
        }
        if (this.state === State.NoClassic && this.message) {
          Text(this.message).fontSize(D.body).fontColor(this.error ? D.dangerText : D.brandText)
            .textAlign(TextAlign.Center)
        }
        if (this.ledgerOnlyPendingWipes.length > 0) {
          PendingWipeList({
            items: this.ledgerOnlyPendingWipes,
            hardwareReady: false,
            verify: this.verifyPendingWipe,
            retryLedger: this.retryPendingWipeLedger,
            dismissLegacy: this.dismissLegacyPendingWipe
          })
        }
        if (this.state === State.NoClassic) {
          Button(this.probingClassic ? $r('app.string.inspector_probing_classic') : $r('app.string.inspector_probe_classic'))
            .width('100%').height(48).fontColor(D.brandOn).backgroundColor(D.brand)
            .margin({ top: 8 }).shadow({ radius: 14, color: '#2E006A50', offsetY: 5 })
            .enabled(this.canProbeClassic && !this.probingClassic && !this.managing).onClick(() => this.probeClassic())
          Button(this.nonReadyLabel()).width('100%').height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
            .enabled(!this.locked && !this.probingClassic && !this.managing).onClick(() => this.actNonReady())
        } else {
          Button(this.nonReadyLabel()).width('100%').height(48).fontColor(D.brandOn).backgroundColor(D.brand)
            .margin({ top: 8 }).shadow({ radius: 14, color: '#2E006A50', offsetY: 5 })
            .enabled(!this.locked && !this.probingClassic && !this.managing).onClick(() => this.actNonReady())
        }
      } else if (this.managing) {
        Row({ space: 8 }) {
          if (this.manageCommitting) {
            LoadingProgress().width(18).height(18).color(D.warningText)
          } else {
            WaitingPulse()
          }
          Text(this.manageCommitting ? $r('app.string.inspector_manage_committing') : (this.message || $r('app.string.retap')))
            .fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.warningText).layoutWeight(1)
        }.width('100%').padding(12).backgroundColor(D.warningTint).borderRadius(D.cardRadius)
        Button($r('app.string.cancel')).width('100%').height(48)
          .fontColor(this.manageCommitting || this.cancelingManage ? D.disabledInk : D.ink)
          .backgroundColor(this.manageCommitting || this.cancelingManage ? D.disabledFill : D.neutralTint)
          .enabled(!this.manageCommitting && !this.cancelingManage)
          .onClick(() => this.cancelManage())
      } else if (this.pendingRollbackUid) {
        if (this.reading) {
          Row({ space: 6 }) {
            LoadingProgress().width(16).height(16).color(D.brand)
            StatusPill({ text: $r('app.string.inspector_reading'), tone: StatusTone.Info })
          }.justifyContent(FlexAlign.Center)
        } else if (this.listening) {
          StatusPill({ text: $r('app.string.inspector_live_ready'), tone: StatusTone.Safe })
        }
        Text($r('app.string.write_rollback_recovery_hint', this.pendingRollbackUid.slice(-4)))
          .fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.dangerText).textAlign(TextAlign.Center)
          .width('100%').padding(12).backgroundColor(D.dangerTint).borderRadius(D.cardRadius)
        if (this.message) {
          Text(this.message).fontSize(D.body).fontColor(this.error ? D.dangerText : D.muted).textAlign(TextAlign.Center)
        }
        Button($r('app.string.write_rollback_recovery_action')).width('100%').height(48)
          .fontColor(D.dangerOn).backgroundColor(D.danger).onClick(() => this.recoverRollback())
        if (this.pendingWipes.length > 0) {
          PendingWipeList({
            items: this.pendingWipes,
            hardwareReady: true,
            verify: this.verifyPendingWipe,
            retryLedger: this.retryPendingWipeLedger,
            dismissLegacy: this.dismissLegacyPendingWipe
          })
        }
        if (!this.listening && !this.reading) {
          Button($r('app.string.inspector_retry_listen')).width('100%').height(48)
            .fontColor(D.brandText).backgroundColor(Color.Transparent).onClick(() => this.retryListen())
        }
      } else if (this.listening || this.reading) {
        if (this.reading) {
          Row({ space: 6 }) {
            LoadingProgress().width(16).height(16).color(D.brand)
            StatusPill({ text: $r('app.string.inspector_reading'), tone: StatusTone.Info })
          }.justifyContent(FlexAlign.Center)
        } else {
          StatusPill({ text: $r('app.string.inspector_live_ready'), tone: StatusTone.Safe })
        }
        Text($r('app.string.inspector_wait_title')).fontSize(D.title).fontColor(D.ink).fontWeight(FontWeight.Bold)
          .textAlign(TextAlign.Center)
        Text(this.message || $r('app.string.inspector_stage_hint')).fontSize(D.body)
          .fontColor(this.error ? D.dangerText : D.muted).textAlign(TextAlign.Center)
        if (this.pendingWipes.length > 0) {
          PendingWipeList({
            items: this.pendingWipes,
            hardwareReady: true,
            verify: this.verifyPendingWipe,
            retryLedger: this.retryPendingWipeLedger,
            dismissLegacy: this.dismissLegacyPendingWipe
          })
        }
      } else if (this.locked) {
        Text($r('app.string.inspector_stage')).fontSize(D.title).fontColor(D.ink).fontWeight(FontWeight.Bold)
          .textAlign(TextAlign.Center)
        Text($r('app.string.studio_selection_locked')).fontSize(D.body).fontColor(D.muted).textAlign(TextAlign.Center)
      } else {
        Text($r('app.string.inspector_stage')).fontSize(D.title).fontColor(D.ink).fontWeight(FontWeight.Bold)
          .textAlign(TextAlign.Center)
        Text(this.message || $r('app.string.nfc_unavailable')).fontSize(D.body)
          .fontColor(this.error ? D.dangerText : D.muted).textAlign(TextAlign.Center)
        if (this.pendingWipes.length > 0) {
          PendingWipeList({
            items: this.pendingWipes,
            hardwareReady: true,
            verify: this.verifyPendingWipe,
            retryLedger: this.retryPendingWipeLedger,
            dismissLegacy: this.dismissLegacyPendingWipe
          })
        }
        Button($r('app.string.inspector_retry_listen')).width('100%').height(48).fontColor(D.brandOn)
          .backgroundColor(D.brand).margin({ top: 8 }).shadow({ radius: 14, color: '#2E006A50', offsetY: 5 })
          .onClick(() => this.retryListen())
      }
    }.width('100%').alignItems(HorizontalAlign.Center)
  }

  build() {
    Column({ space: 12 }) {
      if (this.small) {
        StudioGlyph({ icon: Glyph.Nfc, diameter: 42, tint: D.brandText })
        this.controls()
      } else if (this.compact) {
        Row({ space: 12 }) {
          TapIllustration({ archive: this.state !== State.Ready && !this.probingClassic, waiting: this.liveActive || this.managing || this.probingClassic })
          Column() { this.controls() }.layoutWeight(1)
        }.width('100%')
      } else {
        Stack() {
          ForEach(this.stageHeight > 390 ? [138, 186, 234] : [118, 148, 178], (size: number) => {
            Column().width(size).height(size).borderRadius(size / 2)
              .border({ width: 1, color: D.edge, radius: size / 2 })
          }, (size: number, idx: number) => 'ring-' + idx + '-' + size)
          TapIllustration({ archive: this.state !== State.Ready && !this.probingClassic, waiting: this.liveActive || this.managing || this.probingClassic })
            .scale({ x: 1.2, y: 1.2 })
        }.width('100%').height(this.stageHeight > 390 ? 236 : 184)
        this.controls()
      }
    }.width('100%').constraintSize({ minHeight: this.small ? 184 : this.compact ? 156 : this.stageHeight })
      .justifyContent(FlexAlign.Center).padding(this.small ? 12 : 20).borderRadius(D.groupRadius).clip(true)
      .linearGradient({ angle: 150, colors: [[D.brandTint, 0], [D.mist, 0.56], [D.card, 1]] })
      .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
  }
}

@ComponentV2
export struct CapabilityCard {
  @Require @Param ecosystem: Eco
  @Param enabledControl: boolean = true
  @Event choose: () => void = () => {}

  build() {
    Column({ space: 4 }) {
      Row({ space: 10 }) {
        StudioGlyph({ icon: Glyph.Nfc, diameter: 24, tint: D.brandText })
        Text($r('app.string.inspector_capability')).fontSize(D.subtitle).fontColor(D.ink).fontWeight(FontWeight.Bold)
      }.margin({ bottom: 12 })
      Row({ space: 8 }) {
        Text(protocol(this.ecosystem).name).fontSize(D.subtitle).fontColor(D.ink).fontWeight(FontWeight.Medium).layoutWeight(1)
        StudioGlyph({ icon: Glyph.Next, tint: D.muted })
      }.width('100%').constraintSize({ minHeight: 48 }).enabled(this.enabledControl).onClick(() => this.choose())
      Text(capability(this.ecosystem)).fontSize(D.body).fontColor(D.brandText)
      Divider().color(D.divider).margin({ top: 16, bottom: 8 })
      FactRow({ label: $r('app.string.inspector_chip'), value: chipLabel(protocol(this.ecosystem).chip) })
      if (this.ecosystem === Eco.AMS_COMPATIBLE) {
        FactRow({ label: $r('app.string.inspector_supported'), value: 'FUID / CUID' })
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(20).borderRadius(D.groupRadius).backgroundColor(D.card)
      .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
      .shadow({ radius: 12, offsetY: 4, color: '#08002119' })
  }
}

@ComponentV2
export struct BackupShelf {
  @Require @Param summaries: BackupSummary[]
  @Require @Param values: string[]
  @Param failed: boolean = false
  @Param loading: boolean = false
  @Event reload: () => void = () => {}
  @Local private all: boolean = false
  @Local private chosen: number = -1
  @Local private opened: number = -1

  @Monitor('values', 'loading')
  reset(): void {
    this.all = false
    this.chosen = -1
    this.opened = -1
  }

  private name(id: Eco): Resource {
    return protocols.find((p: Protocol) => p.id === id)?.name ?? $r('app.string.inspector_unknown')
  }

  build() {
    Column({ space: 8 }) {
      Row({ space: 10 }) {
        StudioGlyph({ icon: Glyph.Archive, diameter: 24, tint: D.brandText })
        Text(this.failed || this.loading ? $r('app.string.inspector_backups') :
          $r('app.string.inspector_backup_title', this.summaries.length)).fontSize(D.subtitle)
          .fontWeight(FontWeight.Bold).fontColor(D.ink)
      }.margin({ bottom: 8 })
      if (this.loading) {
        LoadingProgress().width(24).height(24)
      } else if (this.failed) {
        Text($r('app.string.inspector_backup_error')).fontSize(D.body).fontColor(D.dangerText)
        Button($r('app.string.retry')).height(48).backgroundColor(D.brandTint).fontColor(D.brandText).onClick(() => this.reload())
      } else if (!this.summaries.length) {
        Text($r('app.string.inspector_no_backup')).fontSize(D.body).fontColor(D.muted).lineHeight(22)
          .width('100%').padding(16).backgroundColor(D.neutralTint).borderRadius(D.cardRadius)
      } else {
        ForEach(this.summaries.slice(0, this.all ? this.summaries.length : 5), (item: BackupSummary) => {
          Row({ space: 8 }) {
            Column({ space: 4 }) {
              Row({ space: 6 }) {
                Text(this.name(item.ecosystem)).fontSize(D.body).fontColor(D.ink)
                if (item.isPartialRead) {
                  StatusPill({ text: $r('app.string.inspector_partial_backup_pill'), tone: StatusTone.Warning })
                } else if (item.hasUnknownAcl) {
                  StatusPill({ text: $r('app.string.inspector_acl_unknown_pill'), tone: StatusTone.Warning })
                }
              }
              Text(formatSpoolTime(item.time)).fontSize(D.micro).fontColor(D.muted)
            }.alignItems(HorizontalAlign.Start).layoutWeight(1)
            Text('••••' + item.suffix).fontSize(D.body).fontColor(D.muted)
            StudioGlyph({ icon: this.chosen === item.index ? Glyph.Down : Glyph.Next, diameter: 16, tint: D.muted })
          }.width('100%').constraintSize({ minHeight: 56 }).accessibilityGroup(true).onClick(() => {
            this.chosen = this.chosen === item.index ? -1 : item.index
            this.opened = -1
          })
          if (this.chosen === item.index) {
            if (this.opened === item.index) {
              Text($r('app.string.inspector_backup_privacy')).fontSize(D.body).fontColor(D.warningText)
              Text(this.values[item.index]).fontSize(D.micro).fontColor(D.ink).wordBreak(WordBreak.BREAK_ALL)
                .copyOption(CopyOptions.LocalDevice).width('100%')
            } else {
              Button($r('app.string.inspector_full_backup')).height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
                .onClick(() => { this.opened = item.index })
            }
          }
        }, (item: BackupSummary) => [item.index, item.time, item.suffix, item.ecosystem,
          item.isPartialRead ? 'p' : 'f', item.hasUnknownAcl ? 'u' : 'k'].join('-'))
        if (this.summaries.length > 5) {
          Button(this.all ? $r('app.string.collapse') : $r('app.string.inspector_all_backups'))
            .height(48).backgroundColor(Color.Transparent).fontColor(D.brandText)
            .onClick(() => { this.all = !this.all; this.opened = -1; this.chosen = -1 })
        }
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(20).borderRadius(D.groupRadius).backgroundColor(D.card)
      .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
      .shadow({ radius: 12, offsetY: 4, color: '#08002119' })
  }
}

@ComponentV2
export struct TagDashboard {
  @Param tag: UnifiedDecodedTag | undefined = undefined
  @Require @Param settings: AppSettings
  @Param variant: FilamentVariant | undefined = undefined
  @Param locked: boolean = false
  @Param managing: boolean = false
  @Param managePhase: ManagePhase = ManagePhase.Idle
  @Param cancelingManage: boolean = false
  @Param listening: boolean = false
  @Param reading: boolean = false
  @Param ready: boolean = true
  @Param hardwareReady: boolean = true
  @Param hardwareState: State = State.Ready
  @Param probingClassic: boolean = false
  @Param canProbeClassic: boolean = true
  @Param message: ResourceStr = ''
  @Param error: boolean = false
  @Param pendingWipes: PendingWipeVerification[] = []
  @Event action: (kind: TagAction) => void = () => {}
  @Event cancelManage: () => void = () => {}
  @Event retryListen: () => void = () => {}
  @Event probeClassic: () => void = () => {}
  @Event verifyPendingWipe: (operationId: string) => void = () => {}
  @Event retryPendingWipeLedger: (operationId: string) => void = () => {}
  @Event dismissLegacyPendingWipe: (operationId: string) => void = () => {}
  @Event compare: () => void = () => {}
  @Local private expanded: boolean = false

  @Computed
  get isExactMatch(): boolean {
    return !!this.variant && (!this.tag?.matchCertainty || this.tag.matchCertainty === VariantMatchCertainty.Exact)
  }

  @Computed
  get manageCommitting(): boolean {
    return this.managePhase === ManagePhase.CommittingRf || this.managePhase === ManagePhase.Verifying
  }

  @Computed
  get ledgerOnlyPendingWipes(): PendingWipeVerification[] {
    return this.pendingWipes.filter((item: PendingWipeVerification) =>
      item.phase === 'CardVerifiedPendingLedger' || item.phase === 'RequiresManualReview')
  }

  @Monitor('tag')
  resetExpanded(): void {
    this.expanded = false
  }

  private signature(): Resource {
    switch (this.tag?.signatureStatus) {
      case 'VALID': return $r('app.string.inspector_signature_valid')
      case 'UNSIGNED': return $r('app.string.inspector_signature_unsigned')
      case 'INVALID': return $r('app.string.inspector_signature_invalid')
      default: return $r('app.string.inspector_unknown_signature')
    }
  }

  @Builder
  identification() {
    if (this.tag?.serialOrTrayId) FactRow({ label: $r('app.string.inspector_serial'), value: this.tag?.serialOrTrayId ?? '' })
    if (this.tag?.materialId) FactRow({ label: $r('app.string.inspector_material_id'), value: this.tag?.materialId ?? '' })
    if (this.tag?.variantId) FactRow({ label: $r('app.string.inspector_variant_id'), value: this.tag?.variantId ?? '' })
    if (this.tag?.productionDate) FactRow({ label: $r('app.string.inspector_date'), value: this.tag?.productionDate ?? '' })
    if (this.tag?.amsAccessMode) FactRow({ label: $r('app.string.inspector_access'), value: this.tag?.amsAccessMode ?? '' })
  }

  @Builder
  management(kind: TagAction) {
    if (this.tag && allowManagement(this.tag, this.settings, kind) &&
      ((kind === TagAction.Restore && this.tag.needsSector0RollbackRecovery === true && this.hardwareReady) ||
        (this.ready && !this.locked))) {
      Button(kind === TagAction.Wipe ? $r('app.string.wipe') :
        (this.tag?.needsSector0RollbackRecovery ? $r('app.string.write_rollback_recovery_action') :
          $r('app.string.inspector_restore')))
        .height(48).width('100%').fontColor(D.dangerText).backgroundColor(D.dangerTint)
        .onClick(() => this.action(kind))
    }
  }

  build() {
    if (this.tag) {
      Column({ space: 12 }) {
        if (this.managing) {
          Row({ space: 8 }) {
            if (this.manageCommitting) {
              LoadingProgress().width(18).height(18).color(D.warningText)
            } else {
              WaitingPulse()
            }
            Text(this.manageCommitting ? $r('app.string.inspector_manage_committing') : (this.message || $r('app.string.retap')))
              .fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.warningText).layoutWeight(1)
          }.width('100%').padding(12).backgroundColor(D.warningTint).borderRadius(D.cardRadius)
        } else if (this.reading) {
          Row({ space: 8 }) {
            LoadingProgress().width(18).height(18).color(D.brand)
            Text($r('app.string.inspector_reading')).fontSize(D.body).fontWeight(FontWeight.Medium)
              .fontColor(D.brandText).layoutWeight(1)
          }.width('100%').padding({ left: 12, right: 12, top: 8, bottom: 8 })
            .backgroundColor(D.infoTint).borderRadius(D.cardRadius)
        } else if (this.listening) {
          Row({ space: 8 }) {
            StatusPill({ text: $r('app.string.inspector_live_ready'), tone: StatusTone.Safe })
            Text($r('app.string.inspector_live_next')).fontSize(D.micro).fontColor(D.muted).layoutWeight(1)
          }.width('100%').alignItems(VerticalAlign.Center)
        }
        if (this.tag?.needsSector0RollbackRecovery) {
          Text($r('app.string.write_read_only_block0_rollback_failed'))
            .fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.dangerText)
            .width('100%').padding(12).backgroundColor(D.dangerTint).borderRadius(D.cardRadius)
        }
        if (this.tag?.isPartialRead) {
          StatusPill({
            text: typeof this.tag?.readableBlockCount === 'number' ?
              $r('app.string.inspector_partial_read_blocks_badge', this.tag?.readableBlockCount ?? 0,
                this.tag?.completeSectorCount ?? this.tag?.readableSectorCount ?? 0) :
              $r('app.string.inspector_partial_read_badge', this.tag?.completeSectorCount ?? this.tag?.readableSectorCount ?? 0),
            tone: StatusTone.Warning
          })
          Text($r('app.string.inspector_partial_read_warning')).fontSize(D.micro).fontColor(D.warningText)
        }
        if (this.tag?.hasUnknownAcl) {
          StatusPill({ text: $r('app.string.inspector_acl_unknown_badge'), tone: StatusTone.Warning })
          if (!this.tag?.isPartialRead) {
            Text($r('app.string.inspector_acl_unknown_full_data_notice')).fontSize(D.micro).fontColor(D.warningText)
          }
        }
        if (this.isExactMatch) {
          StatusPill({ text: $r('app.string.inspector_match') })
        } else if (this.tag?.matchCertainty === VariantMatchCertainty.Ambiguous) {
          StatusPill({ text: $r('app.string.inspector_match_ambiguous', this.tag?.matchCandidateCount ?? 2), tone: StatusTone.Warning })
          Text($r('app.string.inspector_match_manual_hint')).fontSize(D.micro).fontColor(D.warningText)
        } else if (this.tag?.matchCertainty === VariantMatchCertainty.Conflict) {
          StatusPill({ text: $r('app.string.inspector_match_conflict'), tone: StatusTone.Danger })
          Text($r('app.string.inspector_match_manual_hint')).fontSize(D.micro).fontColor(D.dangerText)
        }
        SpoolHero({
          variant: this.isExactMatch ? this.variant : undefined,
          primary: this.tag?.detailedType || this.tag?.materialType || protocol(this.tag?.ecosystem ?? Eco.AMS_COMPATIBLE).name,
          identityId: this.isExactMatch ? (this.tag?.matchedVariantId ?? '') : '',
          actualColors: this.tag?.colorHexes ?? []
        })
        FactRow({
          label: protocol(this.tag?.ecosystem ?? Eco.AMS_COMPATIBLE).name,
          value: this.tag?.techLabel === protocol(this.tag?.ecosystem ?? Eco.AMS_COMPATIBLE).chip ?
            chipLabel(protocol(this.tag?.ecosystem ?? Eco.AMS_COMPATIBLE).chip) : (this.tag?.techLabel ?? '')
        })
        if (this.tag?.isReadOnlyStockSignature) StatusPill({ text: $r('app.string.signature'), tone: StatusTone.Neutral })
        if (this.tag?.signatureStatus) {
          StatusPill({ text: this.signature(), tone: this.tag?.signatureStatus === 'INVALID' ? StatusTone.Danger :
            this.tag?.signatureStatus === 'VALID' ? StatusTone.Safe : StatusTone.Neutral })
        }
        Row({ space: 8 }) {
          Text($r('app.string.inspector_identity')).fontSize(D.body).fontColor(D.muted).layoutWeight(1)
          Text('UID ' + (this.expanded ? (this.tag?.uidHex ?? '') : '••••' + (this.tag?.uidHex ?? '').slice(-4)))
            .fontSize(D.body).fontColor(D.ink).layoutWeight(2).textAlign(TextAlign.End).wordBreak(WordBreak.BREAK_ALL)
          StudioGlyph({ icon: this.expanded ? Glyph.Down : Glyph.Next, diameter: 16, tint: D.muted })
        }.width('100%').constraintSize({ minHeight: 48 }).onClick(() => { this.expanded = !this.expanded })
        if (this.expanded) this.identification()
        if (!this.managing && this.pendingWipes.length > 0) {
          PendingWipeList({
            items: this.pendingWipes,
            hardwareReady: this.hardwareReady,
            verify: this.verifyPendingWipe,
            retryLedger: this.retryPendingWipeLedger,
            dismissLegacy: this.dismissLegacyPendingWipe
          })
        }
        if (!this.managing && this.message) {
          Text(this.message).fontSize(D.body).fontColor(this.error ? D.dangerText : D.muted)
        }
        if (this.managing) {
          Button($r('app.string.cancel')).width('100%').height(48)
            .fontColor(this.manageCommitting || this.cancelingManage ? D.disabledInk : D.ink)
            .backgroundColor(this.manageCommitting || this.cancelingManage ? D.disabledFill : D.neutralTint)
            .enabled(!this.manageCommitting && !this.cancelingManage)
            .onClick(() => this.cancelManage())
        } else {
          Column({ space: 6 }) {
            Button(this.tag?.isPartialRead ? $r('app.string.inspector_backup_partial') : $r('app.string.backup'))
              .height(48).width('100%').fontColor(D.brandOn).backgroundColor(D.brand)
              .enabled(!this.locked).onClick(() => this.action(TagAction.Backup))
            Button(this.isExactMatch && this.tag?.ecosystem !== Eco.SNAPMAKER_U1 && !this.tag?.isReadOnlyStockSignature ?
              !this.ready ? $r('app.string.write_rename') : $r('app.string.inspector_write_same') :
              (this.tag?.matchCertainty === VariantMatchCertainty.Ambiguous || this.tag?.matchCertainty === VariantMatchCertainty.Conflict) ?
                $r('app.string.inspector_choose_manual') : $r('app.string.snap_browse_catalog'))
              .height(48).width('100%').fontColor(D.brandText).backgroundColor(D.brandTint)
              .enabled(!this.locked).onClick(() => this.compare())
            if (this.hardwareState === State.NoClassic) {
              Button(this.probingClassic ? $r('app.string.inspector_probing_classic') : $r('app.string.inspector_probe_classic'))
                .height(48).width('100%').fontColor(D.brandText).backgroundColor(D.brandTint)
                .enabled(this.canProbeClassic && !this.probingClassic).onClick(() => this.probeClassic())
            }
            if (!this.listening && !this.reading && this.hardwareReady && (!this.locked || this.tag?.needsSector0RollbackRecovery === true)) {
              Button($r('app.string.inspector_retry_listen')).height(48).width('100%').fontColor(D.brandText)
                .backgroundColor(Color.Transparent).onClick(() => this.retryListen())
            }
            this.management(TagAction.Wipe)
            this.management(TagAction.Restore)
          }.width('100%')
        }
      }.width('100%').alignItems(HorizontalAlign.Start).padding(20).borderRadius(D.groupRadius).backgroundColor(D.card)
        .border({ width: 0.75, color: D.edge, radius: D.groupRadius })
        .shadow({ radius: 12, offsetY: 4, color: '#08002119' })
    }
  }
}

interface Reading {
  id: string
  label: Resource
  value: string
  gauge?: number
}

@ComponentV2
struct ReadingTile {
  @Require @Param label: Resource
  @Require @Param value: string
  @Param gauge: number | undefined = undefined

  build() {
    Column({ space: 4 }) {
      Text(this.label).fontSize(D.micro).fontColor(D.muted)
      Text(this.value).fontSize(D.cardTitle).fontColor(D.ink)
      if (this.gauge !== undefined) {
        Progress({ value: this.gauge, total: 100 }).width('100%').color(D.gauge).backgroundColor(D.track)
          .style({ strokeWidth: 6 })
      }
    }.width('100%').constraintSize({ minHeight: 72 }).alignItems(HorizontalAlign.Start)
      .padding(12).backgroundColor(D.neutralTint).borderRadius(12)
  }
}

@ComponentV2
struct SectorTile {
  @Require @Param index: number
  @Require @Param raw: string
  @Param selected: boolean = false
  @Require @Param a11yText: Resource
  @Event pick: () => void = () => {}

  @Computed
  get kind(): string { return sectorKind(this.raw) }

  build() {
    Button({ type: ButtonType.Normal }) {
      Column({ space: 2 }) {
        Text(String(this.index).padStart(2, '0')).fontSize(D.body).fontColor(D.ink).fontFeature(D.tabularFeature)
        StudioGlyph({
          icon: ['LOCKED', '07878F'].includes(this.kind) ? Glyph.Lock :
            this.kind === 'UNKNOWN' ? Glyph.Warning : this.kind === '8F0787' ? Glyph.Rescan : Glyph.Info,
          diameter: 16,
          tint: ['LOCKED', '07878F', 'UNKNOWN'].includes(this.kind) ? D.warningText : D.infoText
        })
      }.padding(6)
    }.width('100%').constraintSize({ minWidth: 48, minHeight: 48 }).borderRadius(12)
      .border({ color: this.selected ? D.brand : D.divider, width: this.selected ? 2 : 1, radius: 12 })
      .backgroundColor(this.selected ? D.brandTint : D.neutralTint).accessibilityText(this.a11yText)
      .onClick(() => this.pick())
  }
}

@ComponentV2
export struct PhysicalGrid {
  @Param tag: UnifiedDecodedTag | undefined = undefined
  @Local private widthVp: number = 320
  @Local private selected: number = 0

  @Monitor('tag')
  resetSelected(): void {
    this.selected = 0
  }

  @Computed
  get readings(): Reading[] {
    const t = this.tag
    if (!t) return []
    const low = t.minHotendC ?? 0
    const high = t.maxHotendC ?? 0
    const net = t.spoolWeightG ?? 0
    const result: Reading[] = []
    if (low > 0 || high > 0) {
      result.push({ id: 'nozzle', label: $r('app.string.studio_nozzle'),
        value: (low > 0 && high > 0 ? low + '–' + high : low > 0 ? '≥ ' + low : '≤ ' + high) + ' °C' })
    }
    if (t.bedTempC && t.bedTempC > 0) result.push({ id: 'bed', label: $r('app.string.studio_bed'), value: t.bedTempC + ' °C' })
    if (net > 0) result.push({ id: 'weight', label: $r('app.string.studio_weight'), value: formattedGrams(net) })
    if (t.remainingWeightG !== undefined && t.remainingWeightG >= 0) {
      result.push({ id: 'remaining', label: $r('app.string.remaining_label'), value: formattedGrams(t.remainingWeightG),
        gauge: net > 0 && net >= t.remainingWeightG ? 100 * t.remainingWeightG / net : undefined })
    }
    if (t.filamentLengthM && t.filamentLengthM > 0) {
      result.push({ id: 'length', label: $r('app.string.inspector_length'), value: t.filamentLengthM + ' m' })
    }
    return result
  }

  private meaning(code: string): Resource {
    switch (sectorKind(code)) {
      case '878787': return $r('app.string.inspector_sector_original')
      case '8F0787': return $r('app.string.inspector_sector_reuse')
      case 'FF0780': return $r('app.string.inspector_sector_factory')
      case '07878F': return $r('app.string.inspector_sector_full')
      case 'LOCKED': return $r('app.string.inspector_sector_locked')
      default: return $r('app.string.inspector_unknown')
    }
  }

  private code(raw: string): string {
    const hex = raw.replace(/\s/g, '').toUpperCase()
    return /^[A-F0-9]{6}$/.test(hex) ? hex.slice(0, 2) + ' ' + hex.slice(2, 4) + ' ' + hex.slice(4) : raw
  }

  private modeAt(index: number): string {
    return this.tag?.sectorModes?.[index] ?? ''
  }

  private label(index: number, raw: string): Resource {
    const manager = this.getUIContext().getHostContext()?.resourceManager
    try {
      return $r('app.string.inspector_sector_a11y', index, this.code(raw), manager?.getStringSync(this.meaning(raw).id) ?? '')
    } catch {
      return this.meaning(raw)
    }
  }

  @Builder
  matrix() {
    Column({ space: 8 }) {
      ForEach([0, 1, 2, 3], (row: number) => {
        Row({ space: 8 }) {
          ForEach([0, 1, 2, 3], (col: number) => {
            SectorTile({
              index: row * 4 + col,
              raw: this.modeAt(row * 4 + col),
              selected: this.selected === row * 4 + col,
              a11yText: this.label(row * 4 + col, this.modeAt(row * 4 + col)),
              pick: () => { this.selected = row * 4 + col }
            }).layoutWeight(1)
          }, (col: number) => String(row * 4 + col))
        }.width('100%')
      }, (row: number) => 'row-' + row)
      Text(this.label(this.selected, this.modeAt(this.selected))).fontColor(D.ink).fontSize(D.body)
    }.width(Math.max(216, this.widthVp - 32))
  }

  build() {
    if (this.tag) {
      Column({ space: 12 }) {
        if (this.readings.length) {
          Text($r('app.string.inspector_physical')).fontSize(D.cardTitle).fontColor(D.ink).fontWeight(FontWeight.Medium)
          GridRow({ columns: this.widthVp < 280 || UiServices.appearance.fontScale > 1.3 ? 1 : 2, gutter: 8 }) {
            ForEach(this.readings, (item: Reading) => {
              GridCol() {
                ReadingTile({ label: item.label, value: item.value, gauge: item.gauge })
              }
            }, (item: Reading) => item.id + '-' + item.value + '-' +
              (item.gauge === undefined ? 'none' : item.gauge.toFixed(2)))
          }
        }
        if (this.tag?.sectorModes?.length) {
          Text($r('app.string.inspector_sector_grid')).fontSize(D.cardTitle).fontColor(D.ink)
          if (this.tag && sectorGridAvailable(this.tag)) {
            Scroll() { this.matrix() }.scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off).width('100%')
          } else {
            ForEach(this.tag?.sectorModes ?? [], (raw: string, index: number) => {
              FactRow({ label: $r('app.string.inspector_sector_num', index), value: this.code(raw) })
            }, (raw: string, index: number) => String(index) + '-' + raw)
          }
        }
      }.width('100%').alignItems(HorizontalAlign.Start)
        .padding(this.readings.length || this.tag?.sectorModes?.length ? 16 : 0)
        .backgroundColor(D.card).borderRadius(D.groupRadius)
        .onAreaChange((_old: Area, area: Area) => { this.widthVp = Number(area.width) })
    }
  }
}
