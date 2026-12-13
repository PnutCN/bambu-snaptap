// SPDX-License-Identifier: GPL-3.0-or-later
import { SnapmakerBackup } from '../../entry/src/main/ets/nfc/protocols/snapmaker/SnapmakerTagDecoder.ets'
import { bytes, hex, ascii, view, equal } from '../../entry/src/main/ets/nfc/Bytes.ets'
import { fromCapabilityContainer } from '../../entry/src/main/ets/nfc/io/NtagTagIo.ets'
import { NfcVSystemInfo } from '../../entry/src/main/ets/nfc/io/NfcVTagIo.ets'

export const profile = {
  id: 'pla',
  material: 'PLA Silk',
  materialIds: [],
  variantIds: [],
  nameEn: 'Gold',
  nameZh: '金色',
  primaryRgbaHex: 'FF6A13FF',
  colorHexes: ['FF6A13FF', 'AA5544FF'],
  nozzleTempMinC: 190,
  nozzleTempMaxC: 230,
  bedTempC: 55,
  dryingTempC: 45,
  dryingHours: 8,
  diameterMm: 1.75,
  defaultWeightG: 750
}

export function dump() {
  const b = new Uint8Array(768),
    v = view(b)
  b.set(bytes('0A8BD1F2A20804006263646566676869'))
  b.set(ascii('A01'), 16)
  b.set(ascii('GFA00'), 24)
  b.set(ascii('PLA'), 32)
  b.set(ascii('PLA Silk'), 48)
  b.set(bytes('FF6A13FF'), 64)
  v.setUint16(68, 750, true)
  v.setFloat32(72, 1.75, true)
  b.set(bytes('2D00080000003700E600BE00'), 80)
  v.setFloat32(108, 0.4, true)
  b.fill(123, 112, 128)
  b.set(ascii('2025-01-02'), 144)
  v.setUint16(180, 250, true)
  b.set(bytes('02000200FF4455AA'), 192)
  b.fill(125, 480)
  return b
}

class FakeIo {
  connected = false
  writes = []
  drop = false
  async connect() {
    this.connected = true
  }
  async close() {
    this.connected = false
  }
  requireConnection() {
    if (!this.connected) throw Error('Disconnected')
  }
}

export class FakeMifareTagIo extends FakeIo {
  constructor(kind = 'CUID') {
    super()
    this.kind = kind
    this.blocks = Array.from({ length: 64 }, (_, i) =>
      i % 4 === 3 ? bytes('FFFFFFFFFFFFFF078069FFFFFFFFFFFF') : new Uint8Array(16)
    )
    this.blocks[0] = bytes('AABBCCDD000804006263646566676869')
  }
  get uid() {
    return this.blocks[0].slice(0, 4)
  }
  getSectorCount() {
    return 16
  }
  async close() {
    await super.close()
    this.auth = -1
  }
  async authenticateSector(s, k, a) {
    this.requireConnection()
    const t = this.blocks[4 * s + 3],
      match = equal(k, a ? t.slice(0, 6) : t.slice(10)) && (a || t[7] === 135)
    this.auth = match ? s : -1
    this.keyA = a
    return match
  }
  access(i) {
    this.requireConnection()
    if (this.auth !== Math.floor(i / 4)) throw Error('Authentication required')
  }
  async readSingleBlock(i) {
    this.access(i)
    const b = this.blocks[i].slice()
    if (i % 4 === 3) {
      b.fill(0, 0, 6)
      if (b[7] === 135) b.fill(0, 10)
    }
    return b
  }
  async writeSingleBlock(i, b) {
    this.access(i)
    if (b.length !== 16) throw Error('Length')
    if (this.failAt === i) {
      this.failAt = undefined
      throw Error('RF tear')
    }
    const t = this.blocks[i | 3],
      acl = hex(t.slice(6, 9))
    if (i % 4 === 3) {
      if (
        acl === '07878F' ||
        (acl === '878787' &&
          (this.keyA || !equal(t.slice(0, 6), b.slice(0, 6)) || !equal(t.slice(10), b.slice(10))))
      )
        throw Error('Denied trailer')
      if (this.failRestore && i === 3 && b[6] !== 255) throw Error('Lost during restore')
    } else {
      if (i === 0 && (this.kind === 'readonly' || (this.kind === 'FUID' && this.burned)))
        throw Error('Read only')
      if (acl !== 'FF0780' && !(i === 0 && this.kind === 'leaky')) throw Error('Denied block')
      if (i === 0) this.burned = true
    }
    this.writes.push(i)
    if (!this.drop) this.blocks[i] = b.slice()
    if (i === 0 && this.uidTear) {
      this.uidTear = false
      throw Error('UID changed')
    }
  }
}

export class FakeNtagTagIo extends FakeIo {
  uid = bytes('04010203040506')
  constructor(size = 144) {
    super()
    this.memory = new Uint8Array(size + 32)
    this.memory.set(
      [
        225,
        16,
        new Map([
          [144, 18],
          [504, 62],
          [888, 109],
          [48, 6],
          [128, 16]
        ]).get(size),
        0
      ],
      12
    )
  }
  async detectChipType() {
    return fromCapabilityContainer(await this.readMultiplePages(3))
  }
  async readMultiplePages(page) {
    this.requireConnection()
    return this.memory.slice(page * 4, page * 4 + 16)
  }
  async writeSinglePage(page, b) {
    this.requireConnection()
    if (page < 4 || page * 4 >= this.memory.length - 16 || b.length !== 4) throw Error('Page range')
    this.writes.push(page)
    if (!this.drop) this.memory.set(b, page * 4)
  }
}

export class FakeNfcVTagIo extends FakeIo {
  uid = bytes('01020304050607E0')
  constructor(count = 80, size = 4) {
    super()
    this.info = new NfcVSystemInfo(count, size)
    this.memory = new Uint8Array(this.info.capacity)
  }
  async getSystemInfo() {
    this.requireConnection()
    return this.info
  }
  async readSingleBlock(i) {
    this.requireConnection()
    const n = this.info.blockSize
    return this.memory.slice(i * n, i * n + n)
  }
  async writeSingleBlock(i, b) {
    this.requireConnection()
    if (b.length !== this.info.blockSize) throw Error('Block size')
    this.writes.push(i)
    if (!this.drop) this.memory.set(b, i * b.length)
  }
}

export function u1Fixture() {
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
