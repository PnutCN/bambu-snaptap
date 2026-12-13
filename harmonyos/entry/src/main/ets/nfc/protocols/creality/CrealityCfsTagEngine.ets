// SPDX-License-Identifier: GPL-3.0-or-later
import { blank, check, equal, join } from '../../Bytes'
import { authenticate, block, factoryKey, openSector1, reconnect } from '../../io/MifareTagIo'
import type { MifareTagIo } from '../../io/MifareTagIo'
import { AccessBits, AccessBitMode } from '../ams/AccessBitMode'
import { CrealityCfsCodec as Codec } from './CrealityCfsCodec'
import type { CrealityTagData } from './CrealityCfsCodec'

export class CrealityReadResult {
  data: CrealityTagData
  encrypted: boolean
  derivedKey: boolean
  constructor(data: CrealityTagData, encrypted: boolean, derived: boolean) {
    this.data = data
    this.encrypted = encrypted
    this.derivedKey = derived
  }
}

async function payload(io: MifareTagIo): Promise<Uint8Array> {
  return join([await block(io, 4), await block(io, 5), await block(io, 6)])
}

function parse(raw: Uint8Array, derived: boolean): CrealityReadResult {
  try {
    return new CrealityReadResult(Codec.decode(raw), false, derived)
  } catch {
    return new CrealityReadResult(Codec.decode(Codec.decrypt(raw)), true, derived)
  }
}

function torn(raw: Uint8Array, plain: Uint8Array, encrypted: boolean, migrate: boolean): boolean {
  const target = encrypted ? Codec.encrypt(plain) : plain
  for (let n = 16; n <= 32; n += 16) {
    if (!equal(target.slice(0, n), raw.slice(0, n))) continue
    const tail = raw.slice(n)
    if (blank(tail)) return true
    if (migrate) {
      try {
        Codec.decode(join([plain.slice(0, n), tail]))
        return true
      } catch {
        continue
      }
    }
  }
  return false
}

export class CrealityCfsTagEngine {
  static async probeAndRead(io: MifareTagIo): Promise<CrealityReadResult | undefined> {
    try {
      const derived = await openSector1(io, (uid: Uint8Array) => Codec.deriveSectorKey(uid)),
        raw = await payload(io)
      return blank(raw) ? undefined : parse(raw, derived)
    } finally {
      await io.close()
    }
  }
  static async writeEncryptedTag(io: MifareTagIo, d: CrealityTagData): Promise<void> {
    await this.writeTag(io, d, true)
  }
  static async writeTag(io: MifareTagIo, d: CrealityTagData, provision: boolean = false): Promise<void> {
    try {
      const plain = Codec.encode(d)
      const derived = await openSector1(io, (uid: Uint8Array) => Codec.deriveSectorKey(uid)),
        migrate = provision && !derived
      let trailer: Uint8Array | undefined
      if (migrate) {
        const t = await block(io, 7),
          mode = AccessBitMode.FACTORY_BLANK_FF0780
        check(
          equal(t.slice(6), AccessBits.trailer(factoryKey(), mode, factoryKey(), t[9]).slice(6)),
          'Unsafe CFS trailer'
        )
        const key = Codec.deriveSectorKey(io.uid)
        trailer = AccessBits.trailer(key, mode, key, t[9])
      }
      const before = await payload(io)
      let encrypted = provision || derived
      if (!blank(before)) {
        try {
          const existing = parse(before, derived)
          encrypted = provision || existing.encrypted
        } catch {
          check(torn(before, plain, encrypted, migrate), 'Unrecognized CFS sector')
        }
      }
      const b = encrypted ? Codec.encrypt(plain) : plain
      for (let i = 0; i < 3; i++) await io.writeSingleBlock(4 + i, b.slice(i * 16, i * 16 + 16))
      check(equal(await payload(io), b), 'CFS readback failed')
      if (trailer) {
        await io.writeSingleBlock(7, trailer)
        await reconnect(io)
        await authenticate(io, 1, trailer.slice(0, 6))
        check(
          equal((await block(io, 7)).slice(6), trailer.slice(6)) && equal(await payload(io), b),
          'CFS migration failed'
        )
      }
    } finally {
      await io.close()
    }
  }
}
