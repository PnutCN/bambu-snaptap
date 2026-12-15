// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { resolvePaneBudget, PaneBudget, pageHorizontalMargin, useSideRailTabs } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { TapWriteWorkbench } from './TapWriteWorkbench'
import { WriteSessionView } from '../app/WriteSession'
import { FilamentSwatch } from './SwatchView'
import { AppSettings, WriteDraft, WriteIntents, HardwareState, FilamentVariant, PrinterEcosystem as Eco, VariantCapacity, UiServices } from './UiModels'
import { searchText } from './CatalogData'
import { materials } from './Ecosystems'
import { CapacityPill, localizedName, CatalogVariantCard, DetailText, Filters, SegmentedToggle } from './Shared'

@ComponentV2
export struct CatalogTab {
  @Param catalog: FilamentVariant[] = []
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
  @Event pick: (variant: FilamentVariant) => void = () => {}

  @Require @Param session: WriteSessionView
  @Require @Param draft: WriteDraft
  @Require @Param settings: AppSettings
  @Require @Param intents: WriteIntents
  @Event device: () => void = () => {}
  @Param hardware: HardwareState = HardwareState.Unknown
  @Param active: boolean = false
  @Param selected: FilamentVariant | undefined = undefined
  @Event browse: (variant?: FilamentVariant) => void = () => {}
  @Event splitChanged: (split: boolean) => void = () => {}
  @Event resume: () => void = () => {}
  @Local private netHeight: number = 0

  @Computed
  get budget(): PaneBudget { return resolvePaneBudget('Catalog', this.layout.metrics, this.netHeight, UiServices.appearance.fontScale) }

  @Computed
  get split(): boolean { return this.budget.split }

  @Monitor('active', 'split', 'results', 'ecosystem', 'session.canSwitchSelection', 'draft.saving')
  syncPreview(): void {
    if (!this.active || !this.netHeight) return
    this.splitChanged(this.split)
    if (!this.split || !this.session.canSwitchSelection || this.draft.saving) return
    const visible = this.results.find((v: FilamentVariant) => v.id === this.selected?.id)
    if (!visible || this.settings.selectedEcosystemId !== this.ecosystem) this.browse(visible ?? this.results[0])
  }

  @Local layout: WindowLayoutState = connectWindowLayout()
  @Local private query: string = ''
  @Local private material: string = ''
  @Local private subMaterial: string = ''
  @Local private writableOnly: number = 0

  @Computed
  get variantMap(): Map<string, FilamentVariant> {
    const map = new Map<string, FilamentVariant>()
    for (const v of this.catalog) {
      map.set(v.id, v)
    }
    return map
  }

  @Computed
  get writableCount(): number {
    let n = 0
    for (const v of this.catalog) {
      if (v.isWritable) n++
    }
    return n
  }

  @Computed
  get subMaterials(): string[] {
    if (!this.material) return []
    const set: string[] = []
    for (const v of this.catalog) {
      if (v.category === this.material && !set.includes(v.material)) {
        set.push(v.material)
      }
    }
    return set.length > 1 ? [''].concat(set) : []
  }

  @Computed
  get results(): FilamentVariant[] {
    const text = this.query.trim().toLowerCase()
    const onlyWritable = this.ecosystem === Eco.AMS_COMPATIBLE && this.writableOnly === 1
    return this.catalog.filter((item: FilamentVariant) =>
      (!onlyWritable || item.isWritable) &&
      (!this.material || item.category === this.material) &&
      (!this.subMaterial || item.material === this.subMaterial) &&
      (!text || searchText(item).includes(text)))
  }

  private clearAll(): void {
    this.query = ''
    this.material = ''
    this.subMaterial = ''
    this.writableOnly = 0
  }

  @Builder
  searchBox() {
    Search({ value: this.query, placeholder: $r('app.string.catalog_search') })
      .height(44)
      .backgroundColor(D.card)
      .fontColor(D.ink)
      .placeholderColor(D.muted)
      .searchIcon({ color: D.muted })
      .caretStyle({ color: D.brand })
      .borderRadius(D.pill)
      .border({ width: 0.5, color: D.divider })
      .onChange((s: string) => {
        this.query = s
      })
  }

  @Builder
  masterCard(v: FilamentVariant) {
    Row({ space: 10 }) {
      FilamentSwatch({ colorsHex: v.colorHexes, colorType: v.colorType, finish: v.finish, alphaValue: v.alpha,
        boxSize: 40, cornerRadius: 10 })
      Column({ space: 4 }) {
        Text(localizedName(v)).fontWeight(600).fontColor(D.ink).fontSize(15).maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(v.material + (v.filamentCode ? ' · #' + v.filamentCode : '')).fontSize(12).fontColor(D.muted)
        if (this.ecosystem === Eco.AMS_COMPATIBLE) {
          CapacityPill({ variant: v, capacity: this.capacities.get(v.id) })
        }
      }.layoutWeight(1).alignItems(HorizontalAlign.Start)
    }.width('100%').padding(12).borderRadius(D.cardRadius)
      .border({ width: 1, color: this.selected?.id === v.id ? D.brand : D.divider })
      .backgroundColor(this.selected?.id === v.id ? D.brandTint : D.card)
      .onClick(() => {
        if (this.session.canSwitchSelection && !this.draft.saving) this.browse(v)
        else if (this.session.isActive) this.resume()
      })
  }

