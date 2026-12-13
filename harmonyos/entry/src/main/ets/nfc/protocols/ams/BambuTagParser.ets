// SPDX-License-Identifier: GPL-3.0-or-later
import { check, hex, text, view } from '../../Bytes'

export interface BambuTagInfo {
  uidHex: string
  variantId: string
  materialId: string
  filamentType: string
  detailedType: string
  primaryColorHex: string
  allColorsHex: string[]
  spoolWeightG: number
  filamentDiameterMm: number
  dryingTempC: number
  dryingTimeH: number
  bedTempC: number
  minHotendC: number
  maxHotendC: number
  nozzleDiameterMm: number
  trayUidHex: string
  productionDate: string
  filamentLengthM: number
}

function field(b: Uint8Array, i: number, n: number): string {
  return text(b, i, n).split('\0')[0].trim()
}

export class BambuTagParser {
  // A factory sector 0 with derived sectors elsewhere is a partially unlocked tag.
  static partialWipe(factory: boolean[]): boolean {
    return factory.length === 16 && factory[0] && factory.some((value: boolean) => !value)
  }

  static decode(data48: Uint8Array): BambuTagInfo {
    check(data48.length === 768, 'Expected Data48')
    const b = data48,
      d = view(b),
      colors: string[] = ['#' + hex(b.slice(64, 68))]
    const count = d.getUint16(194, true)
    if (d.getUint16(192, true) === 2 && count >= 2 && count <= 4) {
      for (let i = 1; i < count; i++) {
        const c = b.slice(192 + i * 4, 196 + i * 4)
        if (c.some((v: number) => v !== 0)) colors.push('#' + hex(c.reverse()))
      }
    }
    const dia = d.getFloat32(72, true),
      nozzle = d.getFloat32(108, true)
    const type = field(b, 32, 16)
    const result: BambuTagInfo = {
      uidHex: hex(b.slice(0, 4)),
      variantId: field(b, 16, 8),
      materialId: field(b, 24, 8),
      filamentType: type,
      detailedType: field(b, 48, 16) || type,
      primaryColorHex: colors[0],
      allColorsHex: colors,
      spoolWeightG: d.getUint16(68, true),
      filamentDiameterMm: dia >= 0.5 && dia <= 4 ? dia : 0,
      dryingTempC: d.getUint16(80, true),
      dryingTimeH: d.getUint16(82, true),
      bedTempC: d.getUint16(86, true),
      minHotendC: d.getUint16(90, true),
      maxHotendC: d.getUint16(88, true),
      nozzleDiameterMm: nozzle >= 0.1 && nozzle <= 2 ? nozzle : 0,
      trayUidHex: hex(b.slice(112, 128)),
      productionDate: field(b, 144, 16),
      filamentLengthM: d.getUint16(180, true)
    }
    return result
  }
}
