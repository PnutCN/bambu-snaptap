// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { resolvePaneBudget, PaneBudget } from '../theme/BreakpointSystem'
import { resolveStudioLayout, StudioLayout } from '../theme/StudioLayout'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { TapWriteWorkbench } from './TapWriteWorkbench'
import { WritePhase, WriteSessionView } from '../app/WriteSession'
import { FilamentVisual } from './SwatchView'
import { AppSettings, WriteDraft, WriteIntents, HardwareState, FilamentVariant, PrinterEcosystem as Eco,
  VariantCapacity, UiServices, StudioDataSource, CatalogFilters } from './UiModels'
import { finishLabel } from './Ecosystems'
import { searchText } from './CatalogData'
import { availableInCatalog, closestAvailable } from './StudioPresentation'
import { CapacityPill, localizedName, Filters, SegmentedToggle, StatusPill, StatusTone } from './Shared'
import { StudioGlyph, Glyph } from './StudioGlyph'

@ComponentV2
struct SampleCard {
  @Param variant: FilamentVariant | undefined = undefined
  @Param selected: boolean = false
  @Param wide: boolean = false
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param capacity: VariantCapacity | undefined = undefined
  @Event select: () => void = () => {}

  @Builder
  strand() {
    if (this.variant) {
      FilamentVisual({ mode: 'sample', variantId: this.variant?.id ?? '', colorsHex: this.variant?.colorHexes ?? [],
        colorType: this.variant?.colorType ?? 'solid', finish: this.variant?.finish ?? 'basic', alphaValue: this.variant?.alpha ?? 255,
        visualWidth: this.wide ? '100%' : 72, visualHeight: this.wide ? 92 : 72, radius: 14 })
    }
  }

  @Builder
  caption() {
    if (this.variant) {
      Column({ space: 4 }) {
        Row({ space: 4 }) {
          Text(this.variant ? localizedName(this.variant) : '').fontSize(D.subtitle).fontWeight(FontWeight.Bold)
            .fontColor(D.ink).layoutWeight(1)
          if (this.selected) {
            StudioGlyph({ icon: Glyph.Check, diameter: 18, tint: D.brand, selected: true })
          }
        }.width('100%')
        Text((this.variant?.material ?? '') + (this.variant?.filamentCode ? ' · #' + this.variant.filamentCode : ''))
          .fontSize(this.wide ? D.micro : D.body).fontColor(D.muted).fontFeature(D.tabularFeature)
        if (!this.wide && (this.variant?.nozzleTempMinC ?? 0) > 0 && (this.variant?.nozzleTempMaxC ?? 0) > 0) {
          Text((this.variant?.nozzleTempMinC ?? 0) + '–' + (this.variant?.nozzleTempMaxC ?? 0) + ' °C').fontColor(D.tertiary)
            .fontSize(D.micro).fontFeature(D.tabularFeature)
        }
        if (this.ecosystem === Eco.AMS_COMPATIBLE && this.variant) {
          CapacityPill({ variant: this.variant, capacity: this.capacity })
        } else if (this.ecosystem === Eco.SNAPMAKER_U1) {
          StatusPill({ text: $r('app.string.capacity_read_only'), tone: StatusTone.Neutral })
        }
      }.width('100%').padding({ left: 6, right: 6, top: 10, bottom: 6 }).alignItems(HorizontalAlign.Start)
    }
  }

  build() {
    if (this.variant) {
      Column() {
        if (this.wide) {
          Stack({ alignContent: Alignment.BottomStart }) {
            this.strand()
            if ((this.variant?.finish ?? 'basic') !== 'basic' ||
              ((this.variant?.nozzleTempMinC ?? 0) > 0 && (this.variant?.nozzleTempMaxC ?? 0) > 0)) {
              Text((this.variant?.finish ?? 'basic') === 'basic' ?
                (this.variant?.nozzleTempMinC ?? 0) + '–' + (this.variant?.nozzleTempMaxC ?? 0) + ' °C' :
                finishLabel(this.variant?.finish ?? 'basic'))
                .fontSize(D.micro).fontFeature(D.tabularFeature).fontColor(Color.White)
                .padding({ left: 8, right: 8, top: 3, bottom: 3 }).borderRadius(D.pill)
                .backgroundColor(D.cameraGlass).margin(8)
            }
          }.width('100%')
          this.caption()
        } else {
          Row({ space: 12 }) {
            this.strand()
            Column() { this.caption() }.layoutWeight(1)
          }.width('100%')
        }
      }.width('100%').padding(8).borderRadius(D.cardRadius).backgroundColor(this.selected ? D.brandTint : D.card)
        .border({ width: 0.75, color: this.selected ? D.brand : D.edge, radius: D.cardRadius })
        .shadow({ radius: 10, offsetY: 3, color: '#0908241D' }).animation({ duration: 160 })
        .accessibilityGroup(true).onClick(() => this.select())
    }
  }
}

