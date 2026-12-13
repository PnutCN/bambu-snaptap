// SPDX-License-Identifier: GPL-3.0-or-later
export const HEADER_SIZE: number = 32
export const RECORD_STRIDE: number = 768
export const BLOCK_SIZE: number = 16
export const SECTOR_COUNT: number = 16
export const DATA_BLOCK_COUNT: number = 48
export const IMPORTED_DUMP_INDEX: number = -1

export interface DumpHeader {
  schemaVersion: number
  recordStride: number
  recordCount: number
  flags: number
  upstreamCommitPrefix: string
  payloadCrc32: number
}

function ascii(bytes: Uint8Array, start: number, end: number): string {
  let result = ''
  for (let i = start; i < end; i++) {
    result += String.fromCharCode(bytes[i])
  }
  return result
}

export function parseHeader(bytes: Uint8Array): DumpHeader {
  if (bytes.length < HEADER_SIZE || ascii(bytes, 0, 4) !== 'BSRF') {
    throw new Error('Invalid dumps.bin header or magic')
  }
  const view = new DataView(bytes.buffer, bytes.byteOffset, HEADER_SIZE)
  const version = view.getUint16(4, true)
  const stride = view.getUint16(6, true)
  const count = view.getInt32(8, true)
  if (version !== 1 || stride !== RECORD_STRIDE || count < 0) {
    throw new Error('Unsupported dumps.bin version, stride or count')
  }
  return {
    schemaVersion: version, recordStride: stride, recordCount: count, flags: view.getInt32(12, true),
    upstreamCommitPrefix: ascii(bytes, 16, 24).replace(new RegExp('^[\\x00 ]+|[\\x00 ]+$', 'g'), ''),
    payloadCrc32: view.getUint32(24, true)
  }
}

function makeCrcTable(): number[] {
  const table: number[] = []
  for (let i = 0; i < 256; i++) {
    let c = i
    for (let bit = 0; bit < 8; bit++) {
      c = (c >>> 1) ^ ((c & 1) === 1 ? 0xedb88320 : 0)
    }
    table.push(c)
  }
  return table
}

const CRC_TABLE: number[] = makeCrcTable()

export function crc32(bytes: Uint8Array): number {
  let c = 0xffffffff
  for (let i = 0; i < bytes.length; i++) {
    c = (c >>> 8) ^ CRC_TABLE[(c ^ bytes[i]) & 0xff]
  }
  return (c ^ 0xffffffff) >>> 0
}

function validBcc(bytes: Uint8Array): boolean {
  return (bytes[0] ^ bytes[1] ^ bytes[2] ^ bytes[3]) === bytes[4]
}

export function validateRawData48Integrity(bytes: Uint8Array): string | null {
  if (bytes.length !== RECORD_STRIDE) return '数据长度无效，期望 768 B'
  if (!validBcc(bytes)) return 'Block 0 BCC 校验失败'
  if (bytes[5] !== 0x08 && bytes[5] !== 0x88) return 'Block 0 SAK 无效'
  if (bytes[6] !== 0x04 || bytes[7] !== 0x00) return 'Block 0 ATQA 无效'
  for (const slot of [0, 1, 2, 3, 4, 5, 7, 9]) {
    if (bytes.subarray(slot * BLOCK_SIZE, (slot + 1) * BLOCK_SIZE).every((n: number) => n === 0)) {
      const block = Math.floor(slot / 3) * 4 + slot % 3
      return '核心数据块 Block ' + block + ' 为空'
    }
  }
  if (bytes.subarray(30 * BLOCK_SIZE).every((n: number) => n === 0)) {
    return 'RSA-2048 签名区 (Sectors 10–15) 为空'
  }
  return null
}

function hex(bytes: Uint8Array): string {
  let value = ''
  for (let i = 0; i < bytes.length; i++) {
    value += bytes[i].toString(16).padStart(2, '0')
  }
  return value.toUpperCase()
}

export class Data48Dump {
  readonly dumpIndex: number
  readonly rawBytes768: Uint8Array

