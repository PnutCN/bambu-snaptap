// SPDX-License-Identifier: GPL-3.0-or-later
import { blank, bytes, check, equal, hex } from '../Bytes'
import { sha256 } from '../protocols/crypto/PureCrypto'
import type { MifareTagIo } from './MifareTagIo'
import { authenticate, block, factoryKey, reconnect } from './MifareTagIo'

export interface OverwriteConsent {
  beforeWrite?: () => Promise<void>
  commitRf?: () => void
  allowOverwriteNonBlank?: boolean
  expectedDigest?: string
  isCurrent?: () => boolean
}

export class OverwriteRequired extends Error {
  readonly uid: string
  readonly digest: string

  constructor(uid: string, digest: string) {
    super('RequiresOverwriteConfirmation')
    this.uid = uid
    this.digest = digest
  }
}

const MAD_KEY: Uint8Array = bytes('A0A1A2A3A4A5')
const NDEF_KEY: Uint8Array = bytes('D3F7D3F7D3F7')

// Bind a single retap to the entire observed user area, including unrelated records.
export function protectContents(uid: Uint8Array, raw: Uint8Array, consent?: OverwriteConsent): void {
  if (consent?.isCurrent) check(consent.isCurrent(), 'Cancelled')
  const digest = hex(sha256(raw))
  if (consent?.allowOverwriteNonBlank) {
    check(!consent.expectedDigest || digest === consent.expectedDigest, 'Tag changed since confirmation')
    return
  }
  if (!blank(raw)) throw new OverwriteRequired(hex(uid), digest)
}

async function authenticateAny(io: MifareTagIo, sector: number, candidates: Uint8Array[]): Promise<boolean> {
  for (let i = 0; i < candidates.length; i++) {
    const candidate = candidates[i]
    let duplicate = false
    for (let j = 0; j < i; j++) {
      if (equal(candidates[j], candidate)) {
        duplicate = true
        break
      }
    }
    if (duplicate) continue
    if (await io.authenticateSector(sector, candidate, true)) return true
    await reconnect(io)
  }
  return false
}

// Sector 1 has already been authenticated by the protocol. Leave it selected for the caller.
export async function protectClassic(io: MifareTagIo, key: Uint8Array, consent?: OverwriteConsent): Promise<void> {
  const data = new Uint8Array(47 * 16)
  let offset = 0
  for (let s = 0; s < 16; s++) {
    const blockCount = s === 0 ? 2 : 3
    if (s === 1) {
      await authenticate(io, 1, key)
      for (let j = 0; j < 3; j++) {
        data.set(await block(io, 4 + j), offset)
        offset += 16
      }
      continue
    }
    const candidates: Uint8Array[] = s === 0 ? [factoryKey(), MAD_KEY, NDEF_KEY, key] : [factoryKey(), NDEF_KEY, key]
    if (await authenticateAny(io, s, candidates)) {
      for (let j = s === 0 ? 1 : 0; j < 3; j++) {
        data.set(await block(io, s * 4 + j), offset)
        offset += 16
      }
    } else {
      // Unreadable third-party key on an unrelated sector means the card is not blank;
      // mark deterministically so overwrite consent still binds to the same card without crashing.
      data.fill(0xa5, offset, offset + blockCount * 16)
      offset += blockCount * 16
    }
  }
  protectContents(io.uid, data, consent)
  await authenticate(io, 1, key)
}
