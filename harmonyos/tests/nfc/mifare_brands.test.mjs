// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test'
import assert from 'node:assert/strict'
import { bytes, hex, ascii, view } from '../../entry/src/main/ets/nfc/Bytes.ets'
import { FakeMifareTagIo, profile, dump } from './fakes.mjs'
import { CrealityCfsCodec as CFS } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityCfsCodec.ets'
import { CrealityCfsTagEngine as Creality } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityCfsTagEngine.ets'
import { CrealityMaterialCatalog as CrealityCatalog } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityMaterialCatalog.ets'
import { QidiBoxCodec as Q } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiBoxCodec.ets'
import { QidiBoxTagEngine as Qidi } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiBoxTagEngine.ets'
import { QidiMaterialCatalog as Catalog } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiMaterialCatalog.ets'
import {
  SnapmakerTagDecoder as U1,
  SnapmakerBackup
} from '../../entry/src/main/ets/nfc/protocols/snapmaker/SnapmakerTagDecoder.ets'
import { SnapmakerHkdf } from '../../entry/src/main/ets/nfc/protocols/snapmaker/SnapmakerHkdf.ets'

const data = { materialId: '101001', colorCode: '0FFFFFF', lengthMeters: 165 }
test('CFS published plaintext, OpenSSL and UID key', () => {
  const p = CFS.encode(data)
  assert.deepEqual(p, ascii('AB1240276A21010010FFFFFF016500000100000000000000'))
  assert.equal(
    hex(CFS.encrypt(p)),
    '57F25B78076D4C1797B1BE35CA269540D80EE25C0E3EDD25A3C1079BC52DD3ACFAC8F07509292DF943D4CDF64CBA06A1'
  )
  assert.equal(hex(CFS.deriveSectorKey(bytes('AABBCCDD'))), '65945677A7A4')
  assert.deepEqual(CFS.decrypt(CFS.encrypt(p)), p)
  assert.equal(CFS.decodeBlocks(CFS.encodeBlocks({ ...data, printerHint: 'k2 plus' })).printerHint, 'k2 plus')
  assert.throws(() => CFS.encode({ ...data, serial: '1' }))
})

test('CFS catalog has 66 unique materials', () => {
  assert.equal(new Set(CrealityCatalog.materials.map((m) => m.id)).size, 66)
  assert.equal(CrealityCatalog.fromVariant(profile).materialId, '105001')
})
for (const encrypted of [false, true])
  test('CFS write with encryption ' + encrypted, async () => {
    const io = new FakeMifareTagIo()
    assert.equal(await Creality.probeAndRead(io), undefined)
    await Creality.writeTag(io, data, encrypted)
    assert.deepEqual(io.writes, encrypted ? [4, 5, 6, 7] : [4, 5, 6])
    const r = await Creality.probeAndRead(io)
    assert.equal(r.encrypted, encrypted)
    assert.equal(r.derivedKey, encrypted)
    assert.equal(r.data.lengthMeters, 165)
    await Creality.writeTag(io, { ...data, serial: '000047' })
    assert.equal((await Creality.probeAndRead(io)).encrypted, encrypted)
  })

test('CFS migration protects custom Key B and checks payload before trailer', async () => {
  const io = new FakeMifareTagIo()
  io.blocks[7][15] = 0
  await assert.rejects(Creality.writeEncryptedTag(io, data), /Unsafe/)
  assert.deepEqual(io.writes, [])
  io.blocks[7][15] = 255
  io.drop = true
  await assert.rejects(Creality.writeEncryptedTag(io, data), /readback/)
  assert.deepEqual(io.writes, [4, 5, 6])
})

test('CFS recovers torn encrypted prefix', async () => {
  const io = new FakeMifareTagIo()
  io.failAt = 5
  await assert.rejects(Creality.writeEncryptedTag(io, data))
  await Creality.writeEncryptedTag(io, data)
  assert.equal((await Creality.probeAndRead(io)).data.materialId, '101001')
})

test('QIDI materials, colors, reserved codes and padding', () => {
  assert.equal(Catalog.materials.length, 35)
  assert.equal(Catalog.colors.length, 24)
  for (const m of Catalog.materials)
    for (const c of Catalog.colors) {
      const q = { materialCode: m.code, colorCode: c.code, manufacturerCode: 255 }
      assert.deepEqual(Q.decode(Q.encode(q)), q)
    }
  assert.throws(() => Q.encode({ materialCode: 9, colorCode: 1 }))
  assert.throws(() => Q.decode(new Uint8Array(16).fill(1)))
  assert.equal(Catalog.closestColor('FF0000').code, 18)
})

test('QIDI writes only block 4, supports NDEF key and prevents cross-brand overwrites', async () => {
  const io = new FakeMifareTagIo(),
    q = Catalog.fromVariant(profile)
  io.blocks[7].set(bytes('D3F7D3F7D3F7'))
  await Qidi.writeTag(io, q)
  assert.deepEqual(await Qidi.probeAndRead(io), q)
  assert.deepEqual(io.writes, [4])
  io.blocks[7].fill(255, 0, 6)
  await assert.rejects(Creality.writeTag(io, data), /Unrecognized/)
  io.blocks[4].fill(0)
  await Creality.writeTag(io, data)
  await assert.rejects(Qidi.writeTag(io, q), /padding/)
})
function u1Fixture() {
  const io = new FakeMifareTagIo(),
    b = new Uint8Array(1024),
    v = view(b)
  b.set(io.blocks[0])
  b.set(ascii('Snapmaker'), 16)
  b.set(ascii('Factory'), 32)
  b.set(bytes('34120100040001010540'), 64)
  b.set(bytes('FF6A13000102FF00FF123456CCBBAA'), 80)
  v.setUint32(96, 0xfedcba98, true)
  b.set(bytes('AF00E8034A01'), 128)
  b.set(bytes('370008000401BE0002003C00E100D700'), 144)
  b.set(ascii('20250102'), 160)
  b[168] = 3
  for (let i = 192; i < 1024; i++) b[i] = i * 13
  return SnapmakerBackup.fromSectorDump(b)
}
for (const derived of [true, false])
  test('U1 read-only and backup, derived=' + derived, async () => {
    const io = new FakeMifareTagIo(),
      backup = u1Fixture(),
      dump = backup.firmwareDump()
    for (let i = 0; i < 64; i++) if (derived || i % 4 !== 3) io.blocks[i] = dump.slice(i * 16, i * 16 + 16)
    const r = await U1.probeAndRead(io)
    assert.equal(r.usesDerivedKeys, derived)
    assert.deepEqual(io.writes, [])
    assert.equal(r.data.tray, 257)
    assert.equal(r.data.alpha, 191)
    assert.equal(r.data.sku, 0xfedcba98)
    assert.equal(r.data.weightG, 1000)
    assert.equal(r.data.signature, 'INVALID')
    assert.equal(r.data.stockFirmwareReadOnly, true)
    assert.equal(r.backup.data48().length, 768)
    assert.equal(dump.length, 1024)
    assert.deepEqual(r.backup.firmwareDump(), dump)
    assert.deepEqual(dump.slice(48, 54), SnapmakerHkdf.deriveKeys(io.uid).keyA(0))
  })

test('U1 rejects invalid identification and distinguishes absent signatures', () => {
  const b = u1Fixture().data48()
  b.fill(0, 480)
  assert.equal(U1.decode(b).signature, 'ABSENT')
  b[56] = 6
  assert.throws(() => U1.decode(b))
})
