// SPDX-License-Identifier: GPL-3.0-or-later
import type { OverwriteConsent } from '../../io/OverwriteGuard'
import { protectContents } from '../../io/OverwriteGuard'
import { rgba } from '../../Bytes'
import { PageTagIo, UnsupportedChipError } from '../../io/NtagTagIo'
import type { NtagTagIo } from '../../io/NtagTagIo'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { openMaterial, finishCode, fit } from '../Profile'
import { TigerTagCodec as Codec } from './TigerTagCodec'
import type { TigerTagData } from './TigerTagCodec'

export class TigerTagEngine {
  static async probeAndRead(io: NtagTagIo): Promise<TigerTagData> {
    try {
      const p = await PageTagIo.open(io)
      if (p.maxUserBytes < 144) {
        throw new UnsupportedChipError('TigerTag requires NTAG213 or larger')
      }
      return Codec.decode(await p.readUser(144))
    } finally {
      await io.close()
    }
  }
  static async writeTag(io: NtagTagIo, d: TigerTagData, consent?: OverwriteConsent): Promise<void> {
    try {
      const p = await PageTagIo.open(io)
      const b = Codec.encode(d)
      if (p.maxUserBytes < b.length) {
        throw new UnsupportedChipError('TigerTag requires NTAG213 or larger')
      }
      protectContents(io.uid, await p.readUser(), consent)
      await p.writeVerified(b)
    } finally {
      await io.close()
    }
  }
  static fromFilamentVariant(
    v: FilamentWriteProfile,
    weight: number = v.defaultWeightG,
    brandId: number = 35123
  ): TigerTagData {
    const base = openMaterial(v)
    const labels: string[] = [v.material, v.material.replace(/ /g, '-'), base]
    let id = 65535
    for (const label of labels) {
      Codec.materials.forEach((m: string, k: number) => {
        if (m.toUpperCase() === label.toUpperCase()) id = k
      })
      if (id !== 65535) break
    }
    const colors = v.colorHexes
    const aspect = finishCode(
      v.finish ?? v.material,
      [247, 92, 67, 64, 91, 238, 132, 123, 226, 232, 0, 64],
      v.colorType === 'clear' ? 21 : 104
    )
    const data: TigerTagData = {
      materialId: id,
      brandId: brandId,
      primaryRgbaHex: rgba(v.primaryRgbaHex),
      measure: weight,
      aspect1: aspect,
      aspect2: v.colorType === 'gradient' ? 145 : colors.length >= 3 ? 24 : colors.length === 2 ? 252 : 0,
      diameterMm: v.diameterMm,
      minHotendC: v.nozzleTempMinC,
      maxHotendC: v.nozzleTempMaxC,
      minBedC: v.bedTempC,
      maxBedC: v.bedTempC,
      message: fit(v.nameEn, 28),
      secondRgbHex: rgba(colors[1] ?? '000000').slice(0, 6),
      thirdRgbHex: rgba(colors[2] ?? '000000').slice(0, 6)
    }
    return data
  }
}
