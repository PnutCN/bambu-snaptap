// SPDX-License-Identifier: GPL-3.0-or-later
import { LengthMetrics } from '@kit.ArkUI'
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { listLanes, pageHorizontalMargin, useSideRailTabs } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { FilamentVariant, PrinterEcosystem as Eco, SpoolRecord } from './UiModels'
import { protocol } from './Ecosystems'
import { bilingualTitle, CircularIconBtn, DetailText, Filters, formatSpoolTime, SegmentedToggle, StatusPill, StatusTone } from './Shared'
import { FilamentSwatch } from './SwatchView'

@ComponentV2
struct LedgerMetricCol {
  @Param value: string = '0'
  @Require @Param label: Resource
  @Param highlight: boolean = false

  build() {
    Column({ space: 2 }) {
      Text(this.value)
        .fontSize(22)
        .fontWeight(FontWeight.Bold)
        .fontColor(this.highlight ? D.brandText : D.ink)
        .fontFeature(D.tabularFeature)
        .maxLines(1)
      Text(this.label)
        .fontSize(12)
        .fontColor(D.muted)
        .maxLines(1)
    }.layoutWeight(1).alignItems(HorizontalAlign.Center)
  }
}

@ComponentV2
export struct LedgerTab {
  @Param locked: boolean = false
  @Event confirmEmpty: (record: SpoolRecord) => void = () => {}
  @Param records: SpoolRecord[] = []
  @Param catalog: FilamentVariant[] = []
  @Event editNote: (record: SpoolRecord, note: string) => void = () => {}
  @Event writeAgain: (variant: FilamentVariant, record: SpoolRecord) => void = () => {}

  @Local private slotWidth: number = 0
  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private statusTab: number = 0
  @Local private searchQuery: string = ''
  @Local private ecosystemFilter: string = ''
  @Local private editingRecord: SpoolRecord | undefined = undefined
  @Local private noteDraft: string = ''

  private variantFor(record: SpoolRecord): FilamentVariant | undefined {
    return this.catalog.find((v: FilamentVariant) => v.id === record.variantId)
  }

  @Computed
  get activeSpoolCount(): number {
    let n = 0
    for (const r of this.records) {
      if (r.status === 'ACTIVE') n++
    }
    return n
  }

  @Computed
  get activeTagCount(): number {
    let n = 0
    for (const r of this.records) {
      if (r.status === 'ACTIVE') n += r.tagCount
    }
    return n
  }

  @Computed
  get emptySpoolCount(): number {
    let n = 0
    for (const r of this.records) {
      if (r.status !== 'ACTIVE') n++
    }
    return n
  }

  @Computed
  get distinctBadges(): string[] {
    const badges: string[] = []
    for (const r of this.records) {
      const b = protocol(r.protocolId).badge
      if (!badges.includes(b)) badges.push(b)
    }
    return badges.length > 1 ? [''].concat(badges) : []
  }

  @Computed
  get filtered(): SpoolRecord[] {
    const wantActive = this.statusTab === 0
    const q = this.searchQuery.trim().toLowerCase()
    return this.records.filter((r: SpoolRecord) => {
      if ((r.status === 'ACTIVE') !== wantActive) return false
      if (this.ecosystemFilter && protocol(r.protocolId).badge !== this.ecosystemFilter) return false
      if (!q) return true
      const v = this.variantFor(r)
      const haystack = [
        r.material, r.variantId, r.note ?? '', protocol(r.protocolId).badge,
        v?.nameZh ?? '', v?.nameEn ?? '', v?.filamentCode ?? '',
        (r.writtenUids ?? []).join(' ')
      ].join(' ').toLowerCase()
      return haystack.includes(q)
    })
  }

