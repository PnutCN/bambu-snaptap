// SPDX-License-Identifier: GPL-3.0-or-later
import type { OverwriteConsent } from '../../io/OverwriteGuard'
import { protectContents } from '../../io/OverwriteGuard'
import { check, rgba } from '../../Bytes'
import { PageTagIo } from '../../io/NtagTagIo'
import type { NtagTagIo } from '../../io/NtagTagIo'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { openMaterial, fit } from '../Profile'
import { OpenTag3DCodec as Codec } from './OpenTag3DCodec'
import type { OpenTag3DData } from './OpenTag3DCodec'

export class OpenTag3DTagEngine {
  static async probeAndRead(io: NtagTagIo): Promise<OpenTag3DData> {
    try {
      const p = await PageTagIo.open(io)
      return Codec.decodeTlv(await p.readUser())
    } finally {
      await io.close()
    }
  }
  static async writeTag(io: NtagTagIo, d: OpenTag3DData, consent?: OverwriteConsent): Promise<void> {
    try {
      const p = await PageTagIo.open(io)
      check(p.maxUserBytes >= 504, 'OpenTag3D requires NTAG215 or larger')
      protectContents(io.uid, await p.readUser(), consent)
      await p.writeVerified(Codec.encodeTlv(d))
    } finally {
      await io.close()
    }
  }
  static fromFilamentVariant(
    v: FilamentWriteProfile,
    weight: number = v.defaultWeightG,
    brand: string = 'Bambu Lab'
  ): OpenTag3DData {
    const base = openMaterial(v)
    const density =
      base === 'ABS'
        ? 1.04
        : base === 'ASA'
          ? 1.05
          : base === 'PETG'
            ? 1.27
            : base === 'PET'
              ? 1.38
              : base === 'PC'
                ? 1.2
                : ['PA', 'PA6', 'PPA'].includes(base)
                  ? 1.14
                  : base === 'PPS'
                    ? 1.35
                    : base === 'TPU'
                      ? 1.21
                      : 1.24
    const modifier = (v.material.startsWith(base) ? v.material.slice(base.length) : v.material)
      .replace(/^[ -]+/, '')
      .split(' ')[0]
    const data: OpenTag3DData = {
      material: fit(base, 5),
      modifiers: fit(modifier, 5),
      manufacturer: fit(brand, 16),
      colorName: fit(v.nameEn, 32),
      primaryRgbaHex: rgba(v.primaryRgbaHex),
      secondaryRgbaHex: v.colorHexes.slice(1, 4).map((s: string) => rgba(s)),
      density: density,
      weightG: weight,
      diameterMm: v.diameterMm,
      printTempC: Math.floor((v.nozzleTempMinC + v.nozzleTempMaxC) / 2),
      bedTempC: v.bedTempC,
      minHotendC: v.nozzleTempMinC,
      maxHotendC: v.nozzleTempMaxC
    }
    return data
  }
}
