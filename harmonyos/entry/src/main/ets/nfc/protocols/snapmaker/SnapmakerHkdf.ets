// SPDX-License-Identifier: GPL-3.0-or-later
import { ascii, check } from '../../Bytes'
import { DerivedKeySet, hkdfSha256 } from '../crypto/PureCrypto'

export class SnapmakerHkdf {
  static deriveKeys(uid: Uint8Array): DerivedKeySet {
    check(uid.length === 4, 'Expected four-byte UID')
    const salt = 'Snapmaker_qwertyuiop[,.;]'
    const a = new Uint8Array(96),
      b = new Uint8Array(96)
    for (let i = 0; i < 16; i++) {
      a.set(hkdfSha256(uid, ascii(salt), ascii('key_a_' + i), 6), i * 6)
      b.set(hkdfSha256(uid, ascii(salt + '_1q2w3e'), ascii('key_b_' + i), 6), i * 6)
    }
    return new DerivedKeySet(uid, a, b)
  }
}
