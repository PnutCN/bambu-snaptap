// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test'
import assert from 'node:assert/strict'
import { bytes, hex, join, utf8 } from '../../entry/src/main/ets/nfc/Bytes.ets'
import { FakeMifareTagIo, FakeNtagTagIo, FakeNfcVTagIo, profile, dump } from './fakes.mjs'
import {
  MinimalCbor as CBOR,
  Tagged,
  Float32
} from '../../entry/src/main/ets/nfc/protocols/openprinttag/MinimalCbor.ets'
import { OpenPrintTagCodec as OPT } from '../../entry/src/main/ets/nfc/protocols/openprinttag/OpenPrintTagCodec.ets'
import { OpenPrintTagEngine as Print } from '../../entry/src/main/ets/nfc/protocols/openprinttag/OpenPrintTagEngine.ets'
import { OpenTag3DCodec as OT } from '../../entry/src/main/ets/nfc/protocols/opentag3d/OpenTag3DCodec.ets'
import { OpenTag3DTagEngine as Open3D } from '../../entry/src/main/ets/nfc/protocols/opentag3d/OpenTag3DTagEngine.ets'
import { OpenSpoolCodec as SpoolCodec } from '../../entry/src/main/ets/nfc/protocols/openspool/OpenSpoolCodec.ets'
import { OpenSpoolTagEngine as Spool } from '../../entry/src/main/ets/nfc/protocols/openspool/OpenSpoolTagEngine.ets'
import { TigerTagCodec as Tiger } from '../../entry/src/main/ets/nfc/protocols/tigertag/TigerTagCodec.ets'
import { TigerTagEngine as TigerEngine } from '../../entry/src/main/ets/nfc/protocols/tigertag/TigerTagEngine.ets'
import { Iso15693NdefCodec as Type5 } from '../../entry/src/main/ets/nfc/io/NfcVTagIo.ets'
import { NdefRecord, NdefTlvCodec as TLV } from '../../entry/src/main/ets/nfc/io/NtagTagIo.ets'
import {
  PrinterEcosystem as E,
  ecosystems,
  ecosystemMetadata,
  ecosystemFromId
} from '../../entry/src/main/ets/nfc/PrinterEcosystem.ets'
import {
  ProtocolTag,
  ProtocolAdapterRegistry,
  defaultRegistry
} from '../../entry/src/main/ets/nfc/MultiProtocolModels.ets'
import { ProtocolAdapterBootstrap as Bootstrap } from '../../entry/src/main/ets/nfc/ProtocolAdapterBootstrap.ets'

test('RFC 8949 integer boundaries through unsigned 64-bit', () => {
  for (const [n, h] of [
    [0, '00'],
    [23, '17'],
    [24, '1818'],
    [255, '18FF'],
    [256, '190100'],
    [65535, '19FFFF'],
    [65536, '1A00010000'],
    [-25, '3818'],
    [18446744073709551615n, '1BFFFFFFFFFFFFFFFF'],
    [-18446744073709551616n, '3BFFFFFFFFFFFFFFFF']
  ]) {
    assert.equal(hex(CBOR.encode(n)), h)
    assert.equal(CBOR.decode(bytes(h)), n)
  }
})

test('CBOR UTF-8, maps, tags, floats and indefinite values', () => {
  const m = new Map([
    [2, [new Map([['蓝', true]]), false, null, 1.5, -2.75]],
    ['tag', new Tagged(1, 123)]
  ])
  assert.deepEqual(CBOR.decode(CBOR.encode(m)), m)
  assert.equal(hex(CBOR.encode(new Float32(1.5))), 'FA3FC00000')
  assert.equal(hex(CBOR.encode(-2.75)), 'FBC006000000000000')
  assert.equal(CBOR.decode(bytes('F93E00')), 1.5)
  assert.deepEqual(CBOR.decode(bytes('BF019F7F61616162FF20FFFF')), new Map([[1, ['ab', -1]]]))
  assert.deepEqual(CBOR.decode(bytes('5F41014102FF')), bytes('0102'))
})

