// SPDX-License-Identifier: GPL-3.0-or-later
import { blank, bytes, check, equal } from '../../Bytes'
import { block, openSector1 } from '../../io/MifareTagIo'
import type { MifareTagIo } from '../../io/MifareTagIo'
import { QidiBoxCodec } from './QidiBoxCodec'
import type { QidiTagData } from './QidiBoxCodec'

export class QidiBoxTagEngine {
  static async probeAndRead(io: MifareTagIo): Promise<QidiTagData | undefined> {
    try {
      await openSector1(io, () => bytes('D3F7D3F7D3F7'))
      const b = await block(io, 4)
      return blank(b) ? undefined : QidiBoxCodec.decode(b)
    } finally {
      await io.close()
    }
  }
  static async writeTag(io: MifareTagIo, data: QidiTagData): Promise<void> {
    try {
      const b = QidiBoxCodec.encode(data)
      await openSector1(io, () => bytes('D3F7D3F7D3F7'))
      const before = await block(io, 4)
      if (!blank(before)) QidiBoxCodec.decode(before)
      await io.writeSingleBlock(4, b)
      check(equal(await block(io, 4), b), 'QIDI readback failed')
    } finally {
      await io.close()
    }
  }
}
