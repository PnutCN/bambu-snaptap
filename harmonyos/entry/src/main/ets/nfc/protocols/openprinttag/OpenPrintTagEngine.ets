// SPDX-License-Identifier: GPL-3.0-or-later
import type { OverwriteConsent } from '../../io/OverwriteGuard'
import type { NfcVTagIo } from '../../io/NfcVTagIo'
import { Iso15693NdefCodec as Type5 } from '../../io/NfcVTagIo'
import { NdefTlvCodec } from '../../io/NtagTagIo'
import type { OpenPrintTagData } from './OpenPrintTagCodec'
import { OpenPrintTagCodec as Codec } from './OpenPrintTagCodec'
import type { FilamentWriteProfile } from '../../MultiProtocolModels'
import { rgba } from '../../Bytes'
import { openMaterial, fit, finishCode } from '../Profile'

export class OpenPrintTagEngine {
  static async probeAndRead(io: NfcVTagIo): Promise<OpenPrintTagData> {
    try {
      await io.connect()
      return Codec.decodeNdef(Type5.message(await Type5.readAllMemory(io)))
    } finally {
      await io.close()
    }
  }
  static async writeTag(io: NfcVTagIo, d: OpenPrintTagData, consent?: OverwriteConsent): Promise<void> {
    try {
      await io.connect()
      await Type5.writeNdef(io, Codec.encodeNdef(d), consent)
    } finally {
      await io.close()
    }
  }
  // The Android API takes cumulative consumption in grams.
  static async updateRemainingWeight(io: NfcVTagIo, consumedGrams: number): Promise<OpenPrintTagData> {
    try {
      await io.connect()
      const before = await Type5.readAllMemory(io),
        after = before.slice()
      const payload = NdefTlvCodec.find(Type5.message(after), Codec.MIME).payload
      Codec.decodePayload(payload)
      payload.set(Codec.withConsumed(payload, consumedGrams))
      const result = Codec.decodePayload(payload)
      await Type5.writeChanges(io, before, after)
      return result
    } finally {
      await io.close()
    }
  }
  static fromFilamentVariant(
    v: FilamentWriteProfile,
    weight: number = v.defaultWeightG,
    brand: string = 'Bambu Lab'
  ): OpenPrintTagData {
    const finish = finishCode(v.finish ?? v.material, [16, 17, 19, 23, 24, 31, 34, 41, 56, 57, 5, 0], 0)
    const base = fit(openMaterial(v), 7)
    const data: OpenPrintTagData = {
      materialAbbreviation: base,
      materialType: Codec.materialId(base),
      brandName: brand,
      materialName: fit(v.material + ' ' + v.nameEn, 63),
      primaryRgbaHex: rgba(v.primaryRgbaHex),
      secondaryRgbaHex: v.colorHexes.slice(1, 6).map((s: string) => rgba(s)),
      diameterMm: v.diameterMm,
      nominalWeightG: weight,
      minHotendC: v.nozzleTempMinC,
      maxHotendC: v.nozzleTempMaxC,
      minBedC: v.bedTempC,
      maxBedC: v.bedTempC,
      tags: finish ? [finish] : []
    }
    return data
  }
}
