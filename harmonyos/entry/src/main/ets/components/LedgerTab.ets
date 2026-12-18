// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { HardwareState, LedgerBrowse, LedgerNotes, FilamentVariant, PrinterEcosystem as Eco, SpoolRecord,
  StudioDataSource, UiServices } from './UiModels'
import { inventorySummary, InventoryView, matchesSpool } from './StudioPresentation'
import { protocol } from './Ecosystems'
import { SegmentedToggle } from './Shared'
import { InventorySummary, SpoolCard, SpoolDetail } from './SpoolDetail'
import { StudioGlyph, Glyph } from './StudioGlyph'
import { FilamentVisual } from './SwatchView'

@ComponentV2
export struct LedgerTab {
  @Param locked: boolean = false
  @Param records: SpoolRecord[] = []
  @Param catalog: FilamentVariant[] = []
  @Require @Param notes: LedgerNotes
  @Require @Param browse: LedgerBrowse
  @Event editNote: (record: SpoolRecord, note: string) => Promise<boolean> = async () => false
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param loadFailed: boolean = false
  @Param loading: boolean = false
  @Event retry: () => void = () => {}
  @Event openCatalog: () => void = () => {}
  @Event snap: () => void = () => {}
  @Event confirmEmpty: (record: SpoolRecord) => void = () => {}
  @Event writeAgain: (variant: FilamentVariant, record: SpoolRecord) => void = () => {}
  @Local layout: WindowLayoutState = connectWindowLayout()
  private source: StudioDataSource = new StudioDataSource()
  private visibleList: boolean = false
  private list: ListScroller = new ListScroller()

