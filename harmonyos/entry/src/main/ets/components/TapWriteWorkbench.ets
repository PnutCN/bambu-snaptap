// SPDX-License-Identifier: GPL-3.0-or-later
import { LengthMetrics } from '@kit.ArkUI'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { WritePhase as Phase, WriteSessionView } from '../app/WriteSession'
import { WriteDraft, AppSettings, cloneSettings, mediaLabel, MODES, FilamentVariant, PrinterEcosystem as Eco,
  WriteIntents, HardwareState, VariantCapacity, canAllocate, TagChipFamily, WriteStatus } from './UiModels'
import { SliderFeedback } from './WriteFeedback'
import { protocol } from './Ecosystems'
import { bilingualTitle, detail, localizedName, SegmentedToggle, CapacityPill, StatusPill, statusPill, StatusTone } from './Shared'

@ComponentV2
export struct TapWriteWorkbench {
  @Require @Param variant: FilamentVariant
  @Require @Param settings: AppSettings
  @Require @Param intents: WriteIntents
  @Require @Param session: WriteSessionView
  @Require @Param draft: WriteDraft
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param capacity: VariantCapacity | undefined = undefined
  @Param closest: FilamentVariant | undefined = undefined
  @Param inline: boolean = false
  @Local private expanded: boolean = false
  @Local private slotWidth: number = 0
  @Local private shortHost: boolean = false

  @Monitor('variant', 'settings')
  resetLocal(): void {
    this.expanded = false
    this.ending = false
    this.confirming = false
    this.showQuickMode = false
  }

  @Local private showQuickMode: boolean = false
  @Local private ending: boolean = false
  @Local private confirming: boolean = false

  @Computed
  get busy(): boolean { return this.session.readerOwner === 'write' }

  @Computed
  get completed(): number { return this.session.completedSides }

  @Computed
  get overwriteUid(): string { return this.busy ? '' : this.session.overwriteUid }

  @Computed
  get stopped(): boolean {
    return this.session.phase === Phase.SafetyStopped || this.session.phase === Phase.ReconcilingLedger
  }

  @Computed
  get notice(): Resource {
    const status = this.session.statusNotice
    if (this.session.phase === Phase.ReconcilingLedger) {
      return status === WriteStatus.WrittenLedgerFailed ? $r('app.string.written_ledger_failed') : $r('app.string.saving')
    }
    if (this.busy) return $r('app.string.hold_tag')
    if (this.stopped) {
      if (status === 'LEAKY_WRITTEN' || status === WriteStatus.LeakyCuidStopped) return $r('app.string.leaky_cuid')
      if (status === 'SELF_TEST_PENDING' || status === WriteStatus.SelfTestInconclusive) return $r('app.string.self_test_failed')
      return $r('app.string.unknown_write')
    }
    if (status === 'NoClassic') return $r('app.string.no_classic')
    if (status === 'Timeout') return $r('app.string.reader_timeout')
    if (status === WriteStatus.UnsupportedChip) return $r('app.string.wrong_chip')
    if (this.overwriteUid) return $r('app.string.nonblank')
    if (this.session.phase === Phase.AwaitingRetapSameTag) return $r('app.string.retap')
    if (this.session.phase === Phase.AwaitingSideTwo) return $r('app.string.second_tag')
    if (this.session.phase === Phase.Completed) return $r('app.string.verified')
    if (status === WriteStatus.Error) return $r('app.string.operation_failed')
    return status ? $r('app.string.nfc_unavailable') : $r('app.string.write_prompt')
  }

  private hardwareIssue(): Resource | undefined {
    if (this.hardware === HardwareState.Disabled) return $r('app.string.nfc_off')
    if (this.hardware === HardwareState.NoHardware) return $r('app.string.no_hardware')
    if (this.hardware === HardwareState.NoClassic &&
      protocol(this.settings.selectedEcosystemId).chip === TagChipFamily.MIFARE_CLASSIC_1K) return $r('app.string.no_classic')
    return undefined
  }

