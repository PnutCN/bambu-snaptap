// SPDX-License-Identifier: GPL-3.0-or-later
import { rgba } from '../../Bytes'
import { PageTagIo } from '../../io/NtagTagIo'
import type { NtagTagIo } from '../../io/NtagTagIo'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { baseMaterial } from '../Profile'
import { OpenSpoolCodec as Codec } from './OpenSpoolCodec'
import type { OpenSpoolData } from './OpenSpoolCodec'

export class OpenSpoolTagEngine {
  static async probeAndRead(io: NtagTagIo): Promise<OpenSpoolData> {
    try {
      const p = await PageTagIo.open(io)
      return Codec.decodeTlv(await p.readUser())
    } finally {
      await io.close()
    }
  }
  static async writeTag(io: NtagTagIo, d: OpenSpoolData, textRecord?: boolean): Promise<void> {
    try {
      const p = await PageTagIo.open(io)
      const b = Codec.encodeTlv(d, textRecord === true)
      await p.writeVerified(
        textRecord === undefined && b.length > p.maxUserBytes ? Codec.encodeTlv(d, true) : b
      )
    } finally {
      await io.close()
    }
  }
  static fromFilamentVariant(v: FilamentWriteProfile, brand: string = 'Bambu Lab'): OpenSpoolData {
    const base = baseMaterial(v.material)
    const data: OpenSpoolData = {
      type: base,
      colorHex: rgba(v.primaryRgbaHex).slice(0, 6),
      brand: brand,
      minTemp: v.nozzleTempMinC,
      maxTemp: v.nozzleTempMaxC
    }
    return data
  }
}
