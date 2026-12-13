// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { BreakpointKeys, cardListLanes, pageHorizontalMargin, useInlineToolbar } from '../theme/BreakpointSystem'
import { FilamentVariant, PrinterEcosystem as Eco, VariantCapacity } from './UiModels'
import { searchText } from './CatalogData'
import { materials } from './Ecosystems'
import { CatalogVariantCard, detail, Filters, SegmentedToggle } from './Shared'

@Component
export struct CatalogTab {
  @Link catalog: FilamentVariant[]
  @Prop ecosystem: Eco = Eco.AMS_COMPATIBLE
  capacities: Map<string, VariantCapacity> = new Map<string, VariantCapacity>()
  pick: (variant: FilamentVariant) => void = () => {}

  @StorageProp(BreakpointKeys.WIDTH_BP) bp: string = 'sm'
  @StorageProp(BreakpointKeys.WIN_WIDTH_VP) winWidthVp: number = 390

  @State private query: string = ''
  @State private material: string = ''
  @State private subMaterial: string = ''
  @State private writableOnly: number = 0

  private variantMap(): Map<string, FilamentVariant> {
    const map = new Map<string, FilamentVariant>()
    for (const v of this.catalog) {
      map.set(v.id, v)
    }
    return map
  }

  private writableCount(): number {
    let n = 0
    for (const v of this.catalog) {
      if (v.isWritable) n++
    }
    return n
  }

  private subMaterials(): string[] {
    if (!this.material) return []
    const set: string[] = []
    for (const v of this.catalog) {
      if (v.category === this.material && !set.includes(v.material)) {
        set.push(v.material)
      }
    }
    return set.length > 1 ? [''].concat(set) : []
  }

  private results(): FilamentVariant[] {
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
      .borderRadius(D.pill)
      .border({ width: 0.5, color: D.divider })
      .onChange((s: string) => {
        this.query = s
      })
  }

  build() {
    Column({ space: 10 }) {
      if (useInlineToolbar(this.bp) && this.ecosystem === Eco.AMS_COMPATIBLE && this.catalog.length > 0) {
        Row({ space: 12 }) {
          Column() { this.searchBox() }.layoutWeight(55)
          Column() {
            SegmentedToggle({
              leftLabel: $r('app.string.catalog_filter_all', this.catalog.length),
              rightLabel: $r('app.string.catalog_filter_writable', this.writableCount()),
              selectedIndex: this.writableOnly,
              onSelect: (idx: number) => {
                this.writableOnly = idx
              }
            })
          }.layoutWeight(45)
        }.width('100%').alignItems(VerticalAlign.Center)
      } else {
        this.searchBox()
        if (this.ecosystem === Eco.AMS_COMPATIBLE && this.catalog.length > 0) {
          SegmentedToggle({
            leftLabel: $r('app.string.catalog_filter_all', this.catalog.length),
            rightLabel: $r('app.string.catalog_filter_writable', this.writableCount()),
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

      if (this.subMaterials().length > 0) {
        Filters({
          options: this.subMaterials(),
          selected: this.subMaterial,
          choose: (s: string) => {
            this.subMaterial = this.subMaterial === s ? '' : s
          }
        })
      }

      if (this.results().length === 0) {
        Column({ space: 12 }) {
          detail($r('app.string.no_results'))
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
          ForEach(this.results(), (variant: FilamentVariant) => {
            ListItem() {
              CatalogVariantCard({
                variant: variant,
                ecosystem: this.ecosystem,
                capacity: this.capacities.get(variant.id),
                closestWritable: variant.closestWritableVariantId
                  ? this.variantMap().get(variant.closestWritableVariantId) : undefined,
                pick: this.pick
              })
            }
          }, (variant: FilamentVariant) => variant.id + '-' + this.ecosystem)
        }
        .lanes(cardListLanes(this.bp, this.winWidthVp), D.gap)
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)
        .edgeEffect(EdgeEffect.Spring)
        .padding({ bottom: 16 })
      }
    }
    .width('100%')
    .height('100%')
    .padding({
      left: pageHorizontalMargin(this.bp, this.winWidthVp),
      right: pageHorizontalMargin(this.bp, this.winWidthVp),
      top: 6
    })
  }
}
