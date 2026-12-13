// SPDX-License-Identifier: GPL-3.0-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { crc32 as zlibCrc } from 'node:zlib'
import { assets, catalog, fixture } from './fixtures.mjs'
import { FinishType, ColorType, parseCatalogJson } from '../../entry/src/main/ets/domain/CatalogModels.ets'
import { Data48Dump, DumpStore, parseHeader, validateRawData48Integrity, crc32, RECORD_STRIDE,
  HEADER_SIZE, BLOCK_SIZE, DATA_BLOCK_COUNT, SECTOR_COUNT } from '../../entry/src/main/ets/domain/DumpStore.ets'

function binary() {
  const bytes = Buffer.alloc(HEADER_SIZE + RECORD_STRIDE)
  bytes.write('BSRF')
  bytes.writeUInt16LE(1, 4)
  bytes.writeUInt16LE(768, 6)
  bytes.writeUInt32LE(1, 8)
  bytes.writeUInt32LE(3, 12)
  bytes.write('abcdef  ', 16)
  for (let slot = 0; slot < 48; slot++) bytes.fill(slot + 1, 32 + slot * 16, 48 + slot * 16)
  bytes.set([1, 2, 3, 4, 4, 8, 4, 0], 32)
  bytes.writeUInt32LE(zlibCrc(bytes.subarray(32)), 24)
  return bytes
}

test('Catalog maps tuples, enums, null drying metadata and writable status', () => {
  const v = fixture([[0, 'ab12cd34', 5, 500]])
  assert.equal(Object.keys(FinishType).length, 16)
  assert.equal(Object.keys(ColorType).length, 6)
  assert.equal(v.finish, FinishType.MATTE)
  assert.equal(v.colorType, ColorType.SOLID)
  assert.equal(v.primaryRgbaHex, '0078BFFF')
  assert.deepEqual(v.lab, { l: 48, a: -2, b: -47 })
  assert.deepEqual(v.dumps[0], { dumpIndex: 0, uidHex: 'AB12CD34', trayGroupId: 5, weightG: 500 })
  assert.equal(v.isWritable, true)
  assert.equal(v.dryingTempC, null)
  assert.equal(fixture().isWritable, false)
  assert.throws(() => fixture([[0, 'AB1234', 1, 1000]]), /tuple/)
  assert.throws(() => fixture([[0, 'AB123456', 1, 1000], [1, 'ab123456', 1, 1000]]), /Duplicate/)
  assert.throws(() => parseCatalogJson('{"schemaVersion":2}'), /header/)
})

test('BSRF header, offsets and CRC32 reject corrupt or truncated payloads', () => {
  const bytes = binary()
  assert.deepEqual([HEADER_SIZE, RECORD_STRIDE, BLOCK_SIZE, DATA_BLOCK_COUNT, SECTOR_COUNT], [32, 768, 16, 48, 16])
  assert.equal(crc32(Buffer.from('123456789')), 0xcbf43926)
  const view = Buffer.concat([Buffer.alloc(7), bytes]).subarray(7)
  const store = new DumpStore(view)
  assert.deepEqual(store.readHeader(), {
    schemaVersion: 1, recordStride: 768, recordCount: 1, flags: 3,
    upstreamCommitPrefix: 'abcdef', payloadCrc32: zlibCrc(bytes.subarray(32))
  })
  assert.throws(() => new DumpStore(bytes.subarray(0, -1)), /length/)
  for (const i of [0, 4, 6, 11, 24, 64]) {
    const broken = Buffer.from(bytes)
    broken[i] ^= 0xff
    assert.throws(() => new DumpStore(broken), i >= 24 ? /CRC32/ : /header|version/)
  }
  assert.throws(() => parseHeader(bytes.subarray(0, 31)))
  for (const i of [-1, 0.1, 1]) assert.throws(() => store.readDump(i))
  view.fill(0)
  assert.equal(store.verifyIntegrity(), true)
})

test('Data48 maps all slots and rejects access to trailers', () => {
  const dump = new DumpStore(binary()).readDump(0)
  assert.equal(dump.uidHex, '01020304')
  assert.equal(dump.trayUidHex, '08'.repeat(16))
  assert.deepEqual(dump.trayUidBytes, dump.blockByAbsoluteIndex(9))
  assert.throws(() => dump.blockByAbsoluteIndex(3))
  assert.throws(() => dump.blockAt(16, 0))
  assert.throws(() => dump.blockAt(1, -1))
  assert.throws(() => dump.toMifare1KImage(() => new Uint8Array(15)))
  const image = dump.toMifare1KImage((sector, uid) => {
    assert.deepEqual(uid, dump.uidBytes)
    return new Uint8Array(16).fill(100 + sector)
  })
  assert.equal(image.length, 1024)
  const blocks = dump.toDataBlocks48()
  assert.equal(blocks.length, 48)
  for (let i = 0; i < 64; i++) {
    const sector = Math.floor(i / 4)
    const expected = i % 4 === 3 ? new Uint8Array(16).fill(100 + sector) : blocks[sector * 3 + i % 4]
    assert.deepEqual(image.slice(i * 16, (i + 1) * 16), expected)
  }
})

test('Data48 checks BCC, SAK, ATQA, mandatory blocks and signature region separately', () => {
  const bytes = binary().subarray(32)
  bytes[5] = 0x88
  assert.equal(validateRawData48Integrity(bytes), null)
  assert.throws(() => new Data48Dump(0, bytes.subarray(1)))
  assert.match(validateRawData48Integrity(bytes.subarray(1)), /768/)
  for (const [i, pattern] of [[4, /BCC/], [5, /SAK/], [6, /ATQA/], [7, /ATQA/]]) {
    const corrupt = Buffer.from(bytes)
    corrupt[i] ^= 1
    assert.match(validateRawData48Integrity(corrupt), pattern)
  }
  for (const slot of [1, 2, 3, 4, 5, 7, 9]) {
    assert.match(validateRawData48Integrity(Buffer.from(bytes).fill(0, slot * 16, slot * 16 + 16)), /Block/)
  }
  assert.match(validateRawData48Integrity(Buffer.from(bytes).fill(0, 480)), /RSA/)
})

test('Real catalog matches every Data48 record, UID, tray group and upstream prefix', { skip: !assets }, () => {
  const bytes = readFileSync(join(assets, 'dumps.bin'))
  const store = new DumpStore(bytes)
  assert.ok(store.verifyIntegrity())
  const header = store.readHeader()
  assert.equal(header.payloadCrc32, zlibCrc(bytes.subarray(32)))
  assert.equal(header.recordCount, catalog.dumpCount)
  assert.equal(header.upstreamCommitPrefix, catalog.upstreamCommit.slice(0, 8))
  const groups = new Map()
  let seen = 0
  for (const variant of catalog.variants) {
    assert.ok(Object.values(FinishType).includes(variant.finish))
    assert.ok(Object.values(ColorType).includes(variant.colorType))
    for (const d of variant.dumps) {
      const dump = store.readDump(d.dumpIndex)
      assert.equal(dump.uidHex, d.uidHex)
      assert.ok(dump.isBccValid)
      assert.equal(dump.validatePayloadIntegrity(), null)
      if (groups.has(d.trayGroupId)) assert.equal(groups.get(d.trayGroupId), dump.trayUidHex)
      groups.set(d.trayGroupId, dump.trayUidHex)
      seen++
    }
  }
  assert.equal(seen, catalog.dumpCount)
  assert.ok(seen > 0)
})
