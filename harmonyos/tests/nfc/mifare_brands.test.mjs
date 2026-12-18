// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'
import { bytes, hex, ascii } from '../../entry/src/main/ets/nfc/Bytes.ets'
import { u1Fixture, FakeMifareTagIo, profile } from './fakes.mjs'
import { CrealityCfsCodec as CFS } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityCfsCodec.ets'
import { CrealityCfsTagEngine as Creality } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityCfsTagEngine.ets'
import { CrealityMaterialCatalog as CrealityCatalog } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityMaterialCatalog.ets'
import { QidiBoxCodec as Q } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiBoxCodec.ets'
import { QidiBoxTagEngine as Qidi } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiBoxTagEngine.ets'
import { QidiMaterialCatalog as Catalog } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiMaterialCatalog.ets'
import { SnapmakerTagDecoder as U1 } from '../../entry/src/main/ets/nfc/protocols/snapmaker/SnapmakerTagDecoder.ets'
import { SnapmakerHkdf } from '../../entry/src/main/ets/nfc/protocols/snapmaker/SnapmakerHkdf.ets'
import { parseCatalogJson } from '../../entry/src/main/ets/domain/CatalogModels.ets'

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
    const attempts = io.writes.length
    await assert.rejects(Creality.writeTag(io, data), /RequiresOverwriteConfirmation/)
    assert.equal(io.writes.length, attempts)
    await Creality.writeTag(io, { ...data, serial: '000047' }, false, { allowOverwriteNonBlank: true })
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
  await assert.rejects(Creality.writeEncryptedTag(io, data), /RequiresOverwriteConfirmation/)
  await Creality.writeEncryptedTag(io, data, { allowOverwriteNonBlank: true })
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
  await assert.rejects(Creality.writeTag(io, data), /RequiresOverwriteConfirmation/)
  io.blocks[4].fill(0)
  await Creality.writeTag(io, data)
  await assert.rejects(Qidi.writeTag(io, q), /RequiresOverwriteConfirmation/)
})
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

test('F11: QIDI catalog semantically validates all 348 real catalog variants and rejects incompatible PC/Support materials instead of silent mis-mapping', () => {
  const here = dirname(fileURLToPath(import.meta.url))
  const catalog = parseCatalogJson(
    readFileSync(join(here, '../../entry/src/main/resources/rawfile/rfid/catalog.json'), 'utf8')
  )
  assert.equal(catalog.variants.length, 348)
  let supportedCount = 0
  const unsupported = []
  for (const v of catalog.variants) {
    const mat = Catalog.closestMaterial(v)
    assert.equal(Catalog.isVariantSupported(v), !!mat, 'isVariantSupported mismatch for ' + v.id)
    if (!mat) {
      unsupported.push(v.material)
      assert.throws(() => Catalog.fromVariant(v), /Unsupported QIDI material/)
      continue
    }
    supportedCount++
    const q = Catalog.fromVariant(v)
    assert.equal(q.materialCode, mat.code)
    assert.ok(Catalog.material(q.materialCode), 'Missing QIDI material for ' + v.id + ' (' + v.material + ')')
    assert.deepEqual(Q.decode(Q.encode(q)), q)
    if (v.material === 'PVA') assert.equal(q.materialCode, 47)
    if (v.material === 'Support for PA-PET') assert.equal(q.materialCode, 33)
  }
  assert.equal(supportedCount, 336)
  assert.equal(unsupported.length, 12)
  // Verify exact incompatible materials that must NOT silently map to PC/ABS-FR or Support For PET/PA:
  assert.equal(unsupported.filter(m => m === 'PC').length, 4)
  assert.equal(unsupported.filter(m => m === 'PC FR').length, 3)
  assert.equal(unsupported.filter(m => m === 'Support for PLA (New Version)').length, 1)
  assert.equal(unsupported.filter(m => m === 'Support for PLA-PETG').length, 3)
  assert.equal(unsupported.filter(m => m === 'Support for ABS').length, 1)
  // Genuine PC/ABS blend still maps to code 34 (PC/ABS-FR).
  const pcAbs = Catalog.closestMaterial({
    ...catalog.variants[0],
    category: 'PC',
    material: 'PC/ABS'
  })
  assert.equal(pcAbs?.code, 34)
})
