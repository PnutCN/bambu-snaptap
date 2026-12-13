// SPDX-License-Identifier: GPL-3.0-or-later
import { bytes, check, hex, inRange, join, utf8 } from '../../Bytes'
import { NdefTlvCodec, NdefRecord } from '../../io/NtagTagIo'
import { MinimalCbor, CborReader, Float32 } from './MinimalCbor'
import type { CborMap, CborKey, CborValue } from './MinimalCbor'

export interface OpenPrintTagData {
  materialAbbreviation?: string
  materialClass?: number
  materialType?: number
  brandName?: string
  materialName?: string
  primaryRgbaHex?: string
  secondaryRgbaHex?: string[]
  diameterMm?: number
  nominalWeightG?: number
  actualWeightG?: number
  emptyContainerWeightG?: number
  consumedGrams?: number
  remainingWeightG?: number
  minHotendC?: number
  maxHotendC?: number
  minBedC?: number
  maxBedC?: number
  density?: number
  transmissionDistance?: number
  gtin?: number
  tags?: number[]
}

const types =
  'PLA PETG TPU ABS ASA PC PCTG PP PA6 PA11 PA12 PA66 CPE TPE HIPS PHA PET PEI PBT PVB PVA PEKK PEEK BVOH TPC PPS PPSU PVC PEBA PVDF PPA PCL PES PMMA POM PPE PS PSU TPI SBS OBC EVA PA612'.split(
    ' '
  )
function compact(n: number): CborValue {
  const x = Math.fround(n)
  check(Number.isFinite(x) && x >= 0, 'Invalid physical value')
  return Number.isInteger(x) && x <= 2147483647 ? x : new Float32(x)
}

function limited(s: string, max: number): string {
  check(utf8(s).length <= max, 'Text too long')
  return s
}

function color(s: string): Uint8Array {
  check(/^[0-9A-Fa-f]{8}$/.test(s), 'Expected RGBA')
  return bytes(s)
}

function validate(d: OpenPrintTagData): void {
  check(
    inRange(d.materialClass ?? 0, 0, 65535) &&
      inRange(d.materialType ?? 0, 0, 65535) &&
      inRange(d.gtin ?? 0, 0, 99999999999999),
    'Invalid OpenPrintTag identifiers'
  )
  const tags = d.tags ?? []
  check(
    tags.length <= 16 &&
      tags.every((t: number) => inRange(t, 0, 65535)) &&
      (d.secondaryRgbaHex ?? []).length <= 5,
    'OpenPrintTag list size'
  )
  check(
    (d.minHotendC ?? -Infinity) <= (d.maxHotendC ?? Infinity) &&
      (d.minBedC ?? -Infinity) <= (d.maxBedC ?? Infinity),
    'OpenPrintTag temperature'
  )
  const nums: number[] = [
    d.diameterMm ?? 0,
    d.nominalWeightG ?? 0,
    d.actualWeightG ?? 0,
    d.emptyContainerWeightG ?? 0,
    d.density ?? 0,
    d.transmissionDistance ?? 0,
    d.consumedGrams ?? 0
  ]
  for (const n of nums) compact(n)
}

function mapOf(x: CborValue): CborMap {
  if (!(x instanceof Map)) throw new Error('Expected CBOR map')
  return x as CborMap
}

function num(m: CborMap, k: number, integer: boolean = false): number | undefined {
  const v = m.get(k)
  if (v === undefined) return undefined
  if (typeof v !== 'number' || (integer && !Number.isSafeInteger(v)))
    throw new Error('Expected numeric field ' + k)
  return v
}

function str(m: CborMap, k: number, max: number): string | undefined {
  const v = m.get(k)
  if (v === undefined) return undefined
  if (typeof v !== 'string') throw new Error('Expected text')
  return limited(v, max)
}

function readColor(m: CborMap, k: number): string | undefined {
  const v = m.get(k)
  if (v === undefined) return undefined
  if (!(v instanceof Uint8Array) || !inRange(v.length, 3, 4)) throw new Error('Invalid color')
  return hex(v) + (v.length === 3 ? 'FF' : '')
}
interface Regions {
  main: CborMap
  aux: CborMap
  offset: number
  end: number
}

function parse(b: Uint8Array): Regions {
  const reader = new CborReader(b, 0, Math.min(512, b.length)),
    meta = mapOf(reader.read())
  const main = num(meta, 0, true) ?? reader.pos,
    aux = num(meta, 2, true)
  check(aux !== undefined || !meta.has(3), 'Missing aux offset')
  const mainLimit = aux !== undefined && aux >= main ? aux : b.length
  const mainEnd = main + (num(meta, 1, true) ?? mainLimit - main)
  check(
    main >= reader.pos && main < mainEnd && mainEnd <= mainLimit && mainLimit <= b.length,
    'Invalid main region'
  )
  const regions: Regions = {
    main: mapOf(new CborReader(b, main, Math.min(mainEnd, main + 512)).read()),
    aux: new Map<CborKey, CborValue>(),
    offset: 0,
    end: 0
  }
  if (aux !== undefined) {
    const limit = main >= aux ? main : b.length
    const end = aux + (num(meta, 3, true) ?? limit - aux)
    check(aux >= reader.pos && aux + 16 <= end && end <= limit, 'Invalid auxiliary region')
    regions.offset = aux
    regions.end = end
    regions.aux = mapOf(new CborReader(b, aux, Math.min(end, aux + 512)).read())
  }
  return regions
}