test('CBOR rejects truncation, oversized lengths, duplicate keys, nesting and invalid UTF-8', () => {
  for (const h of [
    '',
    'FF',
    '00FF',
    '1C',
    '18',
    'BAFFFFFFFF',
    '5F6100FF',
    '9F01',
    'BF01FF',
    'A201020103',
    'F900',
    '81'.repeat(40) + '00',
    '61FF'
  ])
    assert.throws(() => CBOR.decode(bytes(h)))
})
const opt = {
  ...Print.fromFilamentVariant(profile),
  actualWeightG: 755.5,
  emptyContainerWeightG: 141,
  density: 1.24,
  transmissionDistance: 2.7,
  gtin: 12345678901234
}

test('OpenPrintTag Type 5 geometry, weight update limited to changed blocks', async () => {
  const io = new FakeNfcVTagIo()
  await Print.writeTag(io, opt)
  assert.equal(hex(io.memory.slice(0, 5)), 'E140270003')
  const d = await Print.probeAndRead(io)
  assert.equal(d.materialType, 0)
  assert.deepEqual(d.tags, [17])
  assert.equal(d.gtin, opt.gtin)
  assert.deepEqual(d.secondaryRgbaHex, ['AA5544FF'])
  io.writes = []
  const updated = await Print.updateRemainingWeight(io, 110.25)
  assert.equal(updated.remainingWeightG, 645.25)
  assert.ok(io.writes.length >= 1 && io.writes.length <= 2)
  assert.deepEqual(await Print.probeAndRead(io), updated)
  assert.equal((await Print.updateRemainingWeight(io, 800)).remainingWeightG, 0)
  await assert.rejects(Print.updateRemainingWeight(io, -1))
})
async function loadMemory(io, records) {
  await io.connect()
  await Type5.writeNdef(io, TLV.encodeMessage(records))
  await io.close()
}

test('OpenPrintTag reference long record, RGB and half precision', async () => {
  const io = new FakeNfcVTagIo(),
    p = new Uint8Array(261)
  p.set(bytes('A10218E2BF08000900101903E8111903F413433D3E3D181BF93266181C9F17FFFF'))
  p[226] = 160
  await loadMemory(io, [new NdefRecord(2, OPT.MIME, p)])
  io.memory[2] = 40
  assert.equal(hex(io.memory.slice(4, 14)), '03FF0127C21C00000105')
  const before = io.memory.slice()
  const d = await Print.updateRemainingWeight(io, 12)
  assert.equal(d.primaryRgbaHex, '3D3E3DFF')
  assert.equal(d.remainingWeightG, 1000)
  assert.deepEqual(d.tags, [23])
  assert.ok(Math.abs(d.transmissionDistance - 0.2) < 0.001)
  assert.deepEqual(io.memory.slice(0, 268), before.slice(0, 268))
})

test('Auxiliary region before main preserves preceding NDEF and unrecognized raw CBOR', async () => {
  const io = new FakeNfcVTagIo(),
    p = new Uint8Array(64)
  p.set(bytes('A20018200206'))
  p.set(bytes('BF0163414243188061781881F93E00FF'), 6)
  p.set(bytes('A308000901186318FF'), 32)
  await loadMemory(io, [new NdefRecord(1, 'T', bytes('00')), new NdefRecord(2, OPT.MIME, p)])
  assert.equal((await Print.updateRemainingWeight(io, 22)).materialAbbreviation, 'PETG')
  const msg = Type5.message(io.memory),
    raw = TLV.find(msg, OPT.MIME).payload
  assert.equal(hex(msg.slice(0, 5)), '9101015400')
  assert.deepEqual(raw.slice(0, 21), p.slice(0, 21))
  assert.deepEqual(raw.slice(32), p.slice(32))
  assert.equal(hex(raw.slice(21, 24)), '0016FF')
})

