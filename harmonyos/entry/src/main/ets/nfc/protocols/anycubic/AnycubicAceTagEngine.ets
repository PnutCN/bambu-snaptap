// SPDX-License-Identifier: GPL-3.0-or-later
import type { OverwriteConsent } from '../../io/OverwriteGuard'
import { protectContents } from '../../io/OverwriteGuard'
import type { NtagTagIo } from '../../io/NtagTagIo'
import { PageTagIo } from '../../io/NtagTagIo'
import type { AnycubicTagData } from './AnycubicAceCodec'
import { AnycubicAceCodec as Codec } from './AnycubicAceCodec'

export class AnycubicAceTagEngine {
  static async probeAndRead(io: NtagTagIo): Promise<AnycubicTagData | undefined> {
    try {
      const pages = await PageTagIo.open(io)
      return Codec.decode(await pages.readUser(Math.min(144, pages.maxUserBytes)))
    } finally {
      await io.close()
    }
  }
  static async writeTag(io: NtagTagIo, d: AnycubicTagData, consent?: OverwriteConsent): Promise<void> {
    try {
      const pages = await PageTagIo.open(io)
      const b = Codec.encode(d)
      protectContents(io.uid, await pages.readUser(), consent)
      await pages.writeVerified(b, 4, false)
    } finally {
      await io.close()
    }
  }
}