  @Builder
  kpiSummaryCard() {
    Row() {
      LedgerMetricCol({ value: this.activeSpoolCount.toString(), label: $r('app.string.ledger_metric_active'), highlight: true })
      Divider().vertical(true).height(28).color(D.divider).strokeWidth(0.5)
      LedgerMetricCol({ value: this.activeTagCount.toString(), label: $r('app.string.ledger_metric_tags'), highlight: false })
      Divider().vertical(true).height(28).color(D.divider).strokeWidth(0.5)
      LedgerMetricCol({ value: this.emptySpoolCount.toString(), label: $r('app.string.ledger_metric_reclaimed'), highlight: false })
    }
    .width('100%')
    .padding({ top: 14, bottom: 14, left: 8, right: 8 })
    .backgroundColor(D.card)
    .borderRadius(D.cardRadius)
    .border({ width: 0.5, color: D.divider })
  }

  @Builder
  noteEditorCard() {
    if (this.editingRecord) {
      Column({ space: 10 }) {
        Row() {
          Text($r('app.string.ledger_note_title'))
            .fontSize(15)
            .fontWeight(600)
            .fontColor(D.ink)
            .layoutWeight(1)
          CircularIconBtn({
            icon: $r('app.media.close'),
            iconColor: D.muted,
            bgColor: D.cardElevated,
            btnSize: 32,
            iconSize: 16,
            action: () => {
              this.editingRecord = undefined
            }
          })
        }.width('100%')

        TextInput({ text: this.noteDraft, placeholder: $r('app.string.ledger_note_placeholder') })
          .height(44)
          .backgroundColor(D.cardElevated)
          .fontColor(D.ink)
          .placeholderColor(D.muted)
          .caretStyle({ color: D.brand })
          .borderRadius(12)
          .onChange((val: string) => {
            this.noteDraft = val
          })

        Row({ space: 10 }) {
          Button($r('app.string.cancel'))
            .layoutWeight(1)
            .height(40)
            .fontSize(14)
            .fontColor(D.muted)
            .backgroundColor(D.cardElevated)
            .borderRadius(D.pill)
            .onClick(() => {
              this.editingRecord = undefined
            })
          Button($r('app.string.save'))
            .enabled(!this.locked)
            .layoutWeight(1)
            .height(40)
            .fontSize(14)
            .fontWeight(600)
            .fontColor(D.brandOn)
            .backgroundColor(D.brand)
            .borderRadius(D.pill)
            .onClick(() => {
              if (this.editingRecord) {
                this.editNote(this.editingRecord, this.noteDraft)
              }
              this.editingRecord = undefined
            })
        }.width('100%')
      }
      .width('100%')
      .padding(14)
      .backgroundColor(D.card)
      .borderRadius(D.cardRadius)
      .border({ width: 1, color: D.brand })
    }
  }

  @Builder
  spoolCard(record: SpoolRecord) {
    Column({ space: 10 }) {
      Row({ space: 12 }) {
        FilamentSwatch({
          colorsHex: this.variantFor(record)?.colorHexes ?? [record.colorHex],
          colorType: this.variantFor(record)?.colorType ?? 'solid',
          finish: this.variantFor(record)?.finish ?? 'basic',
          alphaValue: this.variantFor(record)?.alpha ?? 255,
          boxSize: 44,
          cornerRadius: 8
        })

        Column({ space: 3 }) {
          Text(this.variantFor(record) ? bilingualTitle(this.variantFor(record)!) : record.material)
            .fontSize(D.cardTitle)
            .fontWeight(600)
            .fontColor(D.ink)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })

          Row({ space: 6 }) {
            Text(formatSpoolTime(record.createdAt) + (record.accessMode ? ' · ' + record.accessMode : ''))
              .fontSize(12)
              .fontColor(D.muted)
              .fontFeature(D.tabularFeature)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .layoutWeight(1)
            StatusPill({ text: protocol(record.protocolId).badge, tone: StatusTone.Info })
          }.width('100%').alignItems(VerticalAlign.Center)
        }.layoutWeight(1).alignItems(HorizontalAlign.Start)

        CircularIconBtn({
          icon: $r('app.media.edit'),
          iconColor: D.muted,
          bgColor: D.cardElevated,
          label: $r('app.string.ledger_note_title'),
          btnSize: 36,
          iconSize: 16,
          action: () => {
            if (this.locked) return
            this.editingRecord = record
            this.noteDraft = record.note ?? ''
          }
        })
      }.width('100%').alignItems(VerticalAlign.Center)

