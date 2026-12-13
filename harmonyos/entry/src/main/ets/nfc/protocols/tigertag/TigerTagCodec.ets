// SPDX-License-Identifier: GPL-3.0-or-later
import { check, bytes, hex, inRange, utf8, decodeUtf8, view } from '../../Bytes'

export interface TigerTagData {
  materialId: number
  primaryRgbaHex: string
  measure: number
  unitId?: number
  available?: number
  productId?: number
  brandId?: number
  aspect1?: number
  aspect2?: number
  diameterMm?: number
  minHotendC?: number
  maxHotendC?: number
  minBedC?: number
  maxBedC?: number
  dryingTempC?: number
  dryingTimeH?: number
  timestamp?: number
  secondRgbHex?: string
  thirdRgbHex?: string
  indexAndCount?: number
  transmissionDistance?: number
  message?: string
  hasSignature?: boolean
  weightG?: number
  lengthM?: number
}

function build(): Map<number, string> {
  const m = new Map<number, string>()
  m.set(20562, 'ABS')
  m.set(735, 'ABS-AF')
  m.set(425, 'ABS-CF')
  m.set(49074, 'ABS-GF')
  m.set(12844, 'ASA')
  m.set(31011, 'ASA-AERO')
  m.set(49804, 'ASA-AF')
  m.set(27676, 'ASA-CF')
  m.set(35100, 'ASA-GF')
  m.set(54568, 'ASA+')
  m.set(51007, 'Biopolymer')
  m.set(34049, 'BVOH')
  m.set(10478, 'Castable Filament')
  m.set(12878, 'CoPE')
  m.set(9691, 'EVA')
  m.set(26029, 'HIPS')
  m.set(65535, 'None')
  m.set(59328, 'PA')
  m.set(39944, 'PA-CF')
  m.set(30594, 'PA-GF')
  m.set(29272, 'PA11')
  m.set(18451, 'PA11-CF')
  m.set(6605, 'PA11-GF')
  m.set(55796, 'PA12')
  m.set(39667, 'PA12-CF')
  m.set(2053, 'PA12-GF')
  m.set(56666, 'PA6')
  m.set(12264, 'PA6-CF')
  m.set(1173, 'PA6-GF')
  m.set(23080, 'PAHT')
  m.set(48815, 'PAHT-CF')
  m.set(22652, 'PAHT-GF')
  m.set(55279, 'PBT')
  m.set(30458, 'PC')
  m.set(3368, 'PC-ABS')
  m.set(20588, 'PC-CF')
  m.set(4587, 'PC-PBT')
  m.set(47651, 'PC-PBT-CF')
  m.set(61563, 'PC-PBT-GF')
  m.set(10738, 'PC-PTFE')
  m.set(59849, 'PCL')
  m.set(15041, 'PCTG')
  m.set(53890, 'PCTG-CF')
  m.set(3481, 'PCTG-GF')
  m.set(27268, 'PCTPE')
  m.set(27635, 'PE')
  m.set(18775, 'PE-CF')
  m.set(1680, 'PE-GF')
  m.set(58498, 'PEBA')
  m.set(29815, 'PEEK')
  m.set(48469, 'PEEK-CF')
  m.set(12216, 'PEEK-GF')
  m.set(56527, 'PEI-1010')
  m.set(62335, 'PEI-1010-CF')
  m.set(38250, 'PEI-1010-GF')
  m.set(14508, 'PEI-9085')
  m.set(41134, 'PEI-9085-CF')
  m.set(35377, 'PEI-9085-GF')
  m.set(53970, 'PEKK')
  m.set(10122, 'PEKK-CF')
  m.set(51636, 'PES')
  m.set(52077, 'PET')
  m.set(11053, 'PET-CF')
  m.set(22678, 'PET-GF')
  m.set(38256, 'PETG')
  m.set(57469, 'PETG HF')
  m.set(7649, 'PETG HS')
  m.set(55418, 'PETG-CF')
  m.set(51861, 'PETG-ESD')
  m.set(34944, 'PETG-GF')
  m.set(5238, 'PETG-PTFE')
  m.set(7951, 'PETG-rCF')
  m.set(18703, 'PETP')
  m.set(10187, 'PHA')
  m.set(38219, 'PLA')
  m.set(24629, 'PLA High Speed')
  m.set(9456, 'PLA Marble')
  m.set(10602, 'PLA Silk')
  m.set(48001, 'PLA Wood')
  m.set(11506, 'PLA-AERO')
  m.set(48310, 'PLA-CF')
  m.set(18922, 'PLA-ESD')
  m.set(46591, 'PLA+')
  m.set(8345, 'PLA+ Silk')
  m.set(42623, 'PMMA')
  m.set(50206, 'POM')
  m.set(30884, 'PP')
  m.set(50497, 'PP-CF')
  m.set(42962, 'PP-GF')
  m.set(13850, 'PPA')
  m.set(8504, 'PPA-CF')
  m.set(46276, 'PPA-GF')
  m.set(46154, 'PPS')
  m.set(24270, 'PPS-CF')
  m.set(49152, 'PPSU')
  m.set(18130, 'PS')
  m.set(10272, 'PSU')
  m.set(9483, 'PVA')
  m.set(45962, 'PVB')
  m.set(20073, 'PVC')
  m.set(61048, 'PVDF')
  m.set(28110, 'SBC')
  m.set(21307, 'SBS')
  m.set(24115, 'SEBS')
  m.set(24116, 'TPC')
  m.set(33958, 'TPE')
  m.set(63946, 'TPI')
  m.set(34409, 'TPS')
  m.set(43518, 'TPU')
  m.set(48047, 'TPU High Speed')
  m.set(5733, 'TPU-AMS')
  m.set(58142, 'TPU-GF')
  return m
}

