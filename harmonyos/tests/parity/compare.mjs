// SPDX-License-Identifier: GPL-3.0-or-later
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { catalog } from '../domain/fixtures.mjs'
import { profile } from '../../entry/src/main/ets/app/SpoolSnapTapRuntime.ets'
import { CrealityCfsCodec } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityCfsCodec.ets'
import { CrealityMaterialCatalog } from '../../entry/src/main/ets/nfc/protocols/creality/CrealityMaterialCatalog.ets'
import { QidiBoxCodec } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiBoxCodec.ets'
import { QidiMaterialCatalog } from '../../entry/src/main/ets/nfc/protocols/qidi/QidiMaterialCatalog.ets'
import { AnycubicAceCodec } from '../../entry/src/main/ets/nfc/protocols/anycubic/AnycubicAceCodec.ets'
import { AnycubicSkuCatalog } from '../../entry/src/main/ets/nfc/protocols/anycubic/AnycubicSkuCatalog.ets'
import { ElegooCodec } from '../../entry/src/main/ets/nfc/protocols/elegoo/ElegooCodec.ets'
import { ElegooMaterialCatalog } from '../../entry/src/main/ets/nfc/protocols/elegoo/ElegooMaterialCatalog.ets'
import { OpenPrintTagCodec } from '../../entry/src/main/ets/nfc/protocols/openprinttag/OpenPrintTagCodec.ets'
import { OpenPrintTagEngine } from '../../entry/src/main/ets/nfc/protocols/openprinttag/OpenPrintTagEngine.ets'
import { OpenTag3DCodec } from '../../entry/src/main/ets/nfc/protocols/opentag3d/OpenTag3DCodec.ets'
import { OpenTag3DTagEngine } from '../../entry/src/main/ets/nfc/protocols/opentag3d/OpenTag3DTagEngine.ets'
import { OpenSpoolCodec } from '../../entry/src/main/ets/nfc/protocols/openspool/OpenSpoolCodec.ets'
import { OpenSpoolTagEngine } from '../../entry/src/main/ets/nfc/protocols/openspool/OpenSpoolTagEngine.ets'
import { TigerTagCodec } from '../../entry/src/main/ets/nfc/protocols/tigertag/TigerTagCodec.ets'
import { TigerTagEngine } from '../../entry/src/main/ets/nfc/protocols/tigertag/TigerTagEngine.ets'

const encoders = {
  creality: v => CrealityCfsCodec.encode(CrealityMaterialCatalog.fromVariant(v, 1000, '000001')),
  qidi: v => QidiBoxCodec.encode(QidiMaterialCatalog.fromVariant(v)),
  anycubic: v => AnycubicAceCodec.encode(AnycubicSkuCatalog.fromVariant(v, 1000)),
  elegoo: v => ElegooCodec.encode(ElegooMaterialCatalog.fromVariant(v, 1000)),
  openprinttag: v => OpenPrintTagCodec.encodeNdef(OpenPrintTagEngine.fromFilamentVariant(v, 1000)),
  opentag3d: v => OpenTag3DCodec.encodeTlv(OpenTag3DTagEngine.fromFilamentVariant(v, 1000)),
  openspool: v => OpenSpoolCodec.encodeNdef(OpenSpoolTagEngine.fromFilamentVariant(v)),
  tigertag: v => TigerTagCodec.encode(TigerTagEngine.fromFilamentVariant(v, 1000))
}
const rows = readFileSync(process.env.PARITY_VECTORS, 'utf8').trimEnd().split('\n')
assert.equal(rows.length, catalog.variants.length * Object.keys(encoders).length)
let matches = 0, rejected = 0, i = 0
const differences = []
for (const variant of catalog.variants) {
  const v = profile(variant)
  for (const [protocol, encode] of Object.entries(encoders)) {
    const [id, name, encoded] = rows[i++].split('\t')
    assert.equal(id, v.id)
    assert.equal(name, protocol)
    try {
      const bytes = Buffer.from(encode(v))
      if (encoded !== 'REJECT' && bytes.equals(Buffer.from(encoded, 'base64'))) matches++
      else differences.push([id, name])
    } catch (e) {
      if (name !== 'qidi' || e.message !== 'Unsupported QIDI material') throw e
      if (encoded === 'REJECT') rejected++
      else differences.push([id, name])
    }
  }
}
console.log(`${i} cases, ${matches} exact byte matches, ${rejected} matching rejections, ${differences.length} divergences`)
assert.deepEqual(differences, [])