      if (record.note) {
        Text($r('app.string.ledger_card_note', record.note))
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(D.brandText)
          .width('100%')
      }

      if (record.pendingUids) {
        Row({ space: 6 }) {
          Image($r('app.media.warning')).width(15).height(15).fillColor(D.danger)
          Text($r('app.string.pending_tag', record.pendingUids))
            .fontSize(12)
            .fontColor(D.dangerText)
            .layoutWeight(1)
        }
        .width('100%')
        .padding({ left: 10, right: 10, top: 6, bottom: 6 })
        .backgroundColor(D.dangerTint)
        .borderRadius(8)
      }

      // UID pills & material / weight metadata
      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(6), cross: LengthMetrics.vp(6) } }) {
        StatusPill({ text: record.material, tone: StatusTone.Neutral })
        if (record.writtenUids && record.writtenUids.length > 0) {
          ForEach(record.writtenUids, (uid: string, idx: number) => {
            StatusPill({ text: $r('app.string.ledger_uid_pill', idx + 1, uid), tone: StatusTone.Info, mono: true })
          }, (uid: string, idx: number) => idx + '-' + uid)
        } else if (record.tagCount > 0) {
          StatusPill({ text: $r('app.string.tag_count', record.tagCount), tone: StatusTone.Info })
        } else {
          StatusPill({ text: $r('app.string.ledger_manual_pill'), tone: StatusTone.Neutral })
        }
        StatusPill({
          text: record.protocolId === Eco.OPEN_PRINT_TAG && record.remainingWeightG !== undefined
            ? $r('app.string.remaining', record.remainingWeightG)
            : $r('app.string.weight', record.spoolWeightG),
          tone: StatusTone.Neutral
        })
      }.width('100%')

      if (record.protocolId === Eco.OPEN_PRINT_TAG && record.remainingWeightG !== undefined && record.spoolWeightG > 0) {
        Progress({ value: record.remainingWeightG, total: record.spoolWeightG, type: ProgressType.Linear })
          .width('100%')
          .color(D.brand)
      }

      // Side-by-side actions: Mark Empty + Write Again
      if (record.status === 'ACTIVE' || this.variantFor(record)) {
        Row({ space: 10 }) {
          if (record.status === 'ACTIVE' && !record.pendingUids) {
            Button($r('app.string.mark_empty_short'))
              .layoutWeight(1)
              .height(40)
              .fontSize(13)
              .fontWeight(600)
              .fontColor(D.ink)
              .backgroundColor(D.cardElevated)
              .borderRadius(D.pill)
              .border({ width: 0.5, color: D.divider })
              .enabled(!this.locked && !record.pendingUids)
              .onClick(() => this.confirmEmpty(record))
          }
          if (this.variantFor(record)) {
            Button($r('app.string.write_again'))
              .layoutWeight(1)
              .height(40)
              .fontSize(13)
              .fontWeight(600)
              .fontColor(D.brandText)
              .backgroundColor(D.brandTint)
              .borderRadius(D.pill)
              .enabled(!this.locked && !record.pendingUids)
              .onClick(() => {
                if (this.locked || record.pendingUids) return
                const v = this.variantFor(record)
                if (v) this.writeAgain(v, record)
              })
          }
        }.width('100%')
      }
    }
    .width('100%')
    .padding(14)
    .backgroundColor(D.card)
    .borderRadius(D.cardRadius)
    .border({ width: 0.5, color: D.divider })
  }

  build() {
    Column({ space: 10 }) {
      this.kpiSummaryCard()

      if (this.slotWidth >= 424) {
        Row({ space: 12 }) {
          Column() {
            SegmentedToggle({
              leftLabel: $r('app.string.ledger_filter_active', this.activeSpoolCount),
              rightLabel: $r('app.string.ledger_filter_empty', this.emptySpoolCount),
              selectedIndex: this.statusTab,
              onSelect: (idx: number) => {
                this.statusTab = idx
              }
            })
          }.width(Math.max(212, (this.slotWidth - 12) * 0.45))
          Column() {
            Search({ value: this.searchQuery, placeholder: $r('app.string.ledger_search_placeholder') })
              .height(44)
              .backgroundColor(D.card)
              .fontColor(D.ink)
              .placeholderColor(D.muted)
              .searchIcon({ color: D.muted })
              .caretStyle({ color: D.brand })
              .borderRadius(D.pill)
              .border({ width: 0.5, color: D.divider })
              .onChange((s: string) => {
                this.searchQuery = s
              })
          }.layoutWeight(1)
        }.width('100%').alignItems(VerticalAlign.Center)
      } else {
        SegmentedToggle({
          leftLabel: $r('app.string.ledger_filter_active', this.activeSpoolCount),
          rightLabel: $r('app.string.ledger_filter_empty', this.emptySpoolCount),
          selectedIndex: this.statusTab,
          onSelect: (idx: number) => {
            this.statusTab = idx
          }
        })

        Search({ value: this.searchQuery, placeholder: $r('app.string.ledger_search_placeholder') })
          .height(44)
          .backgroundColor(D.card)
          .fontColor(D.ink)
          .placeholderColor(D.muted)
          .searchIcon({ color: D.muted })
          .caretStyle({ color: D.brand })
          .borderRadius(D.pill)
          .border({ width: 0.5, color: D.divider })
          .onChange((s: string) => {
            this.searchQuery = s
          })
      }

      if (this.distinctBadges.length > 0) {
        Filters({
          options: this.distinctBadges,
          selected: this.ecosystemFilter,
          choose: (b: string) => {
            this.ecosystemFilter = this.ecosystemFilter === b ? '' : b
          }
        })
      }

      this.noteEditorCard()

      if (this.filtered.length === 0) {
        Column({ space: 10 }) {
          DetailText({
            text: this.searchQuery ? $r('app.string.no_results') :
              (this.statusTab === 0 ? $r('app.string.empty_ledger') : $r('app.string.ledger_empty_reclaimed'))
          })
          if (this.searchQuery || this.ecosystemFilter) {
            Button($r('app.string.clear_filters'))
              .height(40)
              .padding({ left: 20, right: 20 })
              .fontSize(13)
              .fontWeight(600)
              .fontColor(D.brandText)
              .backgroundColor(D.brandTint)
              .borderRadius(D.pill)
              .onClick(() => {
                this.searchQuery = ''
                this.ecosystemFilter = ''
              })
          }
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
      } else {
        List({ space: D.gap }) {
          ForEach(this.filtered, (record: SpoolRecord) => {
            ListItem() {
              this.spoolCard(record)
            }
          }, (r: SpoolRecord) => r.spoolId + '-' + r.status + '-' + (r.note ?? '') + '-' + (r.pendingUids ?? '') + '-' + r.tagCount)
        }
        .lanes(listLanes('Ledger', this.slotWidth, false), D.gap)
        .width('100%')
        .layoutWeight(1)
        .scrollBar(BarState.Off)
        .edgeEffect(EdgeEffect.Spring)
        .padding({ bottom: 16 + (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0) })
      }
    }
    .width('100%')
    .height('100%')
    .onAreaChange((_old: Area, area: Area) => {
      this.slotWidth = Math.max(0, Number(area.width) - this.layout.safeLeftVp - this.layout.safeRightVp -
        2 * pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp))
    })
    .padding({
      left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeLeftVp,
      right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp) + this.layout.safeRightVp,
      top: 6
    })
  }
}
