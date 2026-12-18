// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { FilamentVariant, HardwareState, LedgerNotes, NoteDraft, PrinterEcosystem as Eco, SpoolRecord, UiServices } from './UiModels'
import { formattedGrams, hardwareStatus, InventoryView, PendingTag, pendingTags, WeightView, weightPresentation } from './StudioPresentation'
import { FactRow, formatSpoolTime, localizedName, StatusPill, StatusTone } from './Shared'
import { Glyph, StudioGlyph } from './StudioGlyph'
import { SpoolHero } from './SpoolHero'
import { FilamentVisual } from './SwatchView'
import { protocol } from './Ecosystems'

@ComponentV2
struct MetricTile {
  @Require @Param title: Resource
  @Require @Param value: ResourceStr

  build() {
    Column({ space: 4 }) {
      Text(this.title).fontSize(D.micro).fontColor(D.muted)
      Text(this.value).fontSize(D.subtitle).fontWeight(FontWeight.Bold).fontColor(D.brandText).fontFeature(D.tabularFeature)
    }.width('100%').alignItems(HorizontalAlign.Start).accessibilityGroup(true)
  }
}

@ComponentV2
export struct InventorySummary {
  @Require @Param data: InventoryView
  @Param compact: boolean = false
  @Param partial: boolean = false
  @Local private expanded: boolean = false

  build() {
    Column({ space: 8 }) {
      if (this.partial) Text($r('app.string.ledger_loaded')).fontSize(D.micro).fontColor(D.warningText)
      if (this.compact) {
        Row({ space: 8 }) {
          Text($r('app.string.ledger_in_use', this.data.active)).fontSize(D.body).fontColor(D.ink)
          Text($r('app.string.ledger_tag_total', this.data.tags)).fontSize(D.body).fontColor(D.muted).layoutWeight(1)
          StudioGlyph({ icon: this.expanded ? Glyph.Down : Glyph.Next, diameter: 16 })
        }.width('100%').constraintSize({ minHeight: 44 }).onClick(() => { this.expanded = !this.expanded })
      }
      if (!this.compact || this.expanded) {
        Row({ space: 8 }) {
          MetricTile({ title: $r('app.string.ledger_metric_active'), value: String(this.data.active) }).layoutWeight(1)
          MetricTile({
            title: $r('app.string.ledger_known_weight'),
            value: this.data.remaining === undefined ?
              $r('app.string.ledger_weight_missing') : formattedGrams(this.data.remaining)
          }).layoutWeight(1)
        }.width('100%')
        if (this.data.known) {
          Text($r('app.string.ledger_known_coverage', this.data.known, this.data.active)).fontSize(D.micro).fontColor(D.muted)
        }
        Divider().color(D.divider)
        Row({ space: 8 }) {
          MetricTile({ title: $r('app.string.ledger_metric_tags'), value: String(this.data.tags) }).layoutWeight(1)
          MetricTile({ title: $r('app.string.ledger_metric_reclaimed'), value: String(this.data.empty) }).layoutWeight(1)
        }.width('100%')
        if (this.data.pending) {
          Text($r('app.string.ledger_pending_count', this.data.pending)).fontColor(D.warningText).fontSize(D.body)
        }
      }
    }.width('100%').alignItems(HorizontalAlign.Start).padding(this.compact && !this.expanded ? 4 : 16)
      .linearGradient({ angle: 135, colors: [[D.brandTint, 0], [D.mist, 0.5], [D.card, 1]] })
      .borderRadius(D.groupRadius).border({ width: 0.75, color: D.edge, radius: D.groupRadius })
  }
}

function sourceLabel(record?: SpoolRecord): Resource {
  return record?.spoolId.startsWith('manual-') ? $r('app.string.ledger_manual_pill') : $r('app.string.ledger_tag_source')
}

@ComponentV2
struct WeightMeter {
  @Param record: SpoolRecord | undefined = undefined
  @Computed
  get weight(): WeightView { return this.record ? weightPresentation(this.record) : { kind: 'unknown' } }