  @Computed
  get studio(): StudioLayout { return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale) }

  @Computed
  get inventory(): InventoryView { return inventorySummary(this.records) }

  @Computed
  get variants(): Map<string, FilamentVariant> {
    const result = new Map<string, FilamentVariant>()
    for (const item of this.catalog) result.set(item.id, item)
    return result
  }

  @Computed
  get byId(): Map<string, SpoolRecord> {
    const result = new Map<string, SpoolRecord>()
    for (const item of this.records) if (!result.has(item.spoolId)) result.set(item.spoolId, item)
    return result
  }

  @Computed
  get protocols(): Eco[] { return Array.from(new Set(this.records.map((r: SpoolRecord) => r.protocolId))) }

  private name(eco: Eco): string {
    const p = protocol(eco)
    try {
      return p.badge + ' ' + (this.getUIContext().getHostContext()?.resourceManager.getStringSync(p.name.id) ?? '')
    } catch {
      return p.badge
    }
  }

  @Computed
  get results(): string[] {
    return Array.from(this.byId.values()).filter((r: SpoolRecord) =>
      r.status === (this.browse.empty ? 'EMPTY' : 'ACTIVE') &&
      (!this.browse.protocolId || r.protocolId === this.browse.protocolId) &&
      matchesSpool(r, this.variants.get(r.variantId), this.browse.query ? this.name(r.protocolId) : '', this.browse.query))
      .map((r: SpoolRecord) => r.spoolId)
  }

  @Computed
  get current(): SpoolRecord | undefined {
    return this.byId.get(this.results.includes(this.browse.selected) ? this.browse.selected : this.results[0])
  }

  aboutToAppear(): void { this.reload() }

  @Monitor('results', 'records', 'catalog', 'browse.selected', 'browse.query', 'browse.protocolId', 'browse.empty', 'studio')
  reload(): void {
    this.source.reload(this.results)
    if (this.records.length && !this.results.includes(this.browse.selected)) {
      if (this.browse.selected) this.browse.detail = false
      this.browse.selected = this.results[0] ?? ''
    }
  }

  @Monitor('browse.query', 'browse.protocolId', 'browse.empty')
  resetAnchor(): void {
    this.browse.anchor = ''
    if (this.visibleList) {
      try {
        if (this.list.currentOffset().yOffset > 1) this.list.scrollEdge(Edge.Top)
      } catch {
        this.list.scrollEdge(Edge.Top)
      }
    }
  }

  private open(record: SpoolRecord): void {
    this.browse.selected = record.spoolId
    this.browse.detail = true
  }

  @Builder
  failure() {
    Row({ space: 8 }) {
      Text($r('app.string.ledger_partial')).fontSize(D.body).fontColor(D.warningText).layoutWeight(1)
      Button($r('app.string.retry')).fontColor(D.warningText).backgroundColor(D.warningTint)
        .height(48).onClick(() => this.retry())
    }.width('100%')
  }

  @Builder
  listHeader() {
    Column({ space: 8 }) {
      if (this.loading) LoadingProgress().width(24).height(24)
      if (this.loadFailed) this.failure()
      InventorySummary({ data: this.inventory, partial: this.loadFailed,
        compact: this.studio.ledger.isSmallSquare || this.studio.ledger.isShortLandscape || !!this.studio.hover })
      SegmentedToggle({ leftLabel: $r('app.string.ledger_filter_active', this.inventory.active),
        rightLabel: $r('app.string.ledger_filter_empty', this.inventory.empty), selectedIndex: this.browse.empty ? 1 : 0,
        onSelect: (index: number) => { this.browse.empty = index === 1 } })
      Row({ space: 8 }) {
        Search({ value: this.browse.query, placeholder: $r('app.string.ledger_search_placeholder') })
          .height(48).layoutWeight(1).backgroundColor(D.card).borderRadius(D.pill)
          .onChange((text: string) => { if (text !== this.browse.query) this.browse.query = text })
        if (this.protocols.length > 1 || this.browse.protocolId) {
          Button({ type: ButtonType.Circle }) {
            StudioGlyph({ icon: Glyph.Tools, tint: this.browse.protocolId ? D.brandText : D.ink })
          }.width(48).height(48).backgroundColor(this.browse.filtering || this.browse.protocolId ? D.brandTint : D.card)
            .accessibilityText($r('app.string.catalog_filters')).onClick(() => { this.browse.filtering = !this.browse.filtering })
        }
      }.width('100%')
      if (this.browse.filtering) {
        Scroll() {
          Row({ space: 8 }) {
            Button($r('app.string.all')).height(48).backgroundColor(this.browse.protocolId ? D.card : D.brandTint)
              .fontColor(D.brandText).onClick(() => { this.browse.protocolId = '' })
            ForEach(this.protocols, (eco: Eco) => {
              Button(protocol(eco).name).height(48).fontColor(D.brandText)
                .backgroundColor(this.browse.protocolId === eco ? D.brandTint : D.card)
                .onClick(() => { this.browse.protocolId = eco })
            }, (eco: Eco) => eco)
          }
        }.scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off).width('100%')
      }
      if (this.browse.query || this.browse.protocolId) {
        Text($r('app.string.ledger_results', this.results.length)).fontSize(D.body).fontColor(D.muted)
      }
      if (!this.results.length) {
        if (this.browse.query || this.browse.protocolId) {
          Button($r('app.string.clear_filters')).height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
            .onClick(() => this.browse.resetFilters())
        } else if (!this.browse.empty) {
          Text($r('app.string.ledger_no_active')).fontColor(D.muted)
          Button($r('app.string.ledger_history')).height(48).fontColor(D.brandText).backgroundColor(D.brandTint)
            .onClick(() => { this.browse.empty = true })
        } else {
          Text($r('app.string.ledger_empty_reclaimed')).fontColor(D.muted)
        }
      }
    }.width('100%').padding({ bottom: 12 })
  }

  @Builder
  master() {
    List({ scroller: this.list }) {
      ListItemGroup({ header: this.listHeader(), space: 12 }) {
        LazyForEach(this.source, (id: string) => {
          ListItem() {
            if (this.byId.has(id)) {
              SpoolCard({
                record: this.byId.get(id),
                variant: this.byId.get(id) ? this.variants.get(this.byId.get(id)!.variantId) : undefined,
                selected: this.current?.spoolId === id && this.studio.ledger.split,
                select: () => {
                  const rec = this.byId.get(id)
                  if (rec) this.open(rec)
                }
              })
            }
          }
        }, (id: string) => id)
      }
    }.lanes(this.studio.ledger.lanes, 12).width(this.studio.ledger.left).height('100%').cachedCount(2).scrollBar(BarState.Off)
      .onAppear(() => {
        this.visibleList = true
        const index = this.results.indexOf(this.browse.anchor)
        if (index >= 0) this.list.scrollToItemInGroup(0, index, false, ScrollAlign.START)
      })
      .onDisAppear(() => { this.visibleList = false })
      .onScrollVisibleContentChange((first: VisibleListContentInfo) => {
        this.browse.anchor = this.results[first.itemIndexInGroup ?? -1] ?? ''
      })
  }

  @Builder
  detail() {
    Column() {
      if (!this.studio.ledger.split) {
        Button({ type: ButtonType.Circle }) {
          StudioGlyph({ icon: Glyph.Back, tint: D.ink })
        }.width(48).height(48).accessibilityText($r('app.string.back')).backgroundColor(D.card)
          .onClick(() => { this.browse.detail = false })
      }
      if (this.loadFailed && !this.studio.ledger.split) this.failure()
      if (this.current) {
        SpoolDetail({
          record: this.current,
          variant: this.current ? this.variants.get(this.current.variantId) : undefined,
          notes: this.notes,
          hardware: this.hardware,
          locked: this.locked,
          markEmpty: this.confirmEmpty,
          save: this.editNote,
          write: this.writeAgain
        }).layoutWeight(1)
      }
    }.width(this.studio.ledger.split ? this.studio.ledger.right : this.studio.ledger.left)
      .height('100%').alignItems(HorizontalAlign.Start)
  }

  @Builder
  empty() {
    Scroll() {
      Column({ space: this.studio.ledger.isSmallSquare ? 8 : (this.studio.ledger.isShortLandscape ? 10 : 16) }) {
        if (this.loading) {
          LoadingProgress().width(48).height(48)
        } else if (this.loadFailed) {
          this.failure()
        } else {
          if (this.studio.ledger.isSmallSquare) {
            FilamentVisual({ mode: 'empty', visualWidth: 72, visualHeight: 58 })
          } else if (this.studio.ledger.isShortLandscape) {
            FilamentVisual({ mode: 'empty', visualWidth: 96, visualHeight: 76 })
          } else {
            Stack() {
              Column().width(208).height(208).borderRadius(104)
                .radialGradient({ center: ['50%', '50%'], radius: 104, colors: [[D.brandTint, 0.36], [D.canvas, 1]] })
              FilamentVisual({ mode: 'empty', visualWidth: 208, visualHeight: 166 })
            }
          }
          Text($r('app.string.ledger_first')).fontSize(D.title).fontWeight(FontWeight.Bold).fontColor(D.ink)
          Button($r('app.string.tab_snap')).height(48).width('100%').fontColor(D.brandOn)
            .backgroundColor(D.brand).shadow(ShadowStyle.OUTER_DEFAULT_XS).onClick(() => this.snap())
          Button($r('app.string.studio_local')).height(48).width('100%').fontColor(D.brandText)
            .backgroundColor(D.brandTint).onClick(() => this.openCatalog())
        }
      }.width('100%').constraintSize({ maxWidth: 360 }).padding(this.studio.ledger.isSmallSquare ? 4 :
        (this.studio.ledger.isShortLandscape ? 8 : 16))
    }.width('100%').height('100%').align(Alignment.Center).scrollBar(BarState.Off)
  }

  build() {
    Row({ space: 16 }) {
      if (!this.records.length) {
        this.empty()
      } else {
        if (this.studio.ledger.split || !this.browse.detail || !this.current) this.master()
        if (this.current && (this.studio.ledger.split || this.browse.detail)) this.detail()
      }
    }.width('100%').height('100%').justifyContent(FlexAlign.Center).alignItems(VerticalAlign.Top)
      .padding({ left: this.studio.margin + this.layout.safeLeftVp, right: this.studio.margin + this.layout.safeRightVp,
        bottom: this.studio.rail ? this.layout.safeBottomVp : 0 })
  }
}
