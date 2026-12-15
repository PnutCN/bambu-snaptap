// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { listLanes, pageHorizontalMargin, useSideRailTabs } from '../theme/BreakpointSystem'
import { connectWindowLayout, WindowLayoutState } from '../theme/WindowLayoutStore'
import { FilamentVariant, PrinterEcosystem as Eco, VariantCapacity } from './UiModels'
import { searchText } from './CatalogData'
import { materials } from './Ecosystems'
import { CatalogVariantCard, DetailText, Filters, SegmentedToggle } from './Shared'

@ComponentV2
export struct CatalogTab {
  @Param catalog: FilamentVariant[] = []
  @Param ecosystem: Eco = Eco.AMS_COMPATIBLE
  @Param capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
  @Event pick: (variant: FilamentVariant) => void = () => {}

  @Local private slotWidth: number = 0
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

  build() {
    Column({ space: 10 }) {
      if (this.slotWidth >= 424 && this.ecosystem === Eco.AMS_COMPATIBLE && this.catalog.length > 0) {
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
          }.width(Math.max(212, (this.slotWidth - 12) * 0.45))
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
              CatalogVariantCard({
                variant: variant,
                ecosystem: this.ecosystem,
                capacity: this.capacities.get(variant.id),
                closestWritable: variant.closestWritableVariantId
                  ? this.variantMap.get(variant.closestWritableVariantId) : undefined,
                pick: (v: FilamentVariant) => this.pick(v)
              })
            }
          }, (variant: FilamentVariant) => variant.id + '-' + this.ecosystem)
        }
        .lanes(listLanes('Catalog', this.slotWidth, false), D.gap)
        .layoutWeight(1)
        .width('100%')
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