  build() {
    if (this.record) {
      Column({ space: 6 }) {
        if (this.weight.kind === 'known') {
          Row({ space: 8 }) {
            Text(formattedGrams(this.weight.remaining ?? 0) + ' / ' + formattedGrams(this.record?.spoolWeightG ?? 0))
              .fontSize(D.body).fontColor(D.ink).fontFeature(D.tabularFeature).layoutWeight(1)
            Text((this.weight.percent ?? 0) + '%').fontSize(D.body).fontWeight(FontWeight.Medium).fontColor(D.brandText)
          }.width('100%')
          Progress({ value: this.weight.remaining ?? 0, total: Math.max(1, this.record?.spoolWeightG ?? 1), type: ProgressType.Linear })
            .width('100%').color(D.gauge).backgroundColor(D.track).style({ strokeWidth: 6 })
        } else if (this.weight.kind === 'empty') {
          Text($r('app.string.ledger_metric_reclaimed')).fontColor(D.muted).fontSize(D.body)
          if (this.record?.emptiedAt) Text(formatSpoolTime(this.record?.emptiedAt ?? 0)).fontSize(D.micro).fontColor(D.muted)
        } else if (this.weight.kind === 'invalid') {
          Text($r('app.string.ledger_weight_invalid')).fontSize(D.body).fontColor(D.warningText)
        } else {
          Row({ space: 6 }) {
            StudioGlyph({ icon: Glyph.Info, diameter: 16, tint: D.muted })
            Text((this.record?.spoolWeightG ?? 0) > 0 ? $r('app.string.ledger_unknown_weight', formattedGrams(this.record?.spoolWeightG ?? 0)) :
              $r('app.string.ledger_weight_unknown')).fontSize(D.body).fontColor(D.muted).layoutWeight(1)
          }.width('100%')
        }
      }.width('100%').alignItems(HorizontalAlign.Start)
    }
  }
}

@ComponentV2
export struct SpoolCard {
  @Param record: SpoolRecord | undefined = undefined
  @Param variant: FilamentVariant | undefined = undefined
  @Param selected: boolean = false
  @Event select: () => void = () => {}

  build() {
    if (this.record) {
      Column({ space: 12 }) {
        Row({ space: 12 }) {
          FilamentVisual({ variantId: this.record?.variantId ?? '', colorsHex: this.variant?.colorHexes ?? [this.record?.colorHex ?? ''],
            colorType: this.variant?.colorType ?? 'solid', finish: this.variant?.finish ?? 'basic',
            alphaValue: this.variant?.alpha ?? 255, visualWidth: 56, visualHeight: 56 })
          Column({ space: 4 }) {
            Text(this.variant ? localizedName(this.variant) : this.record?.material || this.record?.variantId || '')
              .fontSize(D.cardTitle).fontColor(D.ink).fontWeight(FontWeight.Medium)
            Text(this.variant?.material || this.record?.category || this.record?.material || '').fontSize(D.body).fontColor(D.muted)
            Text(sourceLabel(this.record)).fontSize(D.micro).fontColor(D.muted)
          }.layoutWeight(1).alignItems(HorizontalAlign.Start)
          if (this.selected) StudioGlyph({ icon: Glyph.Check, diameter: 18, tint: D.brand })
        }.width('100%')
        WeightMeter({ record: this.record })
        if (this.record?.pendingUids) StatusPill({ text: $r('app.string.ledger_pending'), tone: StatusTone.Warning })
      }.width('100%').alignItems(HorizontalAlign.Start).padding(12).backgroundColor(D.card).borderRadius(D.cardRadius)
        .border({ width: 2, color: this.selected ? D.brand : Color.Transparent, radius: D.cardRadius })
        .accessibilityGroup(true).onClick(() => this.select())
    }
  }
}

@ComponentV2
struct NoteEditor {
  @Param draft: NoteDraft | undefined = undefined
  @Param locked: boolean = false
  @Event cancel: () => void = () => {}
  @Event save: () => void = () => {}

  build() {
    if (this.draft) {
      Column({ space: 8 }) {
        TextInput({ text: this.draft?.text ?? '', placeholder: $r('app.string.ledger_note_placeholder') })
          .width('100%').height(48).fontColor(D.ink).backgroundColor(D.neutralTint)
          .enabled(!this.locked && !this.draft?.saving)
          .onChange((text: string) => {
            if (this.draft && text !== this.draft.text) this.draft.text = text
          })
        if (this.draft?.failed) Text($r('app.string.storage_error')).fontColor(D.dangerText).fontSize(D.body)
        Row({ space: 8 }) {
          Button($r('app.string.cancel')).layoutWeight(1).height(48).fontColor(D.muted).backgroundColor(Color.Transparent)
            .enabled(!this.draft?.saving).onClick(() => this.cancel())
          Button(this.draft?.saving ? $r('app.string.saving') : this.draft?.failed ? $r('app.string.retry') : $r('app.string.save'))
            .layoutWeight(1).height(48).fontColor(D.brandOn).backgroundColor(D.brand).enabled(!this.draft?.saving && !this.locked)
            .onClick(() => this.save())
        }.width('100%')
      }.width('100%')
    }
  }
}