function put(b: Uint8Array, i: number, n: number, width: number = 1): void {
  check(inRange(n, 0, Math.pow(256, width) - 1), 'TigerTag field overflow')
  for (let j = 0; j < width; j++) b[i + j] = n >>> (8 * (width - 1 - j))
}

function signature(id: number): number {
  return id === 0xffffffff ? 0x5bf59264 : 0xbc0fcb97
}

export class TigerTagCodec {
  static readonly materials: Map<number, string> = build()
  static encode(d: TigerTagData): Uint8Array {
    const b = new Uint8Array(144),
      id = d.productId ?? 0xffffffff,
      dia = d.diameterMm ?? 1.75
    const second = d.secondRgbHex ?? '000000',
      third = d.thirdRgbHex ?? '000000',
      td = d.transmissionDistance ?? 0
    check(
      id > 0 && d.materialId > 0 && (dia === 1.75 || dia === 2.85) && td >= 0 && td <= 100,
      'Invalid TigerTag data'
    )
    check(
      (!d.maxHotendC || (d.minHotendC ?? 0) <= d.maxHotendC) && (!d.maxBedC || (d.minBedC ?? 0) <= d.maxBedC),
      'Temperature range'
    )
    check(
      /^[0-9A-Fa-f]{8}$/.test(d.primaryRgbaHex) &&
        /^[0-9A-Fa-f]{6}$/.test(second) &&
        /^[0-9A-Fa-f]{6}$/.test(third),
      'TigerTag color'
    )
    put(b, 0, signature(id), 4)
    put(b, 4, id, 4)
    put(b, 8, d.materialId, 2)
    put(b, 10, d.aspect1 ?? 104)
    put(b, 11, d.aspect2 ?? 0)
    put(b, 12, 142)
    put(b, 13, dia === 1.75 ? 56 : 221)
    put(b, 14, d.brandId ?? 65535, 2)
    b.set(bytes(d.primaryRgbaHex), 16)
    put(b, 20, d.measure, 3)
    put(b, 23, d.unitId ?? 21)
    put(b, 24, d.minHotendC ?? 0, 2)
    put(b, 26, d.maxHotendC ?? 0, 2)
    put(b, 28, d.dryingTempC ?? 0)
    put(b, 29, d.dryingTimeH ?? 0)
    put(b, 30, d.minBedC ?? 0)
    put(b, 31, d.maxBedC ?? 0)
    put(b, 32, d.timestamp ?? 0, 4)
    b.set(bytes(second), 36)
    put(b, 39, d.indexAndCount ?? 0)
    b.set(bytes(third), 40)
    put(b, 44, Math.round(td * 10), 2)
    const msg = utf8(d.message ?? '')
    check(msg.length <= 28 && !msg.includes(0), 'TigerTag message')
    b.set(msg, 48)
    put(b, 76, d.available ?? d.measure, 3)
    return b
  }
  static decode(b: Uint8Array): TigerTagData {
    check(b.length >= 144, 'Truncated TigerTag')
    const v = view(b),
      id = v.getUint32(4),
      unit = b[23],
      n = v.getUint32(20) >>> 8
    check(
      v.getUint32(0) === signature(id) && b[12] === 142 && (b[13] === 56 || b[13] === 221),
      'Invalid TigerTag header'
    )
    const d: TigerTagData = {
      materialId: v.getUint16(8),
      primaryRgbaHex: hex(b.slice(16, 20)),
      measure: n,
      unitId: unit,
      available: v.getUint32(76) >>> 8,
      productId: id,
      brandId: v.getUint16(14),
      aspect1: b[10],
      aspect2: b[11],
      diameterMm: b[13] === 56 ? 1.75 : 2.85,
      minHotendC: v.getUint16(24),
      maxHotendC: v.getUint16(26),
      minBedC: b[30],
      maxBedC: b[31],
      dryingTempC: b[28],
      dryingTimeH: b[29],
      timestamp: v.getUint32(32),
      secondRgbHex: hex(b.slice(36, 39)),
      thirdRgbHex: hex(b.slice(40, 43)),
      indexAndCount: b[39],
      transmissionDistance: v.getUint16(44) / 10,
      message: decodeUtf8(b.slice(48, 76)).replace(/\0+$/, ''),
      hasSignature: b.slice(80, 144).some((x: number) => x !== 0),
      weightG: unit === 10 ? n / 1000 : unit === 21 ? n : unit === 35 ? n * 1000 : undefined,
      lengthM: unit === 112 ? n / 1000 : unit === 130 ? n / 100 : unit === 149 ? n : undefined
    }
    TigerTagCodec.encode(d)
    return d
  }
}