@ComponentV2
struct CatalogToolbar {
  @Require @Param filters: CatalogFilters
  @Param ams: boolean = false
  @Param compact: boolean = false
  @Param total: number = 0
  @Param count: number = 0
  @Param available: number = 0
  @Param dynamic: boolean = false
  @Param showMaterials: boolean = false
  @Param categories: string[] = []
  @Param materials: string[] = []
  @Event retry: () => void = () => {}

  private activeCount(): number {
    return (this.filters.category ? 1 : 0) + (this.filters.material ? 1 : 0) +
      (this.ams && this.filters.available ? 1 : 0)
  }

  @Builder
  segment() {
    SegmentedToggle({ leftLabel: $r('app.string.catalog_filter_all', this.total),
      rightLabel: this.dynamic ? $r('app.string.catalog_available_count', this.available) :
        $r('app.string.catalog_static_count', this.available), selectedIndex: this.filters.available ? 1 : 0,
      onSelect: (index: number) => { this.filters.available = index === 1 } })
  }

  build() {
    Column({ space: 8 }) {
      Row({ space: 8 }) {
        Search({ value: this.filters.query, placeholder: $r('app.string.catalog_search') })
          .layoutWeight(1).height(48).backgroundColor(D.card).borderRadius(D.pill)
          .onChange((value: string) => { if (value !== this.filters.query) this.filters.query = value })
        Button({ type: ButtonType.Normal }) {
          Row({ space: 4 }) {
            StudioGlyph({ icon: Glyph.Tools, tint: this.activeCount() ? D.brandText : D.ink })
            if (this.activeCount()) {
              Text(String(this.activeCount())).fontSize(D.micro).fontColor(D.brandText)
            }
          }
        }.height(48).constraintSize({ minWidth: 48 }).borderRadius(D.pill)
          .backgroundColor(this.filters.expanded || this.activeCount() ? D.brandTint : D.card)
          .accessibilityText($r('app.string.catalog_filters')).onClick(() => { this.filters.expanded = !this.filters.expanded })
      }.width('100%')
      if (this.ams && !this.compact) this.segment()
      if (this.compact && !this.filters.expanded) {
        Text($r('app.string.catalog_results', this.count)).fontSize(D.micro).fontColor(D.muted).width('100%')
      }
      if (this.filters.expanded) {
        Scroll() {
          Column({ space: 8 }) {
            if (this.ams && this.compact) this.segment()
            Filters({ options: this.categories, selected: this.filters.category, choose: (category: string) => {
              this.filters.category = category
              this.filters.material = ''
            } })
            if (this.materials.length > 1) {
              Filters({ options: this.materials, selected: this.filters.material,
                choose: (material: string) => { this.filters.material = material } })
            }
            if (this.ams && !this.dynamic) {
              Text($r('app.string.catalog_capacity_fallback')).fontSize(D.body).fontColor(D.warningText)
              Button($r('app.string.catalog_refresh_capacity')).height(48).fontColor(D.warningText)
                .backgroundColor(D.warningTint).onClick(() => this.retry())
            }
            Row() {
              Button($r('app.string.clear_filters')).fontColor(D.brandText).backgroundColor(Color.Transparent)
                .height(48).layoutWeight(1).onClick(() => this.filters.clear())
              Button($r('app.string.catalog_results', this.count)).backgroundColor(D.brand).fontColor(D.brandOn)
                .height(48).layoutWeight(1).onClick(() => { this.filters.expanded = false })
            }.width('100%')
          }.width('100%')
        }.width('100%').layoutWeight(1).align(Alignment.Top).scrollBar(BarState.Off)
      } else if (this.showMaterials) {
        Row({ space: 8 }) {
          Column() {
            Filters({ options: this.categories.slice(0, 4), selected: this.filters.category,
              choose: (category: string) => { this.filters.category = category; this.filters.material = '' } })
          }.layoutWeight(1)
          Button($r('app.string.catalog_more')).fontSize(D.body).fontColor(D.brandText)
            .backgroundColor(D.brandTint).height(48).onClick(() => { this.filters.expanded = true })
        }.width('100%')
      }
    }.width('100%').height(this.filters.expanded ? '100%' : 'auto')
  }
}