@ComponentV2
export struct SpoolDetail {
  @Param record: SpoolRecord | undefined = undefined
  @Require @Param notes: LedgerNotes
  @Param variant: FilamentVariant | undefined = undefined
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param locked: boolean = false
  @Event markEmpty: (record: SpoolRecord) => void = () => {}
  @Event save: (record: SpoolRecord, note: string) => Promise<boolean> = async () => false
  @Event write: (v: FilamentVariant, record: SpoolRecord) => void = () => {}
  @Local private fullIds: boolean = false
  @Local private showTags: boolean = false
  private scroll: Scroller = new Scroller()

  @Computed
  get draft(): NoteDraft | undefined { return this.record ? this.notes.drafts.get(this.record.spoolId) : undefined }

  @Computed
  get hasPendingRecovery(): boolean {
    if (!this.record) return false
    return this.record.hasPendingWipe === true || this.record.hasPendingRollback === true ||
      !!UiServices.actions?.hasPendingWipeForSpool?.(this.record.spoolId) ||
      !!UiServices.actions?.hasPendingRollbackForSpool?.(this.record.spoolId)
  }

  @Computed
  get blocked(): boolean {
    return !this.record || !!this.record.pendingUids || this.hasPendingRecovery || this.locked || !!this.draft?.saving
  }

  @Computed
  get readOnly(): boolean {
    return !this.record || this.record.protocolId === Eco.SNAPMAKER_U1 ||
      hardwareStatus(this.hardware, this.record.protocolId) !== HardwareState.Ready
  }

  @Computed
  get spoolKey(): string { return this.record?.spoolId ?? '' }

  @Computed
  get safeWrittenUids(): string[] {
    const uids = this.record?.writtenUids
    return Array.isArray(uids) ? uids.filter((u: string): boolean => typeof u === 'string') : []
  }

  @Monitor('spoolKey')
  reset(): void {
    this.fullIds = false
    this.showTags = false
    this.scroll.scrollEdge(Edge.Top)
  }

  private pendingLabel(state: string): Resource {
    switch (state) {
      case 'IN_FLIGHT': return $r('app.string.ledger_pending')
      case 'TEAR_PENDING': return $r('app.string.ledger_interrupted')
      case 'LEAKY_WRITTEN': return $r('app.string.ledger_leaky')
      case 'SELF_TEST_PENDING': return $r('app.string.ledger_self_check')
      case 'WIPE_PENDING':
      case 'WIPE_LEDGER': return $r('app.string.ledger_wipe_pending')
      case 'WIPE_REVIEW': return $r('app.string.ledger_wipe_review')
      case 'ROLLBACK_PENDING': return $r('app.string.ledger_rollback_pending')
      default: return $r('app.string.ledger_unknown')
    }
  }

  @Builder
  facts() {
    if (this.record) {
      Column() {
        FactRow({ label: $r('app.string.studio_weight'), value: (this.record?.spoolWeightG ?? 0) > 0 ?
          formattedGrams(this.record?.spoolWeightG ?? 0) : $r('app.string.ledger_weight_missing') })
        FactRow({ label: $r('app.string.remaining_label'), value: this.record && weightPresentation(this.record).remaining !== undefined ?
          formattedGrams(this.record.remainingWeightG ?? 0) : this.record?.status === 'EMPTY' ?
            $r('app.string.ledger_metric_reclaimed') : $r('app.string.ledger_weight_missing') })
        FactRow({ label: $r('app.string.write_eco'), value: protocol(this.record?.protocolId ?? Eco.AMS_COMPATIBLE).name })
        FactRow({ label: $r('app.string.ledger_tag_count'), value: String(this.record?.tagCount ?? 0) })
        FactRow({ label: $r('app.string.ledger_source'), value: sourceLabel(this.record) })
        Divider().color(D.divider)
        Row() {
          Text($r('app.string.ledger_tags')).fontColor(D.ink).fontSize(D.body).layoutWeight(1)
          StudioGlyph({ icon: this.showTags ? Glyph.Down : Glyph.Next, diameter: 18, tint: D.muted })
        }.width('100%').constraintSize({ minHeight: 52 }).onClick(() => {
          this.showTags = !this.showTags
          this.fullIds = false
        })
        if (this.showTags) {
          FactRow({ label: $r('app.string.ledger_created'), value: formatSpoolTime(this.record?.createdAt ?? 0) })
          if (this.record?.emptiedAt) {
            FactRow({ label: $r('app.string.ledger_emptied'), value: formatSpoolTime(this.record?.emptiedAt ?? 0) })
          }
          if (this.record?.accessMode) FactRow({ label: $r('app.string.inspector_access'), value: this.record?.accessMode ?? '' })
          if (this.safeWrittenUids.length) {
            ForEach(this.safeWrittenUids, (uid: string, i: number) => {
              FactRow({ label: $r('app.string.write_side_label', i + 1), value: this.fullIds ? uid : '••••' + uid.slice(-4) })
            }, (uid: string, i: number) => this.spoolKey + '-' + i + '-' + uid)
            Button(this.fullIds ? $r('app.string.ledger_hide_tag') : $r('app.string.ledger_see_tag')).height(48)
              .fontColor(D.brandText).backgroundColor(Color.Transparent).onClick(() => { this.fullIds = !this.fullIds })
          }
        }
      }.width('100%').backgroundColor(D.card).padding(12).borderRadius(D.cardRadius)
    }
  }