  constructor(dumpIndex: number, bytes: Uint8Array) {
    if (bytes.length !== RECORD_STRIDE) throw new Error('Expected 768 bytes')
    this.dumpIndex = dumpIndex
    this.rawBytes768 = new Uint8Array(bytes)
  }

  get uidBytes(): Uint8Array { return this.rawBytes768.slice(0, 4) }
  get uidHex(): string { return hex(this.uidBytes) }
  get bccByte(): number { return this.rawBytes768[4] }
  get isBccValid(): boolean { return validBcc(this.rawBytes768) }
  get block0(): Uint8Array { return this.blockAt(0, 0) }
  get trayUidBytes(): Uint8Array { return this.blockAt(2, 1) }
  get trayUidHex(): string { return hex(this.trayUidBytes) }

  validatePayloadIntegrity(): string | null {
    return validateRawData48Integrity(this.rawBytes768)
  }

  blockAt(sector: number, blockInSector: number): Uint8Array {
    if (!Number.isInteger(sector) || sector < 0 || sector >= SECTOR_COUNT ||
      !Number.isInteger(blockInSector) || blockInSector < 0 || blockInSector > 2) {
      throw new Error('Invalid sector or data block')
    }
    const offset = (sector * 3 + blockInSector) * BLOCK_SIZE
    return this.rawBytes768.slice(offset, offset + BLOCK_SIZE)
  }

  blockByAbsoluteIndex(block: number): Uint8Array {
    return this.blockAt(Math.floor(block / 4), block % 4)
  }

  toDataBlocks48(): Uint8Array[] {
    const blocks: Uint8Array[] = []
    for (let slot = 0; slot < DATA_BLOCK_COUNT; slot++) {
      blocks.push(this.blockAt(Math.floor(slot / 3), slot % 3))
    }
    return blocks
  }

  toMifare1KImage(trailerProvider: (sector: number, uid: Uint8Array) => Uint8Array): Uint8Array {
    const image = new Uint8Array(SECTOR_COUNT * 4 * BLOCK_SIZE)
    for (let sector = 0; sector < SECTOR_COUNT; sector++) {
      const offset = sector * 4 * BLOCK_SIZE
      const trailer = trailerProvider(sector, this.uidBytes)
      if (trailer.length !== BLOCK_SIZE) throw new Error('Expected 16-byte sector trailer')
      image.set(this.rawBytes768.subarray(sector * 48, (sector + 1) * 48), offset)
      image.set(trailer, offset + 48)
    }
    return image
  }
}

export class DumpStore {
  private readonly header: DumpHeader
  private readonly payload: Uint8Array

  constructor(bytes: Uint8Array) {
    this.header = parseHeader(bytes)
    if (bytes.length !== HEADER_SIZE + this.header.recordCount * RECORD_STRIDE) {
      throw new Error('dumps.bin payload length mismatch')
    }
    this.payload = new Uint8Array(bytes.subarray(HEADER_SIZE))
    if (!this.verifyIntegrity()) throw new Error('dumps.bin CRC32 mismatch')
  }

  readHeader(): DumpHeader { return copyHeader(this.header) }

  verifyIntegrity(): boolean {
    return crc32(this.payload) === this.header.payloadCrc32
  }

  readDump(dumpIndex: number): Data48Dump {
    if (!Number.isInteger(dumpIndex) || dumpIndex < 0 || dumpIndex >= this.header.recordCount) {
      throw new Error('Dump index out of bounds')
    }
    const offset = dumpIndex * RECORD_STRIDE
    const dump = new Data48Dump(dumpIndex, this.payload.subarray(offset, offset + RECORD_STRIDE))
    const error = dump.validatePayloadIntegrity()
    if (error !== null) throw new Error(error)
    return dump
  }
}

function copyHeader(header: DumpHeader): DumpHeader {
  return {
    schemaVersion: header.schemaVersion, recordStride: header.recordStride, recordCount: header.recordCount,
    flags: header.flags, upstreamCommitPrefix: header.upstreamCommitPrefix, payloadCrc32: header.payloadCrc32
  }
}
