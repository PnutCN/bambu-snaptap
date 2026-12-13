// SPDX-License-Identifier: GPL-3.0-or-later
import { ascii, bytes, check } from '../../Bytes'
import { DerivedKeySet, hkdfSha256 } from '../crypto/PureCrypto'

export class BambuHkdf {
  static deriveKeys(uid: Uint8Array): DerivedKeySet {
    check(uid.length === 4, 'Expected four-byte UID')
    const salt = bytes('9A759CF2C4F7CAFF222CB9769B41BC96')
    return new DerivedKeySet(
      uid,
      hkdfSha256(uid, salt, ascii('RFID-A\0'), 96),
      hkdfSha256(uid, salt, ascii('RFID-B\0'), 96)
    )
  }
}
