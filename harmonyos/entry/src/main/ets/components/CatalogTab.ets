// SPDX-License-Identifier: GPL-3.0-or-later
import { HarmonyDesignTokens as D } from '../theme/HarmonyDesignTokens'
import { FilamentVariant } from './UiModels'
import { searchText } from './CatalogData'
import { materials } from './Ecosystems'
import { detail, Filters, SwatchRow } from './Shared'

@Component
export struct CatalogTab {
  @Link catalog: FilamentVariant[]
  pick: (variant: FilamentVariant) => void = () => {}
  @State private query: string = ''
  @State private material: string = ''

  private results(): FilamentVariant[] {
    const text = this.query.trim().toLowerCase()
    return this.catalog.filter((item: FilamentVariant) =>
      (!this.material || item.category === this.material) && (!text || searchText(item).includes(text)))
  }

  build() {
    Column({ space: D.gap }) {
      Search({ value: this.query, placeholder: $r('app.string.catalog_search') })
        .height(D.touch).backgroundColor(D.card).onChange((s: string) => this.query = s)
      Filters({ options: materials, selected: this.material, choose: (s: string) => this.material = s })
      if (this.results().length === 0) {
        detail($r('app.string.no_results'))
      }
      List({ space: D.gap }) {
        ForEach(this.results(), (variant: FilamentVariant) => {
          ListItem() {
            SwatchRow({ variant: variant, pick: () => this.pick(variant) })
          }
        }, (variant: FilamentVariant) => variant.id)
      }.layoutWeight(1).width('100%')
    }.width('100%').height('100%').padding(D.inset)
  }
}