test('Type 5 extended geometry, readonly CC and silent failure', async () => {
  const io = new FakeNfcVTagIo(256, 16)
  await Print.writeTag(io, opt)
  assert.equal(hex(io.memory.slice(0, 8)), 'E1400000000001FF')
  io.drop = true
  await assert.rejects(Print.updateRemainingWeight(io, 33), /verification/)
  io.memory[1] = 67
  io.writes = []
  await assert.rejects(Print.writeTag(io, opt), /Read-only/)
  assert.deepEqual(io.writes, [])
})

test('OpenPrintTag rejects invalid regions and missing auxiliary area', () => {
  for (const s of [
    'A0A0',
    'A10000A10800',
    'A10218FFA10800',
    'A201050203A10800',
    'A0A20800134300',
    'A0A20800134100'
  ])
    assert.throws(() => OPT.decodePayload(bytes(s)))
  assert.throws(() => OPT.withConsumed(bytes('A0A208000919FFFF'), 1))
})

test('OpenTag3D 224-byte core and NTAG215 round trip', async () => {
  const io = new FakeNtagTagIo(504),
    d = Open3D.fromFilamentVariant(profile),
    raw = OT.encodePayload(d)
  assert.equal(raw.length, 224)
  assert.equal(hex(raw.slice(0, 7)), '07D4504C410000')
  assert.equal(hex(raw.slice(60, 68)), 'FF6A13FFAA5544FF')
  assert.equal(hex(raw.slice(156, 160)), '04D802EE')
  await Open3D.writeTag(io, d)
  assert.equal(io.writes.at(-1), 4)
  assert.equal((await Open3D.probeAndRead(io)).weightG, 750)
  assert.throws(() => OT.decodePayload(raw.slice(0, 159)))
})

test('OpenTag3D explicitly rejects NTAG213 without writes', async () => {
  const io = new FakeNtagTagIo()
  await assert.rejects(Open3D.writeTag(io, Open3D.fromFilamentVariant(profile)), /NTAG215/)
  assert.deepEqual(io.writes, [])
})

test('OpenSpool JSON uses string temperatures and short Text fallback', async () => {
  const d = Spool.fromFilamentVariant(profile)
  assert.equal(
    new TextDecoder().decode(SpoolCodec.encodePayload(d)),
    '{"protocol":"openspool","version":"1.0","type":"PLA","color_hex":"FF6A13","brand":"Bambu Lab","min_temp":"190","max_temp":"230"}'
  )
  for (const size of [144, 504]) {
    const io = new FakeNtagTagIo(size)
    await Spool.writeTag(io, d)
    assert.equal(TLV.decode(io.memory.slice(16))[0].type, size === 144 ? 'T' : 'application/json')
    assert.deepEqual(await Spool.probeAndRead(io), d)
  }
  assert.throws(() => SpoolCodec.decodePayload(utf8('{"protocol":"bad"}')))
})

test('OpenSpool supports UTF-16 Text and JSON escapes', () => {
  const d = { ...Spool.fromFilamentVariant(profile), brand: '蓝"色' }
  const p = Buffer.from(new TextDecoder().decode(SpoolCodec.encodePayload(d)), 'utf16le')
  assert.deepEqual(
    SpoolCodec.decodeNdef(TLV.encodeMessage([new NdefRecord(1, 'T', join([bytes('82656EFFFE'), p]))])),
    d
  )
})

test('TigerTag standard matches independent binary fixture and verified page readback', async () => {
  const io = new FakeNtagTagIo(),
    d = {
      ...TigerEngine.fromFilamentVariant(profile),
      primaryRgbaHex: '0078BFAA',
      dryingTempC: 50,
      dryingTimeH: 6,
      timestamp: 0xabcdef12,
      available: 500,
      transmissionDistance: 23,
      indexAndCount: 18
    }
  const b = Tiger.encode(d)
  assert.equal(Tiger.materials.size, 112)
  assert.equal(hex(b.slice(0, 16)), '5BF59264FFFFFFFF296A5CFC8E388933')
  assert.equal(hex(b.slice(16, 32)), '0078BFAA0002EE1500BE00E632063737')
  assert.equal(hex(b.slice(32, 48)), 'ABCDEF12AA5544120000000000E60000')
  assert.equal(hex(b.slice(76, 80)), '0001F400')
  await TigerEngine.writeTag(io, d)
  assert.equal((await TigerEngine.probeAndRead(io)).available, 500)
})

