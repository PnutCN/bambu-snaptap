// SPDX-License-Identifier: GPL-3.0-or-later
import { existsSync, readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'
import { parseCatalogJson } from '../../entry/src/main/ets/domain/CatalogModels.ets'

export const assets = [
  process.env.RFID_ASSETS,
  fileURLToPath(new URL('../../../app/src/main/assets/rfid/', import.meta.url)),
  fileURLToPath(new URL('../../entry/src/main/resources/rawfile/rfid/', import.meta.url)),
  '/Users/pnut/Projects/bambu-snaptap/app/src/main/assets/rfid/'
].find(dir => dir && existsSync(join(dir, 'catalog.json')) && existsSync(join(dir, 'dumps.bin')))

export const catalog = assets ? parseCatalogJson(readFileSync(join(assets, 'catalog.json'), 'utf8')) : null

export function rawVariant(dumps = []) {
  return {
    id: 'PLA/PLA Matte/Marine Blue', nameEn: 'Marine Blue', nameZh: '海蓝', aliases: ['深海蓝'],
    category: 'PLA', material: 'PLA Matte', materialIds: ['GFA01'], variantIds: ['A01-B0'],
    filamentCode: '11600', finish: 'matte', colorType: 'solid', colorsRgba: ['0078BFFF'],
    colorsLab: [[48, -2, -47]], dumps
  }
}

export function fixture(dumps = []) {
  return parseCatalogJson(JSON.stringify({
    schemaVersion: 1, upstreamCommit: 'fixture', builtAt: '', dumpCount: dumps.length, variants: [rawVariant(dumps)]
  })).variants[0]
}
