// SPDX-License-Identifier: GPL-3.0-or-later
import { check, inRange } from '../../Bytes'
import { QidiMaterialCatalog as Catalog } from './QidiMaterialCatalog'

export interface QidiTagData {
  materialCode: number
  colorCode: number
  manufacturerCode?: number
}

export class QidiBoxCodec {
  static encode(d: QidiTagData): Uint8Array {
    const m = d.manufacturerCode ?? 1
    check(
      Catalog.material(d.materialCode) !== undefined &&
        Catalog.color(d.colorCode) !== undefined &&
        inRange(m, 0, 255),
      'Invalid QIDI data'
    )
    const b = new Uint8Array(16)
    b.set([d.materialCode, d.colorCode, m])
    return b
  }
  static decode(b: Uint8Array): QidiTagData {
    check(b.length === 16 && b.slice(3).every((v: number) => v === 0), 'QIDI padding')
    const data: QidiTagData = { materialCode: b[0], colorCode: b[1], manufacturerCode: b[2] }
    QidiBoxCodec.encode(data)
    return data
  }
}
