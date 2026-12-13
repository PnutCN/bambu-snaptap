// SPDX-License-Identifier: GPL-3.0-or-later
import type { FilamentVariant } from './UiModels'

export function searchText(v: FilamentVariant): string {
  return [v.category, v.material, v.nameEn, v.nameZh, v.filamentCode ?? '', v.finish, v.aliases.join(' '),
    v.materialIds.join(' '), v.variantIds.join(' ')].join(' ').toLowerCase()
}

export function rgbHex(hex: string): string {
  return '#' + hex.replace('#', '').slice(0, 6).toUpperCase()
}
