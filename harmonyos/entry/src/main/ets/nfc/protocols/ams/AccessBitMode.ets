// SPDX-License-Identifier: GPL-3.0-or-later
import { bytes, check, hex, join } from '../../Bytes'

export enum TagTargetType {
  FUID = 'FUID',
  CUID = 'CUID'
}

export enum AccessBitMode {
  BAMBU_ORIGINAL_878787 = '878787',
  CUID_REUSABLE_8F0787 = '8F0787',
  CUID_FULL_LOCK_07878F = '07878F',
  FACTORY_BLANK_FF0780 = 'FF0780'
}

export interface DecodedAccessBits {
  validChecksum: boolean
  keyBAuthAllowed: boolean
  knownMode?: AccessBitMode
  codes: number[]
}

export class AccessBits {
  static decode(b6: number, b7: number, b8: number): DecodedAccessBits {
    const a = b7 >> 4,
      b = b8 & 15,
      c = b8 >> 4
    const valid = (a ^ (b6 & 15)) === 15 && (b ^ (b6 >> 4)) === 15 && (c ^ (b7 & 15)) === 15
    const codes: number[] = []
    for (let i = 0; i < 4; i++) codes.push((((a >> i) & 1) << 2) | (((b >> i) & 1) << 1) | ((c >> i) & 1))
    const raw = hex(new Uint8Array([b6, b7, b8]))
    const modes: AccessBitMode[] = [
      AccessBitMode.BAMBU_ORIGINAL_878787,
      AccessBitMode.CUID_REUSABLE_8F0787,
      AccessBitMode.CUID_FULL_LOCK_07878F,
      AccessBitMode.FACTORY_BLANK_FF0780
    ]
    const result: DecodedAccessBits = {
      validChecksum: valid,
      keyBAuthAllowed: valid && codes[3] >= 3,
      knownMode: valid ? modes.find((m: AccessBitMode) => m === raw) : undefined,
      codes: codes
    }
    return result
  }
  static mode(t: Uint8Array): AccessBitMode {
    const mode = AccessBits.decode(t[6], t[7], t[8]).knownMode
    if (t.length !== 16 || !mode) throw new Error('Unsafe trailer ACL')
    return mode
  }
  static trailer(a: Uint8Array, mode: AccessBitMode, b: Uint8Array, gpb: number = 105): Uint8Array {
    check(a.length === 6 && b.length === 6, 'Invalid key size')
    const t = join([a, bytes(mode), new Uint8Array([gpb]), b])
    check(AccessBits.mode(t) === mode, 'Invalid access bits')
    return t
  }
  static validateBlock0(b: Uint8Array): boolean {
    return (
      b.length === 16 &&
      b[4] === (b[0] ^ b[1] ^ b[2] ^ b[3]) &&
      (b[5] === 8 || b[5] === 136) &&
      b[6] === 4 &&
      b[7] === 0
    )
  }
  static validateData48Payload(b: Uint8Array): boolean {
    if (b.length !== 768 || !AccessBits.validateBlock0(b.slice(0, 16))) return false
    const slots: number[] = [0, 1, 2, 3, 4, 5, 7, 9]
    for (const i of slots) if (!b.subarray(i * 16, i * 16 + 16).some((v: number) => v !== 0)) return false
    return b.subarray(480).some((v: number) => v !== 0)
  }
}