export class OpenPrintTagCodec {
  static readonly MIME: string = 'application/vnd.openprinttag'
  static materialId(s: string): number | undefined {
    const n = types.indexOf(s)
    return n < 0 ? undefined : n
  }
  static encodePayload(d: OpenPrintTagData): Uint8Array {
    validate(d)
    const m: CborMap = new Map<CborKey, CborValue>()
    const type = d.materialType ?? OpenPrintTagCodec.materialId(d.materialAbbreviation ?? '')
    if (d.gtin !== undefined) m.set(4, d.gtin)
    m.set(8, d.materialClass ?? 0)
    if (type !== undefined) m.set(9, type)
    if (d.materialName !== undefined) m.set(10, limited(d.materialName, 63))
    if (d.brandName !== undefined) m.set(11, limited(d.brandName, 31))
    if (d.nominalWeightG !== undefined) m.set(16, compact(d.nominalWeightG))
    if (d.actualWeightG !== undefined) m.set(17, compact(d.actualWeightG))
    if (d.emptyContainerWeightG !== undefined) m.set(18, compact(d.emptyContainerWeightG))
    if (d.primaryRgbaHex !== undefined) m.set(19, color(d.primaryRgbaHex))
    if (d.transmissionDistance !== undefined) m.set(27, compact(d.transmissionDistance))
    if (d.tags && d.tags.length) m.set(28, d.tags)
    if (d.density !== undefined) m.set(29, compact(d.density))
    if (d.diameterMm !== undefined) m.set(30, compact(d.diameterMm))
    if (d.minHotendC !== undefined) m.set(34, d.minHotendC)
    if (d.maxHotendC !== undefined) m.set(35, d.maxHotendC)
    if (d.minBedC !== undefined) m.set(37, d.minBedC)
    if (d.maxBedC !== undefined) m.set(38, d.maxBedC)
    if (d.materialAbbreviation !== undefined) m.set(52, limited(d.materialAbbreviation, 7))
    const secondary = d.secondaryRgbaHex ?? []
    for (let i = 0; i < secondary.length; i++) m.set(20 + i, color(secondary[i]))
    const main = MinimalCbor.encode(m)
    let start = 8 + main.length
    while (true) {
      const size = start + 32,
        record = size + OpenPrintTagCodec.MIME.length + (size < 256 ? 3 : 6)
      if (((record < 255 ? 2 : 4) + record) % 4 === 0) break
      start++
    }
    const payload = new Uint8Array(start + 32)
    const meta: CborMap = new Map<CborKey, CborValue>()
    meta.set(0, 8)
    meta.set(2, start)
    payload.set(MinimalCbor.encode(meta))
    payload.set(main, 8)
    payload.set(
      join([
        new Uint8Array([191, 0]),
        MinimalCbor.encode(compact(d.consumedGrams ?? 0)),
        new Uint8Array([255])
      ]),
      start
    )
    return payload
  }
  static decodePayload(b: Uint8Array): OpenPrintTagData {
    const r = parse(b),
      m = r.main,
      type = num(m, 9, true)
    const tags: number[] = [],
      secondary: string[] = []
    for (let i = 20; i <= 24; i++) {
      const c = readColor(m, i)
      if (c) secondary.push(c)
    }
    const values = m.get(28)
    if (values !== undefined) {
      if (!Array.isArray(values)) throw new Error('Invalid tags')
      for (const item of values) {
        if (typeof item !== 'number') throw new Error('Invalid tag')
        tags.push(item)
      }
    }
    check(m.has(8), 'Missing material class')
    const d: OpenPrintTagData = {
      materialClass: num(m, 8, true),
      materialType: type,
      materialAbbreviation: str(m, 52, 7) ?? (type === undefined ? undefined : types[type]),
      brandName: str(m, 11, 31),
      materialName: str(m, 10, 63),
      primaryRgbaHex: readColor(m, 19),
      secondaryRgbaHex: secondary,
      diameterMm: num(m, 30),
      nominalWeightG: num(m, 16),
      actualWeightG: num(m, 17),
      emptyContainerWeightG: num(m, 18),
      consumedGrams: num(r.aux, 0) ?? 0,
      minHotendC: num(m, 34, true),
      maxHotendC: num(m, 35, true),
      minBedC: num(m, 37, true),
      maxBedC: num(m, 38, true),
      density: num(m, 29),
      transmissionDistance: num(m, 27),
      gtin: num(m, 4, true),
      tags: tags
    }
    validate(d)
    const weight = d.actualWeightG ?? d.nominalWeightG
    if (weight !== undefined) d.remainingWeightG = Math.max(0, weight - (d.consumedGrams ?? 0))
    return d
  }
  static withConsumed(b: Uint8Array, consumedGrams: number): Uint8Array {
    const r = parse(b)
    check(r.offset > 0, 'No auxiliary region')
    const newAux = new CborReader(b, r.offset, r.end).replaceMapValue(0, compact(consumedGrams))
    check(newAux.length <= Math.min(512, r.end - r.offset), 'Auxiliary region full')
    const out = b.slice()
    out.set(newAux, r.offset)
    return out
  }
  static encodeNdef(d: OpenPrintTagData): Uint8Array {
    return NdefTlvCodec.encodeMessage([new NdefRecord(2, OpenPrintTagCodec.MIME, OpenPrintTagCodec.encodePayload(d))])
  }
  static decodeNdef(msg: Uint8Array): OpenPrintTagData {
    return OpenPrintTagCodec.decodePayload(NdefTlvCodec.find(msg, OpenPrintTagCodec.MIME).payload)
  }
}