  private writable(): boolean {
    return !this.hardwareIssue() && canAllocate(this.settings.selectedEcosystemId, this.variant, this.draft.count,
      this.capacity, this.session.isActive)
  }

  private editable(): boolean {
    return this.session.canEdit && !this.draft.saving && this.completed === 0
  }

  private modeTone(): StatusTone {
    if (this.settings.tagType === 'FUID') return StatusTone.Safe
    return StatusTone.Warning
  }

  private modeShortLabel(): Resource {
    if (this.settings.tagType === 'FUID') return $r('app.string.mode_short_fuid')
    return this.settings.cuidAccessMode === 'ORIGINAL_878787'
      ? $r('app.string.mode_short_cuid_87')
      : $r('app.string.mode_short_cuid_8f')
  }

  private quickModeDesc(idx: number): Resource {
    if (idx === 0) return $r('app.string.mode_desc_fuid')
    if (idx === 1) return $r('app.string.mode_desc_cuid_8f')
    return $r('app.string.mode_desc_cuid_87')
  }

  @Builder
  stepperCard(sideIndex: number) {
    Column({ space: 6 }) {
      Row({ space: 6 }) {
        Text($r('app.string.write_side_label', sideIndex + 1))
          .fontSize(12)
          .fontWeight(600)
          .fontColor(this.completed > sideIndex ? D.safeText : (this.completed === sideIndex ? D.brandText : D.muted))
          .layoutWeight(1)
        if (this.completed > sideIndex) {
          Image($r('app.media.check')).width(14).height(14).fillColor(D.safe)
        } else if (this.completed === sideIndex && this.busy) {
          LoadingProgress().width(14).height(14).color(D.brand)
        }
      }.width('100%')

      if (this.completed > sideIndex) {
        Text((sideIndex === 0 ? this.session.firstUid : undefined) ?? this.session.lastUid ?? '')
          .fontSize(13)
          .fontWeight(FontWeight.Bold)
          .fontFamily('monospace')
          .fontFeature(D.tabularFeature)
          .fontColor(D.ink)
          .maxLines(2).wordBreak(WordBreak.BREAK_ALL)
      } else {
        Text(this.completed === sideIndex ? $r('app.string.write_step_ready') : $r('app.string.write_step_waiting'))
          .fontSize(12)
          .fontColor(this.completed === sideIndex ? D.ink : D.tertiary)
          .maxLines(1)
      }
    }
    .layoutWeight(1)
    .padding(12)
    .borderRadius(12)
    .backgroundColor(this.completed > sideIndex ? D.safeTint :
      (this.completed === sideIndex ? D.brandTint : D.cardElevated))
    .border({
      width: this.completed === sideIndex ? 1 : 0.5,
      color: this.completed === sideIndex ? D.brand : D.divider
    })
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  weightsCard() {
    Column({ space: 8 }) {
      if (this.settings.selectedEcosystemId === Eco.QIDI_BOX || this.settings.selectedEcosystemId === Eco.OPEN_SPOOL) {
        detail($r('app.string.ledger_weight_only'))
      }
      Row() {
        Text($r('app.string.weight', this.draft.weight))
          .fontSize(14)
          .fontWeight(600)
          .fontColor(D.ink)
          .fontFeature(D.tabularFeature)
        Blank()
        Text('50–5000 g').fontSize(12).fontColor(D.muted).fontFeature(D.tabularFeature)
      }.width('100%')
      Slider({ min: 50, max: 5000, step: 10, value: this.draft.weight })
        .height(40)
        .selectedColor(D.brand)
        .trackColor(D.neutralTint)
        .attributeModifier(new SliderFeedback(this.settings.hapticsEnabled))
        .enabled(this.editable())
        .onChange((value: number) => {
          this.intents.updateDraft(value, this.draft.remaining === this.draft.weight ? value :
            Math.min(value, this.draft.remaining), this.draft.count)
        })

      if (this.settings.selectedEcosystemId === Eco.OPEN_PRINT_TAG) {
        Divider().color(D.divider).strokeWidth(0.5)
        Row() {
          Text($r('app.string.remaining', this.draft.remaining))
            .fontSize(14)
            .fontWeight(600)
            .fontColor(D.brandText)
            .fontFeature(D.tabularFeature)
          Blank()
          Text(Math.round((this.draft.remaining / Math.max(1, this.draft.weight)) * 100) + '%')
            .fontSize(12)
            .fontColor(D.muted)
            .fontFeature(D.tabularFeature)
        }.width('100%')
        Slider({ min: 0, max: this.draft.weight, step: 1, value: this.draft.remaining })
          .height(40)
          .selectedColor(D.brand)
          .trackColor(D.neutralTint)
          .attributeModifier(new SliderFeedback(this.settings.hapticsEnabled))
          .enabled(this.editable())
          .onChange((value: number) => {
            this.intents.updateDraft(this.draft.weight, value, this.draft.count)
          })
      }
    }
    .width('100%')
    .padding(14)
    .backgroundColor(D.card)
    .borderRadius(D.cardRadius)
    .border({ width: 0.5, color: D.divider })
  }

  @Builder
  fields() {
    if (this.inline) {
      Text(bilingualTitle(this.variant)).fontColor(D.ink).fontSize(19).fontWeight(700)
      Text(this.variant.material + (this.variant.filamentCode ? ' · #' + this.variant.filamentCode : ''))
        .fontColor(D.muted).fontSize(13)
    }
    if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE && !this.session.isActive) {
      CapacityPill({ variant: this.variant, capacity: this.capacity })
      if (this.closest && !this.writable() && this.editable()) {
        Button($r('app.string.use_closest_writable', localizedName(this.closest))).width('100%').fontSize(13)
          .onClick(() => { if (this.closest) this.intents.closest(this.closest) })
      }
    }
    // 1. Ecosystem & AMS medium quick chips
    Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(8), cross: LengthMetrics.vp(6) } }) {
      Row({ space: 4 }) {
        StatusPill({ text: protocol(this.settings.selectedEcosystemId).name, tone: StatusTone.Info })
        if (this.editable()) {
          Text($r('app.string.quick_switch'))
            .fontSize(12)
            .fontWeight(600)
            .fontColor(D.brandText)
        }
      }
      .constraintSize({ minHeight: 36 })
      .responseRegion({ x: 0, y: -6, width: '100%', height: 48 })
      .onClick(() => {
        if (this.editable()) {
          this.intents.chooseEcosystem()
        }
      })

      if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
        Row({ space: 4 }) {
          StatusPill({ text: this.modeShortLabel(), tone: this.modeTone(), mono: false })
          if (this.editable()) {
            Text(this.showQuickMode ? $r('app.string.close') : $r('app.string.quick_switch'))
              .fontSize(12)
              .fontWeight(600)
              .fontColor(D.brandText)
          }
        }
        .constraintSize({ minHeight: 36 })
        .responseRegion({ x: 0, y: -6, width: '100%', height: 48 })
        .onClick(() => {
          if (this.editable()) {
            this.showQuickMode = !this.showQuickMode
          }
        })
      }
    }.width('100%')

    // Inline quick AMS medium picker (FUID Recommended vs CUID Experimental — matches Android 1:1)
    if (this.showQuickMode && this.editable() && this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
      Column({ space: 4 }) {
        ForEach(MODES, (mode: string, idx: number) => {
          Row({ space: 8 }) {
            Column({ space: 4 }) {
              Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(4) } }) {
                Text(mode)
                  .fontSize(14)
                  .fontWeight(mediaLabel(this.settings) === mode ? 600 : FontWeight.Medium)
                  .fontColor(mediaLabel(this.settings) === mode
                    ? (idx === 0 ? D.brandText : D.warningText) : D.ink)
                  .fontFamily('monospace')
                StatusPill({
                  text: idx === 0 ? $r('app.string.settings_fuid_badge') : $r('app.string.mode_badge_experimental'),
                  tone: idx === 0 ? StatusTone.Safe : StatusTone.Warning
                })
              }.width('100%')
              Text(this.quickModeDesc(idx))
                .fontSize(12)
                .fontColor(D.muted)
                .lineHeight(17)
            }.layoutWeight(1).alignItems(HorizontalAlign.Start)

            if (mediaLabel(this.settings) === mode) {
              Image($r('app.media.check')).width(18).height(18).fillColor(idx === 0 ? D.brand : D.warning)
            }
          }
          .width('100%')
          .padding({ left: 12, right: 12, top: 10, bottom: 10 })
          .borderRadius(10)
          .backgroundColor(mediaLabel(this.settings) === mode
            ? (idx === 0 ? D.brandTint : D.warningTint) : Color.Transparent)
          .onClick(() => {
            const next = cloneSettings(this.settings, {
              tagType: idx === 0 ? 'FUID' : 'CUID',
              cuidAccessMode: idx === 2 ? 'ORIGINAL_878787' : 'REUSABLE_8F0787'
            })
            this.intents.updateSettings(next)
            this.showQuickMode = false
          })
        }, (mode: string) => mode)
      }
      .width('100%')
      .padding(8)
      .backgroundColor(D.card)
      .borderRadius(D.cardRadius)
      .border({ width: 0.5, color: D.divider })
    }

    // 2. Dual / Single tag segmented pill toggle (AMS & Creality CFS)
    if ((this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE && this.variant.isWritable) ||
      this.settings.selectedEcosystemId === Eco.CREALITY_CFS) {
      SegmentedToggle({
        leftLabel: $r('app.string.two_tags'),
        rightLabel: $r('app.string.one_tag'),
        selectedIndex: this.draft.count === 2 ? 0 : 1,
        enabledControl: this.editable(),
        onSelect: (idx: number) => {
          this.intents.updateDraft(this.draft.weight, this.draft.remaining, idx === 0 ? 2 : 1)
        }
      })
    }

    // 3. Paired 2-column progress stepper
    if (this.settings.selectedEcosystemId !== Eco.SNAPMAKER_U1 &&
      (this.settings.selectedEcosystemId !== Eco.AMS_COMPATIBLE || this.variant.isWritable)) {
      if (this.draft.count === 2) {
        if (this.slotWidth >= 312) {
          Row({ space: 10 }) {
            this.stepperCard(0)
            this.stepperCard(1)
          }.width('100%')
        } else {
          Row() { this.stepperCard(0) }.width('100%')
          Row() { this.stepperCard(1) }.width('100%')
        }
      } else {
        Row() {
          this.stepperCard(0)
        }.width('100%')
      }
    }

    // 4. Protocol-specific cards (weights or catalog-only / read-only notice)
    if (this.settings.selectedEcosystemId === Eco.SNAPMAKER_U1) {
      Column({ space: 8 }) {
        statusPill($r('app.string.signature'), StatusTone.Warning)
        detail(protocol(Eco.SNAPMAKER_U1).note)
      }
      .width('100%')
      .padding(14)
      .backgroundColor(D.warningTint)
      .borderRadius(D.cardRadius)
      .border({ width: 0.5, color: D.warning })
      .alignItems(HorizontalAlign.Start)
    } else if (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE && !this.variant.isWritable) {
      Column({ space: 6 }) {
        statusPill($r('app.string.capacity_catalog_only'), StatusTone.Neutral)
        detail($r('app.string.catalog_only'))
      }
      .width('100%')
      .padding(14)
      .backgroundColor(D.card)
      .borderRadius(D.cardRadius)
      .border({ width: 0.5, color: D.divider })
      .alignItems(HorizontalAlign.Start)
    } else if (this.settings.selectedEcosystemId !== Eco.AMS_COMPATIBLE) {
      this.weightsCard()
    }

    Row({ space: 8 }) {
      if ((this.variant.nozzleTempMinC > 0 && this.variant.nozzleTempMaxC > 0) || this.variant.bedTempC > 0 ||
        (this.variant.dryingTempC && this.variant.dryingHours)) {
        Button($r('app.string.thermal_details'))
          .height(34)
          .padding({ left: 14, right: 14 })
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(D.brandText)
          .backgroundColor(D.brandTint)
          .borderRadius(D.pill)
          .onClick(() => { this.expanded = !this.expanded })
      }
      if (this.editable()) {
        Button($r('app.string.settings'))
          .height(34)
          .padding({ left: 14, right: 14 })
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(D.ink)
          .backgroundColor(D.cardElevated)
          .borderRadius(D.pill)
          .border({ width: 0.5, color: D.divider })
          .onClick(() => this.intents.openSettings())
      }
    }.width('100%')
    if (this.expanded) {
      Column({ space: 4 }) {
        if (this.variant.nozzleTempMinC > 0 && this.variant.nozzleTempMaxC > 0) {
          detail($r('app.string.hotend', this.variant.nozzleTempMinC, this.variant.nozzleTempMaxC))
        }
        if (this.variant.bedTempC > 0) detail($r('app.string.bed', this.variant.bedTempC))
        if (this.variant.dryingTempC && this.variant.dryingHours) {
          detail($r('app.string.drying', this.variant.dryingTempC, this.variant.dryingHours))
        }
      }
      .width('100%')
      .padding(12)
      .backgroundColor(D.cardElevated)
      .borderRadius(12)
      .alignItems(HorizontalAlign.Start)
    }

    if (this.settings.selectedEcosystemId !== Eco.SNAPMAKER_U1 &&
      (this.settings.selectedEcosystemId !== Eco.AMS_COMPATIBLE || this.variant.isWritable)) {
      if (this.stopped) {
        Column({ space: 8 }) {
          Row({ space: 8 }) {
            Image($r('app.media.warning')).width(20).height(20).fillColor(D.danger)
            Text($r('app.string.write_safety_stop'))
              .fontSize(15)
              .fontWeight(FontWeight.Bold)
              .fontColor(D.dangerText)
          }
          Text(this.notice).fontSize(13).fontColor(D.ink).lineHeight(19)
        }
        .width('100%')
        .padding(14)
        .backgroundColor(D.dangerTint)
        .borderRadius(D.cardRadius)
        .border({ width: 1, color: D.danger })
        .alignItems(HorizontalAlign.Start)
      } else if (this.overwriteUid) {
        Column({ space: 10 }) {
          Row({ space: 8 }) {
            Image($r('app.media.warning')).width(20).height(20).fillColor(D.danger)
            Text($r('app.string.overwrite_guard_title'))
              .fontSize(15)
              .fontWeight(FontWeight.Bold)
              .fontColor(D.dangerText)
          }
          Text(this.notice).fontSize(13).fontColor(D.ink).lineHeight(19)
          Button($r('app.string.overwrite'))
            .height(D.touch)
            .width('100%')
            .fontSize(15)
            .fontWeight(600)
            .fontColor(D.dangerOn)
            .backgroundColor(D.danger)
            .borderRadius(D.pill)
            .enabled(!this.busy)
            .onClick(() => { this.confirming = true })
          if (this.confirming) {
            Text($r('app.string.confirm_overwrite', this.overwriteUid.slice(-4))).fontColor(D.ink)
            Button($r('app.string.confirm')).onClick(() => this.intents.confirmOverwrite(this.overwriteUid))
            Button($r('app.string.cancel')).onClick(() => { this.confirming = false })
          }
        }
        .width('100%')
        .padding(14)
        .backgroundColor(D.dangerTint)
        .borderRadius(D.cardRadius)
        .border({ width: 1, color: D.danger })
        .alignItems(HorizontalAlign.Start)
      }
    }

    if (this.session.phase === Phase.ReconcilingLedger && !this.busy) {
      Button($r('app.string.retry_ledger')).onClick(() => this.intents.refresh())
    } else if (this.session.isActive && this.session.canDismissHost) {
      if (this.ending) {
        Text($r('app.string.abandon_detail')).fontColor(D.ink)
        Button($r('app.string.confirm')).onClick(() => this.intents.abandonSession())
        Button($r('app.string.cancel')).onClick(() => { this.ending = false })
      } else {
        Button($r('app.string.abandon_write')).onClick(() => { this.ending = true })
      }
    }

    // 6. Secondary CTA: Add to Local Ledger only (always clearly available!)
    if (this.completed === 0) {
      Button($r('app.string.add_ledger'))
        .width('100%')
        .height(D.touch)
        .fontSize(14)
        .fontWeight(600)
        .fontColor(this.settings.selectedEcosystemId === Eco.SNAPMAKER_U1 ||
          (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE && !this.variant.isWritable) ? D.brandOn : D.brandText)
        .backgroundColor(this.settings.selectedEcosystemId === Eco.SNAPMAKER_U1 ||
          (this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE && !this.variant.isWritable) ? D.brand : D.brandTint)
        .borderRadius(D.pill)
        .enabled(this.editable())
        .onClick(async () => {
          if (this.editable()) this.intents.saveManual()
        })
    }
  }

  @Builder
  primary() {
    if (this.completed === this.draft.count) {
      Button($r('app.string.done_close')).width('100%').height(48).onClick(() => this.intents.close())
    } else if (!this.stopped && !this.overwriteUid && this.settings.selectedEcosystemId !== Eco.SNAPMAKER_U1 &&
      (this.settings.selectedEcosystemId !== Eco.AMS_COMPATIBLE || this.variant.isWritable)) {
      Text(this.busy ? this.notice : this.hardwareIssue() ?? this.notice)
        .fontSize(13).fontColor(this.writable() ? D.brandText : D.warningText)
        .maxLines(2).textOverflow({ overflow: TextOverflow.Ellipsis })
      if (!this.busy && this.settings.selectedEcosystemId === Eco.AMS_COMPATIBLE) {
        Text(this.settings.tagType === 'CUID' ? $r('app.string.write_cuid_experimental_hint') : $r('app.string.ams_warning'))
          .fontSize(12).fontColor(D.warningText)
      }
      Button(this.busy ? $r('app.string.cancel') : this.draft.count > 1 ?
        $r('app.string.migrate', this.completed + 1, this.draft.count) : $r('app.string.sync_tag'))
        .width('100%').height(48).fontSize(15).fontColor(D.brandOn).backgroundColor(D.brand)
        .enabled(!this.draft.saving && (this.busy ?
          this.session.phase === Phase.WaitingForTag || this.session.phase === Phase.Preparing :
          this.session.canStartTap && this.writable()))
        .onClick(() => {
          if (this.busy) this.intents.cancelTap()
          else if (this.writable()) this.intents.startWrite()
        })
    }
  }

  build() {
    Column({ space: 8 }) {
      Scroll() {
        Column({ space: 10 }) {
          this.fields()
          if (this.shortHost) this.primary()
        }.alignItems(HorizontalAlign.Start).width('100%').padding({ bottom: 8 })
      }.layoutWeight(1).width('100%').align(Alignment.Top).scrollBar(BarState.Off).edgeEffect(EdgeEffect.Spring)
      if (!this.shortHost) this.primary()
    }.width('100%').height('100%')
      .onAreaChange((_old: Area, area: Area) => {
        this.slotWidth = Number(area.width)
        this.shortHost = Number(area.height) < 248
      })
  }
}
