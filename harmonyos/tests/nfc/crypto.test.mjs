// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test'
import assert from 'node:assert/strict'
import { ascii, bytes, hex } from '../../entry/src/main/ets/nfc/Bytes.ets'
import {
  sha256,
  hmacSha256,
  hkdfSha256,
  aes128EcbEncrypt,
  aes128EcbDecrypt
} from '../../entry/src/main/ets/nfc/protocols/crypto/PureCrypto.ets'
import { BambuHkdf } from '../../entry/src/main/ets/nfc/protocols/ams/BambuHkdf.ets'
import { SnapmakerHkdf } from '../../entry/src/main/ets/nfc/protocols/snapmaker/SnapmakerHkdf.ets'

test('FIPS 180 SHA-256 single and multi-block', () => {
  assert.equal(hex(sha256(ascii('abc'))), 'BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD')
  assert.equal(
    hex(sha256(ascii('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'))),
    '248D6A61D20638B8E5C026930C3E6039A33CE45964FF2167F6ECEDD419DB06C1'
  )
})

test('RFC 4231 HMAC case 1', () =>
  assert.equal(
    hex(hmacSha256(new Uint8Array(20).fill(11), ascii('Hi There'))),
    'B0344C61D8DB38535CA8AFCEAF0BF12B881DC200C9833DA726E9376C2E32CFF7'
  ))
test('RFC 5869 HKDF case 1', () =>
  assert.equal(
    hex(
      hkdfSha256(
        new Uint8Array(22).fill(11),
        bytes('000102030405060708090A0B0C'),
        bytes('F0F1F2F3F4F5F6F7F8F9'),
        42
      )
    ),
    '3CB25F25FAACD57A90434F64D0362F2A2D2D0A90CF1A5A4C5DB02D56ECC4C5BF34007208D5B887185865'
  ))
test('NIST SP 800-38A AES-128 ECB', () => {
  const k = bytes('2B7E151628AED2A6ABF7158809CF4F3C'),
    p = bytes('6BC1BEE22E409F96E93D7E117393172AAE2D8A571E03AC9C9EB76FAC45AF8E51'),
    c = bytes('3AD77BB40D7A3660A89ECAF32466EF97F5D3D58503B9699DE785895A96FDBAAF')
  assert.deepEqual(aes128EcbEncrypt(k, p), c)
  assert.deepEqual(aes128EcbDecrypt(k, c), p)
  assert.throws(() => aes128EcbEncrypt(k, k.slice(1)))
})

test('Bambu 0A8BD1F2 live dump', () => {
  const k = BambuHkdf.deriveKeys(bytes('0A8BD1F2'))
  assert.deepEqual(
    [0, 1, 2, 3, 15].map((i) => hex(k.keyA(i))),
    ['77DF0DE13B1A', 'CA2564029043', '5F9EBAFBB9CF', '32E9320ED634', '5A563A3676F7']
  )
  assert.deepEqual(
    [0, 1, 2, 3, 15].map((i) => hex(k.keyB(i))),
    ['C81092004E92', '468E66FC5D05', '319C6F5F2D39', 'A2F3BAF12BAE', 'D8490C26EAEE']
  )
})

test('Snapmaker independent vectors for 16 sectors', () => {
  const k = SnapmakerHkdf.deriveKeys(bytes('AABBCCDD'))
  assert.equal(
    Array.from({ length: 16 }, (_, i) => hex(k.keyA(i))).join(''),
    '2604A895D30811BBEA002E3931680B1C0619CB80DC2028BBBB3F3378C7E7D5E5E41ED12E3EDF996F2DA60CE64A5B66C68ECEF4C0C797FA3064AAEDB3D0BA4970E27B3C287CD171284DE4CE24ACD6E4113337891DD05946DB19B7E3585F0AB8A5'
  )
  assert.equal(
    Array.from({ length: 16 }, (_, i) => hex(k.keyB(i))).join(''),
    '4975902B33C890965622D86B772D05E3DA3BC07BAF66CF13C32CD1506093CE97501FECEC7A8FCA5A2EC03800550FC39A3515378F4C349FCD02276470D033AA2738906BDADE283287DDC1A1536ABF9C1AEB631B1DA71A441165C5CFBA3FB87CAD'
  )
})
