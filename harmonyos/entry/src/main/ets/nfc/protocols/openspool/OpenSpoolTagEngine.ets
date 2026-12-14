// SPDX-License-Identifier: GPL-3.0-or-later
import type { OverwriteConsent } from '../../io/OverwriteGuard'
import { protectContents } from '../../io/OverwriteGuard'
import { rgba } from '../../Bytes'
import { PageTagIo, UnsupportedChipError } from '../../io/NtagTagIo'
import type { NtagTagIo } from '../../io/NtagTagIo'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { openMaterial } from '../Profile'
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
  static async writeTag(io: NtagTagIo, d: OpenSpoolData, textRecord?: boolean, consent?: OverwriteConsent): Promise<void> {
    try {
      const p = await PageTagIo.open(io)
      const b = Codec.encodeTlv(d, textRecord === true)
      const payload = textRecord === undefined && b.length > p.maxUserBytes ? Codec.encodeTlv(d, true) : b
      if (payload.length > p.maxUserBytes) {
        throw new UnsupportedChipError('OpenSpool requires NTAG213 or larger')
      }
      protectContents(io.uid, await p.readUser(), consent)
      await p.writeVerified(payload)
    } finally {
      await io.close()
    }
  }
  static fromFilamentVariant(v: FilamentWriteProfile, brand: string = 'Bambu Lab'): OpenSpoolData {
    const base = openMaterial(v)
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