@ComponentV2
export struct CatalogTab {
  @Param catalog: FilamentVariant[] = []
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
  @Event pick: (variant: FilamentVariant) => void = () => {}
  @Require @Param filters: CatalogFilters
  @Require @Param session: WriteSessionView
  @Require @Param draft: WriteDraft
  @Require @Param settings: AppSettings
  @Require @Param intents: WriteIntents
  @Param manualReady: boolean = false
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param active: boolean = false
  @Param selected: FilamentVariant | undefined = undefined
  @Event browse: (variant?: FilamentVariant) => void = () => {}
  @Event splitChanged: (split: boolean) => void = () => {}
  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private netHeight: number = 0
  private source: StudioDataSource = new StudioDataSource()
  private scroller: Scroller = new Scroller()
  private lastResultIds: string[] = []
  private loadedOnce: boolean = false

  @Computed
  get studio(): StudioLayout { return resolveStudioLayout(this.layout.metrics, undefined, UiServices.appearance.fontScale) }

  @Computed
  get budget(): PaneBudget {
    return resolvePaneBudget('Catalog', this.layout.metrics, this.netHeight, UiServices.appearance.fontScale)
  }

  @Computed
  get variantMap(): Map<string, FilamentVariant> {
    const result = new Map<string, FilamentVariant>()
    for (const v of this.catalog) result.set(v.id, v)
    return result
  }

  @Computed
  get categories(): string[] {
    const categories = new Set<string>(['', 'PLA', 'PETG', 'ABS'])
    for (const v of this.catalog) categories.add(v.category)
    return Array.from(categories)
  }

  @Computed
  get materials(): string[] {
    const values = new Set<string>([''])
    for (const v of this.catalog) if (v.category === this.filters.category) values.add(v.material)
    return Array.from(values)
  }

  @Computed
  get available(): FilamentVariant[] {
    return this.catalog.filter((v: FilamentVariant) => availableInCatalog(v, this.capacities))
  }

  @Computed
  get results(): string[] {
    const q = this.filters.query.trim().toLowerCase()
    const list = this.ecosystem === Eco.AMS_COMPATIBLE && this.filters.available ? this.available : this.catalog
    return list.filter((v: FilamentVariant) => (!this.filters.category || v.category === this.filters.category) &&
      (!this.filters.material || v.material === this.filters.material) && (!q || v.id.toLowerCase().includes(q) || searchText(v).includes(q)))
      .map((v: FilamentVariant) => v.id)
  }

  @Computed
  get closest(): FilamentVariant | undefined {
    const v = this.selected
    if (!v || !v.closestWritableVariantId) return undefined
    const target = this.variantMap.get(v.closestWritableVariantId)
    return closestAvailable(v, target, this.capacities.get(v.closestWritableVariantId)) ? target : undefined
  }

  aboutToAppear(): void { this.reload() }

  @Monitor('results', 'ecosystem', 'capacities', 'selected', 'filters.expanded', 'budget', 'settings')
  reload(): void {
    const next = this.results
    if (this.loadedOnce && next.length === this.lastResultIds.length &&
      next.every((id: string, i: number) => id === this.lastResultIds[i])) {
      return
    }
    this.loadedOnce = true
    this.lastResultIds = next.slice()
    this.source.reload(next)
  }