  @Builder
  notesCard() {
    if (this.record) {
      Column({ space: 8 }) {
        if (this.draft) {
          NoteEditor({
            draft: this.draft,
            locked: this.locked,
            cancel: () => { if (this.record) this.notes.cancel(this.record.spoolId) },
            save: () => { if (this.record) this.notes.save(this.record, this.save) }
          })
        } else {
          Row({ space: 8 }) {
            Text(this.record?.note || $r('app.string.ledger_add_note')).fontSize(D.body).fontColor(D.ink).layoutWeight(1)
            StudioGlyph({ icon: this.record?.note ? Glyph.Edit : Glyph.Add, diameter: 18, tint: D.brandText })
          }.width('100%').constraintSize({ minHeight: 48 }).enabled(!this.locked)
            .accessibilityDescription($r('app.string.ledger_edit_note')).onClick(() => {
              if (this.record) this.notes.open(this.record)
            })
        }
      }.width('100%').padding(12).backgroundColor(D.card).borderRadius(D.cardRadius)
    }
  }

  build() {
    if (this.record) {
      Scroll(this.scroll) {
        Column({ space: 12 }) {
          SpoolHero({ variant: this.variant, compact: true, actualColors: this.variant ? undefined : [this.record?.colorHex ?? ''],
            identityId: this.spoolKey, primary: this.variant ? '' : this.record?.material || this.record?.variantId || '',
            material: this.variant ? '' : this.record?.category ?? '' })
          WeightMeter({ record: this.record })
          this.facts()
          this.notesCard()
          if (typeof this.record?.pendingUids === 'string' && this.record.pendingUids.length > 0) {
            Column({ space: 4 }) {
              Text($r('app.string.ledger_pending_notice')).fontSize(D.body).fontColor(D.warningText)
              ForEach(pendingTags(this.record?.pendingUids ?? ''), (item: PendingTag) => {
                FactRow({ label: this.pendingLabel(item.state), value: '…' + item.suffix })
              }, (item: PendingTag, i: number) => this.spoolKey + '-' + i + '-' + item.state + '-' + item.suffix)
            }.width('100%').padding(12).backgroundColor(D.warningTint).borderRadius(D.cardRadius)
          }
          if (this.variant) {
            Button(this.readOnly ? $r('app.string.write_rename') : $r('app.string.write_again')).width('100%').height(48)
              .backgroundColor(D.brand).fontColor(D.brandOn).enabled(!this.blocked)
              .onClick(() => { if (!this.blocked && this.variant && this.record) this.write(this.variant, this.record) })
          }
          if (this.hasPendingRecovery) {
            Text($r('app.string.ledger_recovery_blocks_empty')).fontSize(D.body).fontColor(D.warningText)
              .width('100%').padding(12).backgroundColor(D.warningTint).borderRadius(D.cardRadius)
          }
          if (this.record?.status === 'ACTIVE') {
            Button($r('app.string.mark_empty_short')).width('100%').height(48).backgroundColor(D.card)
              .fontColor(this.blocked ? D.disabledInk : D.dangerText).enabled(!this.blocked).onClick(() => {
                if (!this.blocked && this.record) this.markEmpty(this.record)
              })
          }
        }.width('100%').alignItems(HorizontalAlign.Start).padding({ bottom: 24 })
      }.align(Alignment.Top).height('100%').width('100%').scrollBar(BarState.Off)
    }
  }
}
