// SPDX-License-Identifier: GPL-3.0-or-later
import { WritePhase as Phase, WriteSessionView } from '../app/WriteSession'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { WriteDraft, AppSettings, PrinterEcosystem as Eco, WriteIntents, WriteStatus, UiServices } from './UiModels'
import { adjustedRemaining, confirmationKey } from './StudioPresentation'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { SliderFeedback } from './WriteFeedback'
import { detail, WaitingPulse } from './Shared'

@ComponentV2
export struct SideSelector {
  @Require @Param draft: WriteDraft
  @Require @Param session: WriteSessionView
  @Require @Param intents: WriteIntents
  @Param narrow: boolean = false

  @Builder
  point(filled: boolean, done: boolean = false, current: boolean = false) {
    Stack() {
      if (done) {
        StudioGlyph({ icon: Glyph.Check, diameter: 16, tint: D.brandOn })
      } else if (filled) {
        Column().width(10).height(10).backgroundColor(D.brand).borderRadius(D.pill)
      }
    }.width(22).height(22).borderRadius(D.pill).backgroundColor(done ? D.brand : Color.Transparent)
      .border({ width: current ? 3 : 1, color: filled || done || current ? D.brand : D.outline, radius: D.pill })
  }

  @Builder
  choice(count: number) {
    Button({ type: ButtonType.Normal }) {
      Column({ space: 4 }) {
        Row() {
          this.point(true)
          Column().width(26).height(12).border({ width: { top: 2, bottom: 2 }, color: D.outline, radius: 0 })
          this.point(count === 2)
        }
        Text(count === 2 ? $r('app.string.write_dual') : $r('app.string.write_single'))
          .fontSize(D.body).fontColor(this.draft.count === count ? D.brandText : D.ink)
      }.padding(8)
    }.layoutWeight(1).borderRadius(16).backgroundColor(this.draft.count === count ? D.brandTint : D.neutralTint)
      .border({ width: this.draft.count === count ? 2 : 0, color: D.brand, radius: 16 })
      .accessibilityText(count === 2 ? $r('app.string.side_dual_a11y') : $r('app.string.side_single_a11y'))
      .enabled(this.session.canEdit && !this.draft.saving)
      .onClick(() => this.intents.updateDraft(this.draft.weight, this.draft.remaining, count))
  }

  @Builder
  step(index: number) {
    Row({ space: 8 }) {
      this.point(false, this.session.completedSides >= index, this.session.completedSides + 1 === index)
      Column({ space: 2 }) {
        Text($r('app.string.write_side_label', index)).fontColor(D.ink).fontSize(D.body)
        if (this.session.completedSides >= index) {
          Text('…' + (index === 1 ? this.session.firstUid ?? this.session.lastUid ?? '' :
            this.session.lastUid ?? '').slice(-4)).fontColor(D.muted).fontSize(D.micro).fontFamily('monospace')
        }
      }.alignItems(HorizontalAlign.Start)
    }.padding(8).constraintSize({ minHeight: 48 })
  }

  build() {
    if (this.session.phase === Phase.Idle) {
      Row({ space: 8 }) {
        this.choice(2)
        this.choice(1)
      }.width('100%')
    } else {
      Flex({ direction: this.narrow ? FlexDirection.Column : FlexDirection.Row,
        justifyContent: FlexAlign.SpaceEvenly }) {
        this.step(1)
        if (this.draft.count === 2) this.step(2)
      }.width('100%').backgroundColor(D.neutralTint).borderRadius(D.cardRadius)
    }
  }
}

@ComponentV2
export struct WeightEditor {
  @Require @Param settings: AppSettings
  @Require @Param draft: WriteDraft
  @Require @Param session: WriteSessionView
  @Require @Param intents: WriteIntents