  @Monitor('active', 'budget', 'results', 'session.canSwitchSelection', 'session.phase', 'draft.saving')
  syncPreview(): void {
    if (!this.active || this.netHeight <= 0) return
    this.splitChanged(this.budget.split)
    if (!this.budget.split || !this.session.canSwitchSelection || this.draft.saving ||
      (this.session.phase === WritePhase.Completed && this.selected)) return
    if (!this.results.includes(this.selected?.id ?? '')) {
      this.browse(this.variantMap.get(this.results[0]))
    }
  }

  private choose(v: FilamentVariant): void {
    if (!this.session.canSwitchSelection || this.draft.saving) return
    this.filters.anchor = v.id
    if (this.budget.split) this.browse(v)
    else this.pick(v)
  }

  @Builder
  master() {
    Column({ space: 8 }) {
      CatalogToolbar({ filters: this.filters, total: this.catalog.length, count: this.results.length,
        available: this.available.length, dynamic: this.capacities.size > 0, ams: this.ecosystem === Eco.AMS_COMPATIBLE,
        compact: this.netHeight < 400, categories: this.categories, materials: this.materials,
        showMaterials: this.budget.left >= 432 && this.netHeight >= 500 && this.layout.safeTopVp +
          this.studio.header + (this.ecosystem === Eco.AMS_COMPATIBLE ? 168 : 112) <= 230,
        retry: () => this.intents.refresh() })
      if (!this.filters.expanded) {
        if (this.results.length) {
          List({ scroller: this.scroller, space: D.gap, initialIndex: Math.max(0, this.results.indexOf(this.filters.anchor)) }) {
            LazyForEach(this.source, (id: string) => {
              ListItem() {
                if (this.variantMap.has(id)) {
                  SampleCard({ variant: this.variantMap.get(id), selected: this.selected?.id === id,
                    wide: this.budget.lanes > 1, ecosystem: this.ecosystem, capacity: this.capacities.get(id),
                    select: () => {
                      const item = this.variantMap.get(id)
                      if (item) this.choose(item)
                    } })
                }
              }
            }, (id: string) => id)
          }.lanes(this.budget.lanes, D.gap).width('100%').layoutWeight(1).cachedCount(2).scrollBar(BarState.Off)
            .onScrollIndex((first: number) => { this.filters.anchor = this.results[first] ?? '' })
        } else {
          Column({ space: D.gap }) {
            Text($r('app.string.no_results')).fontColor(D.muted)
            Button($r('app.string.clear_filters')).backgroundColor(D.brandTint).fontColor(D.brandText)
              .height(48).onClick(() => this.filters.clear())
          }.width('100%').layoutWeight(1).justifyContent(FlexAlign.Center)
        }
      }
    }.width(this.budget.left).height('100%')
  }

  build() {
    Row({ space: 16 }) {
      this.master()
      if (this.budget.split) {
        Column() {
          if (this.session.isActive && this.session.ownerTab !== 1) {
            Text($r('app.string.studio_selection_locked')).fontColor(D.muted)
          } else if (this.selected) {
            TapWriteWorkbench({ variant: this.selected, settings: this.settings, draft: this.draft,
              session: this.session, hardware: this.hardware, intents: this.intents, inline: true,
              manualReady: this.manualReady,
              capacity: this.selected ? this.capacities.get(this.selected.id) : undefined,
              closest: this.closest })
          } else {
            StudioGlyph({ icon: Glyph.Palette, diameter: 48, tint: D.tertiary })
          }
        }.width(this.budget.right).height('100%').padding(16).justifyContent(FlexAlign.Start)
          .backgroundColor(D.card).borderRadius(D.groupRadius)
          .border({ width: 0.75, color: D.edge, radius: D.groupRadius }).shadow(ShadowStyle.OUTER_DEFAULT_XS)
      }
    }.width('100%').height('100%').justifyContent(FlexAlign.Center).alignItems(VerticalAlign.Top)
      .padding({ left: this.studio.margin + this.layout.safeLeftVp, right: this.studio.margin + this.layout.safeRightVp,
        bottom: this.studio.rail ? this.layout.safeBottomVp : 0 })
      .onAreaChange((_old: Area, area: Area) => {
        this.netHeight = Number(area.height) - (this.studio.rail ? this.layout.safeBottomVp : 0)
        this.syncPreview()
      })
  }
}
