// SPDX-License-Identifier: GPL-3.0-or-later
import { rgba, check, inRange } from '../../Bytes'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { baseMaterial } from '../Profile'
import type { QidiTagData } from './QidiBoxCodec'

export interface QidiMaterial {
  code: number
  nameEn: string
  nameZh: string
}

export interface QidiColor extends QidiMaterial {
  rgbHex: string
}

export class QidiMaterialCatalog {
  static readonly materials: QidiMaterial[] = [
    { code: 1, nameEn: 'PLA', nameZh: 'PLA' },
    { code: 2, nameEn: 'PLA Matte', nameZh: '哑光 PLA' },
    { code: 3, nameEn: 'PLA Metal', nameZh: '金属 PLA' },
    { code: 4, nameEn: 'PLA Silk', nameZh: '丝绸 PLA' },
    { code: 5, nameEn: 'PLA-CF', nameZh: '碳纤 PLA' },
    { code: 6, nameEn: 'PLA-Wood', nameZh: '木质 PLA' },
    { code: 7, nameEn: 'PLA Basic', nameZh: '基础 PLA' },
    { code: 8, nameEn: 'PLA Matte Basic', nameZh: '基础哑光 PLA' },
    { code: 11, nameEn: 'ABS', nameZh: 'ABS' },
    { code: 12, nameEn: 'ABS-GF', nameZh: '玻纤 ABS' },
    { code: 13, nameEn: 'ABS-Metal', nameZh: '金属 ABS' },
    { code: 14, nameEn: 'ABS-Odorless', nameZh: '低气味 ABS' },
    { code: 18, nameEn: 'ASA', nameZh: 'ASA' },
    { code: 19, nameEn: 'ASA-AERO', nameZh: '轻质 ASA' },
    { code: 24, nameEn: 'UltraPA', nameZh: 'UltraPA 尼龙' },
    { code: 25, nameEn: 'PA-CF', nameZh: '碳纤 PA' },
    { code: 26, nameEn: 'UltraPA-CF25', nameZh: 'UltraPA 碳纤 25' },
    { code: 27, nameEn: 'PA12-CF', nameZh: '碳纤 PA12' },
    { code: 30, nameEn: 'PAHT-CF', nameZh: '耐高温碳纤 PA' },
    { code: 31, nameEn: 'PAHT-GF', nameZh: '耐高温玻纤 PA' },
    { code: 32, nameEn: 'Support For PAHT', nameZh: 'PAHT 支撑' },
    { code: 33, nameEn: 'Support For PET/PA', nameZh: 'PET/PA 支撑' },
    { code: 34, nameEn: 'PC/ABS-FR', nameZh: '阻燃 PC/ABS' },
    { code: 37, nameEn: 'PET-CF', nameZh: '碳纤 PET' },
    { code: 38, nameEn: 'PET-GF', nameZh: '玻纤 PET' },
    { code: 39, nameEn: 'PETG Basic', nameZh: '基础 PETG' },
    { code: 40, nameEn: 'PETG Tough', nameZh: '增韧 PETG' },
    { code: 41, nameEn: 'PETG Rapido', nameZh: '高速 PETG' },
    { code: 42, nameEn: 'PETG-CF', nameZh: '碳纤 PETG' },
    { code: 43, nameEn: 'PETG-GF', nameZh: '玻纤 PETG' },
    { code: 44, nameEn: 'PPS-CF', nameZh: '碳纤 PPS' },
    { code: 45, nameEn: 'PETG Translucent', nameZh: '半透明 PETG' },
    { code: 47, nameEn: 'PVA', nameZh: '水溶支撑 PVA' },
    { code: 49, nameEn: 'TPU-Aero', nameZh: '轻质 TPU' },
    { code: 50, nameEn: 'TPU', nameZh: 'TPU' }
  ]
  static readonly colors: QidiColor[] = [
    { code: 1, nameEn: 'White', nameZh: '白色', rgbHex: 'FAFAFA' },
    { code: 2, nameEn: 'Black', nameZh: '黑色', rgbHex: '060606' },
    { code: 3, nameEn: 'Light Gray', nameZh: '浅灰色', rgbHex: 'D9E3ED' },
    { code: 4, nameEn: 'Lime Green', nameZh: '青柠绿', rgbHex: '5CF30F' },
    { code: 5, nameEn: 'Mint', nameZh: '薄荷绿', rgbHex: '63E492' },
    { code: 6, nameEn: 'Blue', nameZh: '蓝色', rgbHex: '2850FF' },
    { code: 7, nameEn: 'Pink', nameZh: '粉色', rgbHex: 'FE98FE' },
    { code: 8, nameEn: 'Yellow', nameZh: '黄色', rgbHex: 'DFD628' },
    { code: 9, nameEn: 'Forest Green', nameZh: '森林绿', rgbHex: '228332' },
    { code: 10, nameEn: 'Light Blue', nameZh: '浅蓝色', rgbHex: '99DEFF' },
    { code: 11, nameEn: 'Dark Blue', nameZh: '深蓝色', rgbHex: '1714B0' },
    { code: 12, nameEn: 'Lavender', nameZh: '薰衣草紫', rgbHex: 'CEC0FE' },
    { code: 13, nameEn: 'Yellow Green', nameZh: '黄绿色', rgbHex: 'CADE4B' },
    { code: 14, nameEn: 'Navy Blue', nameZh: '海军蓝', rgbHex: '1353AB' },
    { code: 15, nameEn: 'Sky Blue', nameZh: '天蓝色', rgbHex: '5EA9FD' },
    { code: 16, nameEn: 'Purple', nameZh: '紫色', rgbHex: 'A878FF' },
    { code: 17, nameEn: 'Light Red', nameZh: '浅红色', rgbHex: 'FE717A' },
    { code: 18, nameEn: 'Red', nameZh: '红色', rgbHex: 'FF362D' },
    { code: 19, nameEn: 'Beige', nameZh: '米色', rgbHex: 'E2DFCD' },
    { code: 20, nameEn: 'Gray', nameZh: '灰色', rgbHex: '898F9B' },
    { code: 21, nameEn: 'Brown', nameZh: '棕色', rgbHex: '6E3812' },
    { code: 22, nameEn: 'Tan', nameZh: '黄褐色', rgbHex: 'CAC59F' },
    { code: 23, nameEn: 'Orange', nameZh: '橙色', rgbHex: 'F28636' },
    { code: 24, nameEn: 'Gold', nameZh: '金色', rgbHex: 'B87F2B' }
  ]
  static material(code: number): QidiMaterial | undefined {
    return QidiMaterialCatalog.materials.find((m: QidiMaterial) => m.code === code)
  }
  static color(code: number): QidiColor | undefined {
    return QidiMaterialCatalog.colors.find((m: QidiColor) => m.code === code)
  }
  static manufacturer(code: number): QidiMaterial {
    check(inRange(code, 0, 255), 'Invalid manufacturer')
    const m: QidiMaterial = {
      code: code,
      nameEn: code === 1 ? 'QIDI (default)' : 'Unknown (' + code + ')',
      nameZh: code === 1 ? 'QIDI（默认）' : '未知厂商（' + code + '）'
    }
    return m
  }
  static closestMaterial(v: FilamentWriteProfile): QidiMaterial | undefined {
    const n = v.material.toUpperCase(),
      finish = (v.finish ?? '').toUpperCase(),
      cat = (v.category ?? '').toUpperCase(),
      cf = finish === 'CF' || n.includes('CF'),
      gf = finish === 'GF' || n.includes('GF')
    let code = 0
    if (n.includes('PVA')) {
      code = 47
    } else if (n.includes('SUPPORT') || finish === 'SUPPORT' || cat === 'SUPPORT MATERIAL') {
      code = n.includes('PAHT') ? 32 : (n.includes('PA') && !n.includes('PLA') ? 33 : 0)
    } else {
      switch (baseMaterial(cat || n)) {
        case 'PLA':
          code = cf
            ? 5
            : n.includes('MATTE BASIC')
              ? 8
              : finish === 'MATTE' || n.includes('MATTE')
                ? 2
                : finish === 'METAL' || n.includes('METAL')
                  ? 3
                  : finish === 'SILK' || n.includes('SILK')
                    ? 4
                    : finish === 'WOOD' || n.includes('WOOD')
                      ? 6
                      : n.includes('BASIC')
                        ? 7
                        : 1
          break
        case 'ABS':
          code = gf ? 12 : (finish === 'METAL' || n.includes('METAL') ? 13 : n.includes('ODORLESS') ? 14 : 11)
          break
        case 'ASA':
          code = finish === 'AERO' || n.includes('AERO') ? 19 : 18
          break
        case 'PA':
        case 'PAHT':
        case 'PA12':
        case 'PA6':
        case 'PPA':
        case 'NYLON':
          code = gf
            ? 31
            : n.includes('CF25')
              ? 26
              : cf && n.includes('PA12')
                ? 27
                : cf && n.includes('PAHT')
                  ? 30
                  : cf
                    ? 25
                    : 24
          break
        case 'PC/ABS':
        case 'PC':
          code = n.includes('PC/ABS') ? 34 : 0
          break
        case 'PET':
          code = gf ? 38 : cf ? 37 : 0
          break
        case 'PETG':
          code = cf
            ? 42
            : gf
              ? 43
              : finish === 'TOUGH' || n.includes('TOUGH')
                ? 40
                : finish === 'TRANSLUCENT' || n.includes('TRANSLUCENT') || !rgba(v.primaryRgbaHex).endsWith('FF')
                  ? 45
                  : /HF|RAPIDO/.test(n)
                    ? 41
                    : 39
          break
        case 'PPS':
          code = cf ? 44 : 0
          break
        case 'TPU':
          code = finish === 'AERO' || n.includes('AERO') ? 49 : 50
          break
      }
    }
    return QidiMaterialCatalog.material(code)
  }
  static isVariantSupported(v: FilamentWriteProfile): boolean {
    return QidiMaterialCatalog.closestMaterial(v) !== undefined
  }
  static closestColor(value: string): QidiColor {
    const rgb = parseInt(rgba(value).slice(0, 6), 16)
    let best = QidiMaterialCatalog.colors[0],
      min = Infinity
    for (const c of QidiMaterialCatalog.colors) {
      const sample = parseInt(c.rgbHex, 16)
      let distance = 0
      for (let i = 0; i < 24; i += 8) distance += Math.pow(((rgb >> i) & 255) - ((sample >> i) & 255), 2)
      if (distance < min) {
        min = distance
        best = c
      }
    }
    return best
  }
  static fromVariant(v: FilamentWriteProfile): QidiTagData {
    const m = QidiMaterialCatalog.closestMaterial(v)
    if (!m) throw new Error('Unsupported QIDI material')
    const data: QidiTagData = {
      materialCode: m.code,
      colorCode: QidiMaterialCatalog.closestColor(v.primaryRgbaHex).code,
      manufacturerCode: 1
    }
    return data
  }
}