  build() {
    Column({ space: 4 }) {
      Text($r('app.string.weight', this.draft.weight)).fontSize(D.cardTitle).fontFeature(D.tabularFeature).fontColor(D.ink)
      if (this.settings.selectedEcosystemId === Eco.QIDI_BOX || this.settings.selectedEcosystemId === Eco.OPEN_SPOOL) {
        detail($r('app.string.ledger_weight_only'))
      }
      if (this.session.phase === Phase.Idle) {
        Slider({ min: 50, max: 5000, step: 10, value: this.draft.weight })
          .height(48).width('100%').selectedColor(D.brand).trackColor(D.track)
          .attributeModifier(new SliderFeedback(this.settings.hapticsEnabled))
          .enabled(this.session.canEdit && !this.draft.saving)
          .accessibilityText($r('app.string.studio_weight'))
          .onChange((value: number) => {
            const next = Math.round(value)
            this.intents.updateDraft(next, adjustedRemaining(this.draft.weight, this.draft.remaining, next), this.draft.count)
          })
      }
      if (this.settings.selectedEcosystemId === Eco.OPEN_PRINT_TAG) {
        Text($r('app.string.remaining', this.draft.remaining)).fontSize(D.cardTitle).fontFeature(D.tabularFeature).fontColor(D.ink)
        if (this.session.phase === Phase.Idle) {
          Slider({ min: 0, max: this.draft.weight, step: 1, value: this.draft.remaining })
            .height(48).width('100%').selectedColor(D.brand).trackColor(D.track)
            .attributeModifier(new SliderFeedback(this.settings.hapticsEnabled))
            .enabled(this.session.canEdit && !this.draft.saving)
            .accessibilityText($r('app.string.ledger_known_weight'))
            .onChange((value: number) => this.intents.updateDraft(this.draft.weight, Math.round(value), this.draft.count))
        }
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(12).backgroundColor(D.neutralTint).borderRadius(16)
  }
}

export function noticeFor(status: string): Resource {
  switch (status) {
    case 'Timeout': return $r('app.string.reader_timeout')
    case 'NoClassic': return $r('app.string.studio_classic')
    case WriteStatus.UnsupportedChip: return $r('app.string.wrong_chip')
    case WriteStatus.ReaderUnavailable:
    case 'Disabled':
    case 'NoHardware': return $r('app.string.nfc_unavailable')
    case WriteStatus.LeakyCuidStopped:
    case 'LEAKY_WRITTEN': return $r('app.string.leaky_cuid')
    case WriteStatus.SelfTestInconclusive:
    case 'SELF_TEST_PENDING': return $r('app.string.self_test_failed')
    case WriteStatus.WrittenLedgerFailed: return $r('app.string.written_ledger_failed')
    default: return $r('app.string.operation_failed')
  }
}

@ComponentV2
export struct SessionStage {
  @Require @Param session: WriteSessionView
  @Require @Param intents: WriteIntents
  @Require @Param draft: WriteDraft
  @Require @Param variantId: string
  @Param ready: boolean = true
  @Local private prompt: string = ''
  private bound: string = ''

  private current(): string { return confirmationKey(this.session, this.variantId, this.draft.targetSpoolId) }

  private ask(kind: string): void {
    this.bound = this.current()
    this.prompt = kind
  }

  private confirm(): void {
    const kind = this.prompt
    this.prompt = ''
    if (!kind || !this.bound || this.bound !== this.current() || !this.session.canDismissHost || this.draft.saving) return
    if (kind === 'end') this.intents.abandonSession()
    else if (this.session.phase === Phase.ConfirmOverwrite && this.session.overwriteUid && this.ready) {
      this.intents.confirmOverwrite(this.session.overwriteUid)
    }
  }

  @Monitor('session.operationId', 'session.phase', 'session.sessionId', 'session.tapEpoch', 'session.overwriteUid',
    'session.completedSides', 'variantId', 'draft.targetSpoolId')
  resetConfirmation(): void { this.prompt = '' }

  @Builder
  action(label: Resource, run: () => void, danger: boolean = false) {
    Button(label).height(D.touch).width('100%').backgroundColor(danger ? D.danger : D.brand)
      .fontColor(danger ? D.dangerOn : D.brandOn).onClick(() => run())
  }

  @Builder
  caution(label: Resource) {
    Text(label).width('100%').fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.warningText)
      .padding(12).backgroundColor(D.warningTint).borderRadius(D.cardRadius)
  }

  private stopped(): Resource {
    const status = this.session.statusNotice
    if (status === 'LEAKY_WRITTEN' || status === 'SELF_TEST_PENDING' ||
      status === WriteStatus.LeakyCuidStopped || status === WriteStatus.SelfTestInconclusive) return noticeFor(status)
    return $r('app.string.unknown_write')
  }

  build() {
    Column({ space: 8 }) {
      if (this.session.phase === Phase.WaitingForTag || this.session.phase === Phase.Preparing) {
        Row({ space: 12 }) {
          WaitingPulse()
          Text(this.session.phase === Phase.Preparing ? $r('app.string.write_preparing') :
            $r('app.string.write_wait_side', this.session.completedSides + 1)).fontColor(D.brandText).fontSize(D.cardTitle)
            .layoutWeight(1)
        }.width('100%').padding(12)
        this.action($r('app.string.write_wait_cancel'), () => this.intents.cancelTap())
      } else if (this.session.phase === Phase.CommittingRf) {
        this.caution($r('app.string.write_keep_still'))
      } else if (this.session.phase === Phase.ReconcilingLedger) {
        if (!this.session.readerOwner && !this.draft.saving) {
          this.caution($r('app.string.write_unsaved'))
          this.action($r('app.string.write_ledger_retry'), () => this.intents.refresh())
        } else {
          detail($r('app.string.write_saving_ledger'))
        }
      } else if (this.session.phase === Phase.Completed) {
        Text($r('app.string.write_complete_count', this.session.completedSides)).fontColor(D.brandText).fontSize(D.cardTitle)
        if (this.session.lastUid) {
          Text('…' + this.session.lastUid.slice(-4)).fontSize(D.body).fontColor(D.muted).fontFamily('monospace')
        }
        this.action($r('app.string.done_close'), () => this.intents.close())
      } else {
        if (this.session.phase === Phase.SafetyStopped) this.caution(this.stopped())
        if (this.prompt) {
          this.caution(this.prompt === 'end' ? $r('app.string.abandon_detail') :
            $r('app.string.confirm_overwrite', this.session.overwriteUid.slice(-4)))
          this.action($r('app.string.confirm'), () => this.confirm(), true)
          Button($r('app.string.cancel')).height(48).fontColor(D.ink).backgroundColor(D.neutralTint)
            .onClick(() => { this.prompt = '' })
        } else {
          if (this.draft.endingFailed) this.caution($r('app.string.write_end_failed'))
          if (this.session.phase !== Phase.SafetyStopped) {
            if (!this.ready) {
              this.caution($r('app.string.nfc_unavailable'))
              this.action($r('app.string.studio_retry'), () => this.intents.refresh())
            } else if (this.session.phase === Phase.ConfirmOverwrite) {
              this.caution($r('app.string.write_existing', this.session.overwriteUid.slice(-4)))
              if (this.session.overwriteUid && this.session.canStartTap) {
                this.action($r('app.string.overwrite'), () => this.ask('overwrite'), true)
              }
            } else {
              if (this.session.statusNotice && this.session.statusNotice !== WriteStatus.Success) {
                this.caution(noticeFor(this.session.statusNotice))
              }
              if (this.session.phase === Phase.AwaitingRetapSameTag) {
                this.caution($r('app.string.write_confirm_same'))
              } else if (this.session.phase === Phase.AwaitingSideTwo) {
                detail($r('app.string.second_tag'))
              }
              if (this.session.canStartTap) {
                this.action(this.session.phase === Phase.AwaitingRetapSameTag ? $r('app.string.resume_retap') :
                  $r('app.string.write_side_action', this.session.completedSides + 1), () => this.intents.startWrite())
              }
            }
          }
          if (this.session.isActive && this.session.sessionId && this.session.canDismissHost) {
            Button($r('app.string.abandon_write')).height(48).backgroundColor(Color.Transparent)
              .fontColor(D.dangerText).onClick(() => this.ask('end'))
          }
        }
      }
    }.width('100%')
  }
}
