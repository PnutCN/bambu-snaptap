// SPDX-License-Identifier: GPL-3.0-or-later
import { check, inRange, rgba } from '../../Bytes'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { baseMaterial } from '../Profile'
import type { CrealityTagData } from './CrealityCfsCodec'

export interface CrealityMaterial {
  id: string
  brand: string
  nameEn: string
  nameZh: string
  minHotendC: number
  maxHotendC: number
}

export class CrealityMaterialCatalog {
  static readonly materials: CrealityMaterial[] = [
    {
      id: '101001',
      brand: 'Creality',
      nameEn: 'Hyper PLA',
      nameZh: 'Hyper 高速 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '102001',
      brand: 'Creality',
      nameEn: 'Hyper PLA-CF',
      nameZh: 'Hyper 高速碳纤 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '106002',
      brand: 'Creality',
      nameEn: 'Hyper PETG',
      nameZh: 'Hyper 高速 PETG',
      minHotendC: 220,
      maxHotendC: 270
    },
    {
      id: '103001',
      brand: 'Creality',
      nameEn: 'Hyper ABS',
      nameZh: 'Hyper 高速 ABS',
      minHotendC: 240,
      maxHotendC: 280
    },
    {
      id: '109002',
      brand: 'Creality',
      nameEn: 'ENDER FAST PLA',
      nameZh: 'Ender 快速 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '104001',
      brand: 'Creality',
      nameEn: 'CR-PLA',
      nameZh: 'CR 基础 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '105001',
      brand: 'Creality',
      nameEn: 'CR-Silk',
      nameZh: 'CR 丝绸 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '106001',
      brand: 'Creality',
      nameEn: 'CR-PETG',
      nameZh: 'CR PETG',
      minHotendC: 220,
      maxHotendC: 270
    },
    { id: '107001', brand: 'Creality', nameEn: 'CR-ABS', nameZh: 'CR ABS', minHotendC: 240, maxHotendC: 280 },
    {
      id: '100001',
      brand: 'Generic',
      nameEn: 'Generic PLA',
      nameZh: '通用 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '100002',
      brand: 'Generic',
      nameEn: 'Generic PLA-Silk',
      nameZh: '通用丝绸 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '100003',
      brand: 'Generic',
      nameEn: 'Generic PETG',
      nameZh: '通用 PETG',
      minHotendC: 220,
      maxHotendC: 270
    },
    {
      id: '100004',
      brand: 'Generic',
      nameEn: 'Generic ABS',
      nameZh: '通用 ABS',
      minHotendC: 240,
      maxHotendC: 280
    },
    {
      id: '100005',
      brand: 'Generic',
      nameEn: 'Generic TPU',
      nameZh: '通用 TPU',
      minHotendC: 210,
      maxHotendC: 240
    },
    {
      id: '100006',
      brand: 'Generic',
      nameEn: 'Generic PLA-CF',
      nameZh: '通用碳纤 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '100007',
      brand: 'Generic',
      nameEn: 'Generic ASA',
      nameZh: '通用 ASA',
      minHotendC: 240,
      maxHotendC: 280
    },
    {
      id: '108001',
      brand: 'Creality',
      nameEn: 'Ender-PLA',
      nameZh: 'Ender 基础 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '109001',
      brand: 'Creality',
      nameEn: 'EN-PLA+',
      nameZh: 'Ender 增强 PLA+',
      minHotendC: 190,
      maxHotendC: 240
    },
    { id: '110001', brand: 'Creality', nameEn: 'HP-TPU', nameZh: 'HP TPU', minHotendC: 190, maxHotendC: 240 },
    {
      id: '111001',
      brand: 'Creality',
      nameEn: 'CR-Nylon',
      nameZh: 'CR 尼龙',
      minHotendC: 250,
      maxHotendC: 270
    },
    {
      id: '113001',
      brand: 'Creality',
      nameEn: 'CR-PLA Carbon',
      nameZh: 'CR 碳纤 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '114001',
      brand: 'Creality',
      nameEn: 'CR-PLA Matte',
      nameZh: 'CR 哑光 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '115001',
      brand: 'Creality',
      nameEn: 'CR-PLA Fluo',
      nameZh: 'CR 荧光 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    { id: '116001', brand: 'Creality', nameEn: 'CR-TPU', nameZh: 'CR TPU', minHotendC: 210, maxHotendC: 240 },
    {
      id: '117001',
      brand: 'Creality',
      nameEn: 'CR-Wood',
      nameZh: 'CR 木质 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '118001',
      brand: 'Creality',
      nameEn: 'HP Ultra PLA',
      nameZh: 'HP 超高速 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    { id: '119001', brand: 'Creality', nameEn: 'HP-ASA', nameZh: 'HP ASA', minHotendC: 240, maxHotendC: 280 },
    {
      id: '100008',
      brand: 'Generic',
      nameEn: 'Generic PA',
      nameZh: '通用尼龙 PA',
      minHotendC: 240,
      maxHotendC: 260
    },
    {
      id: '100009',
      brand: 'Generic',
      nameEn: 'Generic PA-CF',
      nameZh: '通用碳纤 PA',
      minHotendC: 260,
      maxHotendC: 300
    },
    {
      id: '100010',
      brand: 'Generic',
      nameEn: 'Generic BVOH',
      nameZh: '通用水溶支撑 BVOH',
      minHotendC: 200,
      maxHotendC: 220
    },
    {
      id: '100011',
      brand: 'Generic',
      nameEn: 'Generic PVA',
      nameZh: '通用水溶支撑 PVA',
      minHotendC: 215,
      maxHotendC: 225
    },
    {
      id: '100012',
      brand: 'Generic',
      nameEn: 'Generic HIPS',
      nameZh: '通用 HIPS',
      minHotendC: 220,
      maxHotendC: 250
    },
    {
      id: '100013',
      brand: 'Generic',
      nameEn: 'Generic PET-CF',
      nameZh: '通用碳纤 PET',
      minHotendC: 280,
      maxHotendC: 320
    },
    {
      id: '100014',
      brand: 'Generic',
      nameEn: 'Generic PETG-CF',
      nameZh: '通用碳纤 PETG',
      minHotendC: 240,
      maxHotendC: 260
    },
    {
      id: '100015',
      brand: 'Generic',
      nameEn: 'Generic PA6-CF',
      nameZh: '通用碳纤 PA6',
      minHotendC: 280,
      maxHotendC: 300
    },
    {
      id: '100016',
      brand: 'Generic',
      nameEn: 'Generic PAHT-CF',
      nameZh: '通用耐高温碳纤 PA',
      minHotendC: 300,
      maxHotendC: 320
    },
    {
      id: '100017',
      brand: 'Generic',
      nameEn: 'Generic PPS',
      nameZh: '通用 PPS',
      minHotendC: 320,
      maxHotendC: 350
    },
    {
      id: '100018',
      brand: 'Generic',
      nameEn: 'Generic PPS-CF',
      nameZh: '通用碳纤 PPS',
      minHotendC: 300,
      maxHotendC: 350
    },
    {
      id: '100019',
      brand: 'Generic',
      nameEn: 'Generic PP',
      nameZh: '通用 PP',
      minHotendC: 220,
      maxHotendC: 250
    },
    {
      id: '100020',
      brand: 'Generic',
      nameEn: 'Generic PET',
      nameZh: '通用 PET',
      minHotendC: 250,
      maxHotendC: 270
    },
    {
      id: '100021',
      brand: 'Generic',
      nameEn: 'Generic PC',
      nameZh: '通用 PC',
      minHotendC: 250,
      maxHotendC: 270
    },
    {
      id: '100025',
      brand: 'Generic',
      nameEn: 'Generic PA12-CF',
      nameZh: '通用碳纤 PA12',
      minHotendC: 270,
      maxHotendC: 310
    },
    {
      id: '100022',
      brand: 'Generic',
      nameEn: 'Generic PA612-CF',
      nameZh: '通用碳纤 PA612',
      minHotendC: 270,
      maxHotendC: 310
    },
    {
      id: '112003',
      brand: 'Creality',
      nameEn: 'Hyper PAHT-CF',
      nameZh: 'Hyper 耐高温碳纤 PA',
      minHotendC: 280,
      maxHotendC: 320
    },
    {
      id: '112002',
      brand: 'Creality',
      nameEn: 'Hyper PPA-CF',
      nameZh: 'Hyper 碳纤 PPA',
      minHotendC: 280,
      maxHotendC: 320
    },
    {
      id: '100023',
      brand: 'Generic',
      nameEn: 'Generic Support for PA',
      nameZh: '通用 PA 支撑',
      minHotendC: 260,
      maxHotendC: 300
    },
    {
      id: '100024',
      brand: 'Generic',
      nameEn: 'Generic Support for PLA',
      nameZh: '通用 PLA 支撑',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '100026',
      brand: 'Generic',
      nameEn: 'Generic TPU 64D',
      nameZh: '通用 TPU 64D',
      minHotendC: 210,
      maxHotendC: 240
    },
    {
      id: '107002',
      brand: 'Creality',
      nameEn: 'Hyper PC',
      nameZh: 'Hyper 高速 PC',
      minHotendC: 250,
      maxHotendC: 270
    },
    {
      id: '101601',
      brand: 'Creality',
      nameEn: 'Soleyin Ultra PLA',
      nameZh: 'Soleyin 超高速 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '100033',
      brand: 'Generic',
      nameEn: 'Generic ASA-CF',
      nameZh: '通用碳纤 ASA',
      minHotendC: 250,
      maxHotendC: 280
    },
    {
      id: '100034',
      brand: 'Generic',
      nameEn: 'Generic PA6-GF',
      nameZh: '通用玻纤 PA6',
      minHotendC: 250,
      maxHotendC: 290
    },
    {
      id: '100035',
      brand: 'eSUN',
      nameEn: 'PLA-LW',
      nameZh: '易生轻质 PLA',
      minHotendC: 190,
      maxHotendC: 270
    },
    {
      id: '100027',
      brand: 'Generic',
      nameEn: 'Generic PETG-GF',
      nameZh: '通用玻纤 PETG',
      minHotendC: 240,
      maxHotendC: 280
    },
    {
      id: '100031',
      brand: 'Generic',
      nameEn: 'Generic PP-CF',
      nameZh: '通用碳纤 PP',
      minHotendC: 220,
      maxHotendC: 270
    },
    {
      id: '100032',
      brand: 'Generic',
      nameEn: 'Generic PCTG',
      nameZh: '通用 PCTG',
      minHotendC: 250,
      maxHotendC: 270
    },
    {
      id: '106003',
      brand: 'Creality',
      nameEn: 'Hyper PETG-CF',
      nameZh: 'Hyper 高速碳纤 PETG',
      minHotendC: 240,
      maxHotendC: 260
    },
    {
      id: '101002',
      brand: 'Creality',
      nameEn: 'Hyper L-W PLA',
      nameZh: 'Hyper 轻质 PLA',
      minHotendC: 200,
      maxHotendC: 270
    },
    {
      id: '101004',
      brand: 'Creality',
      nameEn: 'Hyper Stardust',
      nameZh: 'Hyper 星尘 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '129001',
      brand: 'Creality',
      nameEn: 'Hyper Marble',
      nameZh: 'Hyper 大理石 PLA',
      minHotendC: 190,
      maxHotendC: 240
    },
    {
      id: '112004',
      brand: 'Creality',
      nameEn: 'Hyper PA612-CF',
      nameZh: 'Hyper 碳纤 PA612',
      minHotendC: 290,
      maxHotendC: 320
    },
    {
      id: '112005',
      brand: 'Creality',
      nameEn: 'Hyper PA6-CF',
      nameZh: 'Hyper 碳纤 PA6',
      minHotendC: 290,
      maxHotendC: 320
    },
    { id: '1E1001', brand: 'eSUN', nameEn: 'PLA+', nameZh: '易生 PLA+', minHotendC: 210, maxHotendC: 230 },
    {
      id: '1P1001',
      brand: 'Polymaker',
      nameEn: 'Panchroma PLA Satin',
      nameZh: 'Panchroma 缎面 PLA',
      minHotendC: 190,
      maxHotendC: 230
    },
    {
      id: '1P1002',
      brand: 'Polymaker',
      nameEn: 'PolySonic PLA Pro',
      nameZh: 'PolySonic 高速增强 PLA',
      minHotendC: 190,
      maxHotendC: 230
    },
    {
      id: '1P1003',
      brand: 'Polymaker',
      nameEn: 'Panchroma PLA Matte',
      nameZh: 'Panchroma 哑光 PLA',
      minHotendC: 190,
      maxHotendC: 230
    }
  ]
  static byId(id: string): CrealityMaterial | undefined {
    return CrealityMaterialCatalog.materials.find((m: CrealityMaterial) => m.id === id)
  }
  static closestMaterial(v: FilamentWriteProfile): CrealityMaterial {
    const n = v.material.toUpperCase(),
      cf = n.includes('CF'),
      gf = n.includes('GF')
    const exact = CrealityMaterialCatalog.materials.find(
      (m: CrealityMaterial) => m.brand === 'Creality' && m.nameEn.toUpperCase() === n
    )
    if (exact) return exact
    let id = ''
    switch (baseMaterial(n)) {
      case 'BVOH':
        id = '100010'
        break
      case 'PVA':
        id = '100011'
        break
      case 'HIPS':
        id = '100012'
        break
      case 'SUPP':
        id = n.includes('PA') ? '100023' : n.includes('ABS') ? '100012' : '100024'
        break
      case 'PLA':
        id = cf
          ? '102001'
          : n.includes('MATTE')
            ? '114001'
            : n.includes('SILK')
              ? '105001'
              : /TOUGH|PLA[+]/.test(n)
                ? '109001'
                : n.includes('WOOD')
                  ? '117001'
                  : n.includes('GLOW')
                    ? '115001'
                    : n.includes('MARBLE')
                      ? '129001'
                      : n.includes('AERO')
                        ? '101002'
                        : /GALAXY|SPARKLE/.test(n)
                          ? '101004'
                          : '101001'
        break
      case 'PETG':
        id = cf ? '106003' : gf ? '100027' : /HF|HYPER/.test(n) ? '106002' : '106001'
        break
      case 'ABS':
        id = n.includes('HYPER') ? '103001' : '107001'
        break
      case 'ASA':
        id = cf ? '100033' : '119001'
        break
      case 'TPU':
        id = n.includes('64D') ? '100026' : '116001'
        break
      case 'PA':
      case 'PA6':
      case 'PA612':
      case 'PA12':
      case 'PAHT':
      case 'PPA':
      case 'NYLON':
        id = gf
          ? '100034'
          : !cf
            ? '111001'
            : n.includes('PAHT')
              ? '112003'
              : n.includes('PPA')
                ? '112002'
                : n.includes('PA612')
                  ? '112004'
                  : n.includes('PA12')
                    ? '100025'
                    : n.includes('PA6')
                      ? '112005'
                      : '100009'
        break
      case 'PET':
        id = cf ? '100013' : '100020'
        break
      case 'PPS':
        id = cf ? '100018' : '100017'
        break
      case 'PP':
        id = cf ? '100031' : '100019'
        break
      case 'PC':
        id = '100021'
        break
      case 'PCTG':
        id = '100032'
        break
    }
    const match = CrealityMaterialCatalog.byId(id)
    if (!match) throw new Error('Unsupported CFS polymer')
    return match
  }
  static fromVariant(
    v: FilamentWriteProfile,
    weightG: number = v.defaultWeightG,
    serial: string = '000001'
  ): CrealityTagData {
    const length = Math.floor((weightG * 330) / 1000)
    check(inRange(length, 1, 9999) && /^[0-9]{1,6}$/.test(serial), 'CFS weight or serial')
    const data: CrealityTagData = {
      materialId: CrealityMaterialCatalog.closestMaterial(v).id,
      colorCode: '0' + rgba(v.primaryRgbaHex).slice(0, 6),
      lengthMeters: length,
      serial: serial.padStart(6, '0')
    }
    return data
  }
}
