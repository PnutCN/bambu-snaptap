// SPDX-License-Identifier: GPL-3.0-or-later
import { check, join, bytes, text, ascii, inRange } from '../../Bytes'
import { aes128EcbEncrypt, aes128EcbDecrypt } from '../crypto/PureCrypto'

export interface CrealityTagData {
  materialId: string
  colorCode: string
  lengthMeters?: number
  serial?: string
  dateCode?: string
  vendorId?: string
  batch?: string
  printerHint?: string
}

const payloadKey = bytes('484043466B526E7A404B4174424A7032')
export class CrealityCfsCodec {
  static encode(d: CrealityTagData): Uint8Array {
    const date = d.dateCode ?? 'AB124',
      vendor = d.vendorId ?? '0276',
      batch = d.batch ?? 'A2',
      serial = d.serial ?? '000001',
      length = d.lengthMeters ?? 330
    check(
      /^[0-9A-Z]{5}$/.test(date) &&
        /^[0-9]{4}$/.test(vendor) &&
        /^[0-9A-Z]{2}$/.test(batch) &&
        /^[0-9A-Z]{6}$/.test(d.materialId) &&
        /^0[0-9A-Fa-f]{6}$/.test(d.colorCode) &&
        inRange(length, 1, 9999) &&
        /^[0-9]{6}$/.test(serial),
      'Invalid CFS data'
    )
    const hint = d.printerHint
    check(
      hint === undefined || (/^[a-zA-Z][a-zA-Z0-9 _-]{0,7}$/.test(hint) && !hint.endsWith(' ')),
      'Invalid printer hint'
    )
    return ascii(
      date +
        vendor +
        batch +
        d.materialId +
        d.colorCode +
        length.toString().padStart(4, '0') +
        serial +
        '000000' +
        (hint ? hint.padEnd(8) : '00000000')
    )
  }
  static decode(b: Uint8Array): CrealityTagData {
    const s = text(b)
    check(
      b.length === 48 && /^[0\0]+$/.test(s.slice(34, 40)) && /^\d{4}$/.test(s.slice(24, 28)),
      'Invalid CFS block'
    )
    const tail = s.slice(40)
    const d: CrealityTagData = {
      dateCode: s.slice(0, 5),
      vendorId: s.slice(5, 9),
      batch: s.slice(9, 11),
      materialId: s.slice(11, 17),
      colorCode: s.slice(17, 24),
      lengthMeters: Number(s.slice(24, 28)),
      serial: s.slice(28, 34),
      printerHint: /^[0\0]+$/.test(tail) ? undefined : tail.replace(/ +$/, '') || undefined
    }
    CrealityCfsCodec.encode(d)
    return d
  }
  static encodeBlocks(d: CrealityTagData): Uint8Array[] {
    const b = CrealityCfsCodec.encode(d)
    return [b.slice(0, 16), b.slice(16, 32), b.slice(32)]
  }
  static decodeBlocks(blocks: Uint8Array[]): CrealityTagData {
    check(blocks.length === 3 && blocks.every((b: Uint8Array) => b.length === 16), 'CFS blocks')
    return CrealityCfsCodec.decode(join(blocks))
  }
  static deriveSectorKey(uid: Uint8Array): Uint8Array {
    check(uid.length === 4, 'CFS requires 4-byte UID')
    return aes128EcbEncrypt(bytes('713362755E74316E71665A2870662431'), join([uid, uid, uid, uid])).slice(0, 6)
  }
  static encrypt(b: Uint8Array): Uint8Array {
    check(b.length === 48, 'CFS size')
    return aes128EcbEncrypt(payloadKey, b)
  }
  static decrypt(b: Uint8Array): Uint8Array {
    check(b.length === 48, 'CFS size')
    return aes128EcbDecrypt(payloadKey, b)
  }
}
