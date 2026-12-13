// SPDX-License-Identifier: GPL-3.0-or-later
import { rgba } from '../../Bytes'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { baseMaterial } from '../Profile'
import type { AnycubicTagData } from './AnycubicAceCodec'
import { distance } from './ColorDistance'

export interface SkuEntry {
  sku: string
  material: string
  rgb?: number
  colorType: string
}

export class AnycubicSkuCatalog {
  static readonly entries: SkuEntry[] = [
    { sku: 'AHPLBK-101', material: 'PLA', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHPLLB-103', material: 'PLA', rgb: 0x00ff00, colorType: 'SOLID' },
    { sku: 'SHABBK-102', material: 'ABS', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'HASGF-106', material: 'ASA', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'STPBK-101', material: 'TPU', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHHSBK-103', material: 'PLA High Speed', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'HYGBK-102', material: 'PLA Matte', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHHSBK-102', material: 'PLA High Speed', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHHSBR-102', material: 'PLA High Speed', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'AHHSBW-101', material: 'PLA High Speed', rgb: 0xeff0f1, colorType: 'SOLID' },
    { sku: 'AHHSCG-101', material: 'PLA High Speed', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'AHHSDB-101', material: 'PLA High Speed', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'AHHSGY-102', material: 'PLA High Speed', rgb: 0x696969, colorType: 'SOLID' },
    { sku: 'AHHSGY-103', material: 'PLA High Speed', rgb: 0x696969, colorType: 'SOLID' },
    { sku: 'AHHSPO-102', material: 'PLA High Speed', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'AHHSSP-102', material: 'PLA High Speed', rgb: 0xff69b4, colorType: 'SOLID' },
    { sku: 'AHHSVO-102', material: 'PLA High Speed', rgb: 0xff7f00, colorType: 'SOLID' },
    { sku: 'AHHSVY-103', material: 'PLA High Speed', rgb: 0xffff00, colorType: 'SOLID' },
    { sku: 'HHSBK-101', material: 'PLA High Speed', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'HHSBL-101', material: 'PLA High Speed', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'HHSGR-102', material: 'PLA High Speed', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'HHSOR-102', material: 'PLA High Speed', rgb: 0xff7f00, colorType: 'SOLID' },
    { sku: 'HHSRE-101', material: 'PLA High Speed', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'HHSWH-101', material: 'PLA High Speed', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'AHLSBR-101', material: 'PLA Marble', rgb: 0xb22222, colorType: 'SOLID' },
    { sku: 'AHLSMW-101', material: 'PLA Marble', rgb: 0xf5f5f5, colorType: 'SOLID' },
    { sku: 'AHPEAB-101', material: 'PETG', rgb: 0x1e90ff, colorType: 'SOLID' },
    { sku: 'AHPEBK-101', material: 'PETG', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHPEBR-101', material: 'PETG', rgb: 0xa52a2a, colorType: 'SOLID' },
    { sku: 'AHPEBW-101', material: 'PETG', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'AHPECG-101', material: 'PETG', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'AHPECR-101', material: 'PETG', rgb: 0xfffdd0, colorType: 'SOLID' },
    { sku: 'AHPEDB-101', material: 'PETG', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'AHPEDG-101', material: 'PETG', rgb: 0xa9a9a9, colorType: 'SOLID' },
    { sku: 'AHPEFG-101', material: 'PETG', rgb: 0x228b22, colorType: 'SOLID' },
    { sku: 'AHPEGE-101', material: 'PETG', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'AHPEGY-101', material: 'PETG', rgb: 0x696969, colorType: 'SOLID' },
    { sku: 'AHPELB-101', material: 'PETG', rgb: 0xf5f5dc, colorType: 'SOLID' },
    { sku: 'AHPELG-101', material: 'PETG', rgb: 0x32cd32, colorType: 'SOLID' },
    { sku: 'AHPEPB-101', material: 'PETG', rgb: 0x8b4513, colorType: 'SOLID' },
    { sku: 'AHPEPO-101', material: 'PETG', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'AHPERR-101', material: 'PETG', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'AHPESL-101', material: 'PETG', rgb: 0xc0c0c0, colorType: 'SOLID' },
    { sku: 'AHPESP-101', material: 'PETG', rgb: 0xffc0cb, colorType: 'SOLID' },
    { sku: 'AHPEVO-101', material: 'PETG', rgb: 0xffa500, colorType: 'SOLID' },
    { sku: 'AHPEVY-101', material: 'PETG', rgb: 0xffff00, colorType: 'SOLID' },
    { sku: 'AHPECL-101', material: 'PETG', rgb: 0xffffff, colorType: 'CLEAR' },
    { sku: 'AHPETB-101', material: 'PETG', rgb: 0xadd8e6, colorType: 'TRANSLUCENT' },
    { sku: 'AHPETG-101', material: 'PETG', rgb: 0xd3d3d3, colorType: 'TRANSLUCENT' },
    { sku: 'AHPETK-101', material: 'PETG', rgb: 0xffd1dc, colorType: 'TRANSLUCENT' },
    { sku: 'AHPETL-101', material: 'PETG', rgb: 0x9acd32, colorType: 'TRANSLUCENT' },
    { sku: 'AHPETO-101', material: 'PETG', rgb: 0xffcc99, colorType: 'TRANSLUCENT' },
    { sku: 'AHPETP-101', material: 'PETG', rgb: 0xd8bfd8, colorType: 'TRANSLUCENT' },
    { sku: 'AHPETR-101', material: 'PETG', rgb: 0x98fb98, colorType: 'TRANSLUCENT' },
    { sku: 'AHPETW-101', material: 'PETG', rgb: 0xc4a484, colorType: 'TRANSLUCENT' },
    { sku: 'AHPLBK-105', material: 'PLA', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHPLBK-A106', material: 'PLA', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHPLBR-105', material: 'PLA', rgb: 0xa52a2a, colorType: 'SOLID' },
    { sku: 'AHPLBW-105', material: 'PLA', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'AHPLBW-A106', material: 'PLA', rgb: 0xeff0f1, colorType: 'SOLID' },
    { sku: 'AHPLBZ-105', material: 'PLA', rgb: 0xcd7f32, colorType: 'SOLID' },
    { sku: 'AHPLCG-105', material: 'PLA', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'AHPLCG-A106', material: 'PLA', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'AHPLCY-105', material: 'PLA', rgb: 0x00ffff, colorType: 'SOLID' },
    { sku: 'AHPLDB-105', material: 'PLA', rgb: 0x000080, colorType: 'SOLID' },
    { sku: 'AHPLDB-A106', material: 'PLA', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'AHPLGE-106', material: 'PLA', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'AHPLGF-105', material: 'PLA', rgb: 0x00ff7f, colorType: 'SOLID' },
    { sku: 'AHPLGY-105', material: 'PLA', rgb: 0x696969, colorType: 'SOLID' },
    { sku: 'AHPLGY-A106', material: 'PLA', rgb: 0x696969, colorType: 'SOLID' },
    { sku: 'AHPLKB-105', material: 'PLA', rgb: 0x654321, colorType: 'SOLID' },
    { sku: 'AHPLLB-105', material: 'PLA', rgb: 0xf5f5dc, colorType: 'SOLID' },
    { sku: 'AHPLMG-105', material: 'PLA', rgb: 0xff00ff, colorType: 'SOLID' },
    { sku: 'AHPLPO-105', material: 'PLA', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'AHPLPO-A106', material: 'PLA', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'AHPLRR-105', material: 'PLA', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'AHPLRR-A106', material: 'PLA', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'AHPLSL-105', material: 'PLA', rgb: 0xc0c0c0, colorType: 'SOLID' },
    { sku: 'AHPLSP-105', material: 'PLA', rgb: 0xffc0cb, colorType: 'SOLID' },
    { sku: 'AHPLSP-A106', material: 'PLA', rgb: 0xffc0cb, colorType: 'SOLID' },
    { sku: 'AHPLVO-105', material: 'PLA', rgb: 0xffa500, colorType: 'SOLID' },
    { sku: 'AHPLVO-A106', material: 'PLA', rgb: 0xffa500, colorType: 'SOLID' },
    { sku: 'AHPLVY-105', material: 'PLA', rgb: 0xffff00, colorType: 'SOLID' },
    { sku: 'AHPLVY-A106', material: 'PLA', rgb: 0xffff00, colorType: 'SOLID' },
    { sku: 'HPL16-101', material: 'PLA', rgb: 0xffdab9, colorType: 'SOLID' },
    { sku: 'HPL16-105', material: 'PLA', rgb: 0xffdab9, colorType: 'SOLID' },
    { sku: 'HPL17-101', material: 'PLA', rgb: 0x8a2be2, colorType: 'SOLID' },
    { sku: 'HPL17-105', material: 'PLA', rgb: 0x8a2be2, colorType: 'SOLID' },
    { sku: 'HPL18-101', material: 'PLA', rgb: 0x40e0d0, colorType: 'SOLID' },
    { sku: 'HPL18-105', material: 'PLA', rgb: 0x40e0d0, colorType: 'SOLID' },
    { sku: 'HPL19-101', material: 'PLA', rgb: 0x32cd32, colorType: 'SOLID' },
    { sku: 'HPL19-105', material: 'PLA', rgb: 0x32cd32, colorType: 'SOLID' },
    { sku: 'AHPLCL-105', material: 'PLA', rgb: 0xffffff, colorType: 'CLEAR' },
    { sku: 'AHPLP16-107', material: 'PLA+', rgb: 0xffdab9, colorType: 'SOLID' },
    { sku: 'AHPLP17-107', material: 'PLA+', rgb: 0x8a2be2, colorType: 'SOLID' },
    { sku: 'AHPLP18-107', material: 'PLA+', rgb: 0x40e0d0, colorType: 'SOLID' },
    { sku: 'AHPLP19-107', material: 'PLA+', rgb: 0x32cd32, colorType: 'SOLID' },
    { sku: 'AHPLPBK-102', material: 'PLA+', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHPLPBK-A108', material: 'PLA+', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'AHPLPBR-106', material: 'PLA+', rgb: 0xff2400, colorType: 'SOLID' },
    { sku: 'AHPLPBR-107', material: 'PLA+', rgb: 0xa52a2a, colorType: 'SOLID' },
    { sku: 'AHPLPBW-102', material: 'PLA+', rgb: 0xeff0f1, colorType: 'SOLID' },
    { sku: 'AHPLPBW-A108', material: 'PLA+', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'AHPLPCG-107', material: 'PLA+', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'AHPLPCG-A108', material: 'PLA+', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'AHPLPDB-102', material: 'PLA+', rgb: 0x3e55ab, colorType: 'SOLID' },
    { sku: 'AHPLPDB-A108', material: 'PLA+', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'AHPLPGE-107', material: 'PLA+', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'AHPLPGF-102', material: 'PLA+', rgb: 0x00ff00, colorType: 'SOLID' },
    { sku: 'AHPLPGY-102', material: 'PLA+', rgb: 0x696969, colorType: 'SOLID' },
    { sku: 'AHPLPGY-A108', material: 'PLA+', rgb: 0x696969, colorType: 'SOLID' },
    { sku: 'AHPLPLB-101', material: 'PLA+', rgb: 0xadd8e6, colorType: 'SOLID' },
    { sku: 'AHPLPLB-108', material: 'PLA+', rgb: 0xf5f5dc, colorType: 'SOLID' },
    { sku: 'AHPLPPO-102', material: 'PLA+', rgb: 0x695fa1, colorType: 'SOLID' },
    { sku: 'AHPLPPO-A108', material: 'PLA+', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'AHPLPRR-A108', material: 'PLA+', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'AHPLPSL-102', material: 'PLA+', rgb: 0xc0c0c0, colorType: 'SOLID' },
    { sku: 'AHPLPSP-107', material: 'PLA+', rgb: 0xffc0cb, colorType: 'SOLID' },
    { sku: 'AHPLPSP-A108', material: 'PLA+', rgb: 0xffc0cb, colorType: 'SOLID' },
    { sku: 'AHPLPVO-102', material: 'PLA+', rgb: 0xff7f00, colorType: 'SOLID' },
    { sku: 'AHPLPVO-A108', material: 'PLA+', rgb: 0xffa500, colorType: 'SOLID' },
    { sku: 'AHPLPVY-101', material: 'PLA+', rgb: 0xffff00, colorType: 'SOLID' },
    { sku: 'AHPLPVY-A108', material: 'PLA+', rgb: 0xffff00, colorType: 'SOLID' },
    { sku: 'AHSC07-102', material: 'PLA Silk', rgb: 0xb8860b, colorType: 'MULTI' },
    { sku: 'AHSC08-102', material: 'PLA Silk', rgb: 0x00008b, colorType: 'MULTI' },
    { sku: 'AHSC09-102', material: 'PLA Silk', rgb: 0x006400, colorType: 'MULTI' },
    { sku: 'AHSC10-102', material: 'PLA Silk', rgb: 0x4b0082, colorType: 'MULTI' },
    { sku: 'AHSC11-102', material: 'PLA Silk', rgb: 0xb76e79, colorType: 'MULTI' },
    { sku: 'AHSC12-102', material: 'PLA Silk', rgb: 0xff4500, colorType: 'MULTI' },
    { sku: 'AHSC13-102', material: 'PLA Silk', rgb: 0x800080, colorType: 'MULTI' },
    { sku: 'AHSC14-102', material: 'PLA Silk', rgb: 0x6a5acd, colorType: 'MULTI' },
    { sku: 'AHSC15-102', material: 'PLA Silk', rgb: 0x9acd32, colorType: 'MULTI' },
    { sku: 'AHSC16-102', material: 'PLA Silk', rgb: 0x20b2aa, colorType: 'MULTI' },
    { sku: 'AHSC17-102', material: 'PLA Silk', rgb: 0x8b0000, colorType: 'MULTI' },
    { sku: 'AHSC18-102', material: 'PLA Silk', rgb: 0xba55d3, colorType: 'MULTI' },
    { sku: 'AHSCBL-102', material: 'PLA Silk', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'AHSCCG-102', material: 'PLA Silk', rgb: 0x006400, colorType: 'SOLID' },
    { sku: 'AHSCCO-102', material: 'PLA Silk', rgb: 0xb87333, colorType: 'SOLID' },
    { sku: 'AHSCCR-102', material: 'PLA Silk', rgb: 0xb22222, colorType: 'SOLID' },
    { sku: 'AHSCGD-102', material: 'PLA Silk', rgb: 0xe6be8a, colorType: 'SOLID' },
    { sku: 'AHSCGR-102', material: 'PLA Silk', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'AHSCPK-102', material: 'PLA Silk', rgb: 0xffc0cb, colorType: 'SOLID' },
    { sku: 'AHSCPU-102', material: 'PLA Silk', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'AHSCRB1-102', material: 'PLA Silk', rgb: 0x9370db, colorType: 'SOLID' },
    { sku: 'AHSCSG-102', material: 'PLA Silk', rgb: 0xffd700, colorType: 'SOLID' },
    { sku: 'AHSCSL-102', material: 'PLA Silk', rgb: 0xc0c0c0, colorType: 'SOLID' },
    { sku: 'AHSCWH-102', material: 'PLA Silk', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'HSCGY-101', material: 'PLA Silk', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'HSCML-101', material: 'PLA Silk', rgb: 0x4682b4, colorType: 'SOLID' },
    { sku: 'AHXKGB-101', material: 'PLA Galaxy', rgb: 0x5c4033, colorType: 'SOLID' },
    { sku: 'AHXKGG-101', material: 'PLA Galaxy', rgb: 0x2e8b57, colorType: 'SOLID' },
    { sku: 'AHXKGL-101', material: 'PLA Galaxy', rgb: 0x1e90ff, colorType: 'SOLID' },
    { sku: 'AHXKGP-101', material: 'PLA Galaxy', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'HABBK-102', material: 'ABS', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'HABGY-102', material: 'ABS', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'HABWH-102', material: 'ABS', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'HASBK-101', material: 'ASA', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'HASBL-102', material: 'ASA', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'HASGR-102', material: 'ASA', rgb: 0x00ff00, colorType: 'SOLID' },
    { sku: 'HASGY-101', material: 'ASA', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'HASRE-101', material: 'ASA', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'HASWH-101', material: 'ASA', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'HFGBE-103', material: 'PLA Glow', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'HFGBL-101', material: 'PLA Glow', rgb: 0xafeeee, colorType: 'SOLID' },
    { sku: 'HFGGN-103', material: 'PLA Glow', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'HFGGR-101', material: 'PLA Glow', rgb: 0x7cfc00, colorType: 'SOLID' },
    { sku: 'HFGYE-103', material: 'PLA Glow', rgb: 0xffffe0, colorType: 'SOLID' },
    { sku: 'HJSMB-101', material: 'PLA Metal', rgb: 0x0a0a0a, colorType: 'SOLID' },
    { sku: 'HJSMC-101', material: 'PLA Metal', rgb: 0xf7e7ce, colorType: 'SOLID' },
    { sku: 'HJSML-101', material: 'PLA Metal', rgb: 0x4682b4, colorType: 'SOLID' },
    { sku: 'HJSMO-101', material: 'PLA Metal', rgb: 0xb87333, colorType: 'SOLID' },
    { sku: 'HTPBK-101', material: 'TPU', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'HTPCB-101', material: 'TPU', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'HTPCG-101', material: 'TPU', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'HTPCO-101', material: 'TPU', rgb: 0xffa500, colorType: 'SOLID' },
    { sku: 'HTPCP-101', material: 'TPU', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'HTPCR-101', material: 'TPU', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'HTPGY-101', material: 'TPU', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'HTPMW-101', material: 'TPU', rgb: 0xf8f8ff, colorType: 'SOLID' },
    { sku: 'HTPCL-101', material: 'TPU', rgb: 0xffffff, colorType: 'CLEAR' },
    { sku: 'HYGBK-101', material: 'PLA Matte', rgb: 0x000000, colorType: 'SOLID' },
    { sku: 'HYGBL-102', material: 'PLA Matte', rgb: 0x0000ff, colorType: 'SOLID' },
    { sku: 'HYGGB-102', material: 'PLA Matte', rgb: 0x6b8e23, colorType: 'SOLID' },
    { sku: 'HYGGR-102', material: 'PLA Matte', rgb: 0x008000, colorType: 'SOLID' },
    { sku: 'HYGGY-102', material: 'PLA Matte', rgb: 0x808080, colorType: 'SOLID' },
    { sku: 'HYGIB-102', material: 'PLA Matte', rgb: 0xafeeee, colorType: 'SOLID' },
    { sku: 'HYGOR-102', material: 'PLA Matte', rgb: 0xffa500, colorType: 'SOLID' },
    { sku: 'HYGPU-102', material: 'PLA Matte', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'HYGRB-102', material: 'PLA Matte', rgb: 0x800080, colorType: 'SOLID' },
    { sku: 'HYGRE-102', material: 'PLA Matte', rgb: 0xff0000, colorType: 'SOLID' },
    { sku: 'HYGSP-102', material: 'PLA Matte', rgb: 0xffb7c5, colorType: 'SOLID' },
    { sku: 'HYGWT-101', material: 'PLA Matte', rgb: 0xffffff, colorType: 'SOLID' },
    { sku: 'HYGYL-101', material: 'PLA Matte', rgb: 0xffff00, colorType: 'SOLID' },
    { sku: 'AHPC-001', material: 'PC', colorType: 'SOLID' },
    { sku: 'AHPA-001', material: 'PA', colorType: 'SOLID' },
    { sku: 'AHPETG-001', material: 'PETG', colorType: 'SOLID' },
    { sku: 'AHASA-001', material: 'ASA', colorType: 'SOLID' },
    { sku: 'AHPLSE-001', material: 'PLA SE', colorType: 'SOLID' },
    { sku: 'AHPLM-001', material: 'PLA Marble', colorType: 'SOLID' },
    { sku: 'AHPLG-001', material: 'PLA Glow', colorType: 'SOLID' }
  ]
  static fromVariant(v: FilamentWriteProfile, weight: number = v.defaultWeightG): AnycubicTagData {
    const n = v.material.toUpperCase(),
      base = baseMaterial(v.category || n),
      color = rgba(v.primaryRgbaHex)
    let m = base
    if ((base === 'PLA' || base === 'PETG') && (v.finish === 'cf' || n.endsWith('CF'))) m = base + '-CF'
    else if (base === 'SUPP') m = n === 'PVA' ? 'PVA' : 'Support'
    else if (base === 'PLA') {
      const finishes: string[] = ['Matte', 'Silk', 'Glow', 'Marble', 'Metal', 'Galaxy']
      const f = finishes.find((s: string) => v.finish === s.toLowerCase() || n.includes(s.toUpperCase()))
      m = f
        ? 'PLA ' + f
        : v.finish === 'sparkle' || n.includes('SPARKLE')
          ? 'PLA Galaxy'
          : /RAPID|HIGH SPEED| HF$/.test(n)
            ? 'PLA High Speed'
            : v.finish === 'tough' || v.category === 'PLA+' || /TOUGH|[+]|PLUS/.test(n)
              ? 'PLA+'
              : n === 'PLA SE'
                ? n
                : 'PLA'
    }
    const type = color.endsWith('00') || v.colorType === 'clear'
      ? 'CLEAR'
      : !color.endsWith('FF') || v.colorType === 'translucent'
        ? 'TRANSLUCENT'
        : v.colorHexes.length > 1
          ? 'MULTI'
          : 'SOLID'
    const candidates = AnycubicSkuCatalog.entries.filter((e: SkuEntry) => e.material === m)
    const chosen = candidates.some((e: SkuEntry) => e.colorType === type) ? type : 'SOLID'
    let sku = '',
      score = Infinity
    for (const entry of candidates) {
      if (entry.colorType !== chosen) continue
      const value = entry.rgb === undefined ? Number.MAX_VALUE : distance(color, entry.rgb)
      if (value < score) {
        score = value
        sku = entry.sku
      }
    }
    const bed: number[] =
      v.bedTempC > 0
        ? [v.bedTempC, v.bedTempC]
        : m === 'ABS' || m === 'ASA'
          ? [90, 100]
          : m === 'PC'
            ? [100, 110]
            : m === 'PETG'
              ? [70, 90]
              : m === 'PETG-CF'
                ? [65, 75]
                : m === 'TPU'
                  ? [25, 60]
                  : /PLA (Matte|Silk|SE)/.test(m)
                    ? [55, 65]
                    : m === 'PLA-CF'
                      ? [45, 65]
                      : m.startsWith('PLA')
                        ? [50, 60]
                        : [0, 0]
    const data: AnycubicTagData = {
      sku: sku,
      material: m,
      rgbaHex: color,
      nozzleMinC: v.nozzleTempMinC,
      nozzleMaxC: v.nozzleTempMaxC,
      bedMinC: bed[0],
      bedMaxC: bed[1],
      diameterMm: v.diameterMm,
      weightG: weight,
      lengthM: Math.floor((weight * 330) / 1000),
      brand: 'AC'
    }
    return data
  }
}