test('TigerTag Plus unsigned fields and stale signature handling', () => {
  const b = Tiger.encode({
    ...TigerEngine.fromFilamentVariant(profile),
    productId: 0xfedcba98,
    measure: 0xabcdef,
    unitId: 149,
    diameterMm: 2.85
  })
  assert.equal(hex(b.slice(0, 8)), 'BC0FCB97FEDCBA98')
  b[83] = 1
  const d = Tiger.decode(b)
  assert.equal(d.lengthM, 0xabcdef)
  assert.equal(d.hasSignature, true)
  assert.equal(Tiger.encode(d)[83], 0)
  assert.throws(() => Tiger.decode(b.slice(0, 143)))
})

test('Bootstrap is idempotent and preserves per-ecosystem metadata', () => {
  assert.equal(ecosystems.length, 10)
  assert.equal(ecosystemFromId('bogus'), E.AMS_COMPATIBLE)
  Bootstrap.registerAll()
  for (const id of ecosystems) {
    const adapter = defaultRegistry.get(id)
    assert.ok(adapter)
    assert.equal(Bootstrap.registerAll().get(id), adapter)
    assert.equal(ecosystemFromId(id), id)
    assert.equal(ecosystemMetadata(id).supportsDualTag, [E.AMS_COMPATIBLE, E.CREALITY_CFS].includes(id))
    assert.throws(() => defaultRegistry.register(adapter))
  }
})

test('All nine writable registry paths write and inspect, U1 refuses writes', async () => {
  const registry = Bootstrap.registerAll(new ProtocolAdapterRegistry())
  for (const id of ecosystems) {
    const t = new ProtocolTag()
    t.classic = new FakeMifareTagIo()
    t.ntag = new FakeNtagTagIo(504)
    t.nfcV = new FakeNfcVTagIo()
    const config = { ecosystem: id, variant: profile, amsSession: { tagType: 'FUID', data48: dump() } }
    if (id === E.OPEN_PRINT_TAG) config.remainingWeightG = 600
    const r = await registry.write(t, config)
    if (id === E.SNAPMAKER_U1) {
      assert.equal(r.status, 'ReadOnlyStockProtocol')
      assert.deepEqual(t.classic.writes, [])
      continue
    }
    assert.equal(r.status, 'Success', id + ' ' + r.detail)
    const read = await registry.inspect(id, t)
    assert.equal(read.ecosystem, id)
    if (id === E.OPEN_PRINT_TAG) assert.equal(read.remainingWeightG, 600)
  }
})

test('Registry rejects incompatible chips, invalid dual count and remaining mass', async () => {
  const registry = Bootstrap.registerAll(),
    t = new ProtocolTag(),
    c = { ecosystem: E.OPEN_PRINT_TAG, variant: profile }
  assert.equal((await registry.write(t, c)).status, 'UnsupportedChipForProtocol')
  t.nfcV = new FakeNfcVTagIo()
  for (const opt of [{ dualTagCount: 2 }, { customWeightG: 0 }, { remainingWeightG: 751 }])
    assert.equal((await registry.write(t, { ...c, ...opt })).status, 'Error')
  assert.deepEqual(t.nfcV.writes, [])
})

test('OpenPrintTag confirmed identical overwrite still exercises verified RF write on block 0', async () => {
  const io = new FakeNfcVTagIo()
  await Print.writeTag(io, opt)
  const before = io.memory.slice()
  io.writes = []
  await Print.writeTag(io, opt, { allowOverwriteNonBlank: true })
  assert.deepEqual(io.writes, [0])
  assert.deepEqual(io.memory, before)
})
