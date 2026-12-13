// SPDX-License-Identifier: GPL-3.0-or-later
import { blank, check, hex } from '../Bytes'
import { sha256 } from '../protocols/crypto/PureCrypto'
import type { MifareTagIo } from './MifareTagIo'
import { authenticate, block, factoryKey } from './MifareTagIo'

export interface OverwriteConsent {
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

// Sector 1 has already been authenticated by the protocol. Leave it selected for the caller.
export async function protectClassic(io: MifareTagIo, key: Uint8Array, consent?: OverwriteConsent): Promise<void> {
  const data = new Uint8Array(47 * 16)
  let offset = 0
  for (let s = 0; s < 16; s++) {
    await authenticate(io, s, s === 1 ? key : factoryKey())
    for (let j = s === 0 ? 1 : 0; j < 3; j++) {
      data.set(await block(io, s * 4 + j), offset)
      offset += 16
    }
  }
  protectContents(io.uid, data, consent)
  await authenticate(io, 1, key)
}
