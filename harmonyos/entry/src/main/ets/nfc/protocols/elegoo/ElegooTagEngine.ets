// SPDX-License-Identifier: GPL-3.0-or-later
import type { OverwriteConsent } from '../../io/OverwriteGuard'
import { protectContents } from '../../io/OverwriteGuard'
import type { NtagTagIo } from '../../io/NtagTagIo'
import { PageTagIo, UnsupportedChipError } from '../../io/NtagTagIo'
import type { ElegooTagData } from './ElegooCodec'
import { ElegooCodec as Codec } from './ElegooCodec'

export class ElegooTagEngine {
  static async probeAndRead(io: NtagTagIo): Promise<ElegooTagData | undefined> {
    try {
      const pages = await PageTagIo.open(io)
      return Codec.decode(await pages.readUser(Math.min(144, pages.maxUserBytes)))
    } finally {
      await io.close()
    }
  }
  static async writeTag(io: NtagTagIo, d: ElegooTagData, consent?: OverwriteConsent): Promise<void> {
    try {
      const pages = await PageTagIo.open(io)
      const b = Codec.encode(d)
      if (pages.maxUserBytes < b.length) {
        throw new UnsupportedChipError('Elegoo requires NTAG213 or larger')
      }
      if (b.length === 144 && pages.maxUserBytes !== 144) b.fill(0, 0, 5)
      const padded = new Uint8Array(pages.maxUserBytes >= 144 ? 144 : b.length)
      padded.set(b)
      protectContents(io.uid, await pages.readUser(), consent)
      await pages.writeVerified(padded, 4, false)
    } finally {
      await io.close()
    }
  }
}