  @Builder
  master() {
    Column({ space: 10 }) {
      if (this.budget.inlineToolbar && this.ecosystem === Eco.AMS_COMPATIBLE && this.catalog.length > 0) {
        Row({ space: 12 }) {
          Column() { this.searchBox() }.layoutWeight(1)
          Column() {
            SegmentedToggle({
              leftLabel: $r('app.string.catalog_filter_all', this.catalog.length),
              rightLabel: $r('app.string.catalog_filter_writable', this.writableCount),
              selectedIndex: this.writableOnly,
              onSelect: (idx: number) => {
                this.writableOnly = idx
              }
            })
          }.width(Math.max(244, Math.round((this.budget.left - 12) * 0.49)))
        }.width('100%').alignItems(VerticalAlign.Center)
      } else {
        this.searchBox()
        if (this.ecosystem === Eco.AMS_COMPATIBLE && this.catalog.length > 0) {
          SegmentedToggle({
            leftLabel: $r('app.string.catalog_filter_all', this.catalog.length),
            rightLabel: $r('app.string.catalog_filter_writable', this.writableCount),
            selectedIndex: this.writableOnly,
            onSelect: (idx: number) => {
              this.writableOnly = idx
            }
          })
        }
      }

      Filters({
        options: materials,
        selected: this.material,
        choose: (s: string) => {
          this.material = this.material === s ? '' : s
          this.subMaterial = ''
        }
      })

      if (this.subMaterials.length > 0) {
        Filters({
          options: this.subMaterials,
          selected: this.subMaterial,
          choose: (s: string) => {
            this.subMaterial = this.subMaterial === s ? '' : s
          }
        })
      }

      if (this.results.length === 0) {
        Column({ space: 12 }) {
          DetailText({ text: $r('app.string.no_results') })
          if (this.query || this.material || this.subMaterial || this.writableOnly === 1) {
            Button($r('app.string.clear_filters'))
              .height(40)
              .padding({ left: 20, right: 20 })
              .fontSize(14)
              .fontWeight(600)
              .fontColor(D.brandText)
              .backgroundColor(D.brandTint)
              .borderRadius(D.pill)
              .onClick(() => this.clearAll())
          }
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
      } else {
        List({ space: D.gap }) {
          ForEach(this.results, (variant: FilamentVariant) => {
            ListItem() {
              if (this.split) {
                this.masterCard(variant)
              } else {
                CatalogVariantCard({
                  variant: variant,
                  ecosystem: this.ecosystem,
                  capacity: this.capacities.get(variant.id),
                  closestWritable: variant.closestWritableVariantId
                    ? this.variantMap.get(variant.closestWritableVariantId) : undefined,
                  pick: (v: FilamentVariant) => {
                    if (this.session.isActive) this.resume()
                    else this.pick(v)
                  }
                })
              }
            }
          }, (variant: FilamentVariant) => variant.id + '-' + this.ecosystem + '-' + this.split)
        }
        .lanes(this.budget.lanes, D.gap)
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)
        .edgeEffect(EdgeEffect.Spring)
        .padding({ bottom: 16 })
      }
    }
    .width(this.budget.left)
    .height('100%')
  }

  build() {
    Row({ space: 16 }) {
      this.master()
      if (this.split) {
        Column({ space: 8 }) {
          if (this.session.isActive && this.session.ownerTab !== 1) {
            DetailText({ text: $r('app.string.studio_selection_locked') })
          } else if (this.selected && (this.session.isActive || this.results.length)) {
            TapWriteWorkbench({ device: () => this.device(), variant: this.selected, settings: this.settings, draft: this.draft,
              session: this.session, hardware: this.hardware, intents: this.intents, inline: true,
              capacity: this.capacities.get(this.selected.id),
              closest: this.variantMap.get(this.selected.closestWritableVariantId ?? '') })
          } else {
            DetailText({ text: $r('app.string.no_results') })
            Button($r('app.string.clear_filters')).onClick(() => this.clearAll())
          }
        }.width(this.budget.right).height('100%').padding(16).justifyContent(FlexAlign.Center)
          .backgroundColor(D.card).borderRadius(D.groupRadius).border({ width: 0.5, color: D.divider })
      }
    }.width('100%').height('100%').alignItems(VerticalAlign.Top)
    .onAreaChange((_old: Area, area: Area) => {
      this.netHeight = Number(area.height) - (useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0)
      this.syncPreview()
    })
    .padding({
      left: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp, this.layout.winHeightVp) + this.layout.safeLeftVp,
      right: pageHorizontalMargin(this.layout.widthBp, this.layout.winWidthVp, this.layout.winHeightVp) + this.layout.safeRightVp,
      top: 6, bottom: useSideRailTabs(this.layout.metrics) ? this.layout.safeBottomVp : 0
    })
  }
}
