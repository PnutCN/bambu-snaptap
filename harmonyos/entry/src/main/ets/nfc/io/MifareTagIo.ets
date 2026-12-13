// SPDX-License-Identifier: GPL-3.0-or-later
import { check, equal } from '../Bytes'

export interface TagIo {
  readonly uid: Uint8Array
  connect(): Promise<void>
  close(): Promise<void>
}

export interface MifareTagIo extends TagIo {
  readonly sak?: number
  readonly atqa?: Uint8Array
  getSectorCount(): number
  authenticateSector(sector: number, key6: Uint8Array, isKeyA: boolean): Promise<boolean>
  readSingleBlock(block: number): Promise<Uint8Array>
  writeSingleBlock(block: number, data16: Uint8Array): Promise<void>
}

export function factoryKey(): Uint8Array {
  return new Uint8Array(6).fill(255)
}

export async function reconnect(io: TagIo): Promise<void> {
  const uid = io.uid.slice()
  await io.close()
  await io.connect()
  check(equal(io.uid, uid), 'UID changed on reconnect')
}

export async function block(io: MifareTagIo, index: number): Promise<Uint8Array> {
  const b = await io.readSingleBlock(index)
  check(b.length === 16, 'Short MIFARE block ' + index)
  return b
}

export async function authenticate(
  io: MifareTagIo,
  s: number,
  key: Uint8Array,
  isA: boolean = true
): Promise<void> {
  check(await io.authenticateSector(s, key, isA), 'Authentication failed in sector ' + s)
}

export async function openSector1(
  io: MifareTagIo,
  alternate: (uid: Uint8Array) => Uint8Array
): Promise<boolean> {
  await io.connect()
  check(io.getSectorCount() === 16, 'Expected Classic 1K')
  if (await io.authenticateSector(1, factoryKey(), true)) return false
  await reconnect(io)
  await authenticate(io, 1, alternate(io.uid))
  return true
}
