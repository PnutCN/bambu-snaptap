// SPDX-License-Identifier: GPL-3.0-or-later
import type { OverwriteConsent } from '../../io/OverwriteGuard'
import { protectContents } from '../../io/OverwriteGuard'
import { rgba } from '../../Bytes'
import { PageTagIo, UnsupportedChipError } from '../../io/NtagTagIo'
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
      const encoded = Codec.encodeTlv(d)
      if (p.maxUserBytes < 504 || encoded.length > p.maxUserBytes) {
        throw new UnsupportedChipError('OpenTag3D requires NTAG215 or larger')
      }
      protectContents(io.uid, await p.readUser(), consent)
      await p.writeVerified(encoded)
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
