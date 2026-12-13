// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test'
import assert from 'node:assert/strict'
import { bytes, hex, ascii, view, join } from '../../entry/src/main/ets/nfc/Bytes.ets'
import { FakeNtagTagIo, profile } from './fakes.mjs'
import {
  NdefTlvCodec as TLV,
  NdefRecord,
  fromVersion,
  fromCapabilityContainer,
  PageTagIo
} from '../../entry/src/main/ets/nfc/io/NtagTagIo.ets'
import { AnycubicAceCodec as Ace } from '../../entry/src/main/ets/nfc/protocols/anycubic/AnycubicAceCodec.ets'
import { AnycubicAceTagEngine as Anycubic } from '../../entry/src/main/ets/nfc/protocols/anycubic/AnycubicAceTagEngine.ets'
import { AnycubicSkuCatalog as Sku } from '../../entry/src/main/ets/nfc/protocols/anycubic/AnycubicSkuCatalog.ets'
import { ElegooCodec as Codec } from '../../entry/src/main/ets/nfc/protocols/elegoo/ElegooCodec.ets'
import { ElegooTagEngine as Elegoo } from '../../entry/src/main/ets/nfc/protocols/elegoo/ElegooTagEngine.ets'
import { ElegooMaterialCatalog as Catalog } from '../../entry/src/main/ets/nfc/protocols/elegoo/ElegooMaterialCatalog.ets'

const ace = {
  sku: 'AHPLLB-103',
  material: 'PLA',
  rgbaHex: '1267B4A3',
  nozzleMinC: 200,
  nozzleMaxC: 260,
  bedMinC: 50,
  bedMaxC: 60
}
for (const [name, size, cc, v] of [
  [213, 144, 18, 15],
  [215, 504, 62, 17],
  [216, 888, 109, 19]
])
  test('NTAG' + name + ' detection and ACE pages', async () => {
    assert.equal(fromVersion(Uint8Array.of(0, 4, 4, 2, 1, 0, v, 3)), size)
    assert.equal(fromCapabilityContainer(Uint8Array.of(225, 16, cc, 0)), size)
    const io = new FakeNtagTagIo(size)
    assert.equal(await Anycubic.probeAndRead(io), undefined)
    await Anycubic.writeTag(io, ace)
    assert.deepEqual(
      io.writes,
      Array.from({ length: 36 }, (_, i) => 4 + i)
    )
    assert.equal(hex(io.memory.slice(80, 84)), 'A3B46712')
    assert.equal(hex(io.memory.slice(116, 128)), '32003C00AF004A01E8030000')
    assert.equal((await Anycubic.probeAndRead(io)).rgbaHex, ace.rgbaHex)
  })

test('Version and CC reject invalid product or magic', () => {
  assert.equal(fromVersion(bytes('0004030201000F03')), 0)
  assert.equal(fromCapabilityContainer(bytes('00101200')), 0)
})

test('NDEF short/extended lengths, IDs, multiple records and lock TLV', () => {
  for (const n of [0, 1, 254, 255, 256, 65534]) {
    const b = new Uint8Array(n)
    assert.deepEqual(TLV.unwrap(TLV.wrap(b)), b)
  }
  const records = [
    new NdefRecord(1, 'T', ascii('x')),
    new NdefRecord(2, 'application/json', new Uint8Array(256), ascii('id'))
  ]
  assert.deepEqual(TLV.decode(join([bytes('0103A00C34'), TLV.encode(records)])), records)
  for (const bad of ['03FF0001', '030301', '0303D10100', '0303510000', '0303F10000'])
    assert.throws(() => TLV.decode(bytes(bad)))
})

test('Static, dynamic and CC locks prevent all writes before programming', async () => {
  for (const offset of [10, 160, 15]) {
    const io = new FakeNtagTagIo()
    io.memory[offset] = offset === 10 ? 16 : 1
    await assert.rejects(Anycubic.writeTag(io, ace))
    assert.deepEqual(io.writes, [])
  }
})

test('Short writes preserve partial-page tail and reject out-of-bounds', async () => {
  const io = new FakeNtagTagIo(),
    p = await PageTagIo.open(io)
  io.memory.fill(99, 156, 160)
  await p.writeVerified(bytes('1122'), 39, false)
  assert.equal(hex(await p.readPage(39)), '11226363')
  await assert.rejects(p.writePage(40, new Uint8Array(4)))
})

test('ACE validates maximum lengths and detects lost writes', async () => {
  assert.throws(() => Ace.encode({ ...ace, material: 'x'.repeat(21) }))
  assert.equal(Ace.decode(new Uint8Array(143)), undefined)
  const io = new FakeNtagTagIo()
  io.drop = true
  await assert.rejects(Anycubic.writeTag(io, ace), /verification/)
  assert.equal(Sku.entries.length, 200)
  assert.equal(
    Sku.fromVariant({ ...profile, material: 'PLA', primaryRgbaHex: '000000FF', colorHexes: ['000000FF'] })
      .sku,
    'AHPLBK-101'
  )
})
const canvas = {
  material: 'PLA',
  subtype: 'RAPID PLA+',
  rgbaHex: 'FF370080',
  nozzleMinC: 210,
  nozzleMaxC: 265,
  bedMinC: 50,
  bedMaxC: 65,
  weightG: 750,
  productionDate: 2502
}

test('CANVAS page 16 exact bytes and factory URI', async () => {
  const io = new FakeNtagTagIo()
  await Elegoo.writeTag(io, canvas)
  assert.equal(
    hex(io.memory.slice(64, 100)),
    '36EEEEEEEE00000000807665000A0000FF37008000D201090032004100AF02EE2502C800'
  )
  assert.equal(TLV.decode(io.memory.slice(16))[0].type, 'U')
  assert.equal((await Elegoo.probeAndRead(io)).productionDate, 2502)
})

test('EPC-256 page 4 matches guide and clears old CANVAS', async () => {
  const io = new FakeNtagTagIo()
  await Elegoo.writeTag(io, canvas)
  const epc = {
    material: 'PLA',
    subtype: 'CF20',
    rgbaHex: 'FF3700FF',
    productionDate: 2502,
    filamentCode: 1,
    format: 'EPC_256'
  }
  io.writes = []
  await assert.rejects(Elegoo.writeTag(io, epc), /RequiresOverwriteConfirmation/)
  assert.deepEqual(io.writes, [])
  await Elegoo.writeTag(io, epc, { allowOverwriteNonBlank: true })
  assert.equal(
    hex(io.memory.slice(16, 48)),
    '36EEEEEEEE0001504C412043463230FF370000AF03E809C60000000000000000'
  )
  assert.equal(io.memory[64], 0)
  assert.equal((await Elegoo.probeAndRead(io)).subtype, 'CF20')
  assert.throws(() => Codec.encode({ ...epc, nozzleMaxC: 250 }))
})

test('Every CANVAS subtype round-trips including reserved gaps', () => {
  assert.ok(Catalog.subtypes.size >= 50)
  for (const [id, subtype] of Catalog.subtypes) {
    const b = Codec.encode({ ...canvas, material: Catalog.subtypes.get(id & 0xff00), subtype })
    assert.equal(view(b).getUint16(60), id)
    assert.equal(Codec.decode(b).subtype, subtype)
  }
})
